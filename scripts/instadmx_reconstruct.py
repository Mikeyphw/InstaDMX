"""M17 P04–P12: locked, offline reconstruction of the M16 application tree."""
from __future__ import annotations

import argparse
import errno
from dataclasses import dataclass
import hashlib
import io
import json
import os
import signal
from pathlib import Path
import subprocess
import tarfile
import tempfile

if __package__:
    from . import instadmx_retained_source as retained
else:
    import instadmx_retained_source as retained


LOCK_SHA256 = '5f9ed47670a548f72f9a7a78619b79ff3556dfdbff3092b0f7a0a601926861ba'
LOCK_FILE = 'upstream.lock.json'
METADATA = ('inventory.json', 'series.json', 'retained-source.json', 'patch-policy.json')
REGULAR_MODES = frozenset(('100644', '100755'))
MAX_EXPORT_BYTES = 128 * 1024 * 1024


class ReconstructionError(ValueError):
    """An input or projection could not be verified."""


def require(condition, message):
    if not condition:
        raise ReconstructionError(message)


@dataclass(frozen=True)
class Authority:
    lock: dict
    inventory: dict
    series: dict
    manifest: dict
    patches: tuple
    transitions: tuple
    policy: dict


def read_stack(root, name):
    data, mode = retained.read_file(root, str(retained.STACK / name))
    require(mode == '100644', f'wrong authority file mode: {name}')
    return data


def parse(data):
    return json.loads(data, object_pairs_hook=retained.unique)


def verify_bytes(data, row, name):
    require(len(data) == row['bytes'] and retained.sha(data) == row['sha256'],
            f'authority digest or length differs: {name}')


def valid_entry(entry):
    if entry is None:
        return
    require(isinstance(entry, dict) and set(entry) == {'mode', 'type', 'oid'}
            and entry['type'] == 'blob' and entry['mode'] in REGULAR_MODES
            and isinstance(entry['oid'], str) and len(entry['oid']) == 40
            and all(c in '0123456789abcdef' for c in entry['oid'])
            and entry['oid'] != '0' * 40, 'unsupported Git entry')


def transition_status(before, after):
    valid_entry(before)
    valid_entry(after)
    require(before != after, 'empty inventory transition')
    return 'A' if before is None else 'D' if after is None else 'M'


def validate_policy(policy, series, inventory):
    """Require exact ordered ownership and conservative full-stack dependencies.

    This is a reviewed total ordering, not an assertion of minimal semantic
    dependencies. Partial/optional replay is deliberately not admitted.
    """
    require(policy['schema'] == 'instadmx.patch-policy.v1'
            and set(policy) == {'schema', 'ordering', 'patches', 'retained_source_after'}
            and policy['ordering'] == 'complete-linear-stack', 'unsupported patch policy')
    rows = series['patches']
    ids = [row['id'] for row in rows]
    require(ids and len(ids) == len(set(ids)), 'duplicate or empty patch roster')
    require(policy['patches'] == [
        {'id': patch_id, 'requires': ids[i-1:i]} for i, patch_id in enumerate(ids)
    ] and policy['retained_source_after'] == ids[-1], 'invalid patch dependency order')
    records = inventory['records']
    require(len(records) == inventory['path_count'], 'wrong inventory size')
    by_path = {}
    for record in records:
        path = record['path']
        retained.path_parts(path)
        require(path not in by_path, 'duplicate inventory path')
        before, after = record['upstream'], record['fork']
        require(record['status'] == transition_status(before, after), 'wrong inventory status')
        if record['disposition'] == 'retained-source':
            require(before is None and record['patch'] is None, 'invalid retained transition')
        else:
            require(record['disposition'] == 'patch' and record['patch'] in ids,
                    'unknown patch ownership')
        by_path[path] = record
    seen = set()
    transitions = []
    for row in rows:
        paths = row['paths']
        require(paths and len(paths) == len(set(paths)) and not seen.intersection(paths),
                'empty or overlapping patch path roster')
        expected = {path: (record['status'], record['upstream'], record['fork'])
                    for path, record in by_path.items() if record['patch'] == row['id']}
        require(set(paths) == set(expected), 'patch ownership differs from inventory')
        transitions.append(expected)
        seen.update(paths)
    ordinary = series['retained_paths']
    require(len(ordinary) == len(set(ordinary)) and not seen.intersection(ordinary)
            and set(ordinary) == {p for p, r in by_path.items() if r['patch'] is None}
            and seen.union(ordinary) == set(by_path), 'incomplete patch ownership')
    return tuple(transitions)


