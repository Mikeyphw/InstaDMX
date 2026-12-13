"""Replay the historical M16 extraction without changing the live index or refs."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
STACK = ROOT / 'patches/m16'
UPSTREAM = 'edba8e1d7dbc0be20bb365083752855ef9c38fc7'
FORK = '9cd13f0388ec26c88a12c075252d6e7b41ab4c98'
UPSTREAM_TREE = '0d269484bab3d85509455d32aadced2d4e36a92a'
FORK_TREE = 'e950d5d2286de83aff8ce4745b2ccd5b42f98fab'


def digest(data):
    return hashlib.sha256(data).hexdigest()


class PatchExtractionTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.env = {k: v for k, v in os.environ.items() if not k.startswith('GIT_')}
        self.env.update(GIT_CONFIG_NOSYSTEM='1', GIT_CONFIG_GLOBAL=os.devnull,
                        GIT_NO_REPLACE_OBJECTS='1', GIT_INDEX_FILE=str(Path(self.tmp.name) / 'index'))
        self.inventory = json.loads((STACK / 'inventory.json').read_bytes())
        self.series = json.loads((STACK / 'series.json').read_bytes())

    def git(self, *args, data=None, check=True):
        return subprocess.run(['git', '-c', 'core.autocrlf=false', '-C', str(ROOT), *args],
                              input=data, capture_output=True, env=self.env, check=check)

    def tree(self):
        return self.git('write-tree').stdout.decode().strip()

    def entries(self, ref):
        result = {}
        for entry in self.git('ls-tree', '-rz', ref).stdout.split(b'\0'):
            if entry:
                header, path = entry.split(b'\t', 1)
                mode, kind, oid = header.decode().split()
                result[path.decode()] = dict(mode=mode, type=kind, oid=oid)
        return result

    def patch_bytes(self, patch):
        data = (STACK / patch['file']).read_bytes()
        self.assertEqual(len(data), patch['bytes'])
        self.assertEqual(digest(data), patch['sha256'])
        return data

    def apply(self, data, reverse=False):
        args = ['apply', '--cached', '--binary', '--whitespace=nowarn']
        if reverse:
            args.append('--reverse')
        self.git(*args, data=data)

    def test_exact_inventory_and_coverage(self):
        self.assertEqual(self.git('rev-parse', UPSTREAM + '^{tree}').stdout.decode().strip(), UPSTREAM_TREE)
        self.assertEqual(self.git('rev-parse', FORK + '^{tree}').stdout.decode().strip(), FORK_TREE)
        self.assertEqual(self.inventory['upstream']['commit'], UPSTREAM)
        self.assertEqual(self.inventory['fork']['commit'], FORK)
        self.assertEqual(self.inventory['upstream']['tree'], UPSTREAM_TREE)
        self.assertEqual(self.inventory['fork']['tree'], FORK_TREE)
        before, after = self.entries(UPSTREAM), self.entries(FORK)
        changed = {p for p in before.keys() | after.keys() if before.get(p) != after.get(p)}
        records = self.inventory['records']
        self.assertEqual(len(records), self.inventory['path_count'])
        self.assertEqual(len(records), len(changed))
        self.assertEqual({r['path'] for r in records}, changed)
        patch_paths = {}
        for patch in self.series['patches']:
            for path in patch['paths']:
                self.assertNotIn(path, patch_paths)
                patch_paths[path] = patch['id']
        retained = self.series['retained_paths']
        self.assertEqual(len(retained), len(set(retained)))
        self.assertFalse(set(retained) & patch_paths.keys())
        self.assertEqual(set(retained) | patch_paths.keys(), changed)
        for r in records:
            p = r['path']
            self.assertEqual(r['upstream'], before.get(p))
            self.assertEqual(r['fork'], after.get(p))
            self.assertEqual(r['status'], 'A' if p not in before else 'D' if p not in after else 'M')
            self.assertEqual(r['patch'], patch_paths.get(p))
            self.assertEqual(r['disposition'], 'patch' if p in patch_paths else 'retained-source')
            if p in retained:
                self.assertNotIn(p, before)
        self.assertEqual(digest((STACK / 'inventory.json').read_bytes()), self.series['inventory_sha256'])
        self.assertEqual({p.name for p in STACK.glob('*.patch')}, {p['file'] for p in self.series['patches']})

    def test_each_patch_exact_and_reversible(self):
        for patch in self.series['patches']:
            with self.subTest(patch=patch['id']):
                self.git('read-tree', UPSTREAM_TREE)
                data = self.patch_bytes(patch)
                self.apply(data)
                tree = self.tree()
                self.assertEqual(tree, patch['standalone_tree'])
                before, after = self.entries(UPSTREAM_TREE), self.entries(tree)
                expected = self.entries(FORK_TREE)
                changed = {p for p in before.keys() | after.keys() if before.get(p) != after.get(p)}
                self.assertEqual(changed, set(patch['paths']))
                for p in changed:
                    self.assertEqual(after.get(p), expected.get(p))
                self.apply(data, reverse=True)
                self.assertEqual(self.tree(), UPSTREAM_TREE)

    def test_complete_reconstruction_and_reverse(self):
        self.git('read-tree', UPSTREAM_TREE)
        for patch in self.series['patches']:
            self.assertEqual(self.tree(), patch['pre_tree'])
            self.apply(self.patch_bytes(patch))
            self.assertEqual(self.tree(), patch['post_tree'])
        self.assertEqual(self.tree(), self.series['patch_only_tree'])
        expected = self.entries(FORK_TREE)
        retained = self.series['retained_paths']
        entries = b''.join(f"{expected[p]['mode']} {expected[p]['oid']}\t{p}\0".encode() for p in retained)
        self.git('update-index', '-z', '--index-info', data=entries)
        self.assertEqual(self.tree(), FORK_TREE)
        self.assertEqual(self.series['expected_fork_tree'], FORK_TREE)
        removals = b''.join(f"0 {'0'*40}\t{p}\0".encode() for p in retained)
        self.git('update-index', '-z', '--index-info', data=removals)
        for patch in reversed(self.series['patches']):
            self.assertEqual(self.tree(), patch['post_tree'])
            self.apply(self.patch_bytes(patch), reverse=True)
            self.assertEqual(self.tree(), patch['pre_tree'])
        self.assertEqual(self.tree(), UPSTREAM_TREE)

    def test_missing_or_modified_patch_is_not_equivalent(self):
        self.git('read-tree', UPSTREAM_TREE)
        first = self.series['patches'][0]
        data = self.patch_bytes(first)
        self.assertNotEqual(digest(data + b'\n'), first['sha256'])
        for patch in self.series['patches'][1:]:
            self.apply(self.patch_bytes(patch))
        self.assertNotEqual(self.tree(), self.series['patch_only_tree'])
        self.apply(data)
        self.assertEqual(self.tree(), self.series['patch_only_tree'])
        expected = self.entries(FORK_TREE)
        retained = self.series['retained_paths'][1:]
        entries = b''.join(f"{expected[p]['mode']} {expected[p]['oid']}\t{p}\0".encode() for p in retained)
        self.git('update-index', '-z', '--index-info', data=entries)
        self.assertNotEqual(self.tree(), FORK_TREE)


if __name__ == '__main__':
    unittest.main()
