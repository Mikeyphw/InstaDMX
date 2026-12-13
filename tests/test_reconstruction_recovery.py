"""Real process interruption, archive reconciliation and retry boundaries."""
import hashlib
import json
import os
from pathlib import Path
import signal
import shutil
import subprocess
import sys
import tempfile
import time
import unittest

from scripts import instadmx_reconstruct as engine
from scripts import instadmx_source_drift as drift
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
# Stop a child at a real operation boundary; no production fault hooks.
CHILD = '''
import os, signal, sys, tarfile
from scripts import instadmx_reconstruct as engine
stage = sys.argv.pop(1)
# Reproduce Android CPython, including in the independent child process.
if hasattr(os, 'link'):
    del os.link
def stop():
    print('BOUNDARY', flush=True)
    os.kill(os.getpid(), signal.SIGSTOP)
if stage == 'patch':
    original = engine.apply_verified_patch
    def wrapped(*args, **kwargs):
        original(*args, **kwargs)
        stop()
    engine.apply_verified_patch = wrapped
elif stage == 'write':
    original = tarfile.TarFile.addfile
    def wrapped(*args, **kwargs):
        original(*args, **kwargs)
        stop()
    tarfile.TarFile.addfile = wrapped
else:
    original = engine.publish_exclusive
    def wrapped(*args, **kwargs):
        if stage == 'before-publish':
            stop()
        original(*args, **kwargs)
        if stage == 'after-publish':
            stop()
    engine.publish_exclusive = wrapped
engine.main()
'''


class ReconstructionRecoveryTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.root = Path(tmp.name) / 'candidate'
        cls.root.mkdir()
        engine.git(cls.root, 'init', '--template=', '--object-format=sha1')
        objects = engine.text(ROOT, 'rev-parse', '--path-format=absolute', '--git-path', 'objects')
        (cls.root / '.git/objects/info/alternates').write_text(objects + '\n')
        authority = engine.load_authority(ROOT)
        base = authority.lock['historical_fork']['commit']
        engine.git(cls.root, 'update-ref', 'HEAD', base)
        names = set(drift.entries(ROOT, base)) | drift.MIGRATION_FILES
        names.update(f"patches/m16/{row['file']}" for row in authority.lock['patches'])
        for name in names:
            path = cls.root / name
            path.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / name, path)
        engine.git(cls.root, 'add', '-f', '--', '.')
        engine.git(cls.root, '-c', 'user.name=Recovery fixture', '-c', 'user.email=fixture@example.invalid',
                   'commit', '-m', 'Exact interruption fixture')

    def snapshot(self):
        return (engine.git(self.root, 'show-ref'), engine.git(self.root, 'ls-files', '-s'),
                engine.git(self.root, 'status', '--porcelain=v1', '--untracked-files=all'),
                engine.text(self.root, 'rev-parse', 'HEAD'),
                (self.root / '.git/index').read_bytes())

    def interrupt(self, root, stage, signum, output, competitor=False):
        env = dict(os.environ, TMPDIR=str(root), PYTHONDONTWRITEBYTECODE='1')
        with subprocess.Popen([sys.executable, '-B', '-c', CHILD, stage, '--historical',
                               '--verify-checkout', '--verify-equivalence',
                               '--expected-commit', engine.text(self.root, 'rev-parse', 'HEAD'),
                               '--output', str(output)], cwd=self.root, env=env,
                              stdout=subprocess.PIPE, stderr=subprocess.PIPE) as child:
            try:
                deadline = time.monotonic() + 90
                while time.monotonic() < deadline:
                    pid, status = os.waitpid(child.pid, os.WNOHANG | os.WUNTRACED)
                    if pid:
                        self.assertTrue(os.WIFSTOPPED(status), 'child exited before interruption boundary')
                        break
                    time.sleep(.02)
                else:
                    self.fail('interruption boundary not reached')
                if competitor:
                    output.write_bytes(b'concurrent publisher')
                child.send_signal(signum)
                child.send_signal(signal.SIGCONT)
                _, stderr = child.communicate(timeout=30)
                return child.returncode, stderr
            finally:
                if child.poll() is None:
                    child.kill()
                    child.communicate(timeout=10)

    def test_graceful_interrupt_rolls_back_replay_and_partial_export(self):
        before = self.snapshot()
        for stage, sig in (('patch', signal.SIGINT), ('write', signal.SIGTERM),
                           ('before-publish', signal.SIGHUP)):
            with self.subTest(stage=stage), tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                out = root / 'source.tar'
                rc, err = self.interrupt(root, stage, sig, out)
                self.assertEqual(rc, 128 + sig, err.decode())
                self.assertIn(b'Reconstruction interrupted', err)
                self.assertEqual(list(root.iterdir()), [])
                self.assertEqual(before, self.snapshot())
                result = engine.reconstruct(self.root, output=out, historical=True)
                self.assertEqual(result['historical_tree'], engine.retained.FORK)
                self.assertTrue(out.is_file())
        self.assertEqual(before, self.snapshot())

    def test_abrupt_interruption_before_publication_never_exposes_partial_output(self):
        before = self.snapshot()
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            out = root / 'source.tar'
            rc, _ = self.interrupt(root, 'write', signal.SIGKILL, out)
            self.assertEqual(rc, -signal.SIGKILL)
            self.assertFalse(out.exists())
            self.assertEqual(before, self.snapshot())
            retry = engine.reconstruct(self.root, output=out, historical=True)
            self.assertEqual(retry['historical_tree'], engine.retained.FORK)
            self.assertEqual(retry['export']['sha256'], hashlib.sha256(out.read_bytes()).hexdigest())
        self.assertEqual(before, self.snapshot())

    def test_interruption_after_publication_reconciles_without_replacement(self):
        before = self.snapshot()
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            out = root / 'source.tar'
            rc, _ = self.interrupt(root, 'after-publish', signal.SIGKILL, out)
            self.assertEqual(rc, -signal.SIGKILL)
            original = out.read_bytes()
            identity = out.stat().st_ino
            command = [sys.executable, '-B', str(self.root / 'scripts/instadmx_reconstruct.py'),
                       '--reconcile-output', str(out), '--historical', '--verify-checkout',
                       '--verify-equivalence', '--expected-commit', engine.text(self.root, 'rev-parse', 'HEAD')]
            process = subprocess.run(command, cwd=self.root, capture_output=True, timeout=120, check=False)
            self.assertEqual(process.returncode, 0, process.stderr.decode())
            receipt = json.loads(process.stdout)
            refused = subprocess.run(command[:-1] + ['0' * 40], cwd=self.root, capture_output=True,
                                     timeout=120, check=False)
            self.assertEqual(refused.returncode, 2)
            self.assertEqual(receipt['status'], 'VERIFIED_EXISTING')
            self.assertEqual(receipt['archive']['archive_sha256'], hashlib.sha256(original).hexdigest())
            self.assertEqual(out.stat().st_ino, identity)
            with self.assertRaises(engine.ReconstructionError):
                engine.reconstruct(self.root, output=out, historical=True)
            self.assertEqual(out.read_bytes(), original)
        self.assertEqual(before, self.snapshot())

    def test_concurrent_publication_refuses_without_overwrite(self):
        before = self.snapshot()
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            out = root / 'source.tar'
            rc, _ = self.interrupt(root, 'before-publish', signal.SIGCONT, out, competitor=True)
            self.assertEqual(rc, 2)
            self.assertEqual(out.read_bytes(), b'concurrent publisher')
            self.assertEqual(list(root.iterdir()), [out])
            with self.assertRaises(engine.ReconstructionError):
                engine.reconcile_output(self.root, out, historical=True)
            self.assertEqual(out.read_bytes(), b'concurrent publisher')
        self.assertEqual(before, self.snapshot())

    def test_directory_sync_failure_leaves_only_complete_published_archive(self):
        import stat
        from unittest.mock import patch
        before = self.snapshot()
        original = os.fsync

        def fail_directory(fd):
            if stat.S_ISDIR(os.fstat(fd).st_mode):
                raise OSError('directory sync refused')
            return original(fd)

        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / 'source.tar'
            with patch.object(os, 'fsync', fail_directory), self.assertRaisesRegex(
                    engine.ReconstructionError, 'directory sync refused'):
                engine.reconstruct(self.root, output=out, historical=True)
            self.assertEqual(list(Path(tmp).iterdir()), [out])
            receipt = engine.reconcile_output(self.root, out, historical=True)
            self.assertEqual(receipt['status'], 'VERIFIED_EXISTING')
            self.assertEqual(receipt['archive']['archive_sha256'], hashlib.sha256(out.read_bytes()).hexdigest())
        self.assertEqual(before, self.snapshot())

    def test_android_missing_link_uses_real_exclusive_publication(self):
        before = self.snapshot()
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            out = root / 'source.tar'
            with patch.object(os, 'link', None, create=True):
                result = engine.reconstruct(self.root, output=out, historical=True,
                                            verify_checkout=True, verify_equivalence=True)
                self.assertEqual(result['export']['sha256'], hashlib.sha256(out.read_bytes()).hexdigest())
                self.assertEqual(list(root.iterdir()), [out])
                directory = os.open(root, os.O_RDONLY | os.O_DIRECTORY)
                try:
                    competing = root / 'candidate'
                    competing.write_bytes(b'other writer')
                    original = out.read_bytes()
                    with self.assertRaises(FileExistsError):
                        engine.publish_exclusive(competing.name, out.name, directory)
                    self.assertEqual(competing.read_bytes(), b'other writer')
                    self.assertEqual(out.read_bytes(), original)
                finally:
                    os.close(directory)
        self.assertEqual(before, self.snapshot())

    def test_unavailable_exclusive_publication_fails_closed(self):
        import errno
        before = self.snapshot()
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            out = root / 'source.tar'
            with patch.object(os, 'link', None, create=True), patch.object(
                    engine, 'rename_noreplace', side_effect=OSError(errno.ENOSYS, 'unsupported')):
                with self.assertRaisesRegex(engine.ReconstructionError, 'unsupported'):
                    engine.reconstruct(self.root, output=out, historical=True)
            self.assertEqual(list(root.iterdir()), [])
        self.assertEqual(before, self.snapshot())

    def test_reconciliation_refuses_missing_symlink_and_noncanonical_archive(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            out = root / 'source.tar'
            with self.assertRaises(engine.ReconstructionError):
                engine.reconcile_output(self.root, out, historical=True)
            engine.reconstruct(self.root, output=out, historical=True)
            link = root / 'link.tar'
            link.symlink_to(out)
            with self.assertRaises(engine.ReconstructionError):
                engine.reconcile_output(self.root, link, historical=True)
            out.write_bytes(out.read_bytes() + b'not canonical')
            with self.assertRaises(engine.ReconstructionError):
                engine.reconcile_output(self.root, out, historical=True)


if __name__ == '__main__':
    unittest.main()
