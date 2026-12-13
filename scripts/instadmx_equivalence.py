"""P10/P11: independently verify preserved ancestry and full projection bytes."""
from __future__ import annotations

import hashlib
import io
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import tarfile

if __package__:
    from . import instadmx_reconstruct as engine
    from . import instadmx_retained_source as retained
    from . import instadmx_source_drift as drift
else:
    import instadmx_reconstruct as engine
    import instadmx_retained_source as retained
    import instadmx_source_drift as drift

require = engine.require
OID = re.compile(r'[0-9a-f]{40}\Z')


def verify_history(root, commit, lock):
    """Require the original fork and upstream ancestry, without replacement history."""
    root = Path(root)
    require(isinstance(commit, str) and OID.fullmatch(commit), 'invalid candidate commit')
    require(engine.text(root, 'rev-parse', '--is-shallow-repository') == 'false',
            'shallow history is not qualified')
    grafts = engine.text(root, 'rev-parse', '--path-format=absolute', '--git-path', 'info/grafts')
    require(not os.path.lexists(grafts), 'grafted history is not qualified')
    require(not engine.git(root, 'for-each-ref', '--format=%(refname)', 'refs/replace/'),
            'replacement history is not qualified')
    config = subprocess.run(['git', '-C', str(root), 'config', '--local', '--get-regexp',
                             r'^(extensions\.partialclone|remote\..*\.promisor)$'],
                            env=retained.git_env(), capture_output=True, timeout=15, check=False)
    require(config.returncode == 1 and not config.stdout, 'partial or unreadable repository history')
    require(engine.text(root, 'rev-parse', 'HEAD') == commit, 'candidate commit changed')
    baseline = lock['historical_fork']['commit']
    upstream = lock['upstream']['commit']
    for identity in (lock['historical_fork'], lock['upstream']):
        require(engine.text(root, 'cat-file', '-t', identity['commit']) == 'commit' and
                engine.text(root, 'rev-parse', identity['commit'] + '^{tree}') == identity['tree'],
                'historical commit/tree mismatch')
    def graph(tip):
        rows = {}
        for line in engine.git(root, 'rev-list', '--parents', tip).decode('ascii').splitlines():
            ids = line.split()
            require(ids and all(OID.fullmatch(oid) for oid in ids) and ids[0] not in rows,
                    'invalid historical commit graph')
            rows[ids[0]] = tuple(ids[1:])
        require(tip in rows and all(p in rows for parents in rows.values() for p in parents),
                'incomplete ancestry graph')
        # Read the actual commit objects independently of rev-list's graph
        # (including signed and merge commits). Verify object hashes and parents.
        queries = b''.join((oid + '\n').encode() for oid in rows)
        metadata = engine.git(root, 'cat-file', '--batch-check', data=queries).splitlines()
        require(len(metadata) == len(rows), 'incomplete commit metadata')
        sizes = []
        for oid, line in zip(rows, metadata):
            got, kind, size = line.decode('ascii').split()
            require(got == oid and kind == 'commit' and 0 < int(size) <= retained.MAX_FILE,
                    'invalid commit object metadata')
            sizes.append(int(size))
        require(sum(sizes) <= engine.MAX_EXPORT_BYTES, 'history exceeds verification byte limit')
        stream = io.BytesIO(engine.git(root, 'cat-file', '--batch', data=queries))
        for (oid, parents), size in zip(rows.items(), sizes):
            require(stream.readline() == f'{oid} commit {size}\n'.encode(), 'wrong commit object header')
            raw = stream.read(size)
            require(len(raw) == size and stream.read(1) == b'\n' and
                    hashlib.sha1(b'commit ' + str(size).encode() + b'\0' + raw).hexdigest() == oid,
                    'commit object hash differs')
            header, sep, _ = raw.partition(b'\n\n')
            require(sep and tuple(line[7:].decode('ascii') for line in header.splitlines()
                                  if line.startswith(b'parent ')) == parents, 'commit parent graph differs')
        require(not stream.read(1), 'unexpected commit object bytes')
        return rows
    historical = graph(baseline)
    candidate = graph(commit)
    require(upstream in historical and baseline in candidate and
            all(candidate.get(oid) == parents for oid, parents in historical.items()),
            'candidate ancestry does not preserve accepted M16 history')
    def objects(tip, commits):
        try:
            lines = engine.git(root, 'rev-list', '--objects', '--missing=print',
                               '--no-object-names', tip).decode('ascii').splitlines()
        except subprocess.SubprocessError as exc:
            raise engine.ReconstructionError('missing or unreadable historical objects') from exc
        require(not any(line.startswith('?') for line in lines), 'missing historical object')
        require(all(OID.fullmatch(line) for line in lines) and len(set(lines)) == len(lines),
                'invalid reachable object inventory')
        roster = set(lines)
        require(commits.keys() <= roster, 'incomplete reachable object inventory')
        return roster

    historical_objects = objects(baseline, historical)
    candidate_objects = objects(commit, candidate)
    require(historical_objects <= candidate_objects, 'incomplete preserved historical objects')
    require(engine.text(root, 'rev-parse', 'HEAD') == commit, 'candidate commit changed')
    return {'candidate_commit': commit, 'historical_commit': baseline, 'upstream_commit': upstream,
            'historical_objects': len(historical_objects), 'reachable_objects': len(candidate_objects),
            'historical_object_roster_sha256': retained.sha(('\n'.join(sorted(historical_objects)) + '\n').encode()),
            'candidate_object_roster_sha256': retained.sha(('\n'.join(sorted(candidate_objects)) + '\n').encode()),
            'reachable_commits': len(candidate), 'historical_commits': len(historical),
            'historical_graph_sha256': retained.sha(json.dumps(historical, sort_keys=True,
                                                               separators=(',', ':')).encode()),
            'candidate_graph_sha256': retained.sha(json.dumps(candidate, sort_keys=True,
                                                              separators=(',', ':')).encode())}


