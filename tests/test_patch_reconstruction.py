"""P04/P05 public authority and reconstruction tests."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import tarfile
import tempfile
import unittest

from scripts import instadmx_reconstruct as engine

ROOT = Path(__file__).resolve().parents[1]
STACK = Path('patches/m16')
HISTORICAL = 'e950d5d2286de83aff8ce4745b2ccd5b42f98fab'


def git(*args):
    return subprocess.check_output(['git', '-C', str(ROOT), *args])


class ReconstructionTests(unittest.TestCase):
    def fixture(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root = Path(tmp.name)
        shutil.copytree(ROOT / STACK, root / STACK)
        return root

    def source_fixture(self, *, history=True):
        root = self.fixture()
        manifest = json.loads((root / STACK / 'retained-source.json').read_bytes())
        for row in manifest['files'] + manifest['post_replay_controls']:
            dst = root / row['path']
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / row['path'], dst)
        subprocess.run(['git', 'init', '--template=', '--object-format=sha1', str(root)],
                       check=True, capture_output=True)
        if history:
            objects = git('rev-parse', '--path-format=absolute', '--git-path', 'objects')
            (root / '.git/objects/info/alternates').write_bytes(objects)
        return root

    def test_pinned_authority_and_all_patch_bytes(self):
        authority = engine.load_authority(ROOT)
        self.assertEqual(authority.lock['upstream']['commit'], 'edba8e1d7dbc0be20bb365083752855ef9c38fc7')
        self.assertEqual(authority.lock['upstream']['tree'], '0d269484bab3d85509455d32aadced2d4e36a92a')
        self.assertEqual(authority.lock['historical_fork']['tree'], HISTORICAL)
        self.assertEqual(len(authority.patches), 11)
        self.assertEqual(len(authority.series['retained_paths']), 122)

    def test_lock_metadata_and_patch_tamper_refused(self):
        root = self.fixture()
        for name in ('upstream.lock.json', 'series.json', 'inventory.json',
                     'retained-source.json', 'patch-policy.json', '01-fork-identity.patch'):
            p = root / STACK / name
            old = p.read_bytes()
            p.write_bytes(old + b'\n')
            with self.subTest(name=name), self.assertRaises(engine.ReconstructionError):
                engine.load_authority(root)
            p.write_bytes(old)

    def test_missing_extra_and_symlink_patch_refused(self):
        root = self.fixture()
        p = root / STACK / '01-fork-identity.patch'
        old = p.read_bytes()
        p.unlink()
        with self.assertRaises(engine.ReconstructionError):
            engine.load_authority(root)
        p.symlink_to(ROOT / STACK / p.name)
        with self.assertRaises(engine.ReconstructionError):
            engine.load_authority(root)
        p.unlink()
        p.write_bytes(old)
        (root / STACK / 'extra.patch').write_bytes(old)
        with self.assertRaises(engine.ReconstructionError):
            engine.load_authority(root)

    def test_post_replay_release_control_refuses_missing_or_modified_bytes(self):
        root = self.source_fixture()
        path = root / engine.retained.RELEASE_WORKFLOW
        original = path.read_bytes()
        self.assertEqual(engine.reconstruct(root)['historical_tree'], HISTORICAL)
        path.write_bytes(original + b'\n# unauthorized')
        with self.assertRaisesRegex(engine.ReconstructionError, 'post-replay control drift'):
            engine.reconstruct(root)
        path.unlink()
        with self.assertRaises(engine.ReconstructionError):
            engine.reconstruct(root)

    def test_actual_replay_deterministic_and_read_only(self):
        before = (git('status', '--porcelain=v1'), git('show-ref'), git('ls-files', '-s'))
        first = engine.reconstruct(ROOT)
        self.assertEqual(first['historical_tree'], HISTORICAL)
        self.assertEqual(first['patch_count'], 11)
        self.assertEqual(first['retained_count'], 122)
        self.assertEqual(first['documentation_delta'], ['docs/roadmaps/instadmx.md'])
        self.assertEqual(first, engine.reconstruct(ROOT))
        self.assertEqual(before, (git('status', '--porcelain=v1'), git('show-ref'), git('ls-files', '-s')))

    def test_reconstruction_refuses_missing_history_and_retained_bytes(self):
        root = self.source_fixture(history=False)
        with self.assertRaises(engine.ReconstructionError):
            engine.reconstruct(root)
        objects = git('rev-parse', '--path-format=absolute', '--git-path', 'objects')
        (root / '.git/objects/info/alternates').write_bytes(objects)
        self.assertEqual(engine.reconstruct(root)['historical_tree'], HISTORICAL)
        row = json.loads((root / STACK / 'retained-source.json').read_bytes())['files'][0]
        path = root / row['path']
        path.write_bytes(path.read_bytes() + b'changed')
        with tempfile.TemporaryDirectory() as tmp:
            output = Path(tmp) / 'refused.tar'
            with self.assertRaises(engine.ReconstructionError):
                engine.reconstruct(root, output=output)
            self.assertFalse(output.exists())
        path.unlink()
        with self.assertRaises(engine.ReconstructionError):
            engine.reconstruct(root)

    def test_export_exact_and_deterministic(self):
        with tempfile.TemporaryDirectory() as tmp:
            a, b = Path(tmp) / 'a.tar', Path(tmp) / 'b.tar'
            result = engine.reconstruct(ROOT, output=a, historical=True)
            engine.reconstruct(ROOT, output=b, historical=True)
            self.assertEqual(hashlib.sha256(a.read_bytes()).hexdigest(), hashlib.sha256(b.read_bytes()).hexdigest())
            self.assertEqual(result['export']['tree'], HISTORICAL)
            with tarfile.open(a) as archive:
                entries = git('ls-tree', '-rz', HISTORICAL).split(b'\0')
                expected = {}
                for entry in filter(None, entries):
                    header, name = entry.split(b'\t', 1)
                    mode, _, oid = header.decode().split()
                    expected[name.decode()] = (int(mode[-3:], 8), oid)
                self.assertEqual(set(archive.getnames()), set(expected))
                for member in archive:
                    mode, oid = expected[member.name]
                    data = archive.extractfile(member).read()
                    self.assertTrue(member.isfile())
                    self.assertEqual(member.mode, mode)
                    self.assertEqual(member.mtime, 0)
                    self.assertEqual(hashlib.sha1(b'blob ' + str(len(data)).encode() + b'\0' + data).hexdigest(), oid)
            with self.assertRaises(engine.ReconstructionError):
                engine.reconstruct(ROOT, output=a)
            self.assertEqual(a.read_bytes(), b.read_bytes())
            live = Path(tmp) / 'live.tar'
            receipt = engine.reconstruct(ROOT, output=live)
            self.assertEqual(receipt['export']['tree'], engine.load_authority(ROOT).lock['live_tree'])
            self.assertNotEqual(receipt['export']['sha256'], result['export']['sha256'])
            with tarfile.open(live) as archive:
                self.assertEqual(archive.extractfile('docs/roadmaps/instadmx.md').read(),
                                 (ROOT / 'docs/roadmaps/instadmx.md').read_bytes())
            symlink = Path(tmp) / 'symlink.tar'
            symlink.symlink_to(Path(tmp) / 'missing.tar')
            with self.assertRaises(engine.ReconstructionError):
                engine.reconstruct(ROOT, output=symlink)
            self.assertTrue(symlink.is_symlink())
            self.assertFalse(symlink.exists())

    def test_cli_refuses_existing_or_inside_source_output(self):
        with tempfile.TemporaryDirectory() as tmp:
            target = Path(tmp) / 'existing.tar'
            target.write_bytes(b'preserve')
            command = ['python3', '-B', str(ROOT / 'scripts/instadmx_reconstruct.py')]
            p = subprocess.run(command + ['--output', str(target)], capture_output=True)
            self.assertEqual(p.returncode, 2)
            self.assertEqual(target.read_bytes(), b'preserve')
            p = subprocess.run(command + ['--output', str(ROOT / 'forbidden.tar')], capture_output=True)
            self.assertEqual(p.returncode, 2)
            self.assertFalse((ROOT / 'forbidden.tar').exists())
            common = Path(os.fsdecode(git('rev-parse', '--path-format=absolute', '--git-common-dir')).strip())
            p = subprocess.run(command + ['--output', str(common / 'forbidden.tar')], capture_output=True)
            self.assertEqual(p.returncode, 2)
            self.assertFalse((common / 'forbidden.tar').exists())


if __name__ == '__main__':
    unittest.main()
