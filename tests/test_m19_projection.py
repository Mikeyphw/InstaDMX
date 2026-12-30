"""Active v1.22.0 projection verification and refusal cases."""
from pathlib import Path
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
import instadmx_m19 as active


class M19ProjectionTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tmp = tempfile.TemporaryDirectory(prefix="instadmx-m19-test-")
        cls.addClassCleanup(tmp.cleanup)
        cls.fixture = Path(tmp.name) / "checkout"
        cls.head = active.text(ROOT, "rev-parse", "HEAD")
        active.git(Path(tmp.name), "init", "--template=", str(cls.fixture))
        objects = active.text(ROOT, "rev-parse", "--path-format=absolute", "--git-path", "objects")
        (cls.fixture / ".git/objects/info/alternates").write_text(objects + "\n")
        active.git(cls.fixture, "checkout", "--detach", cls.head)

    def test_reconstructs_exact_reviewed_tree(self):
        result = active.reconstruct(self.fixture, expected_commit=self.head)
        self.assertEqual(result["projection_tree"], active.load_lock(self.fixture)["projection_tree"])
        self.assertEqual(result["upstream"], active.UPSTREAM)
        self.assertEqual(result["historical_projection"], active.m18.load_lock(self.fixture)["projection_tree"])

    def test_worktree_and_authority_drift_are_refused(self):
        for name in ("README.md", active.LOCK_PATH):
            p = self.fixture / name
            original = p.read_bytes()
            try:
                p.write_bytes(original + b"\nunauthorized\n")
                with self.assertRaises(ValueError):
                    active.reconstruct(self.fixture, expected_commit=self.head)
            finally:
                p.write_bytes(original)


if __name__ == "__main__":
    unittest.main()
