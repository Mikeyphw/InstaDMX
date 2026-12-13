"""Exercise strict checkout and the real required-CI invocation."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

from scripts import instadmx_reconstruct as engine
from scripts import instadmx_source_drift as drift

ROOT = Path(__file__).resolve().parents[1]


class SourceDriftTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.root = Path(tmp.name) / 'checkout'
        cls.root.mkdir()
        cls.git('init', '--template=', '--object-format=sha1')
        objects = engine.text(ROOT, 'rev-parse', '--path-format=absolute', '--git-path', 'objects')
        (cls.root / '.git/objects/info/alternates').write_text(objects + '\n')
        a = engine.load_authority(ROOT)
        cls.git('update-ref', 'HEAD', a.lock['historical_fork']['commit'])
        names = set(drift.entries(ROOT, a.lock['historical_fork']['tree'])) | drift.MIGRATION_FILES
        names.update(f"patches/m16/{r['file']}" for r in a.lock['patches'])
        for name in names:
            p = cls.root / name
            p.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / name, p)
        cls.git('add', '-f', '--', '.')
        cls.commit('Exact candidate fixture')
        cls.head = cls.git('rev-parse', 'HEAD').decode().strip()
        cls.base_path = 'gradle.properties'

    @classmethod
    def git(cls, *args):
        return engine.git(cls.root, *args)

    @classmethod
    def commit(cls, message):
        cls.git('-c', 'user.name=Drift fixture', '-c', 'user.email=fixture@example.invalid',
                'commit', '-m', message)

    def gate(self):
        return engine.reconstruct(self.root, verify_checkout=True, expected_commit=self.head)

    def test_full_checkout_receipt_and_read_only(self):
        before = (self.git('ls-files', '-s'), self.git('status', '--porcelain'), self.git('show-ref'))
        result = self.gate()
        self.assertEqual(result['historical_tree'], engine.retained.FORK)
        self.assertEqual(result['checkout']['commit'], self.head)
        self.assertEqual(result['checkout']['status'], 'PASS')
        self.assertEqual(result['checkout']['verified_paths'],
                         result['checkout']['migration_paths'] + result['checkout']['projected_paths'])
        self.assertEqual(before, (self.git('ls-files', '-s'), self.git('status', '--porcelain'), self.git('show-ref')))
        with self.assertRaises(engine.ReconstructionError):
            engine.reconstruct(self.root, verify_checkout=True, expected_commit='0' * 40)

    def test_unstaged_mode_missing_and_assume_unchanged_refused(self):
        p = self.root / self.base_path
        data, mode = p.read_bytes(), p.stat().st_mode
        self.git('update-index', '--assume-unchanged', '--', self.base_path)
        try:
            for mutation in ('bytes', 'mode', 'missing', 'symlink'):
                with self.subTest(mutation=mutation):
                    try:
                        if mutation == 'bytes':
                            p.write_bytes(data + b'\n# drift\n')
                        elif mutation == 'mode':
                            p.chmod(0o755)
                        elif mutation == 'missing':
                            p.unlink()
                        else:
                            p.unlink()
                            p.symlink_to(ROOT / self.base_path)
                        with self.assertRaises(engine.ReconstructionError):
                            self.gate()
                    finally:
                        p.unlink(missing_ok=True)
                        p.write_bytes(data)
                        p.chmod(mode)
        finally:
            self.git('update-index', '--no-assume-unchanged', '--', self.base_path)
        self.assertEqual(self.gate()['checkout']['status'], 'PASS')

    def test_staged_and_committed_drift_refused(self):
        p = self.root / self.base_path
        try:
            p.write_bytes(p.read_bytes() + b'\n# staged drift\n')
            self.git('add', '--', self.base_path)
            with self.assertRaisesRegex(engine.ReconstructionError, 'index drift'):
                self.gate()
            self.commit('Unauthorized fixture drift')
            with self.assertRaisesRegex(engine.ReconstructionError, 'committed projection drift'):
                engine.reconstruct(self.root, verify_checkout=True)
        finally:
            self.git('reset', '--hard', self.head)
        self.assertEqual(self.gate()['checkout']['status'], 'PASS')

    def test_extra_ignored_and_migration_paths_refused(self):
        for name in ('unexpected.txt', 'app/libs/igcore.aar', 'patches/m16/unknown.json'):
            p = self.root / name
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_bytes(b'unexpected')
            try:
                with self.subTest(name=name), self.assertRaises(engine.ReconstructionError):
                    self.gate()
                self.git('add', '-f', '--', name)
                with self.assertRaises(engine.ReconstructionError):
                    self.gate()
            finally:
                self.git('reset', '--hard', self.head)
                p.unlink(missing_ok=True)
        self.assertEqual(self.gate()['checkout']['status'], 'PASS')

    def test_signed_release_actual_gate_and_failure(self):
        text = (ROOT / '.github/workflows/release.yml').read_text()
        start = text.index('      - name: Verify locked release patch projection')
        end = text.index('      - name: Fork regressions', start)
        command = ' '.join(line.strip() for line in text[start:end].splitlines()[3:])
        self.assertIn('fetch-depth: 0', text[:start])
        self.assertIn('persist-credentials: false', text[:start])
        self.assertIn('id: release_patch_projection', text[start:end])
        self.assertNotIn('continue-on-error', text[start:end])
        self.assertLess(start, text.index('Set up JDK'))
        self.assertIn("if: always() && steps.release_patch_projection.outcome == 'success'", text)
        with tempfile.TemporaryDirectory() as tmp:
            env = dict(os.environ, GITHUB_SHA=self.head, RUNNER_TEMP=tmp)
            ok = subprocess.run(['sh', '-c', command], cwd=self.root, env=env,
                                capture_output=True, timeout=90)
            self.assertEqual(ok.returncode, 0, ok.stderr.decode())
            receipt = Path(tmp) / 'instadmx-release-patch-projection.json'
            proof = json.loads(receipt.read_bytes())
            self.assertEqual(proof['checkout']['commit'], self.head)
            self.assertEqual(proof['equivalence']['historical']['tree'], engine.retained.FORK)
            unexpected = self.root / 'extra-build-input.txt'
            try:
                unexpected.write_text('unreviewed')
                bad = subprocess.run(['sh', '-c', command], cwd=self.root, env=env,
                                     capture_output=True, timeout=90)
                self.assertEqual(bad.returncode, 2, bad.stderr.decode())
                self.assertEqual(receipt.read_bytes(), b'')
            finally:
                unexpected.unlink(missing_ok=True)

    def test_required_ci_actual_gate_and_failure(self):
        text = (ROOT / engine.retained.CI_WORKFLOW).read_text()
        start = text.index('      - name: Verify locked patch reconstruction and source drift')
        end = text.index('      - name: Fork regressions', start)
        command = ' '.join(line.strip() for line in text[start:end].splitlines()[3:])
        self.assertIn('fetch-depth: 0', text[:start])
        self.assertIn('persist-credentials: false', text[:start])
        self.assertIn('id: patch_projection', text[start:end])
        self.assertNotIn('continue-on-error', text[start:end])
        self.assertLess(start, text.index('Set up JDK'))
        self.assertIn("if: always() && steps.patch_projection.outcome == 'success'", text)
        with tempfile.TemporaryDirectory() as tmp:
            env = dict(os.environ, GITHUB_SHA=self.head, RUNNER_TEMP=tmp)
            ok = subprocess.run(['sh', '-c', command], cwd=self.root, env=env,
                                capture_output=True, timeout=90)
            self.assertEqual(ok.returncode, 0, ok.stderr.decode())
            receipt = Path(tmp) / 'instadmx-patch-projection.json'
            proof = json.loads(receipt.read_bytes())
            self.assertEqual(proof['checkout']['commit'], self.head)
            self.assertEqual(proof['equivalence']['history']['candidate_commit'], self.head)
            self.assertEqual(proof['equivalence']['historical']['tree'], engine.retained.FORK)
            env['GITHUB_SHA'] = '0' * 40
            bad = subprocess.run(['sh', '-c', command], cwd=self.root, env=env,
                                 capture_output=True, timeout=90)
            self.assertEqual(bad.returncode, 2, bad.stderr.decode())
            self.assertEqual(receipt.read_bytes(), b'')


if __name__ == '__main__':
    unittest.main()
