import hashlib
import importlib.util
import io
import contextlib
import os
import json
import pathlib
import struct
import subprocess
import tempfile
import unittest
import zipfile
from unittest.mock import patch

ROOT = pathlib.Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("compat", ROOT / "scripts/instadmx_compat.py")
compat = importlib.util.module_from_spec(spec)
spec.loader.exec_module(compat)


def elf(abi):
    bits, machine = {"armeabi-v7a": (1, 40), "arm64-v8a": (2, 183), "x86": (1, 3), "x86_64": (2, 62)}[abi]
    header = bytearray(64 if bits == 2 else 52)
    header[:7] = b"\x7fELF" + bytes((bits, 1, 1))
    struct.pack_into("<HHI", header, 16, 3, machine, 1)
    return bytes(header)


def archive(path, entries):
    with zipfile.ZipFile(path, "w") as z:
        for name, value in entries.items():
            z.writestr(name, value)


class ArchiveTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = pathlib.Path(self.tmp.name)
        self.path = self.root / "app.apk"
        self.provenance = b'{"source": "fixture"}\n'
        self.entries = {f"lib/{abi}/libgojni.so": elf(abi) for abi in compat.ABIS}
        self.entries.update({"assets/instadmx-upstream.json": self.provenance, "AndroidManifest.xml": b"manifest", "classes.dex": b"dex\n035\x00"})

    def test_all_four_abi_and_exact_asset(self):
        archive(self.path, self.entries)
        self.assertEqual(compat.verify_apk_archive(self.path, self.provenance), hashlib.sha256(self.path.read_bytes()).hexdigest())

    def test_missing_mislabeled_and_extra_abi(self):
        for change in ("missing", "wrong", "extra"):
            entries = dict(self.entries)
            if change == "missing":
                del entries["lib/arm64-v8a/libgojni.so"]
            elif change == "wrong":
                entries["lib/arm64-v8a/libgojni.so"] = elf("x86_64")
            else:
                entries["lib/mips/libgojni.so"] = elf("x86")
            archive(self.path, entries)
            with self.subTest(change=change), self.assertRaises(compat.CompatibilityError):
                compat.verify_apk_archive(self.path, self.provenance)

    def test_apk_bridge_bytes_match_aar(self):
        archive(self.path, self.entries)
        expected = {abi: hashlib.sha256(elf(abi)).hexdigest() for abi in compat.ABIS}
        compat.verify_apk_archive(self.path, self.provenance, expected)
        self.entries["lib/arm64-v8a/libgojni.so"] += b"changed"
        archive(self.path, self.entries)
        with self.assertRaisesRegex(compat.CompatibilityError, "differs from generated AAR"):
            compat.verify_apk_archive(self.path, self.provenance, expected)

    def test_stale_provenance_and_bad_dex(self):
        archive(self.path, self.entries)
        with self.assertRaisesRegex(compat.CompatibilityError, "provenance"):
            compat.verify_apk_archive(self.path, b"different")
        self.entries["classes.dex"] = b"wrong"
        archive(self.path, self.entries)
        with self.assertRaisesRegex(compat.CompatibilityError, "DEX"):
            compat.verify_apk_archive(self.path, self.provenance)

    def test_aar_contains_generated_mobile_class_and_architectures(self):
        jar = io.BytesIO()
        archive(jar, {"com/goldrift/instadm/core/mobile/Mobile.class": b"\xca\xfe\xba\xbe"})
        entries = {f"jni/{abi}/libgojni.so": elf(abi) for abi in compat.ABIS}
        entries["classes.jar"] = jar.getvalue()
        archive(self.path, entries)
        compat.verify_aar(self.path)
        entries["classes.jar"] = b"not a jar"
        archive(self.path, entries)
        with self.assertRaises(compat.CompatibilityError):
            compat.verify_aar(self.path)

    def test_badging_distinguishes_demo_from_real_client(self):
        def badging(package, internet):
            return (f"package: name='{package}' versionCode='1' versionName='1.0'\n"
                    "sdkVersion:'24'\ntargetSdkVersion:'37'\n" +
                    ("uses-permission: name='android.permission.INTERNET'\n" if internet else ""))
        compat.verify_badging(badging(compat.PACKAGE, True), "debug")
        compat.verify_badging(badging(compat.PACKAGE + ".dev", True), "dev")
        compat.verify_badging(badging(compat.PACKAGE + ".demo", False), "demo")
        for variant, data in (("demo", badging(compat.PACKAGE, False)),
                              ("demo", badging(compat.PACKAGE + ".demo", True)),
                              ("debug", badging(compat.PACKAGE, False)),
                              ("debug", badging(compat.PACKAGE, True).replace("sdkVersion:'24'", "sdkVersion:'23'"))):
            with self.subTest(variant=variant, data=data), self.assertRaises(compat.CompatibilityError):
                compat.verify_badging(data, variant)

    def test_badging_sdk_field_compatibility(self):
        # AAPT2 renamed sdkVersion to minSdkVersion in AOSP change d228691c8c4e.
        # Both dialects must satisfy exactly the same SDK contract.
        for variant, package in compat.VARIANTS.items():
            prefix = f"package: name='{package}' versionCode='1' versionName='1.0'\n"
            suffix = "targetSdkVersion:'37'\n"
            if variant != "demo":
                suffix += "uses-permission: name='android.permission.INTERNET'\n"
            for label in ("sdkVersion", "minSdkVersion"):
                with self.subTest(variant=variant, label=label):
                    compat.verify_badging(prefix + f"{label}:'24'\n" + suffix, variant)
            for invalid in ("", "sdkVersion:'23'\n", "minSdkVersion:'25'\n",
                            "minSdkVersion:'M'\n", "minSdkVersion:24\n",
                            "sdkVersion:'24'\nminSdkVersion:'25'\n",
                            "sdkVersion:'24'\nminSdkVersion:'24'\n",
                            "minSdkVersion:'24'\nminSdkVersion:'24'\n",
                            "minSdkVersion:'24' junk\n", "minSdkVersion:'024'\n",
                            "sdkVersion:'24'\nminSdkVersion : '24'\n"):
                with self.subTest(variant=variant, invalid=invalid), self.assertRaisesRegex(
                        compat.CompatibilityError, f"{variant} APK minimum SDK"):
                    compat.verify_badging(prefix + invalid + suffix, variant)
            for target in ("", "targetSdkVersion:'36'\n", "targetSdkVersion:37\n",
                           "targetSdkVersion:'37'\ntargetSdkVersion:'37'\n"):
                with self.subTest(variant=variant, target=target), self.assertRaisesRegex(
                        compat.CompatibilityError, f"{variant} APK target SDK"):
                    compat.verify_badging(prefix + "minSdkVersion:'24'\n" + target + suffix.split("\n", 1)[1], variant)

    def test_duplicate_zip_member_rejected(self):
        import warnings
        with warnings.catch_warnings():
            warnings.simplefilter("ignore", UserWarning)
            with zipfile.ZipFile(self.path, "w") as z:
                for key, value in self.entries.items():
                    z.writestr(key, value)
                z.writestr("classes.dex", b"dex\n035\x00")
        with self.assertRaisesRegex(compat.CompatibilityError, "duplicate"):
            compat.verify_apk_archive(self.path, self.provenance)


class SourceTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = pathlib.Path(self.tmp.name)
        self.git("init", "-q", "-b", "main")
        self.git("config", "user.name", "Fixture")
        self.git("config", "user.email", "fixture@example.invalid")
        (self.root / "a").write_text("upstream")
        self.git("add", "a")
        self.git("commit", "-qm", "upstream")
        self.record = {"repository": "GoldRift/InstaDM", "tag": "v1.16.0", "commit": self.git("rev-parse", "HEAD"), "tree": self.git("rev-parse", "HEAD^{tree}")}
        self.path = self.root / compat.PROVENANCE
        self.path.parent.mkdir(parents=True)
        self.path.write_text(json.dumps(self.record))
        self.git("add", ".")
        self.git("commit", "-qm", "fork")

    def git(self, *args):
        return subprocess.check_output(["git", "-C", str(self.root), *args], text=True).strip()

    def test_exact_provenance_ancestry(self):
        self.assertEqual(compat.verify_source(self.root), self.record)
        for key, value in (("tree", "0" * 40), ("repository", "Other/Fork"), ("tag", "main"), ("commit", "0" * 40)):
            changed = dict(self.record, **{key: value})
            self.path.write_text(json.dumps(changed))
            with self.subTest(key=key), self.assertRaises(compat.CompatibilityError):
                compat.verify_source(self.root)

    def test_uncommitted_provenance_refused(self):
        self.path.write_text(json.dumps(dict(self.record, tag="v1.17.0")))
        with self.assertRaisesRegex(compat.CompatibilityError, "not the committed record"):
            compat.verify_source(self.root)

    def test_full_build_route_checks_three_variants_and_signatures(self):
        jar = io.BytesIO()
        archive(jar, {"com/goldrift/instadm/core/mobile/Mobile.class": b"\xca\xfe\xba\xbe"})
        aar = self.root / "app/libs/igcore.aar"
        aar.parent.mkdir(parents=True)
        archive(aar, {**{f"jni/{abi}/libgojni.so": elf(abi) for abi in compat.ABIS}, "classes.jar": jar.getvalue()})
        for variant in compat.VARIANTS:
            apk = self.root / "app/build/outputs/apk" / variant / f"app-{variant}.apk"
            apk.parent.mkdir(parents=True)
            archive(apk, {**{f"lib/{abi}/libgojni.so": elf(abi) for abi in compat.ABIS},
                          "assets/instadmx-upstream.json": self.path.read_bytes(), "AndroidManifest.xml": b"manifest", "classes.dex": b"dex\n035\x00"})
        original = compat.command
        calls = []
        invalid = [False]
        sdk_label = ["sdkVersion"]

        def tool(*args, **kwargs):
            name = pathlib.Path(args[0]).name
            if name == "git":
                return original(*args, **kwargs)
            calls.append(args)
            variant = pathlib.Path(args[-1]).parent.name
            if name == "aapt2":
                return (f"package: name='{compat.VARIANTS[variant]}' versionCode='1' versionName='1.0'\n"
                        f"{sdk_label[0]}:'24'\ntargetSdkVersion:'37'\n" +
                        ("uses-permission: name='android.permission.INTERNET'\n" if variant != "demo" else ""))
            if name == "apksigner":
                self.assertEqual(args[1:4], ("verify", "--min-sdk-version", "24"))
                if invalid[0] and variant == "dev":
                    raise compat.CompatibilityError("signature verification failed")
                return ""
            raise AssertionError(args)

        with patch.object(compat, "command", side_effect=tool):
            result = compat.verify_build(self.root, self.root / "sdk")
            self.assertEqual(set(result), set(compat.VARIANTS))
            self.assertEqual([pathlib.Path(args[0]).name for args in calls], ["aapt2", "apksigner"] * 3)
            sdk_label[0] = "minSdkVersion"
            calls.clear()
            self.assertEqual(compat.verify_build(self.root, self.root / "sdk"), result)
            self.assertEqual([pathlib.Path(args[0]).name for args in calls], ["aapt2", "apksigner"] * 3)
            invalid[0] = True
            with self.assertRaisesRegex(compat.CompatibilityError, "signature verification failed"):
                compat.verify_build(self.root, self.root / "sdk")
            invalid[0] = False
            demo = self.root / "app/build/outputs/apk/demo/app-demo.apk"
            (demo.parent / "extra.apk").write_bytes(demo.read_bytes())
            with self.assertRaisesRegex(compat.CompatibilityError, "exactly one universal demo APK"):
                compat.verify_build(self.root, self.root / "sdk")

    def test_valid_object_not_in_ancestry_is_refused(self):
        foreign = subprocess.check_output(["git", "-C", str(self.root), "commit-tree", self.record["tree"], "-m", "unrelated"], text=True).strip()
        self.path.write_text(json.dumps(dict(self.record, commit=foreign)))
        with self.assertRaisesRegex(compat.CompatibilityError, "ancestor"):
            compat.verify_source(self.root)


