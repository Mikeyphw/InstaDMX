"""Active v1.21 projection tests over an actual independent Git checkout."""
from pathlib import Path
import tempfile
import unittest
import sys

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'scripts'))
import instadmx_m18 as active


class M18ProjectionTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tmp = tempfile.TemporaryDirectory(prefix='instadmx-m18-test-')
        cls.addClassCleanup(tmp.cleanup)
        cls.tmp = Path(tmp.name)
        cls.fixture = cls.tmp / 'source'
        active.git(cls.tmp, 'init', '--template=', str(cls.fixture))
        objects = active.text(ROOT, 'rev-parse', '--path-format=absolute', '--git-path', 'objects')
        (cls.fixture / '.git/objects/info/alternates').write_text(objects + '\n')
        cls.head = 'bbeed7f71fa4812dcc363510d37f0d8559eab354'
        active.git(cls.fixture, 'checkout', '--detach', cls.head)

    def gate(self, **kwargs):
        return active.reconstruct(self.fixture, expected_commit=self.head, **kwargs)

    def test_exact_active_replay_and_history(self):
        result = self.gate()
        lock = active.load_lock(self.fixture)
        self.assertEqual(result['projection_tree'], lock['projection_tree'])
        self.assertEqual(result['upstream'], active.UPSTREAM)
        self.assertEqual(result['history']['historical_commit'], active.BASE['commit'])
        self.assertEqual(result['verified_paths'], len(active.drift.entries(self.fixture, self.head)))
        self.assertEqual(active.text(self.fixture, 'status', '--porcelain'), '')

    def test_drift_and_wrong_sha_refused(self):
        with self.assertRaises(ValueError):
            active.reconstruct(self.fixture, expected_commit='0' * 40)
        path = self.fixture / 'README.md'
        original = path.read_bytes()
        try:
            path.write_bytes(original + b'\nunauthorized\n')
            with self.assertRaisesRegex(ValueError, 'working-tree drift'):
                self.gate()
        finally:
            path.write_bytes(original)

    def test_lock_tamper_refused(self):
        path = self.fixture / active.LOCK_PATH
        original = path.read_bytes()
        try:
            path.write_bytes(original + b'\n')
            with self.assertRaisesRegex(ValueError, 'lock digest'):
                self.gate()
        finally:
            path.write_bytes(original)

    def test_atomic_archive_and_reconciliation(self):
        output = self.tmp / 'projection.tar'
        result = self.gate(output=output)
        self.assertEqual(self.gate(reconcile=output)['reconciled']['archive_sha256'], result['export']['sha256'])
        with self.assertRaisesRegex(ValueError, 'already exists'):
            self.gate(output=output)
        with output.open('ab') as stream:
            stream.write(b'noncanonical')
        with self.assertRaisesRegex(ValueError, 'noncanonical'):
            self.gate(reconcile=output)