def tree_delta(repo, before, after):
    """Inspect actual Git object/mode transitions, including binary and mode-only changes."""
    raw = git(repo, 'diff-tree', '--no-commit-id', '--raw', '--no-abbrev',
              '--no-renames', '-r', '-z', before, after)
    fields = raw.split(b'\0')
    require(fields[-1] == b'' and len(fields) % 2 == 1, 'malformed Git delta')
    result = {}
    for header, name in zip(fields[:-1:2], fields[1:-1:2]):
        old_mode, new_mode, old_oid, new_oid, status = header.decode('ascii').split()
        require(old_mode.startswith(':'), 'malformed Git delta header')
        path = name.decode('utf-8')
        retained.path_parts(path)
        def entry(mode, oid):
            if mode == '000000':
                require(oid == '0' * 40, 'invalid absent Git entry')
                return None
            return {'mode': mode, 'type': 'blob', 'oid': oid}
        old, new = entry(old_mode[1:], old_oid), entry(new_mode, new_oid)
        require(path not in result and status == transition_status(old, new),
                'unsupported or duplicate Git transition')
        result[path] = (status, old, new)
    return result


def apply_verified_patch(repo, row, data, expected):
    """Apply binary-safe Git bytes and verify exact affected paths and objects."""
    require(text(repo, 'write-tree') == row['pre_tree'], f"wrong patch preimage: {row['id']}")
    verify_bytes(data, row, row['file'])
    git(repo, 'apply', '--cached', '--binary', '--whitespace=nowarn', data=data)
    actual = text(repo, 'write-tree')
    require(actual == row['post_tree'], f"wrong patch postimage: {row['id']}")
    require(tree_delta(repo, row['pre_tree'], actual) == expected,
            f"wrong patch path/blob/mode transition: {row['id']}")


def load_authority(root):
    """Capture each input once under the reviewed lock digest."""
    root = Path(root).absolute()
    try:
        raw = read_stack(root, LOCK_FILE)
        require(retained.sha(raw) == LOCK_SHA256, 'unreviewed upstream lock')
        lock = parse(raw)
        require(lock['schema'] == 'instadmx.patch-authority.v4' and
                set(lock['metadata']) == set(METADATA), 'unsupported authority schema')
        decoded = []
        for name in METADATA:
            data = read_stack(root, name)
            verify_bytes(data, lock['metadata'][name], name)
            decoded.append(parse(data))
        inventory, series, manifest, policy = decoded
        transitions = validate_policy(policy, series, inventory)
        upstream = lock['upstream']
        require(upstream == inventory['upstream'] and
                lock['historical_fork'] == inventory['fork'] and
                lock['upstream']['tree'] == series['upstream_tree'] and
                lock['historical_fork']['tree'] == series['expected_fork_tree'] and
                lock['patch_only_tree'] == series['patch_only_tree'], 'baseline binding differs')
        rows = lock['patches']
        keys = ('id', 'file', 'sha256', 'bytes', 'pre_tree', 'post_tree')
        require(rows == [{k: row[k] for k in keys} for row in series['patches']],
                'patch order or binding differs')
        names = [row['file'] for row in rows]
        require(len(names) == len(set(names)) and
                len({row['id'] for row in rows}) == len(rows) and
                all('/' not in name and name.endswith('.patch') for name in names),
                'unsafe or duplicate patch name')
        require({p.name for p in (root / retained.STACK).iterdir() if p.name.endswith('.patch')}
                == set(names), 'unexpected patch roster')
        patches = []
        previous = upstream['tree']
        for row in rows:
            require(row['pre_tree'] == previous, 'broken intermediate tree chain')
            data = read_stack(root, row['file'])
            verify_bytes(data, row, row['file'])
            patches.append(data)
            previous = row['post_tree']
        require(previous == lock['patch_only_tree'], 'wrong terminal patch tree')
        return Authority(lock, inventory, series, manifest, tuple(patches), transitions, policy)
    except (OSError, KeyError, TypeError, ValueError) as exc:
        raise ReconstructionError(str(exc)) from exc