sync_spec = importlib.util.spec_from_file_location("compat_sync", ROOT / "scripts/instadmx_sync.py")
sync = importlib.util.module_from_spec(sync_spec)
sync_spec.loader.exec_module(sync)


class SyncRehearsalTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = pathlib.Path(self.tmp.name)
        self.fork = self.root / "fork"
        self.upstream = self.root / "upstream"
        self.origin = self.root / "origin.git"
        self.real_git = sync.git
        self.real_git(self.root, "init", "-q", "-b", "main", str(self.upstream))
        self.author(self.upstream)
        self.commit(self.upstream, "shared.txt", "base")
        self.real_git(self.root, "clone", "-q", "--bare", str(self.upstream), str(self.origin))
        self.real_git(self.root, "clone", "-q", str(self.origin), str(self.fork))
        self.author(self.fork)
        self.base = self.commit(self.fork, "fork.txt", "fork")
        self.real_git(self.fork, "push", "origin", "main")
        self.upstream_commit = self.commit(self.upstream, "upstream.txt", "upstream")
        self.real_git(self.upstream, "tag", "v1.16.0")
        self.prs = []
        self.calls = []
        self.git_calls = []
        self.addCleanup(patch.stopall)
        patch.dict(os.environ, {"GITHUB_REPOSITORY": sync.REPO, "GH_TOKEN": "fixture-only"}).start()
        patch.object(sync, "git", side_effect=self.git).start()
        patch.object(sync, "gh", side_effect=self.gh).start()

    def author(self, cwd):
        self.real_git(cwd, "config", "user.email", "fixture@example.invalid")
        self.real_git(cwd, "config", "user.name", "Fixture")

    def commit(self, cwd, name, text):
        (cwd / name).write_text(text)
        self.real_git(cwd, "add", "--", name)
        self.real_git(cwd, "commit", "-qm", text)
        return self.real_git(cwd, "rev-parse", "HEAD")

    def git(self, cwd, *args):
        self.git_calls.append(args)
        if args == ("remote", "get-url", "origin"):
            return f"https://github.com/{sync.REPO}.git"
        args = tuple(str(self.upstream) if arg == f"https://github.com/{sync.UPSTREAM}.git" else arg for arg in args)
        return self.real_git(cwd, *args)

    def gh(self, cwd, *args):
        self.calls.append(args)
        if args == ("api", f"repos/{sync.REPO}"):
            return json.dumps({"id": 1478219820, "parent": {"id": 1436202900}, "default_branch": "main", "allow_auto_merge": True})
        if args == ("api", f"repos/{sync.UPSTREAM}/releases/latest"):
            return json.dumps({"tag_name": "v1.16.0", "draft": False, "prerelease": False})
        if args[0] == "api" and args[1].endswith("required_status_checks"):
            return json.dumps({"strict": True, "contexts": ["InstaDMX required CI"]})
        if args[:2] == ("pr", "list"):
            return json.dumps(self.prs)
        if args[:2] == ("pr", "create"):
            branch = args[args.index("--head") + 1]
            head = self.real_git(self.origin, "rev-parse", "refs/heads/" + branch)
            self.prs = [{"number": 17, "headRefOid": head}]
            return "fixture PR"
        if args[:2] == ("pr", "view"):
            return json.dumps({"headRefOid": self.prs[0]["headRefOid"], "baseRefName": "main", "state": "OPEN", "autoMergeRequest": None})
        if args[:2] == ("pr", "merge"):
            if args[-2:] != ("--match-head-commit", self.prs[0]["headRefOid"]):
                raise AssertionError("Auto-merge must pin the observed head")
            return "fixture merge request"
        raise AssertionError(args)

    def refs(self):
        return self.real_git(self.origin, "show-ref")

    def assert_pristine(self):
        self.assertEqual(self.real_git(self.fork, "rev-parse", "HEAD"), self.base)
        self.assertEqual(self.real_git(self.fork, "status", "--porcelain"), "")
        self.assertEqual(self.real_git(self.fork, "worktree", "list", "--porcelain").count("worktree "), 1)

    def test_readonly_clean_merge_does_not_publish(self):
        before = self.refs()
        with contextlib.redirect_stdout(io.StringIO()) as output:
            sync.synchronize(self.fork, check_only=True)
        row = json.loads(output.getvalue())
        self.assertEqual(row["status"], "MERGE_CLEAN")
        self.assertEqual(row["base"], self.base)
        self.assertEqual(row["upstream"], self.upstream_commit)
        self.assertEqual(self.refs(), before)
        self.assertFalse(any(args[0] == "push" for args in self.git_calls))
        self.assertFalse(any(args[0] == "pr" for args in self.calls))
        self.assert_pristine()

    def test_readonly_conflict_removes_disposable_worktree(self):
        self.base = self.commit(self.fork, "upstream.txt", "conflicting fork text")
        self.real_git(self.fork, "push", "origin", "main")
        before = self.refs()
        with self.assertRaisesRegex(sync.SyncError, "conflict"):
            sync.synchronize(self.fork, check_only=True)
        self.assertEqual(self.refs(), before)
        self.assertFalse(any(args[0] == "push" for args in self.git_calls))
        self.assertFalse(any(args[0] == "pr" for args in self.calls))
        self.assert_pristine()

    def test_new_pr_reconciled_before_protected_auto_merge_and_reused(self):
        with contextlib.redirect_stdout(io.StringIO()):
            sync.synchronize(self.fork)
        route = [args[1] for args in self.calls if args[0] == "pr"]
        self.assertEqual(route, ["list", "create", "list", "view", "merge"])
        head = self.prs[0]["headRefOid"]
        self.assertEqual(self.real_git(self.origin, "show", "-s", "--format=%P", head).split(), [self.base, self.upstream_commit])
        before = self.refs()
        self.calls.clear()
        with contextlib.redirect_stdout(io.StringIO()):
            sync.synchronize(self.fork)
        self.assertEqual([args[1] for args in self.calls if args[0] == "pr"], ["list", "view", "merge"])
        self.assertEqual(self.refs(), before)
        self.assert_pristine()