def compare_entries(reference, actual, label):
    require(reference == actual, f'{label} entry equivalence failed: '
            f'missing={sorted(reference.keys() - actual.keys())[:10]} '
            f'extra={sorted(actual.keys() - reference.keys())[:10]} '
            f'changed={sorted(p for p in reference.keys() & actual.keys() if reference[p] != actual[p])[:10]}')
    return len(reference)


def fingerprint(repo, entries):
    """Hash path, mode, byte length and SHA-256 of each actual Git blob."""
    queries = b''.join((oid + '\n').encode() for _, oid in entries.values())
    metadata = engine.git(repo, 'cat-file', '--batch-check', data=queries).splitlines()
    require(len(metadata) == len(entries), 'incomplete reference blobs')
    total = 0
    for (_, oid), line in zip(entries.values(), metadata):
        got, kind, size = line.decode('ascii').split()
        require(got == oid and kind == 'blob' and 0 <= int(size) <= retained.MAX_FILE,
                'invalid reference blob size or type')
        total += int(size)
    require(total <= engine.MAX_EXPORT_BYTES, 'equivalence input exceeds byte limit')
    stream = io.BytesIO(engine.git(repo, 'cat-file', '--batch', data=queries))
    rows = {}
    for path, (mode, oid) in entries.items():
        got, kind, size = stream.readline().decode('ascii').split()
        size = int(size)
        require(got == oid and kind == 'blob' and 0 <= size <= retained.MAX_FILE,
                'invalid equivalence blob header')
        data = stream.read(size)
        require(len(data) == size and stream.read(1) == b'\n' and retained.blob(data) == oid,
                f'invalid equivalence blob: {path}')
        rows[path] = (mode, size, retained.sha(data))
    require(not stream.read(1), 'unexpected equivalence bytes')
    return rows


def content_digest(rows):
    return retained.sha(json.dumps(rows, sort_keys=True, separators=(',', ':')).encode())


