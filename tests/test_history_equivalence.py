"""P10/P11: exact history, independent file equivalence and CI binding."""
import hashlib
import json
from pathlib import Path
import shutil
import tempfile
import unittest

from scripts import instadmx_reconstruct as engine
from scripts import instadmx_source_drift as drift

ROOT = Path(__file__).resolve().parents[1]


class HistoryEquivalenceTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.root = Path(tmp.name) / 'candidate'
        cls.root.mkdir()
        cls.git('init', '--template=', '--object-format=sha1')
        objects = engine.text(ROOT, 'rev-parse', '--path-format=absolute', '--git-path', 'objects')
        (cls.root / '.git/objects/info/alternates').write_text(objects + '\n')
        cls.authority = engine.load_authority(ROOT)
        cls.base = cls.authority.lock['historical_fork']['commit']
        cls.upstream = cls.authority.lock['upstream']['commit']
        cls.git('update-ref', 'HEAD', cls.base)
        names = set(drift.entries(ROOT, cls.base)) | drift.MIGRATION_FILES
        names.update(f"patches/m16/{r['file']}" for r in cls.authority.lock['patches'])
        for name in names:
            p = cls.root / name
            p.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / name, p)
        cls.git('add', '-f', '--', '.')
        cls.git('-c', 'user.name=History fixture', '-c', 'user.email=fixture@example.invalid',
                'commit', '-m', 'Native overlay candidate fixture')
        cls.head = cls.git('rev-parse', 'HEAD').decode().strip()
        cls.tree = cls.git('rev-parse', 'HEAD^{tree}').decode().strip()

    @classmethod
    def git(cls, *args):
        return engine.git(cls.root, *args)

    def gate(self):
        return engine.reconstruct(self.root, verify_checkout=True,
                                  expected_commit=self.head, verify_equivalence=True)

    def test_exact_history_and_full_equivalence(self):
        before = (self.git('show-ref'), self.git('ls-files', '-s'), self.git('status', '--porcelain'))
        first = self.gate()
        self.assertEqual(first, self.gate())
        proof = first['equivalence']
        self.assertEqual(proof['history']['candidate_commit'], self.head)
        self.assertEqual(proof['history']['historical_commit'], self.base)
        self.assertEqual(proof['history']['upstream_commit'], self.upstream)
        self.assertGreater(proof['history']['reachable_commits'], 3)
        self.assertGreater(proof['history']['historical_objects'], proof['history']['historical_commits'])
        self.assertGreaterEqual(proof['history']['reachable_objects'], proof['history']['historical_objects'])
        self.assertEqual(proof['historical']['tree'], engine.retained.FORK)
        self.assertEqual(proof['historical']['paths'], len(drift.entries(ROOT, self.base)))
        self.assertEqual(proof['live']['paths'], first['checkout']['projected_paths'])
        self.assertEqual(proof['live']['tree'], first['live_tree'])
        self.assertEqual(len(proof['historical']['content_sha256']), 64)
        self.assertEqual(before, (self.git('show-ref'), self.git('ls-files', '-s'), self.git('status', '--porcelain')))

    def test_same_tree_orphan_cannot_replace_history(self):
        orphan = self.git('-c', 'user.name=History fixture', '-c', 'user.email=fixture@example.invalid',
                          'commit-tree', self.tree, '-m', 'History removed').decode().strip()
        try:
            self.git('update-ref', 'HEAD', orphan, self.head)
            with self.assertRaisesRegex(engine.ReconstructionError, 'ancestry'):
                engine.reconstruct(self.root, verify_checkout=True, expected_commit=orphan,
                                   verify_equivalence=True)
        finally:
            self.git('update-ref', 'HEAD', self.head, orphan)

    def test_shallow_grafts_and_replace_refs_refused(self):
        for relative, data in (('shallow', self.head + '\n'), ('info/grafts', self.head + '\n')):
            path = self.root / '.git' / relative
            path.parent.mkdir(exist_ok=True)
            path.write_text(data)
            try:
                with self.subTest(relative=relative), self.assertRaises(engine.ReconstructionError):
                    self.gate()
            finally:
                path.unlink()
        self.git('update-ref', 'refs/replace/' + self.head, self.base)
        try:
            with self.assertRaisesRegex(engine.ReconstructionError, 'replacement'):
                self.gate()
        finally:
            self.git('update-ref', '-d', 'refs/replace/' + self.head)

    def test_missing_ancestor_blob_refused(self):
        # Keep all commit objects and the final checkout intact, but remove a
        # unique blob reachable only through an intermediate ancestor.
        from scripts import instadmx_equivalence as eq
        path = self.root / 'historical-only.txt'
        path.write_bytes(b'unique historical-only blob for partial-history regression')
        self.git('add', '--', path.name)
        blob = self.git('rev-parse', ':' + path.name).decode().strip()
        obj = self.root / '.git' / 'objects' / blob[:2] / blob[2:]
        self.assertTrue(obj.is_file())
        raw = obj.read_bytes()
        try:
            self.git('-c', 'user.name=History fixture', '-c', 'user.email=fixture@example.invalid',
                     'commit', '-m', 'Historical-only source')
            self.git('rm', '--', path.name)
            self.git('-c', 'user.name=History fixture', '-c', 'user.email=fixture@example.invalid',
                     'commit', '-m', 'Restore exact source tree')
            commit = self.git('rev-parse', 'HEAD').decode().strip()
            self.assertEqual(self.git('rev-parse', 'HEAD^{tree}').decode().strip(), self.tree)
            self.assertGreater(eq.verify_history(self.root, commit, self.authority.lock)['reachable_objects'], 0)
            obj.unlink()
            with self.assertRaisesRegex(engine.ReconstructionError, 'missing historical object'):
                eq.verify_history(self.root, commit, self.authority.lock)
        finally:
            if not obj.exists():
                obj.write_bytes(raw)
            self.git('reset', '--hard', self.head)

    def test_partial_history_refused(self):
        self.git('config', '--local', 'remote.origin.promisor', 'true')
        try:
            with self.assertRaisesRegex(engine.ReconstructionError, 'partial'):
                self.gate()
        finally:
            self.git('config', '--local', '--unset', 'remote.origin.promisor')

    def test_reference_comparison_refuses_missing_wrong_mode_and_blob(self):
        from scripts import instadmx_equivalence as eq
        reference = drift.entries(ROOT, self.base)
        name = next(iter(reference))
        for kind in ('missing', 'mode', 'blob'):
            changed = dict(reference)
            mode, oid = changed[name]
            if kind == 'missing':
                del changed[name]
            elif kind == 'mode':
                changed[name] = ('100755' if mode == '100644' else '100644', oid)
            else:
                changed[name] = (mode, '0' * 40)
            with self.subTest(kind=kind), self.assertRaises(engine.ReconstructionError):
                eq.compare_entries(reference, changed, 'historical')
        self.assertEqual(eq.compare_entries(reference, reference, 'historical'), len(reference))

    def test_archive_refuses_noncanonical_trailer(self):
        from scripts import instadmx_equivalence as eq
        with tempfile.TemporaryDirectory() as tmp:
            output = Path(tmp) / 'source.tar'
            engine.reconstruct(self.root, output=output, historical=True)
            eq.verify_archive(output, self.root, self.base)
            original = output.read_bytes()
            for malformed in (original + b'\0' * 512,
                              original + b'unreviewed trailing data',
                              original[:-1] + b'x', original[:-512]):
                output.write_bytes(malformed)
                with self.subTest(size=len(malformed)), self.assertRaisesRegex(engine.ReconstructionError, 'canonical'):
                    eq.verify_archive(output, self.root, self.base)

    def test_independent_archive_refusal_prevents_publication(self):
        from unittest.mock import patch
        from scripts import instadmx_equivalence as eq
        with tempfile.TemporaryDirectory() as tmp:
            output = Path(tmp) / 'source.tar'
            with patch.object(eq, 'verify_archive', side_effect=engine.ReconstructionError('archive refusal')):
                with self.assertRaisesRegex(engine.ReconstructionError, 'archive refusal'):
                    engine.reconstruct(self.root, output=output, historical=True,
                                       verify_checkout=True, expected_commit=self.head, verify_equivalence=True)
            self.assertFalse(output.exists())
            self.assertEqual(list(Path(tmp).iterdir()), [])

    def test_independent_archive_bytes_match_historical_git(self):
        from scripts import instadmx_equivalence as eq
        with tempfile.TemporaryDirectory() as tmp:
            output = Path(tmp) / 'source.tar'
            result = engine.reconstruct(self.root, output=output, historical=True,
                                        verify_checkout=True, expected_commit=self.head,
                                        verify_equivalence=True)
            proof = eq.verify_archive(output, self.root, self.base)
            self.assertEqual(result['export']['equivalence'], proof)
            live = Path(tmp) / 'live.tar'
            engine.reconstruct(self.root, output=live, verify_checkout=True,
                               expected_commit=self.head, verify_equivalence=True)
            live_proof = eq.verify_archive(live, self.root, self.head, live=True,
                                           authority=self.authority)
            self.assertEqual(live_proof['content_sha256'], result['equivalence']['live']['content_sha256'])
            self.assertEqual(proof['content_sha256'], result['equivalence']['historical']['content_sha256'])
            self.assertEqual(proof['archive_sha256'], hashlib.sha256(output.read_bytes()).hexdigest())
            # Change a real payload byte, leaving its tar header untouched.
            import tarfile
            with tarfile.open(output, 'r:') as archive:
                offset = next(member.offset_data for member in archive if member.size)
            with output.open('r+b') as stream:
                stream.seek(offset)
                original = stream.read(1)
                stream.seek(offset)
                stream.write(bytes([original[0] ^ 1]))
            with self.assertRaisesRegex(engine.ReconstructionError, 'archive bytes'):
                eq.verify_archive(output, self.root, self.base)


if __name__ == '__main__':
    unittest.main()
