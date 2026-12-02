"""Local fixture tests for the fork release foundation; no credentials or SDK needed."""
import contextlib
import hashlib
import importlib.util
import io
import json
import os
import subprocess
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

from tests.test_compatibility import archive, elf

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("release_foundation", ROOT / "scripts/instadmx_release.py")
release = importlib.util.module_from_spec(spec)
spec.loader.exec_module(release)
VERSION = "1.15.0-x.1"
CODE = 1150001
TAG = "instadmx-v" + VERSION
HEAD = "a" * 40
SIGNER = "b" * 64


def badging(abi):
    return (f"package: name='{release.PACKAGE}' versionCode='{CODE}' versionName='{VERSION}'\n"
            "minSdkVersion:'24'\ntargetSdkVersion:'37'\nuses-permission: name='android.permission.INTERNET'\n"
            f"native-code: '{abi}'")


class ReleaseFoundationTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.dist = self.root / "build/dist"
        self.dist.mkdir(parents=True)
        self.provenance = b'{"tag":"v1.15.0"}\n'
        path = self.root / release.compat.PROVENANCE
        path.parent.mkdir(parents=True)
        path.write_bytes(self.provenance)
        aar = self.root / "app/libs/igcore.aar"
        aar.parent.mkdir(parents=True)
        jar = io.BytesIO()
        with zipfile.ZipFile(jar, "w") as z:
            z.writestr("com/goldrift/instadm/core/mobile/Mobile.class", b"\xca\xfe\xba\xbe")
        archive(aar, {**{f"jni/{abi}/libgojni.so": elf(abi) for abi in release.ABIS}, "classes.jar": jar.getvalue()})
        for abi in release.ABIS:
            archive(self.apk(abi), {f"lib/{abi}/libgojni.so": elf(abi), "AndroidManifest.xml": b"manifest",
                                   "classes.dex": b"dex\n035\x00", "assets/instadmx-upstream.json": self.provenance})
        self.write_sums()
        self.env = {"ANDROID_HOME": str(self.root / "sdk"), "BUILD_TOOLS": "36.0.0",
                    "INSTADMX_EXPECTED_SIGNER_SHA256": SIGNER, "GITHUB_REPOSITORY": release.REPOSITORY,
                    "TAG": TAG, "GITHUB_SHA": HEAD}

    def bind_release(self):
        subprocess.run(["git", "init", "-q", str(self.root)], check=True)
        self.git("add", release.compat.PROVENANCE)
        self.git("-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid", "commit", "-qm", "source")
        self.env["GITHUB_SHA"] = self.git("rev-parse", "HEAD")
        self.receipt = self.root / "bridge.json"
        with patch.object(release.compat, "verify_source", return_value=json.loads(self.provenance)):
            release.compat.write_json_exclusive(self.receipt, release.compat.capture_ci_bridge(self.root, self.env["GITHUB_SHA"]))
        reports = self.root / release.compat.JVM_REPORTS
        reports.mkdir(parents=True)
        for name in release.compat.REQUIRED_JVM_SUITES:
            (reports / f"TEST-{name}.xml").write_text(f'<testsuite name="{name}" tests="1" skipped="0" failures="0" errors="0"><testcase name="works" classname="{name}"/></testsuite>')

    def git(self, *args):
        return subprocess.run(["git", "-C", str(self.root), *args], check=True, text=True, capture_output=True).stdout.strip()

    def apk(self, abi):
        return self.dist / f"instadmx-{VERSION}-{abi}.apk"

    def write_sums(self):
        (self.dist / "SHA256SUMS").write_text("".join(f"{hashlib.sha256(p.read_bytes()).hexdigest()}  ./{p.name}\n" for p in sorted(self.dist.glob("*.apk"))))

    def fake_tools(self, *args):
        tool = Path(args[0]).name
        if tool == "apksigner":
            return "Signer #1 certificate SHA-256 digest: " + SIGNER
        if tool == "zipalign":
            return "Verification successful"
        if tool == "aapt2":
            abi = Path(args[-1]).name.removeprefix(f"instadmx-{VERSION}-").removesuffix(".apk")
            return badging(abi)
        self.fail(f"Unexpected tool: {args}")

    def verify(self, tool=None):
        with contextlib.chdir(self.root), patch.dict(os.environ, self.env), patch.object(release.compat, "verify_source"), patch.object(release, "command", side_effect=tool or self.fake_tools):
            return release.verify(self.dist, VERSION, CODE)

    def test_split_apk_qualification_and_both_aapt2_dialects(self):
        self.assertEqual(set(self.verify()["apks"]), set(release.ABIS))
        for abi in release.ABIS:
            release.verify_release_badging(badging(abi).replace("minSdkVersion", "sdkVersion"), VERSION, CODE, abi)

    def test_rejects_version_and_abi_mismatch(self):
        original = badging("arm64-v8a")
        for text in (original.replace(str(CODE), str(CODE + 1)), original.replace(VERSION, "1.0.0-x.1"),
                     original.replace("'arm64-v8a'", "'arm64-v8a' 'x86'"), original + "\nnative-code: 'x86'",
                     original.replace("versionCode=", "otherVersionCode="), original.replace("minSdkVersion:'24'", "minSdkVersion:'23'")):
            with self.subTest(text=text), self.assertRaises((ValueError, release.compat.CompatibilityError)):
                release.verify_release_badging(text, VERSION, CODE, "arm64-v8a")

    def test_wrong_certificate_is_refused(self):
        def wrong(*args):
            if Path(args[0]).name == "apksigner":
                return "Signer #1 certificate SHA-256 digest: " + "c" * 64
            return self.fake_tools(*args)
        with self.assertRaisesRegex(ValueError, "signer differs"):
            self.verify(wrong)
        with self.assertRaisesRegex(ValueError, "one APK signer"):
            release.signer_digest(self.fake_tools("apksigner") + "\nSigner #2 certificate SHA-256 digest: " + SIGNER)

    def test_changed_bridge_or_extra_abi_refused(self):
        path = self.apk("arm64-v8a")
        base = {"AndroidManifest.xml": b"manifest", "classes.dex": b"dex\n035\x00", "assets/instadmx-upstream.json": self.provenance}
        for libs in ({"lib/arm64-v8a/libgojni.so": elf("arm64-v8a") + b"changed"},
                     {"lib/arm64-v8a/libgojni.so": elf("arm64-v8a"), "lib/x86/libgojni.so": elf("x86")}):
            archive(path, base | libs)
            self.write_sums()
            with self.assertRaisesRegex(release.compat.CompatibilityError, "bridge"):
                self.verify()

    def test_published_order_and_draft_identity_refusals(self):
        newer = {"id": 2, "tag_name": "instadmx-v1.16.0-x.1", "draft": False}
        with self.assertRaisesRegex(ValueError, "Non-monotonic"):
            release.check_release_order([newer], TAG, CODE)
        old = {"id": 3, "tag_name": TAG, "draft": True}
        with self.assertRaisesRegex(ValueError, "already exists"):
            release.check_release_order([old], TAG, CODE)
        with self.assertRaisesRegex(ValueError, "identity changed"):
            release.check_release_order([old], TAG, CODE, existing_id=4)
        with patch.object(release, "command", return_value=json.dumps([[old], [old]])), self.assertRaisesRegex(ValueError, "pagination"):
            release.list_releases()

    def test_draft_readback_requires_exact_uploaded_asset_digests(self):
        expected = {"asset": (3, "sha256:" + "a" * 64)}
        row = {"draft": True, "prerelease": False, "assets": [{"name": "asset", "size": 3, "state": "uploaded", "digest": expected["asset"][1]}]}
        release.verify_release_assets(row, expected, draft=True)
        for bad in ({"digest": None}, {"digest": "sha256:" + "b" * 64}, {"state": "starter"}):
            altered = {**row, "assets": [{**row["assets"][0], **bad}]}
            with self.assertRaises(ValueError):
                release.verify_release_assets(altered, expected, draft=True)
        with self.assertRaisesRegex(ValueError, "Duplicate"):
            release.verify_release_assets({**row, "assets": row["assets"] * 2}, expected, draft=True)

    def test_draft_first_publication_and_same_size_tamper_refusal(self):
        self.bind_release()
        head = self.env["GITHUB_SHA"]
        for tamper in (False, True):
            for name in ("latest.json", "release-evidence.json"):
                path = self.dist / name
                if path.exists():
                    path.unlink()
            with contextlib.chdir(self.root), patch.dict(os.environ, self.env), patch.object(release.compat, "verify_source", return_value=json.loads(self.provenance)), patch.object(release, "command", side_effect=self.fake_tools):
                release.qualify(self.dist, VERSION, CODE, self.receipt)
            row = None
            calls = []
            def gh(*args):
                nonlocal row
                calls.append(args)
                if args[:3] == ("git", "rev-parse", "HEAD"):
                    return head
                if args[:3] == ("git", "remote", "get-url"):
                    return f"https://github.com/{release.REPOSITORY}"
                if args[:2] == ("git", "ls-remote"):
                    return f"{head}\trefs/tags/{TAG}" if row and not row["draft"] else ""
                if args[:2] == ("gh", "api"):
                    return json.dumps([[row] if row else []])
                if args[:3] == ("gh", "release", "create"):
                    self.assertIsNone(row)
                    row = {"id": 5, "tag_name": TAG, "draft": True, "prerelease": False, "assets": [], "target_commitish": head}
                elif args[:3] == ("gh", "release", "upload"):
                    for name in args[6:]:
                        p = Path(name)
                        size, digest = release.asset_identity(p)
                        row["assets"].append({"name": p.name, "size": size, "digest": digest, "state": "uploaded"})
                    if tamper:
                        row["assets"][0]["digest"] = "sha256:" + "0" * 64
                elif args[:3] == ("gh", "release", "edit"):
                    row["draft"] = False
                else:
                    return self.fake_tools(*args)
                return ""
            with contextlib.chdir(self.root), patch.dict(os.environ, self.env), patch.object(release.compat, "verify_source", return_value=json.loads(self.provenance)), patch.object(release, "command", side_effect=gh):
                if tamper:
                    with self.assertRaisesRegex(ValueError, "size/digest"):
                        release.publish(self.dist, VERSION, CODE, self.receipt)
                    self.assertTrue(row["draft"])
                else:
                    release.publish(self.dist, VERSION, CODE, self.receipt)
                    self.assertFalse(row["draft"])
                self.assertEqual(sum(x[:3] == ("gh", "release", "edit") for x in calls), 0 if tamper else 1)
                self.assertEqual({a["name"] for a in row["assets"]},
                                 {p.name for p in self.dist.iterdir()})

    def test_signing_step_and_early_gates(self):
        workflow = (ROOT / ".github/workflows/release.yml").read_text()
        self.assertIn("group: instadmx-release", workflow)
        self.assertIn("persist-credentials: false", workflow)
        self.assertLess(workflow.index("instadmx_compat.py source"), workflow.index("Set up JDK"))
        self.assertLess(workflow.index("Resolve version"), workflow.index("Set up JDK"))
        self.assertNotIn('echo "INSTADM_KEYSTORE_PASSWORD=', workflow)
        self.assertIn("-storepass:env INSTADM_KEYSTORE_PASSWORD", workflow)
        self.assertIn("SIGNER_PIN: ${{ vars.INSTADMX_SIGNER_SHA256 }}", workflow)
        self.assertIn('"$SIGNER_PIN" == "$signer"', workflow)
        self.assertIn("scripts/instadmx_release.py build", workflow)
        builder = (ROOT / "scripts/instadmx_release.py").read_text()
        self.assertIn('"--no-daemon", "--no-configuration-cache"', builder)
        self.assertEqual(workflow.count("INSTADMX_EXPECTED_SIGNER_SHA256:"), 2)
