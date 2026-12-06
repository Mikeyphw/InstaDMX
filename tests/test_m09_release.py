"""Release admission at the real Python seams, without production signing keys or SDK."""
import contextlib
import json
import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from tests import test_release_foundation as foundation
from tests.test_release_foundation import CODE, SIGNER, VERSION, release


class ReleaseEvidenceTests(unittest.TestCase):
    apk = foundation.ReleaseFoundationTests.apk
    write_sums = foundation.ReleaseFoundationTests.write_sums
    fake_tools = foundation.ReleaseFoundationTests.fake_tools
    def setUp(self):
        foundation.ReleaseFoundationTests.setUp(self)
        self.bind_release()

    bind_release = foundation.ReleaseFoundationTests.bind_release
    git = foundation.ReleaseFoundationTests.git

    def qualify(self, *, existing=False, tool=None):
        with contextlib.chdir(self.root), patch.dict(os.environ, self.env), patch.object(release.compat, 'verify_source', return_value=json.loads(self.provenance)), patch.object(release, 'command', side_effect=tool or self.fake_tools):
            return release.qualify(self.dist, VERSION, CODE, self.receipt, existing=existing)

    def test_dry_run_and_publication_require_same_exact_evidence(self):
        result, expected_evidence = self.qualify()
        manifest = json.loads((self.dist / 'latest.json').read_text())
        evidence = json.loads((self.dist / 'release-evidence.json').read_text())
        self.assertEqual(result, manifest)
        self.assertEqual(expected_evidence, evidence)
        self.assertEqual(evidence['source']['commit'], self.env['GITHUB_SHA'])
        self.assertEqual(evidence['signer_sha256'], SIGNER)
        self.assertEqual(evidence['jvm']['tests'], len(release.compat.REQUIRED_JVM_SUITES))
        self.assertEqual(evidence['manifest_sha256'], release.compat.file_sha256(self.dist / 'latest.json'))
        self.assertEqual(self.qualify(existing=True), (result, evidence))
        manifest['notes'] = 'tampered'
        (self.dist / 'latest.json').write_text(json.dumps(manifest))
        with self.assertRaisesRegex(ValueError, 'manifest'):
            self.qualify(existing=True)

    def test_bridge_changed_before_verification_refused(self):
        aar = self.root / release.compat.AAR
        with aar.open('ab') as stream:
            stream.write(b'changed')
        with self.assertRaisesRegex(ValueError, 'bridge receipt'):
            self.qualify()
        self.assertFalse((self.dist / 'latest.json').exists())

    def test_missing_jvm_suite_refused_before_manifest(self):
        next((self.root / release.compat.JVM_REPORTS).glob('TEST-*.xml')).unlink()
        with self.assertRaisesRegex(release.compat.CompatibilityError, 'Missing required JVM suites'):
            self.qualify()
        self.assertFalse((self.dist / 'latest.json').exists())

    def test_apk_changed_during_external_verification_refused(self):
        def tamper(*args):
            result = self.fake_tools(*args)
            if Path(args[0]).name == 'aapt2':
                with Path(args[-1]).open('ab') as stream:
                    stream.write(b'changed')
            return result
        with self.assertRaisesRegex(ValueError, 'APK changed during verification'):
            self.qualify(tool=tamper)

    def test_source_drift_refused(self):
        (self.root / release.compat.PROVENANCE).write_text('{}')
        with self.assertRaisesRegex(release.compat.CompatibilityError, 'tracked changes'):
            self.qualify()

    def test_evidence_cannot_be_overwritten_or_tampered(self):
        self.qualify()
        with self.assertRaisesRegex(ValueError, 'already exists'):
            self.qualify()
        evidence = self.dist / 'release-evidence.json'
        row = json.loads(evidence.read_text())
        row['signer_sha256'] = '0' * 64
        evidence.write_text(json.dumps(row))
        with self.assertRaisesRegex(ValueError, 'evidence'):
            self.qualify(existing=True)


    def test_extra_or_symlinked_distribution_files_refused(self):
        path = self.dist / 'unexpected.txt'
        path.write_text('unexpected')
        with self.assertRaisesRegex(ValueError, 'inventory'):
            self.qualify()
        path.unlink()
        sums = self.dist / 'SHA256SUMS'
        copy = self.root / 'checksums'
        sums.rename(copy)
        sums.symlink_to(copy)
        with self.assertRaisesRegex(ValueError, 'inventory'):
            self.qualify()

    def test_missing_bridge_receipt_refused(self):
        self.receipt.unlink()
        with self.assertRaisesRegex(ValueError, 'bridge receipt'):
            self.qualify()