def git(repo, *args, data=None):
    return retained.git(repo, '-c', 'core.hooksPath=/dev/null', '-c',
                        'core.autocrlf=false', *args, data=data)


def text(repo, *args):
    return git(repo, *args).decode().strip()


def validate_output(root, output, common, *, existing=False):
    if output is None:
        return None
    output = Path(output)
    require(output.is_absolute(), 'output must be an absolute path')
    require(output.name not in ('', '.', '..'), 'invalid output name')
    target = output.parent.resolve(strict=True) / output.name
    require(not target.is_relative_to(root.resolve()) and
            not target.is_relative_to(common.resolve()), 'output inside source or Git directory')
    if existing:
        require(os.path.lexists(target), 'no published archive to reconcile')
    else:
        require(not os.path.lexists(target), 'output already exists')
    return target


def tree_entries(repo, tree):
    entries = []
    for entry in filter(None, git(repo, 'ls-tree', '-rz', tree).split(b'\0')):
        header, name = entry.split(b'\t', 1)
        mode, kind, oid = header.decode().split()
        path = name.decode('utf-8')
        retained.path_parts(path)
        require(kind == 'blob' and mode in ('100644', '100755'),
                f'unsupported export entry: {path}')
        entries.append((path, mode, oid))
    return sorted(entries)


# Android builds of CPython can omit os.link even when the kernel provides
# atomic publication. Never emulate exclusivity with an existence check and
# rename: that would allow a concurrent writer to be overwritten.
_UNAVAILABLE_PUBLICATION = frozenset((errno.ENOSYS, errno.EINVAL, errno.ENOTSUP,
                                      errno.EOPNOTSUPP, errno.EXDEV, errno.EPERM,
                                      errno.EACCES))


def rename_noreplace(source, destination, directory):
    """Use the libc ABI, not architecture-specific syscall numbers."""
    try:
        import ctypes
        rename = ctypes.CDLL(None, use_errno=True).renameat2
    except (ImportError, AttributeError, OSError) as exc:
        raise OSError(errno.ENOSYS, 'atomic renameat2 unavailable') from exc
    rename.argtypes = (ctypes.c_int, ctypes.c_char_p, ctypes.c_int,
                       ctypes.c_char_p, ctypes.c_uint)
    rename.restype = ctypes.c_int
    # Source and destination are relative to the already opened directory.
    # RENAME_NOREPLACE is the Linux ABI flag, supported by Android kernels.
    if rename(directory, os.fsencode(source), directory,
              os.fsencode(destination), 1) != 0:
        code = ctypes.get_errno() or errno.EIO
        raise OSError(code, os.strerror(code), destination)


def publish_exclusive(source, destination, directory):
    """Commit a complete staged archive, without replacing an existing name."""
    link = getattr(os, 'link', None)
    if callable(link) and link in os.supports_dir_fd and link in os.supports_follow_symlinks:
        try:
            link(source, destination, src_dir_fd=directory, dst_dir_fd=directory,
                 follow_symlinks=False)
            return
        except OSError as exc:
            if exc.errno not in _UNAVAILABLE_PUBLICATION:
                raise
    # A same-filesystem exclusive rename also works where hard links are
    # unavailable. EEXIST is terminal, and unknown errors are never retried.
    rename_noreplace(source, destination, directory)


