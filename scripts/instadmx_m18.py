"""M18 active locked v1.21.0 projection; preserve the M16 witness unchanged."""
from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import re
import signal
import subprocess
import tempfile

from instadmx_reconstruct import (ReconstructionInterrupted,
    export_tree, git, require, text, tree_delta, validate_output)
import instadmx_equivalence as equivalence
import instadmx_retained_source as retained
import instadmx_source_drift as drift

STACK = 'patches/m18/'
LOCK_PATH = STACK + 'upstream.lock.json'
LOCK_SHA256 = '13693c69bfa7553e527750aeb9337d2752a9d2a6593200d9ae28f3fb88f4270e'
ENGINE_PATH = 'scripts/instadmx_m18.py'
UPSTREAM = {'commit': '3fe670e9179d5082f08a796b23977ee379d29086',
            'tree': 'bbd7f86bae6b4c833c3b35da8f671adf44dbe9d1'}
BASE = {'commit': 'd6f0e9562b43f0927c7ae46110ffa7d4ef3842b3',
        'tree': 'f3ac680dec7525c0f75481df8401ff9b0bb3ea10'}
OLD_UPSTREAM = {'commit': 'edba8e1d7dbc0be20bb365083752855ef9c38fc7',
                'tree': '0d269484bab3d85509455d32aadced2d4e36a92a'}
OID = re.compile(r'[0-9a-f]{40}\Z')
PATCH_ID = re.compile(r'[0-9]{2}-[a-z0-9-]+\Z')


def migration_roster(lock):
    return {LOCK_PATH, ENGINE_PATH} | {STACK + row['file'] for row in lock['patches']}


def load_lock(root):
    raw, mode = retained.read_file(root, LOCK_PATH)
    require(mode == '100644' and retained.sha(raw) == LOCK_SHA256, 'active lock digest differs')
    lock = json.loads(raw, object_pairs_hook=retained.unique)
    require(lock['schema'] == 'instadmx.m18.lock.v1' and lock['base'] == BASE
            and lock['upstream'] == UPSTREAM and lock['old_upstream'] == OLD_UPSTREAM,
            'wrong active authority')
    require(lock['tag'] == 'v1.21.0' and lock['tag_object'] == '77c1f325e7c7e4d3e6c76830e2fc25e2200e8288',
            'wrong active tag')
    seen = set()
    before = UPSTREAM['tree']
    previous = None
    for row in lock['patches']:
        ident = row['id']
        require(PATCH_ID.fullmatch(ident) and ident not in seen and row['file'] == ident + '.patch'
                and row['requires'] == ([previous] if previous else [])
                and row['pre_tree'] == before and OID.fullmatch(row['post_tree']),
                'invalid active patch chain')
        seen.add(ident)
        previous = ident
        before = row['post_tree']
    require(seen and before == lock['patch_only_tree'], 'incomplete active chain')
    return lock


def index_rows(repo, entries):
    git(repo, 'update-index', '-z', '--index-info', data=b''.join(
        f'{mode} {oid}\t{path}\0'.encode() for path, (mode, oid) in sorted(entries.items())))


