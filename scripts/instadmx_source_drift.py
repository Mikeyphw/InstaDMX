"""Strict pre-build checkout equivalence for the locked M16 projection."""
from pathlib import Path

if __package__:
    from . import instadmx_retained_source as retained
else:
    import instadmx_retained_source as retained


# Exact migration-only additions. No prefix-based exemptions: an unknown file
# under patches/, scripts/ or tests/ is still drift. These files are reviewed
# source (not a second independent trust root) and must match HEAD and index.
MIGRATION_FILES = frozenset((
    'patches/m16/README.md', 'patches/m16/inventory.json',
    'patches/m16/series.json', 'patches/m16/retained-source.json',
    'patches/m16/upstream.lock.json', 'patches/m16/patch-policy.json',
    'scripts/instadmx_retained_source.py', 'scripts/instadmx_reconstruct.py',
    'scripts/instadmx_source_drift.py', 'tests/test_patch_stack_extraction.py',
    'tests/test_retained_source.py', 'tests/test_patch_reconstruction.py',
    'tests/test_patch_policy.py', 'tests/test_source_drift.py',
    'scripts/instadmx_equivalence.py', 'tests/test_history_equivalence.py',
    'tests/test_reconstruction_recovery.py',
))


def entries(repo, tree):
    result = {}
    for raw in retained.git(repo, 'ls-tree', '-rz', tree).split(b'\0'):
        if not raw:
            continue
        header, name = raw.split(b'\t', 1)
        mode, kind, oid = header.decode('ascii').split()
        path = name.decode('utf-8')
        retained.path_parts(path)
        retained.require(kind == 'blob' and mode in ('100644', '100755')
                         and path not in result, f'unsupported tree entry: {path}')
        result[path] = (mode, oid)
    return result


def index_entries(root):
    result = {}
    for raw in retained.git(root, 'ls-files', '--stage', '-z').split(b'\0'):
        if not raw:
            continue
        header, name = raw.split(b'\t', 1)
        mode, oid, stage = header.decode('ascii').split()
        path = name.decode('utf-8')
        retained.path_parts(path)
        retained.require(stage == '0' and path not in result and mode in ('100644', '100755'),
                         f'unsupported or conflicted index entry: {path}')
        result[path] = (mode, oid)
    return result


def compare(expected, actual, label):
    missing = sorted(expected.keys() - actual.keys())
    extra = sorted(actual.keys() - expected.keys())
    changed = sorted(p for p in expected.keys() & actual.keys() if expected[p] != actual[p])
    retained.require(not (missing or extra or changed),
                     f'{label} drift: missing={missing[:20]} extra={extra[:20]} changed={changed[:20]}')


def verify(root, replay_repo, live_tree, authority, expected_commit=None):
    """Compare committed, indexed and actual bytes; no Git writes or cleaning."""
    root = Path(root)
    head = retained.git(root, 'rev-parse', 'HEAD').decode().strip()
    if expected_commit is not None:
        retained.require(len(expected_commit) == 40 and head == expected_commit,
                         'checkout SHA differs from expected commit')
    projected = entries(replay_repo, live_tree)
    migration = MIGRATION_FILES | {f"patches/m16/{r['file']}" for r in authority.lock['patches']}
    retained.require(not migration.intersection(projected), 'migration roster overlaps application projection')
    committed = entries(root, head)
    retained.require(migration <= committed.keys(), 'missing committed migration paths')
    compare(projected, {p: value for p, value in committed.items() if p not in migration}, 'committed projection')
    compare(committed, index_entries(root), 'index')
    # Do not honor ignore patterns or assume-unchanged/skip-worktree flags.
    # This is deliberately a clean pre-build gate, not a post-build cleaner.
    untracked = retained.git(root, 'ls-files', '--others', '-z').split(b'\0')
    retained.require(not any(untracked), f'untracked or ignored source inputs: {untracked[:20]!r}')
    for path, (mode, oid) in sorted(committed.items()):
        data, actual_mode = retained.read_file(root, path)
        retained.require(actual_mode == mode and retained.blob(data) == oid,
                         f'working-tree drift: {path}')
    retained.require(retained.git(root, 'rev-parse', 'HEAD').decode().strip() == head,
                     'checkout commit changed during verification')
    compare(committed, index_entries(root), 'final index')
    retained.require(not any(retained.git(root, 'ls-files', '--others', '-z').split(b'\0')),
                     'untracked paths appeared during verification')
    return {'schema': 'instadmx.checkout-drift.v1', 'commit': head,
            'tree': retained.git(root, 'rev-parse', head + '^{tree}').decode().strip(),
            'projection_tree': live_tree, 'projected_paths': len(projected),
            'migration_paths': len(migration), 'verified_paths': len(committed),
            'untracked_paths': 0, 'status': 'PASS'}