def export_tree(repo, tree, output, *, verify=None):
    """Write only verified Git blobs; do not honor export-ignore or filters."""
    entries = tree_entries(repo, tree)
    queries = b''.join(f'{oid}\n'.encode() for _, _, oid in entries)
    sizes = git(repo, 'cat-file', '--batch-check', data=queries).splitlines()
    require(len(sizes) == len(entries), 'missing export metadata')
    total = 0
    for (_, _, oid), line in zip(entries, sizes):
        got, kind, size = line.decode().split()
        require(got == oid and kind == 'blob' and 0 <= int(size) <= retained.MAX_FILE,
                'invalid export blob size')
        total += int(size)
    require(total <= MAX_EXPORT_BYTES, 'source export exceeds size limit')
    stream = io.BytesIO(git(repo, 'cat-file', '--batch', data=queries))
    # A private staging directory on the destination filesystem permits either
    # link or rename publication without deleting a renamed temporary file.
    with tempfile.TemporaryDirectory(prefix='.instadmx-export-', dir=output.parent) as stage:
        with tempfile.NamedTemporaryFile(dir=stage, delete=False) as tmp:
            with tarfile.open(fileobj=tmp, mode='w', format=tarfile.PAX_FORMAT) as archive:
                for path, mode, oid in entries:
                    got, kind, size = stream.readline().decode().split()
                    size = int(size)
                    require(got == oid and kind == 'blob' and 0 <= size <= retained.MAX_FILE,
                            f'wrong export blob: {path}')
                    data = stream.read(size)
                    require(len(data) == size and stream.read(1) == b'\n' and retained.blob(data) == oid,
                            f'wrong export bytes: {path}')
                    member = tarfile.TarInfo(path)
                    member.mode = int(mode[-3:], 8)
                    member.size = size
                    member.mtime = 0
                    archive.addfile(member, io.BytesIO(data))
            require(not stream.read(1), 'unexpected export bytes')
            tmp.flush()
            os.fsync(tmp.fileno())
            tmp.seek(0)
            digest = hashlib.file_digest(tmp, 'sha256').hexdigest()
            size = os.fstat(tmp.fileno()).st_size
            proof = verify(Path(tmp.name)) if verify is not None else None
            if proof is not None:
                require(proof['archive_sha256'] == digest and proof['paths'] == len(entries),
                        'independent export verification differs')
            # The commit point is exclusive publication of the fully written archive.
            # Never remove a published output after an uncertain interruption.
            directory = os.open(output.parent, os.O_RDONLY | os.O_DIRECTORY | os.O_CLOEXEC | os.O_NOFOLLOW)
            try:
                publish_exclusive(str(Path(tmp.name).relative_to(output.parent)),
                                  output.name, directory)
                os.fsync(directory)
            finally:
                os.close(directory)
    result = {'tree': tree, 'sha256': digest, 'bytes': size, 'files': len(entries)}
    if proof is not None:
        result['equivalence'] = proof
    return result