def verify_projection(root, replay_repo, live, historical, authority, checkout, history):
    """Compare the actual replay objects to independent Git reference objects."""
    commit = checkout['commit']
    require(history['candidate_commit'] == commit, 'history and checkout disagree')
    expected_historical = drift.entries(root, history['historical_commit'])
    expected_live = {p: entry for p, entry in drift.entries(root, commit).items()
                     if p in expected_historical}
    result = {'schema': 'instadmx.equivalence.v1', 'history': history}
    for label, tree, reference in (('historical', historical, expected_historical),
                                   ('live', live, expected_live)):
        actual = drift.entries(replay_repo, tree)
        count = compare_entries(reference, actual, label)
        reference_bytes = fingerprint(root, reference)
        replay_bytes = fingerprint(replay_repo, actual)
        require(reference_bytes == replay_bytes, f'{label} byte equivalence failed')
        result[label] = {'tree': tree, 'paths': count,
                         'bytes': sum(row[1] for row in replay_bytes.values()),
                         'content_sha256': content_digest(replay_bytes)}
    require(result['live']['paths'] == checkout['projected_paths'], 'incomplete live equivalence')
    changes = sorted(p for p in expected_historical if expected_historical[p] != expected_live[p])
    require(changes == sorted(authority.lock['control_plane_delta'] + authority.lock['documentation_delta']),
            'unreviewed reference delta')
    require(engine.text(root, 'rev-parse', 'HEAD') == commit, 'candidate commit changed')
    return result


def verify_archive(path, root, reference_tree, *, live=False, authority=None):
    """Independently audit a source tar against Git; never extract its members."""
    entries = drift.entries(root, reference_tree)
    if live:
        require(authority is not None, 'live archive requires reviewed authority')
        migration = drift.MIGRATION_FILES | {f"patches/m16/{r['file']}" for r in authority.lock['patches']}
        require(migration <= entries.keys(), 'live archive reference missing migration paths')
        entries = {p: entry for p, entry in entries.items() if p not in migration}
    expected = fingerprint(root, entries)
    rows = {}
    # The tar reader stops at its end marker and tolerates extra bytes and
    # alternative encodings. Independently serialize the verified members into
    # a hashing sink, then compare the complete original byte stream, including
    # the end records and padding. Never reopen the path to hash another file.
    class HashSink:
        def __init__(self):
            self.digest = hashlib.sha256()
            self.size = 0

        def write(self, data):
            self.digest.update(data)
            self.size += len(data)
            return len(data)

    canonical = HashSink()
    flags = os.O_RDONLY | os.O_NOFOLLOW | os.O_CLOEXEC | os.O_NONBLOCK
    with os.fdopen(os.open(path, flags), 'rb') as raw:
        before = os.fstat(raw.fileno())
        require(stat.S_ISREG(before.st_mode) and before.st_size <= engine.MAX_EXPORT_BYTES +
                len(expected) * 4096 + 10240, 'invalid archive size or type')
        with tarfile.open(fileobj=raw, mode='r:') as archive, tarfile.open(
                fileobj=canonical, mode='w|', format=tarfile.PAX_FORMAT) as regenerated:
            names = iter(sorted(expected))
            for member in archive:
                name = member.name
                require(member.isreg() and name in expected and name not in rows,
                        f'unexpected or duplicate archive member: {name}')
                require(name == next(names, None), f'noncanonical archive order: {name}')
                mode, size, digest = expected[name]
                require(member.mode == int(mode[-3:], 8) and member.size == size and
                        member.uid == member.gid == member.mtime == 0 and not member.linkname,
                        f'archive metadata differs: {name}')
                with archive.extractfile(member) as stream:
                    data = stream.read(size + 1)
                require(len(data) == size and retained.sha(data) == digest,
                        f'archive bytes differ: {name}')
                rows[name] = (mode, size, digest)
                reference = tarfile.TarInfo(name)
                reference.mode = int(mode[-3:], 8)
                reference.size = size
                reference.mtime = 0
                regenerated.addfile(reference, io.BytesIO(data))
        require(rows == expected, 'incomplete archive entries')
        require(before.st_size == canonical.size, 'noncanonical archive length')
        raw.seek(0)
        archive_sha = hashlib.file_digest(raw, 'sha256').hexdigest()
        after = os.fstat(raw.fileno())
        require((before.st_dev, before.st_ino, before.st_size, before.st_mode,
                 before.st_mtime_ns, before.st_ctime_ns) ==
                (after.st_dev, after.st_ino, after.st_size, after.st_mode,
                 after.st_mtime_ns, after.st_ctime_ns), 'archive changed during verification')
        require(archive_sha == canonical.digest.hexdigest(), 'noncanonical archive bytes')
    return {'archive_sha256': archive_sha, 'content_sha256': content_digest(rows), 'paths': len(rows)}