class ReleaseBuildRouteTests(unittest.TestCase):
    def test_hosted_receipt_precedes_compile_and_failure_stops_build(self):
        with tempfile.TemporaryDirectory() as tmp:
            work = Path(tmp)
            receipt = work / 'bridge.json'
            bound = {'source': {'commit': 'a' * 40}, 'aar_sha256': 'b' * 64}
            env = {'GITHUB_ACTIONS': 'true', 'GITHUB_SHA': 'a' * 40,
                   'INSTADM_KEYSTORE': str(work / 'release.jks'),
                   'INSTADM_KEYSTORE_PASSWORD': 'fixture', 'INSTADM_KEY_ALIAS': 'fixture',
                   'INSTADM_KEY_PASSWORD': 'fixture'}
            (work / 'release.jks').touch()
            calls = []
            def compile_fixture(args, **kwargs):
                calls.append(args)
                self.assertTrue(kwargs['check'])
                self.assertEqual(kwargs['cwd'], work)
                self.assertIn('--no-daemon', args)
                self.assertIn('--no-configuration-cache', args)
                self.assertIn('--no-parallel', args)
                self.assertIn('--max-workers=1', args)
                self.assertIn('-Dorg.gradle.jvmargs=-Xmx6144m -Dfile.encoding=UTF-8', args)
                self.assertIn('-Pkotlin.daemon.jvmargs=-Xmx2048m', args)
                self.assertIn('-PversionCode=' + str(CODE), args)
                out = work / 'app/build/outputs/apk/release'
                out.mkdir(parents=True)
                for abi in release.ABIS:
                    (out / f'app-{abi}-release.apk').write_text(abi)
            with patch.dict(os.environ, env), patch.object(release.compat, 'capture_ci_bridge', return_value=bound), patch.object(release.compat, 'bridge_receipt', return_value=bound), patch.object(release.subprocess, 'run', side_effect=compile_fixture):
                with self.assertRaisesRegex(ValueError, 'receipt'):
                    release.build_signed(work, VERSION, CODE, receipt)
                receipt.write_text(json.dumps({}))
                with self.assertRaisesRegex(ValueError, 'receipt'):
                    release.build_signed(work, VERSION, CODE, receipt)
                self.assertEqual(calls, [])
                receipt.write_text(json.dumps(bound))
                with patch.dict(os.environ, {'GITHUB_ACTIONS': 'false'}), self.assertRaisesRegex(ValueError, 'hosted'):
                    release.build_signed(work, VERSION, CODE, receipt)
                self.assertEqual(calls, [])
                release.build_signed(work, VERSION, CODE, receipt)
                self.assertEqual(len(calls), 1)
                self.assertEqual(len(list((work / 'build/dist').glob('*.apk'))), 4)
                self.assertEqual(len((work / 'build/dist/SHA256SUMS').read_text().splitlines()), 4)
                with self.assertRaisesRegex(ValueError, 'distribution'):
                    release.build_signed(work, VERSION, CODE, receipt)

    def test_workflow_uses_bound_release_and_preserves_owner_approval(self):
        workflow = (foundation.ROOT / '.github/workflows/release.yml').read_text()
        self.assertEqual(workflow.count('INSTADMX_RELEASE_BRIDGE_RECEIPT:'), 3)
        self.assertIn('environment: instadmx-release', workflow)
        self.assertIn("github.ref == 'refs/heads/main' || github.ref_type == 'tag'", workflow)
        self.assertIn('scripts/instadmx_compat.py source --ci', workflow)
        self.assertIn(':app:assembleDebugAndroidTest', workflow)
        self.assertLess(workflow.index('Generate and seal release bridge'), workflow.index('Build signed release APKs'))
        self.assertIn('scripts/instadmx_release.py build', workflow)
        self.assertLess(workflow.index('Verify APKs'), workflow.index('Upload signed qualification artifacts'))
        self.assertLess(workflow.index('Upload release source and test evidence'), workflow.index('Publish complete immutable release'))