def reconstruct(root, *, output=None, historical=False, verify_checkout=False, expected_commit=None, verify_equivalence=False):
    """Replay verified patches and captured ordinary source; never alter source refs."""
    root = Path(root).absolute()
    try:
        authority = load_authority(root)
        lock, inventory, series, manifest = (authority.lock, authority.inventory,
                                             authority.series, authority.manifest)
        history = None
        if verify_equivalence:
            require(verify_checkout, 'equivalence requires checkout verification')
            if __package__:
                from . import instadmx_equivalence as equivalence
            else:
                import instadmx_equivalence as equivalence
            history = equivalence.verify_history(root, expected_commit or text(root, 'rev-parse', 'HEAD'), lock)
        common = Path(text(root, 'rev-parse', '--path-format=absolute', '--git-common-dir'))
        output = validate_output(root, output, common)
        require(text(root, 'rev-parse', '--show-object-format') == 'sha1', 'unsupported object format')
        require(text(root, 'rev-parse', '--show-toplevel') == str(root.resolve()), 'source root is not checkout root')
        _, captured = retained.capture_manifest(root, inventory, series, manifest,
                                                lock['metadata']['inventory.json']['sha256'],
                                                lock['metadata']['series.json']['sha256'])
        controls = retained.capture_controls(root, inventory, manifest)
        objects = text(root, 'rev-parse', '--path-format=absolute', '--git-path', 'objects')
        require('\n' not in objects and Path(objects).is_dir(), 'unsafe Git object path')
        with tempfile.TemporaryDirectory(prefix='instadmx-reconstruct-') as tmp:
            repo = Path(tmp) / 'objects.git'
            git(tmp, 'init', '--bare', '--template=', '--object-format=sha1', str(repo))
            (repo / 'objects/info/alternates').write_text(objects + '\n', encoding='utf-8')
            for identity in (lock['upstream'], lock['historical_fork']):
                require(text(repo, 'cat-file', '-t', identity['commit']) == 'commit' and
                        text(repo, 'rev-parse', identity['commit'] + '^{tree}') == identity['tree'],
                        'pinned commit/tree absent or mismatched')
            git(repo, 'read-tree', lock['upstream']['tree'])
            applied = set()
            for row, data, expected, dependency in zip(lock['patches'], authority.patches,
                                                        authority.transitions, authority.policy['patches']):
                require(set(dependency['requires']) <= applied and row['id'] not in applied,
                        f"unsatisfied patch dependency: {row['id']}")
                apply_verified_patch(repo, row, data, expected)
                applied.add(row['id'])
            require(authority.policy['retained_source_after'] in applied
                    and len(applied) == len(lock['patches']), 'incomplete patch stack')
            require(text(repo, 'write-tree') == lock['patch_only_tree'], 'wrong patch-only tree')
            entries = []
            for row, data in captured + controls:
                oid = git(repo, 'hash-object', '-w', '--stdin', data=data).decode().strip()
                require(oid == row['blob'], f"retained blob differs: {row['path']}")
                entries.append(f"{row['mode']} {oid}\t{row['path']}\0".encode())
            git(repo, 'update-index', '-z', '--index-info', data=b''.join(entries))
            live = text(repo, 'write-tree')
            require(live == lock['live_tree'], 'wrong live reconstruction')
            fork = lock['historical_fork']['tree']
            changes = [p.decode() for p in git(repo, 'diff-tree', '--no-commit-id', '--no-renames',
                                               '--name-only', '-r', '-z', fork, live).split(b'\0') if p]
            require(changes == sorted(retained.MIGRATION_DELTA) ==
                    sorted(lock['documentation_delta'] + lock['control_plane_delta']),
                    'unexpected live projection difference')
            # Restore only the reviewed roadmap and CI/release control changes.
            historical_rows = sorted((row for row, _ in captured + controls if row['path'] in changes),
                                     key=lambda row: row['path'])
            require([row['path'] for row in historical_rows] == changes, 'unexpected historical overlay')
            git(repo, 'update-index', '-z', '--index-info', data=b''.join(
                f"{row['mode']} {row['historical_blob']}\t{row['path']}\0".encode()
                for row in historical_rows))
            require(text(repo, 'write-tree') == fork, 'wrong historical reconstruction')
            result = {'schema': 'instadmx.reconstruction.v1', 'lock_sha256': LOCK_SHA256,
                      'upstream_commit': lock['upstream']['commit'], 'upstream_tree': lock['upstream']['tree'],
                      'patch_only_tree': lock['patch_only_tree'], 'patch_count': len(authority.patches),
                      'patch_order': [row['id'] for row in lock['patches']],
                      'verified_patch_transitions': sum(len(group) for group in authority.transitions),
                      'retained_count': len(captured), 'historical_tree': fork, 'live_tree': live,
                      'documentation_delta': lock['documentation_delta'],
                      'control_plane_delta': lock['control_plane_delta']}
            if verify_checkout:
                if __package__:
                    from . import instadmx_source_drift as drift
                else:
                    import instadmx_source_drift as drift
                result['checkout'] = drift.verify(root, repo, live, authority, expected_commit)
                if verify_equivalence:
                    result['equivalence'] = equivalence.verify_projection(
                        root, repo, live, fork, authority, result['checkout'], history)
            if output is not None:
                verify = None
                if verify_equivalence:
                    reference = history['historical_commit'] if historical else history['candidate_commit']
                    label = 'historical' if historical else 'live'

                    def verify(archive):
                        proof = equivalence.verify_archive(archive, root, reference,
                                                           live=not historical, authority=authority)
                        require(proof['content_sha256'] == result['equivalence'][label]['content_sha256'],
                                'export content differs from projection')
                        return proof

                result['export'] = export_tree(repo, fork if historical else live, output, verify=verify)
            return result
    except (OSError, KeyError, TypeError, ValueError, tarfile.TarError, subprocess.SubprocessError) as exc:
        raise ReconstructionError(str(exc)) from exc