def reconstruct(root, *, expected_commit=None, output=None, reconcile=None):
    root = Path(root).absolute()
    require(text(root, 'rev-parse', '--show-toplevel') == str(root.resolve()), 'not source root')
    require(text(root, 'rev-parse', '--show-object-format') == 'sha1', 'unsupported object format')
    lock = load_lock(root)
    head = text(root, 'rev-parse', 'HEAD')
    require(expected_commit is None or expected_commit == head, 'checkout SHA differs')
    history = equivalence.verify_history(root, head, {'historical_fork': BASE, 'upstream': OLD_UPSTREAM})
    require(text(root, 'rev-parse', UPSTREAM['commit'] + '^{tree}') == UPSTREAM['tree'], 'upstream tree differs')
    git(root, 'merge-base', '--is-ancestor', UPSTREAM['commit'], head)
    require(text(root, 'rev-list', '--count', OLD_UPSTREAM['commit'] + '..' + UPSTREAM['commit']) == '46',
            'upstream ancestry count differs')
    committed = drift.entries(root, head)
    migration = migration_roster(lock)
    require(migration <= committed.keys(), 'missing active migration files')
    require({p for p in committed if p.startswith(STACK)} == migration - {ENGINE_PATH}, 'unexpected active migration file')
    drift.compare(committed, drift.index_entries(root), 'index')
    require(not any(git(root, 'ls-files', '--others', '-z').split(b'\0')), 'untracked or ignored paths')
    # Capture the exact bytes once, including the authority and all retained sources.
    captured = {}
    for path, (mode, oid) in committed.items():
        data, actual_mode = retained.read_file(root, path)
        require(actual_mode == mode and retained.blob(data) == oid, f'working-tree drift: {path}')
        captured[path] = data
    require(retained.sha(captured[LOCK_PATH]) == LOCK_SHA256, 'authority changed during capture')
    expected = {p: entry for p, entry in committed.items() if p not in migration}
    common = Path(text(root, 'rev-parse', '--path-format=absolute', '--git-common-dir'))
    dest = validate_output(root, output if output is not None else reconcile, common, existing=reconcile is not None)
    objects = text(root, 'rev-parse', '--path-format=absolute', '--git-path', 'objects')
    require('\n' not in objects and Path(objects).is_dir(), 'invalid object store')
    with tempfile.TemporaryDirectory(prefix='instadmx-m18-') as tmp:
        repo = Path(tmp) / 'replay.git'
        git(tmp, 'init', '--bare', '--template=', str(repo))
        (repo / 'objects/info/alternates').write_text(objects + '\n')
        # Independently materialize the expected projection from the committed index.
        index_rows(repo, expected)
        reference = text(repo, 'write-tree')
        require(reference == lock['projection_tree'], 'unreviewed projection tree')
        git(repo, 'read-tree', UPSTREAM['tree'])
        affected = set()
        for row in lock['patches']:
            # Tree objects of intermediate patches need not exist in a fresh clone.
            require(text(repo, 'write-tree') == row['pre_tree'], 'wrong patch preimage')
            data = captured[STACK + row['file']]
            require(retained.sha(data) == row['sha256'] and len(data) == row['bytes'], 'patch bytes differ')
            git(repo, 'apply', '--cached', '--binary', '--whitespace=nowarn', data=data)
            actual = text(repo, 'write-tree')
            require(actual == row['post_tree'], 'wrong patch postimage')
            delta = tree_delta(repo, row['pre_tree'], actual)
            require(sorted(delta) == row['paths'] and not (affected & delta.keys()), 'patch path coverage differs')
            affected.update(delta)
        require(text(repo, 'write-tree') == lock['patch_only_tree'], 'wrong patch-only tree')
        ordinary = {}
        for row in lock['retained']:
            path, mode, oid = row['path'], row['mode'], row['blob']
            require(path not in ordinary and path not in affected and expected.get(path) == (mode, oid)
                    and retained.sha(captured[path]) == row['sha256'], 'retained source identity differs')
            require(text(repo, 'cat-file', '-t', oid) == 'blob', 'missing retained blob')
            ordinary[path] = (mode, oid)
        require(not (ordinary.keys() & drift.entries(repo, lock['patch_only_tree']).keys()), 'retained source overlaps upstream')
        index_rows(repo, ordinary)
        live = text(repo, 'write-tree')
        require(live == reference, 'reconstruction differs from committed projection')
        replay_entries = drift.entries(repo, live)
        drift.compare(expected, replay_entries, 'replayed projection')
        actual_bytes = equivalence.fingerprint(repo, replay_entries)
        require(actual_bytes == equivalence.fingerprint(root, expected), 'replayed bytes differ')
        result = {'schema': 'instadmx.m18.reconstruction.v1', 'commit': head,
                  'lock_sha256': LOCK_SHA256, 'upstream': UPSTREAM, 'history': history,
                  'projection_tree': live, 'projected_paths': len(expected),
                  'verified_paths': len(committed), 'patch_count': len(lock['patches']),
                  'patched_paths': len(affected), 'retained_paths': len(ordinary),
                  'content_sha256': equivalence.content_digest(actual_bytes)}
        require(text(root, 'rev-parse', 'HEAD') == head, 'source HEAD changed')
        drift.compare(committed, drift.index_entries(root), 'final index')
        require(not any(git(root, 'ls-files', '--others', '-z').split(b'\0')), 'untracked paths appeared')
        if dest is not None:
            def verify(archive):
                return equivalence.verify_archive(archive, repo, reference)
            if reconcile is not None:
                result['reconciled'] = verify(dest)
            else:
                result['export'] = export_tree(repo, live, dest, verify=verify)
        return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source-root', type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument('--expected-commit')
    parser.add_argument('--verify-checkout', action='store_true', required=True)
    parser.add_argument('--verify-equivalence', action='store_true', required=True)
    group = parser.add_mutually_exclusive_group()
    group.add_argument('--output', type=Path)
    group.add_argument('--reconcile-output', type=Path)
    args = parser.parse_args()
    signals = (signal.SIGINT, signal.SIGTERM, signal.SIGHUP)
    previous = {sig: signal.getsignal(sig) for sig in signals}
    def interrupt(signum, _frame):
        for sig in signals:
            signal.signal(sig, signal.SIG_IGN)
        raise ReconstructionInterrupted(signum)
    try:
        for sig in signals:
            signal.signal(sig, interrupt)
        print(json.dumps(reconstruct(args.source_root, expected_commit=args.expected_commit,
                                    output=args.output, reconcile=args.reconcile_output), sort_keys=True))
    except ReconstructionInterrupted as exc:
        parser.exit(128 + exc.signum, 'Reconstruction interrupted; reconcile any published archive.\n')
    except (OSError, ValueError, KeyError, TypeError, subprocess.SubprocessError) as exc:
        parser.exit(2, f'Reconstruction refused: {exc}\n')
    finally:
        for sig, handler in previous.items():
            signal.signal(sig, handler)


if __name__ == '__main__':
    main()
