"""P06/P07: actual Git binary, mode, deletion and dependency regression tests."""
import copy
import hashlib
from pathlib import Path
import tempfile
import unittest

from scripts import instadmx_reconstruct as engine

ROOT = Path(__file__).resolve().parents[1]


class PatchPolicyTests(unittest.TestCase):
    def setUp(self):
        self.authority = engine.load_authority(ROOT)

    def test_full_dependency_chain_and_inventory(self):
        a = self.authority
        ids = [r['id'] for r in a.series['patches']]
        self.assertEqual(a.policy['patches'], [
            {'id': name, 'requires': ids[i-1:i]} for i, name in enumerate(ids)])
        self.assertEqual(a.policy['retained_source_after'], ids[-1])
        self.assertEqual(sum(map(len, a.transitions)), 102)
        transitions = {p: t for group in a.transitions for p, t in group.items()}
        self.assertEqual(sum(t[0] == 'D' for t in transitions.values()), 32)
        self.assertEqual(sum(t[0] == 'A' for t in transitions.values()), 2)
        self.assertEqual(transitions['scripts/update-readme-screenshots.py'][1]['mode'], '100644')
        self.assertEqual(transitions['scripts/update-readme-screenshots.py'][2]['mode'], '100755')
        self.assertEqual(engine.reconstruct(ROOT)['verified_patch_transitions'], 102)

    def test_dependency_refusals(self):
        a = self.authority
        for case in ('missing', 'duplicate', 'forward', 'self', 'unknown', 'reordered', 'early-import'):
            p = copy.deepcopy(a.policy)
            if case == 'missing':
                p['patches'][1]['requires'] = []
            elif case == 'duplicate':
                p['patches'][1]['requires'] *= 2
            elif case == 'forward':
                p['patches'][1]['requires'] = [p['patches'][2]['id']]
            elif case == 'self':
                p['patches'][1]['requires'] = [p['patches'][1]['id']]
            elif case == 'unknown':
                p['patches'][1]['requires'] = ['unknown']
            elif case == 'reordered':
                p['patches'][0], p['patches'][1] = p['patches'][1], p['patches'][0]
            else:
                p['retained_source_after'] = p['patches'][0]['id']
            with self.subTest(case=case), self.assertRaises(engine.ReconstructionError):
                engine.validate_policy(p, a.series, a.inventory)

    def test_inventory_refusals(self):
        a = self.authority
        for case in ('missing', 'wrong-status', 'unsupported-mode', 'wrong-owner', 'duplicate', 'empty'):
            inv = copy.deepcopy(a.inventory)
            row = inv['records'][0]
            if case == 'missing':
                inv['records'].pop(0)
                inv['path_count'] -= 1
            elif case == 'wrong-status':
                row['status'] = 'D'
            elif case == 'unsupported-mode':
                row['fork']['mode'] = '120000'
            elif case == 'wrong-owner':
                row['patch'] = a.series['patches'][1]['id']
            elif case == 'duplicate':
                inv['records'].append(copy.deepcopy(row))
                inv['path_count'] += 1
            else:
                row['fork'] = row['upstream']
            with self.subTest(case=case), self.assertRaises(engine.ReconstructionError):
                engine.validate_policy(a.policy, a.series, inv)

    def binary_fixture(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        repo = Path(tmp.name) / 'test.git'
        engine.git(tmp.name, 'init', '--bare', '--template=', '--object-format=sha1', str(repo))
        def add(path, data, mode='100644'):
            oid = engine.git(
                repo, 'hash-object', '-w', '--stdin', data=data).decode().strip()
            engine.git(repo, 'update-index', '--add', '--cacheinfo', f'{mode},{oid},{path}')
            return {'type': 'blob', 'mode': mode, 'oid': oid}
        old_binary = add('replace.bin', b'\x00\xff\r\n' * 127)
        old_removed = add('remove.bin', b'\x00\x10' * 512)
        old_mode = add('script.sh', b'echo test\n')
        before = engine.text(repo, 'write-tree')
        new_binary = add('replace.bin', b'\x00\x80\r\n' * 127)
        new_added = add('new.bin', bytes(range(256)) * 4, '100755')
        new_mode = add('script.sh', b'echo test\n', '100755')
        engine.git(repo, 'update-index', '-z', '--index-info',
                   data=b'0 ' + b'0' * 40 + b'\tremove.bin\0')
        after = engine.text(repo, 'write-tree')
        data = engine.git(repo, 'diff', '--binary', '--full-index', '--no-renames', before, after)
        self.assertIn(b'GIT binary patch', data)
        expected = {'replace.bin': ('M', old_binary, new_binary),
                    'remove.bin': ('D', old_removed, None),
                    'new.bin': ('A', None, new_added),
                    'script.sh': ('M', old_mode, new_mode)}
        row = {'id': 'fixture', 'file': 'fixture.patch', 'bytes': len(data),
               'sha256': hashlib.sha256(data).hexdigest(), 'pre_tree': before, 'post_tree': after}
        engine.git(repo, 'read-tree', before)
        return repo, row, data, expected

    def test_binary_add_replace_delete_and_mode_only(self):
        repo, row, data, expected = self.binary_fixture()
        engine.apply_verified_patch(repo, row, data, expected)
        self.assertEqual(engine.tree_delta(repo, row['pre_tree'], row['post_tree']), expected)
        self.assertEqual(engine.text(repo, 'write-tree'), row['post_tree'])
        self.assertEqual(engine.git(repo, 'show', row['post_tree'] + ':new.bin'), bytes(range(256)) * 4)
        self.assertEqual(expected['script.sh'][1]['oid'], expected['script.sh'][2]['oid'])
        engine.git(repo, 'apply', '--cached', '--binary', '--reverse', data=data)
        self.assertEqual(engine.text(repo, 'write-tree'), row['pre_tree'])

    def test_actual_transition_refuses_wrong_paths_or_modes(self):
        repo, row, data, expected = self.binary_fixture()
        for case in ('missing', 'mode', 'blob'):
            engine.git(repo, 'read-tree', row['pre_tree'])
            wrong = copy.deepcopy(expected)
            if case == 'missing':
                wrong.pop('remove.bin')
            elif case == 'mode':
                wrong['script.sh'][2]['mode'] = '100644'
            else:
                wrong['new.bin'][2]['oid'] = wrong['replace.bin'][2]['oid']
            with self.subTest(case=case), self.assertRaisesRegex(engine.ReconstructionError, 'transition'):
                engine.apply_verified_patch(repo, row, data, wrong)
        engine.git(repo, 'read-tree', row['pre_tree'])
        with self.assertRaises(engine.ReconstructionError):
            engine.apply_verified_patch(repo, row, data + b'\n', expected)
        self.assertEqual(engine.text(repo, 'write-tree'), row['pre_tree'])

    def test_unsupported_git_entries_refused(self):
        repo, row, _, _ = self.binary_fixture()
        oid = engine.git(repo, 'hash-object', '-w', '--stdin', data=b'script.sh').decode().strip()
        engine.git(repo, 'update-index', '--add', '--cacheinfo', f'120000,{oid},link')
        after = engine.text(repo, 'write-tree')
        with self.assertRaises(engine.ReconstructionError):
            engine.tree_delta(repo, row['pre_tree'], after)


if __name__ == '__main__':
    unittest.main()