def reconcile_output(root, output, *, historical=False, expected_commit=None):
    """Read-only adoption of an existing complete archive after an uncertain exit."""
    root = Path(root).absolute()
    try:
        common = Path(text(root, 'rev-parse', '--path-format=absolute', '--git-common-dir'))
        output = validate_output(root, output, common, existing=True)
        before = output.lstat()
        require(not output.is_symlink() and output.is_file(), 'nonregular published archive')
        proof = reconstruct(root, verify_checkout=True, verify_equivalence=True,
                            expected_commit=expected_commit)
        if __package__:
            from . import instadmx_equivalence as equivalence
        else:
            import instadmx_equivalence as equivalence
        history = proof['equivalence']['history']
        reference = history['historical_commit'] if historical else history['candidate_commit']
        label = 'historical' if historical else 'live'
        archive = equivalence.verify_archive(output, root, reference, live=not historical,
                                             authority=load_authority(root))
        after = output.lstat()
        require((before.st_dev, before.st_ino, before.st_size, before.st_mode,
                 before.st_mtime_ns, before.st_ctime_ns) ==
                (after.st_dev, after.st_ino, after.st_size, after.st_mode,
                 after.st_mtime_ns, after.st_ctime_ns), 'published archive changed during reconciliation')
        require(archive['content_sha256'] == proof['equivalence'][label]['content_sha256'] and
                archive['paths'] == proof['equivalence'][label]['paths'] and
                text(root, 'rev-parse', 'HEAD') == history['candidate_commit'],
                'published archive or checkout differs')
        return {'schema': 'instadmx.reconstruction-reconciliation.v1',
                'status': 'VERIFIED_EXISTING', 'projection': label,
                'commit': history['candidate_commit'], 'tree': proof['equivalence'][label]['tree'],
                'lock_sha256': proof['lock_sha256'], 'archive': archive}
    except (OSError, KeyError, TypeError, ValueError, tarfile.TarError, subprocess.SubprocessError) as exc:
        raise ReconstructionError(str(exc)) from exc


class ReconstructionInterrupted(BaseException):
    def __init__(self, signum):
        self.signum = signum



def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source-root', type=Path, default=Path(__file__).resolve().parents[1])
    publication = parser.add_mutually_exclusive_group()
    publication.add_argument('--output', type=Path, help='absent absolute source tar path outside checkout')
    publication.add_argument('--reconcile-output', type=Path, help='verify existing source tar without replacing it')
    parser.add_argument('--verify-checkout', action='store_true', help='verify committed, indexed and actual checkout before build')
    parser.add_argument('--verify-equivalence', action='store_true', help='verify preserved Git ancestry and independent full-tree byte equivalence')
    parser.add_argument('--expected-commit', help='exact expected checkout commit (CI SHA)')
    parser.add_argument('--historical', action='store_true', help='export exact historical M16 tree')
    args = parser.parse_args()
    if args.reconcile_output is not None and not (args.verify_checkout and args.verify_equivalence):
        parser.error('--reconcile-output requires --verify-checkout --verify-equivalence')
    if args.verify_equivalence and not args.verify_checkout:
        parser.error('--verify-equivalence requires --verify-checkout')
    if args.expected_commit and not args.verify_checkout:
        parser.error('--expected-commit requires --verify-checkout')
    if args.historical and args.output is None and args.reconcile_output is None:
        parser.error('--historical requires --output or --reconcile-output')
    signals = (signal.SIGINT, signal.SIGTERM, signal.SIGHUP)
    previous = {sig: signal.getsignal(sig) for sig in signals}

    def interrupt(signum, _frame):
        # A second catchable signal must not interrupt rollback itself.
        for sig in signals:
            signal.signal(sig, signal.SIG_IGN)
        raise ReconstructionInterrupted(signum)

    try:
        for sig in signals:
            signal.signal(sig, interrupt)
        if args.reconcile_output is not None:
            result = reconcile_output(args.source_root, args.reconcile_output,
                                      historical=args.historical, expected_commit=args.expected_commit)
        else:
            result = reconstruct(args.source_root, output=args.output, historical=args.historical,
                                 verify_checkout=args.verify_checkout, expected_commit=args.expected_commit,
                                 verify_equivalence=args.verify_equivalence)
        print(json.dumps(result, sort_keys=True))
    except ReconstructionInterrupted as exc:
        parser.exit(128 + exc.signum, 'Reconstruction interrupted; inspect output before retrying.\n')
    except ReconstructionError as exc:
        parser.exit(2, f'Reconstruction refused: {exc}\n')
    finally:
        for sig, handler in previous.items():
            signal.signal(sig, handler)


if __name__ == '__main__':
    main()