class WorkflowTests(unittest.TestCase):
    def test_required_workflow_keeps_old_gates_and_orders_new_ones(self):
        workflow = (ROOT / ".github/workflows/instadmx-ci.yml").read_text()
        self.assertIn("name: InstaDMX required CI", workflow)
        ordered = ("instadmx_compat.py source", "unittest discover -s tests", "Set up Android SDK", "go build ./...", "go vet ./...", "go test ./...", "build-android-aar.sh", "instadmx_compat.py bridge", ":app:testDebugUnitTest :app:assembleDebug :app:assembleDev :app:assembleDemo", "instadmx_compat.py build", "actions/upload-artifact@v4")
        indexes = [workflow.index(item) for item in ordered]
        self.assertEqual(indexes, sorted(indexes))
        self.assertIn("fetch-depth: 0", workflow)
        self.assertIn("persist-credentials: false", workflow)

    def test_check_only_dispatch_has_no_dedicated_write_token(self):
        workflow = (ROOT / ".github/workflows/instadmx-sync.yml").read_text()
        regular, rehearsal = workflow.split("  compatibility:\n", 1)
        self.assertIn("default: true", regular)
        self.assertIn("github.event_name == 'schedule' || !inputs.check_only", regular)
        self.assertIn("GH_TOKEN: ${{ github.token }}", rehearsal)
        self.assertIn("--check-only", rehearsal)
        self.assertNotIn("INSTADMX_SYNC_TOKEN", rehearsal)
        self.assertIn("persist-credentials: false", rehearsal)
