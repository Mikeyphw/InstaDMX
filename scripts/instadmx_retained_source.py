"""M17 P03: project ordinary fork-owned files into an isolated Git index.

This is an offline M16 witness, not the production patch replay engine. It
never checks out upstream code, writes source Git objects, or changes refs.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import stat
import subprocess
import tempfile


STACK = Path('patches/m16')
ROADMAP = 'docs/roadmaps/instadmx.md'
CI_WORKFLOW = '.github/workflows/instadmx-ci.yml'
RELEASE_WORKFLOW = '.github/workflows/release.yml'
CONTROL_PLANE_DELTA = frozenset((CI_WORKFLOW, RELEASE_WORKFLOW))
MIGRATION_DELTA = CONTROL_PLANE_DELTA | {ROADMAP}
UPSTREAM = '0d269484bab3d85509455d32aadced2d4e36a92a'
FORK = 'e950d5d2286de83aff8ce4745b2ccd5b42f98fab'
SCHEMA = 'instadmx.retained-source.v2'
MAX_FILE = 16 * 1024 * 1024


class RetainedSourceError(ValueError):
    """Refuse a projection that cannot establish its exact source identity."""


def require(condition, message):
    if not condition:
        raise RetainedSourceError(message)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def blob(data):
    return hashlib.sha1(b'blob ' + str(len(data)).encode() + b'\0' + data).hexdigest()


def unique(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, f'duplicate JSON key: {key}')
        result[key] = value
    return result


def path_parts(path):
    require(isinstance(path, str) and path.isascii() and '\\' not in path,
            'unsafe retained path')
    parts = path.split('/')
    require(all(p not in ('', '.', '..', '.git') and p.isprintable() for p in parts)
            and PurePosixPath(path).as_posix() == path, f'unsafe retained path: {path}')
    return parts


def read_file(root, path, limit=MAX_FILE):
    """Open each component relative to its parent, never following symlinks."""
    parts = path_parts(path)
    flags = os.O_RDONLY | os.O_NOFOLLOW | os.O_CLOEXEC
    fd = os.open(root, flags | os.O_DIRECTORY)
    try:
        for part in parts[:-1]:
            child = os.open(part, flags | os.O_DIRECTORY, dir_fd=fd)
            os.close(fd)
            fd = child
        file_fd = os.open(parts[-1], flags | os.O_NONBLOCK, dir_fd=fd)
        with os.fdopen(file_fd, 'rb') as stream:
            before = os.fstat(stream.fileno())
            require(stat.S_ISREG(before.st_mode) and before.st_size <= limit,
                    f'nonregular or oversized retained file: {path}')
            data = stream.read(limit + 1)
            after = os.fstat(stream.fileno())
            require(len(data) == before.st_size and len(data) <= limit and
                    (before.st_ino, before.st_dev, before.st_mode, before.st_size,
                     before.st_mtime_ns, before.st_ctime_ns) ==
                    (after.st_ino, after.st_dev, after.st_mode, after.st_size,
                     after.st_mtime_ns, after.st_ctime_ns), f'retained file changed: {path}')
            return data, '100755' if before.st_mode & stat.S_IXUSR else '100644'
    finally:
        os.close(fd)


def read_json(root, name):
    raw, _ = read_file(root, str(STACK / name))
    return json.loads(raw, object_pairs_hook=unique), sha(raw)


def read_inputs(root):
    """Capture the manifest inputs exactly once."""
    inventory, inv_hash = read_json(root, 'inventory.json')
    series, series_hash = read_json(root, 'series.json')
    manifest, _ = read_json(root, 'retained-source.json')
    return inventory, series, manifest, inv_hash, series_hash


def capture(root):
    """Validate complete retained ownership, baseline and actual file bytes."""
    return capture_manifest(root, *read_inputs(root))


def capture_controls(root, inventory, manifest):
    """Import reviewed post-replay controls without changing historical patches."""
    rows = manifest['post_replay_controls']
    require([row['path'] for row in rows] == [RELEASE_WORKFLOW],
            'unexpected post-replay control roster')
    records = {row['path']: row for row in inventory['records']}
    result = []
    for row in rows:
        path = row['path']
        record = records[path]
        old = record['fork']
        require(record['disposition'] == 'patch' and old['type'] == 'blob' and
                row['historical_blob'] == old['oid'] and row['mode'] == old['mode'] and
                row['blob'] != old['oid'], f'invalid post-replay control: {path}')
        data, mode = read_file(root, path)
        require(mode == row['mode'] and len(data) == row['size'] and
                sha(data) == row['sha256'] and blob(data) == row['blob'],
                f'post-replay control drift: {path}')
        result.append((row, data))
    return result


def capture_manifest(root, inventory, series, manifest, inv_hash, series_hash):
    """Use previously captured metadata so replay cannot reread different pins."""
    require(manifest['schema'] == SCHEMA and inventory['fork']['tree'] == FORK
            and inventory['upstream']['tree'] == UPSTREAM and
            series['expected_fork_tree'] == FORK and series['upstream_tree'] == UPSTREAM,
            'wrong historical baseline')
    require(manifest['inventory_sha256'] == inv_hash == series['inventory_sha256']
            and manifest['series_sha256'] == series_hash, 'extraction metadata changed')
    retained = series['retained_paths']
    require(len(retained) == len(set(retained)), 'duplicate retained path')
    historical = {r['path']: r for r in inventory['records']}
    require(len(historical) == len(inventory['records']) == inventory['path_count'],
            'duplicate inventory path')
    expected = {p for p, r in historical.items() if r['disposition'] == 'retained-source'}
    require(set(retained) == expected, 'retained ownership differs from inventory')
    patch_paths = [p for patch in series['patches'] for p in patch['paths']]
    require(len(patch_paths) == len(set(patch_paths)) and not expected.intersection(patch_paths)
            and expected.union(patch_paths) == historical.keys(), 'patch/retained coverage differs')
    rows = manifest['files']
    require([r['path'] for r in rows] == sorted(expected), 'retained manifest roster differs')
    result = []
    for row in rows:
        path = row['path']
        record = historical[path]
        old = record['fork']
        require(record['status'] == 'A' and record['upstream'] is None and
                record['patch'] is None and old['type'] == 'blob' and
                old['mode'] in ('100644', '100755') and row['historical_blob'] == old['oid']
                and row['mode'] == old['mode'], f'invalid retained ownership: {path}')
        data, mode = read_file(root, path)
        require(mode == row['mode'] and len(data) == row['size'] and sha(data) == row['sha256']
                and blob(data) == row['blob'], f'retained source drift: {path}')
        require(row['blob'] == old['oid'] or path in MIGRATION_DELTA,
                f'unreviewed baseline change: {path}')
        result.append((row, data))
    return series, result


def git_env():
    env = {k: v for k, v in os.environ.items() if not k.startswith('GIT_')}
    env.update(GIT_CONFIG_NOSYSTEM='1', GIT_CONFIG_GLOBAL=os.devnull,
               GIT_NO_REPLACE_OBJECTS='1', GIT_NO_LAZY_FETCH='1', GIT_OPTIONAL_LOCKS='0')
    return env


def git(repo, *args, data=None):
    result = subprocess.run(['git', '-C', str(repo), *args], input=data,
                            capture_output=True, env=git_env(), check=True, timeout=60)
    return result.stdout


def project(root):
    """Import live retained bytes; prove both live and historical projections.

    P01/P02 prove patch replay separately. Here the patch-only base is derived
    by subtracting the retained paths from the historical fork tree, so this
    step can be run independently and cannot execute a patch or its contents.
    Only the reviewed roadmap and CI/release controls differ.
    """
    root = Path(root).absolute()
    inventory, series, manifest, inv_hash, series_hash = read_inputs(root)
    series, captured = capture_manifest(root, inventory, series, manifest, inv_hash, series_hash)
    controls = capture_controls(root, inventory, manifest)
    objects = git(root, 'rev-parse', '--path-format=absolute', '--git-path', 'objects').decode().strip()
    with tempfile.TemporaryDirectory(prefix='instadmx-retained-') as tmp:
        repo = Path(tmp) / 'objects.git'
        git(tmp, 'init', '--bare', '--template=', '--object-format=sha1', str(repo))
        (repo / 'objects/info/alternates').write_text(objects + '\n', encoding='utf-8')
        git(repo, 'read-tree', FORK)
        removals = b''.join(f"0 {'0' * 40}\t{row['path']}\0".encode() for row, _ in captured)
        git(repo, 'update-index', '-z', '--index-info', data=removals)
        patch_tree = git(repo, 'write-tree').decode().strip()
        require(patch_tree == series['patch_only_tree'], 'patch-only tree differs')
        entries = []
        for row, data in captured + controls:
            oid = git(repo, 'hash-object', '-w', '--stdin', data=data).decode().strip()
            require(oid == row['blob'], f"Git blob mismatch: {row['path']}")
            entries.append(f"{row['mode']} {oid}\t{row['path']}\0".encode())
        git(repo, 'update-index', '-z', '--index-info', data=b''.join(entries))
        live = git(repo, 'write-tree').decode().strip()
        changed = git(repo, 'diff-tree', '--no-commit-id', '--no-renames', '--name-only',
                      '-r', '-z', FORK, live).split(b'\0')
        require({p.decode() for p in changed if p} == MIGRATION_DELTA, 'unexpected projection difference')
        # Restore only the reviewed migration controls, not application source.
        original = b''.join(f"{row['mode']} {row['historical_blob']}\t{row['path']}\0".encode()
                            for row, _ in captured + controls if row['path'] in MIGRATION_DELTA)
        git(repo, 'update-index', '-z', '--index-info', data=original)
        historical = git(repo, 'write-tree').decode().strip()
        require(historical == FORK, 'historical projection differs')
        return {'schema': SCHEMA, 'retained_count': len(captured), 'patch_only_tree': patch_tree,
                'live_tree': live, 'historical_tree': historical,
                'documentation_delta': [ROADMAP], 'control_plane_delta': sorted(CONTROL_PLANE_DELTA)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source-root', type=Path, default=Path(__file__).resolve().parents[1])
    args = parser.parse_args()
    try:
        print(json.dumps(project(args.source_root), sort_keys=True))
    except (OSError, ValueError, KeyError, TypeError, subprocess.SubprocessError) as exc:
        parser.exit(2, f'Retained-source verification refused: {exc}\n')


if __name__ == '__main__':
    main()
