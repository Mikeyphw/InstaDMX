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

    def ci_fixture(self):
        jar = io.BytesIO()
        archive(jar, {"com/goldrift/instadm/core/mobile/Mobile.class": b"\xca\xfe\xba\xbe"})
        aar = self.root / "app/libs/igcore.aar"
        aar.parent.mkdir(parents=True)
        archive(aar, {**{f"jni/{abi}/libgojni.so": elf(abi) for abi in compat.ABIS}, "classes.jar": jar.getvalue()})
        return aar

    def ci_outputs(self):
        for variant in compat.VARIANTS:
            apk = self.root / "app/build/outputs/apk" / variant / f"app-{variant}.apk"
            apk.parent.mkdir(parents=True)
            archive(apk, {**{f"lib/{abi}/libgojni.so": elf(abi) for abi in compat.ABIS},
                          "assets/instadmx-upstream.json": self.path.read_bytes(), "AndroidManifest.xml": b"manifest", "classes.dex": b"dex\n035\x00"})
        reports = self.root / "app/build/test-results/testDebugUnitTest"
        reports.mkdir(parents=True)
        for name in compat.REQUIRED_JVM_SUITES:
            (reports / f"TEST-{name}.xml").write_text(f'<testsuite name="{name}" tests="1" skipped="0" failures="0" errors="0"><testcase name="works" classname="{name}"/></testsuite>')
        return reports

    def test_ci_bridge_receipt_refuses_stale_outputs_and_source_drift(self):
        self.ci_fixture()
        with self.assertRaisesRegex(compat.CompatibilityError, "workflow checkout SHA"):
            compat.capture_ci_bridge(self.root, "0" * 40)
        receipt = compat.capture_ci_bridge(self.root, self.git("rev-parse", "HEAD"))
        self.assertEqual(receipt["source"]["commit"], self.git("rev-parse", "HEAD"))
        self.assertEqual(receipt["source"]["tree"], self.git("rev-parse", "HEAD^{tree}"))
        self.ci_outputs()
        with self.assertRaisesRegex(compat.CompatibilityError, "stale"):
            compat.capture_ci_bridge(self.root)
        (self.root / "a").write_text("tracked drift")
        with self.assertRaisesRegex(compat.CompatibilityError, "source"):
            compat.verify_ci_build(self.root, self.root / "sdk", receipt)

    def test_ci_build_binds_bridge_before_compilation_and_actual_test_discovery(self):
        aar = self.ci_fixture()
        receipt = compat.capture_ci_bridge(self.root)
        reports = self.ci_outputs()
        def tool(*args, **kwargs):
            variant = pathlib.Path(args[-1]).parent.name
            if pathlib.Path(args[0]).name == "aapt2":
                return (f"package: name='{compat.VARIANTS[variant]}' versionCode='1' versionName='1.0'\n"
                        "minSdkVersion:'24'\ntargetSdkVersion:'37'\n" +
                        ("uses-permission: name='android.permission.INTERNET'\n" if variant != "demo" else ""))
            if pathlib.Path(args[0]).name == "apksigner":
                return ""
            raise AssertionError(args)
        with patch.object(compat, "command", side_effect=lambda *a, **kw: tool(*a, **kw) if pathlib.Path(a[0]).name in {"aapt2", "apksigner"} else subprocess.check_output(a, text=True, **kw).strip()):
            result = compat.verify_ci_build(self.root, self.root / "sdk", receipt)
            self.assertEqual(result["bridge"], receipt["bridge"])
            self.assertEqual(set(result["apks"]), {"debug", "dev", "demo"})
            self.assertEqual(set(result["jvm"]["suites"]), set(compat.REQUIRED_JVM_SUITES))
            target = reports / f"TEST-{next(iter(compat.REQUIRED_JVM_SUITES))}.xml"
            original = target.read_bytes()
            target.unlink()
            with self.assertRaisesRegex(compat.CompatibilityError, "Missing required JVM"):
                compat.verify_ci_build(self.root, self.root / "sdk", receipt)
            target.write_bytes(original.replace(b'skipped="0"', b'skipped="1"').replace(b'/></testsuite>', b'><skipped/></testcase></testsuite>'))
            with self.assertRaisesRegex(compat.CompatibilityError, "JVM"):
                compat.verify_ci_build(self.root, self.root / "sdk", receipt)
            target.write_bytes(original)
            with zipfile.ZipFile(aar, "a") as z:
                z.writestr("changed-after-preflight.txt", b"changed")
            with self.assertRaisesRegex(compat.CompatibilityError, "bridge receipt"):
                compat.verify_ci_build(self.root, self.root / "sdk", receipt)

    def test_ci_cli_requires_receipt_and_emits_exact_report(self):
        self.ci_fixture()
        tools = self.root / "sdk"
        tools.mkdir()
        aapt = tools / "aapt2"
        aapt.write_text("#!/usr/bin/env python3\nimport sys\nfrom pathlib import Path\nv = Path(sys.argv[-1]).parent.name\np = 'io.github.mikeyphw.instadmx' + ('' if v == 'debug' else '.' + v)\nprint(f\"package: name='{p}'\")\nprint(\"minSdkVersion:'24'\\ntargetSdkVersion:'37'\")\nif v != 'demo': print(\"uses-permission: name='android.permission.INTERNET'\")\n")
        signer = tools / "apksigner"
        signer.write_text("#!/usr/bin/env python3\nimport sys\nassert sys.argv[1:4] == ['verify', '--min-sdk-version', '24']\n")
        for tool in (aapt, signer):
            tool.chmod(0o755)
        receipt = self.root / "receipt.json"
        report = self.root / "report.json"
        env = dict(os.environ, GITHUB_SHA=self.git("rev-parse", "HEAD"))
        def cli(stage, *args, **kwargs):
            return subprocess.run([os.sys.executable, "-B", str(ROOT / "scripts/instadmx_compat.py"), stage,
                                   "--repo", str(self.root), *map(str, args)], env=kwargs.get("env", env), capture_output=True, text=True)
        self.assertEqual(cli("source", "--ci").returncode, 0)
        self.assertNotEqual(cli("source", "--ci", env=dict(env, GITHUB_SHA="0" * 40)).returncode, 0)
        result = cli("bridge", "--receipt", receipt)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.ci_outputs()
        result = cli("build", "--build-tools", tools, "--report", report)
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse(report.exists())
        args = ("--build-tools", tools, "--receipt", receipt, "--report", report)
        result = cli("build", *args)
        self.assertEqual(result.returncode, 0, result.stderr)
        output = json.loads(report.read_text())
        self.assertEqual(output, json.loads(result.stdout))
        self.assertEqual(output["source"]["commit"], env["GITHUB_SHA"])
        for variant, item in output["apks"].items():
            self.assertEqual(item["sha256"], hashlib.sha256((self.root / "app/build/outputs/apk" / variant / f"app-{variant}.apk").read_bytes()).hexdigest())
        self.assertNotEqual(cli("build", *args).returncode, 0)

    def test_valid_object_not_in_ancestry_is_refused(self):
        foreign = subprocess.check_output(["git", "-C", str(self.root), "commit-tree", self.record["tree"], "-m", "unrelated"], text=True).strip()
        self.path.write_text(json.dumps(dict(self.record, commit=foreign)))
        with self.assertRaisesRegex(compat.CompatibilityError, "ancestor"):
            compat.verify_source(self.root)


sync_spec = importlib.util.spec_from_file_location("compat_sync", ROOT / "scripts/instadmx_sync.py")
sync = importlib.util.module_from_spec(sync_spec)
sync_spec.loader.exec_module(sync)


def isolate_git(test):
    # Real fixture repositories must not inherit runner-wide Git LFS filters,
    # repository redirections or command-scope configuration.
    env = {key: value for key, value in os.environ.items() if not key.startswith('GIT_')}
    env.update(GIT_CONFIG_NOSYSTEM='1', GIT_CONFIG_GLOBAL=os.devnull,
               GIT_NO_REPLACE_OBJECTS='1', GIT_TERMINAL_PROMPT='0')
    isolation = patch.dict(os.environ, env, clear=True)
    isolation.start()
    test.addCleanup(isolation.stop)


class SyncRehearsalTests(unittest.TestCase):
    def setUp(self):
        isolate_git(self)
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = pathlib.Path(self.tmp.name)
        self.fork = self.root / "fork"
        self.upstream = self.root / "upstream"
        self.origin = self.root / "origin.git"
        self.real_git = sync.git
        self.real_git(self.root, "init", "-q", "-b", "main", str(self.upstream))
        self.author(self.upstream)
        baseline = self.commit(self.upstream, "shared.txt", "base")
        baseline_tree = self.real_git(self.upstream, "rev-parse", baseline + "^{tree}")
        self.real_git(self.root, "clone", "-q", "--bare", str(self.upstream), str(self.origin))
        self.real_git(self.root, "clone", "-q", str(self.origin), str(self.fork))
        self.author(self.fork)
        provenance = self.fork / sync.PROVENANCE
        provenance.parent.mkdir(parents=True)
        self.commit(self.fork, sync.PROVENANCE, json.dumps({"repository": sync.UPSTREAM, "tag": "v1.15.0", "commit": baseline, "tree": baseline_tree}))
        fixture_policy = json.loads((ROOT / sync.OWNERSHIP).read_text())
        fixture_policy["upstream_paths"] = ["shared.txt", "upstream.txt"]
        self.commit(self.fork, sync.OWNERSHIP, json.dumps(fixture_policy, sort_keys=True))
        self.base = self.commit(self.fork, "fork.txt", "fork")
        self.real_git(self.fork, "push", "origin", "main")
        self.upstream_commit = self.commit(self.upstream, "upstream.txt", "upstream")
        self.real_git(self.upstream, "tag", "v1.16.0")
        self.prs = []
        self.calls = []
        self.git_calls = []
        self.pushes = []
        for fixture_patch in (patch.dict(os.environ, {"GITHUB_REPOSITORY": sync.REPO, "GITHUB_REF": "refs/heads/main", "GH_TOKEN": "fixture-only", "INSTADMX_MIRROR_TOKEN": "mirror-fixture-only"}),
                              patch.object(sync, "git", side_effect=self.git),
                              patch.object(sync, "gh", side_effect=self.gh),
                              patch.object(sync, "authenticated_push", side_effect=self.push)):
            fixture_patch.start()
            self.addCleanup(fixture_patch.stop)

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
        if args in (("remote", "get-url", "--all", "origin"), ("remote", "get-url", "--push", "--all", "origin")):
            return f"https://github.com/{sync.REPO}.git"
        if args == ("ls-remote", "--get-url", f"https://github.com/{sync.UPSTREAM}.git"):
            return args[-1]
        args = tuple(str(self.upstream) if arg == f"https://github.com/{sync.UPSTREAM}.git" else arg for arg in args)
        return self.real_git(cwd, *args)

    def push(self, cwd, head, ref, *, mirror):
        self.pushes.append((head, ref, mirror))
        self.git(cwd, "push", "--no-follow-tags", "--recurse-submodules=no", "origin", f"{head}:{ref}")
        self.assertEqual(sync.remote_ref(cwd, ref), head)

    def gh(self, cwd, *args):
        self.calls.append(args)
        if args == ("api", f"repos/{sync.REPO}"):
            return json.dumps({"id": 1478219820, "parent": {"id": 1436202900}, "default_branch": "main", "allow_auto_merge": True, "allow_merge_commit": True, "permissions": {"push": True}})
        if args == ("api", f"repos/{sync.UPSTREAM}/releases/latest"):
            return json.dumps({"tag_name": "v1.16.0", "draft": False, "prerelease": False})
        if args[0] == "api" and args[1].endswith("required_status_checks"):
            return json.dumps({"strict": True, "contexts": ["InstaDMX required CI"]})
        if args[0] == "api" and args[1].endswith("enforce_admins"):
            return json.dumps({"enabled": True})
        if args == ("api", f"repos/{sync.REPO}/pulls/17"):
            head = self.prs[0]["headRefOid"]
            branch = self.pr_branch
            return json.dumps({"number": 17, "state": "open" if self.prs[0]["state"] == "OPEN" else "closed", "draft": getattr(self, "draft", False), "head": {"repo": {"id": sync.FORK_ID}, "ref": branch, "sha": head},
                               "base": {"repo": {"id": sync.FORK_ID}, "ref": "main", "sha": self.base}})
        if args[:2] == ("pr", "list"):
            return json.dumps(self.prs)
        if args[:2] == ("pr", "create"):
            branch = args[args.index("--head") + 1]
            head = self.real_git(self.origin, "rev-parse", "refs/heads/" + branch)
            self.pr_branch = branch
            self.prs = [{"number": 17, "headRefOid": head, "state": "OPEN"}]
            return "fixture PR"
        if args[:2] == ("pr", "view"):
            return json.dumps({"headRefOid": self.prs[0]["headRefOid"], "baseRefName": "main", "state": "OPEN", "autoMergeRequest": getattr(self, "auto_request", None)})
        if args[:2] == ("pr", "merge"):
            if args[-2:] != ("--match-head-commit", self.prs[0]["headRefOid"]):
                raise AssertionError("Auto-merge must pin the observed head")
            self.auto_request = {"mergeMethod": "MERGE"}
            return "fixture merge request"
        raise AssertionError(args)

    def refs(self):
        return self.real_git(self.origin, "show-ref")

    def assert_pristine(self):
        self.assertEqual(self.real_git(self.fork, "rev-parse", "HEAD"), self.base)
        self.assertEqual(self.real_git(self.fork, "status", "--porcelain"), "")
        self.assertEqual(self.real_git(self.fork, "worktree", "list", "--porcelain").count("worktree "), 1)

    def test_missing_sync_credential_retains_structured_report(self):
        path = self.root / 'refusal.json'
        with patch.dict(os.environ, {'GH_TOKEN': ''}), contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaises(sync.SyncError):
                sync.synchronize(self.fork, report_path=path)
        report = json.loads(path.read_text())
        self.assertEqual(report['status'], 'CREDENTIAL_REFUSED')
        self.assertEqual(report['stage'], 'credential_preflight')
        self.assertEqual(report['remote_actions'], [])
        self.assertEqual(self.pushes, [])

    def test_integrated_source_with_stale_provenance_requires_review(self):
        self.real_git(self.fork, 'fetch', str(self.upstream), 'main')
        self.real_git(self.fork, 'merge', '--no-edit', '--no-ff', 'FETCH_HEAD')
        self.base = self.real_git(self.fork, 'rev-parse', 'HEAD')
        self.real_git(self.fork, 'push', 'origin', 'main')
        path = self.root / 'stale.json'
        with contextlib.redirect_stdout(io.StringIO()):
            sync.synchronize(self.fork, check_only=True, report_path=path)
        report = json.loads(path.read_text())
        self.assertEqual(report['status'], 'PROVENANCE_REVIEW_REQUIRED')
        self.assertTrue(report['review_required'])
        self.assertEqual(report['recorded_provenance']['tag'], 'v1.15.0')
        self.assertEqual(report['expected_provenance']['tag'], 'v1.16.0')
        self.assertEqual(self.pushes, [])
        self.assert_pristine()

    def test_incompatible_existing_auto_merge_refused_and_reported(self):
        self.auto_request = {'mergeMethod': 'SQUASH'}
        path = self.root / 'auto-refusal.json'
        with contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaisesRegex(sync.SyncError, 'merge method'):
                sync.synchronize(self.fork, report_path=path)
        report = json.loads(path.read_text())
        self.assertEqual(report['stage'], 'auto_merge')
        self.assertEqual(report['status'], 'AUTO_MERGE_REVIEW_REQUIRED')
        self.assertEqual(report['pr_number'], 17)
        self.assertFalse(any(args[:2] == ('pr', 'merge') for args in self.calls))
        self.assert_pristine()

    def test_success_report_binds_delivery_and_auto_merge_readback(self):
        path = self.root / 'delivery.json'
        with contextlib.redirect_stdout(io.StringIO()):
            sync.synchronize(self.fork, report_path=path)
        report = json.loads(path.read_text())
        self.assertEqual(report['status'], 'AUTO_MERGE_REQUEST_VERIFIED')
        self.assertEqual(report['pr_number'], 17)
        self.assertEqual(report['candidate'], self.prs[0]['headRefOid'])
        self.assertEqual(report['auto_merge_method'], 'MERGE')
        self.assertTrue(all(row['state'] == 'VERIFIED' for row in report['remote_actions']))
        self.assert_pristine()

    def test_missing_report_reservation_prevents_remote_mutation(self):
        path = self.root / 'existing.json'
        path.write_text('prior evidence')
        with self.assertRaises(FileExistsError):
            sync.synchronize(self.fork, report_path=path)
        self.assertEqual(path.read_text(), 'prior evidence')
        self.assertEqual(self.pushes, [])
        self.assertEqual(self.calls, [])

    def test_unverified_push_permission_refused_before_mirror(self):
        def denied(cwd, *args):
            data = self.gh(cwd, *args)
            if args == ('api', f'repos/{sync.REPO}'):
                value = json.loads(data)
                value['permissions'] = {'push': False}
                return json.dumps(value)
            return data
        path = self.root / 'denied.json'
        with patch.object(sync, 'gh', side_effect=denied), contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaisesRegex(sync.SyncError, 'push permission'):
                sync.synchronize(self.fork, report_path=path)
        self.assertEqual(json.loads(path.read_text())['credential_reason'], 'FORK_PUSH_PERMISSION_UNVERIFIED')
        self.assertEqual(self.pushes, [])

    def test_uncertain_remote_action_not_reported_as_success(self):
        path = self.root / 'uncertain.json'
        def interrupted(cwd, head, ref, *, mirror):
            self.push(cwd, head, ref, mirror=mirror)
            raise subprocess.TimeoutExpired(['fixture-token-not-for-report'], 1)
        with patch.object(sync, 'authenticated_push', side_effect=interrupted), contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaises(subprocess.TimeoutExpired):
                sync.synchronize(self.fork, report_path=path)
        report = json.loads(path.read_text())
        self.assertEqual(report['status'], 'REMOTE_OUTCOME_UNCERTAIN')
        self.assertEqual(report['remote_actions'][0]['state'], 'UNCERTAIN')
        self.assertEqual(len(self.pushes), 1)
        self.assertNotIn('fixture-token-not-for-report', path.read_text())

    def test_auto_merge_lost_response_reconciled_without_replay(self):
        path = self.root / 'reconciled.json'
        def interrupted(cwd, *args):
            value = self.gh(cwd, *args)
            if args[:2] == ('pr', 'merge'):
                raise subprocess.TimeoutExpired(['fixture'], 1)
            return value
        with patch.object(sync, 'gh', side_effect=interrupted), contextlib.redirect_stdout(io.StringIO()):
            sync.synchronize(self.fork, report_path=path)
        self.assertEqual(json.loads(path.read_text())['status'], 'AUTO_MERGE_REQUEST_VERIFIED')
        self.assertEqual(sum(a[:2] == ('pr', 'merge') for a in self.calls), 1)

    def test_auto_merge_request_without_readback_stays_uncertain(self):
        path = self.root / 'missing-readback.json'
        def not_accepted(cwd, *args):
            value = self.gh(cwd, *args)
            if args[:2] == ('pr', 'merge'):
                self.auto_request = None
            return value
        with patch.object(sync, 'gh', side_effect=not_accepted), contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaisesRegex(sync.SyncError, 'not observed'):
                sync.synchronize(self.fork, report_path=path)
        report = json.loads(path.read_text())
        self.assertEqual(report['status'], 'REMOTE_OUTCOME_UNCERTAIN')
        self.assertEqual(report['remote_actions'][-1]['state'], 'UNCERTAIN')
        self.assertEqual(sum(a[:2] == ('pr', 'merge') for a in self.calls), 1)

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

    def test_readonly_noop_writes_identity_bound_report(self):
        # Move the local stable release back to the exact recorded provenance.
        prior = json.loads((self.fork / sync.PROVENANCE).read_text())
        self.real_git(self.upstream, "tag", "-f", "v1.16.0", prior["commit"])
        prior["tag"] = "v1.16.0"
        self.base = self.commit(self.fork, sync.PROVENANCE, json.dumps(prior))
        self.real_git(self.fork, "push", "origin", "main")
        path = self.root / "review.json"
        before = self.refs()
        with contextlib.redirect_stdout(io.StringIO()) as output:
            sync.synchronize(self.fork, check_only=True, report_path=path)
        row = json.loads(path.read_text())
        self.assertEqual(json.loads(output.getvalue()), row)
        self.assertEqual(row["status"], "ALREADY_SYNCHRONIZED")
        self.assertEqual(row["tree"], row["base_tree"])
        self.assertEqual(self.refs(), before)
        self.assert_pristine()

    def test_clean_unknown_path_never_publishes_candidate(self):
        self.upstream_commit = self.commit(self.upstream, "unknown-new-file.txt", "unknown")
        self.real_git(self.upstream, "tag", "-f", "v1.16.0")
        path = self.root / "review.json"
        with contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaisesRegex(sync.SyncError, "owner review"):
                sync.synchronize(self.fork, report_path=path)
        row = json.loads(path.read_text())
        self.assertEqual(row["status"], "REVIEW_REQUIRED")
        self.assertTrue(row["tree"])
        self.assertFalse(row["conflicts"])
        self.assertEqual([(ref, mirror) for _, ref, mirror in self.pushes], [(sync.MIRROR_REF, True)])
        self.assertFalse(any(args[0] == "pr" for args in self.calls))
        self.assert_pristine()

    def test_unsafe_git_metadata_is_classified_without_candidate_worktree(self):
        self.upstream_commit = self.commit(self.upstream, ".gitattributes", "*.txt merge=ours")
        self.real_git(self.upstream, "tag", "-f", "v1.16.0")
        path = self.root / "review.json"
        before = self.refs()
        with contextlib.redirect_stdout(io.StringIO()):
            sync.synchronize(self.fork, check_only=True, report_path=path)
        row = json.loads(path.read_text())
        self.assertEqual(row["status"], "REVIEW_REQUIRED")
        self.assertTrue(row["unsafe_checkout"])
        self.assertIsNone(row["tree"])
        self.assertFalse(any(args[:2] == ("worktree", "add") for args in self.git_calls))
        self.assertEqual(self.refs(), before)
        self.assert_pristine()

    def test_unsafe_push_destination_refused_before_any_write(self):
        original = self.git
        def redirected(cwd, *args):
            if args == ("remote", "get-url", "--push", "--all", "origin"):
                return "https://github.com/other/fork.git"
            return original(cwd, *args)
        with patch.object(sync, "git", side_effect=redirected):
            with self.assertRaisesRegex(sync.SyncError, "origin"):
                sync.synchronize(self.fork)
        self.assertFalse(any(args[0] == "push" for args in self.git_calls))
        self.assertEqual(self.prs, [])

    def test_missing_mirror_token_refused_before_any_write(self):
        with patch.dict(os.environ, {"INSTADMX_MIRROR_TOKEN": ""}):
            with self.assertRaisesRegex(sync.SyncError, "mirror token"):
                sync.synchronize(self.fork)
        self.assertFalse(any(args[0] == "push" for args in self.git_calls))
        self.assertEqual(self.prs, [])

    def test_provenance_symlink_never_writes_outside_checkout(self):
        # Exercise prepare_merge independently of the stricter committed-base
        # provenance check, with a source that introduces the unsafe path.
        outside = self.root / "outside.json"
        outside.write_text("untouched")
        unsafe = self.root / "unsafe"
        self.real_git(self.root, "clone", "-q", str(self.upstream), str(unsafe))
        self.author(unsafe)
        base = self.real_git(unsafe, "rev-parse", "HEAD")
        self.real_git(unsafe, "checkout", "-qb", "incoming")
        path = unsafe / sync.PROVENANCE
        path.parent.mkdir(parents=True)
        path.symlink_to(outside)
        self.real_git(unsafe, "add", "--", sync.PROVENANCE)
        self.real_git(unsafe, "commit", "-qm", "unsafe provenance")
        incoming = self.real_git(unsafe, "rev-parse", "HEAD")
        self.real_git(unsafe, "checkout", "-q", "main")
        fork_base = self.commit(unsafe, "fork-only", "fork")
        with self.assertRaisesRegex(sync.SyncError, "provenance"):
            sync.prepare_merge(unsafe, fork_base, incoming, "v1.17.0")
        self.assertEqual(outside.read_text(), "untouched")
        self.assertEqual(self.real_git(unsafe, "rev-parse", "HEAD"), fork_base)
        self.assertEqual(self.real_git(unsafe, "status", "--porcelain"), "")

    def test_non_main_dispatch_refused(self):
        with patch.dict(os.environ, {"GITHUB_REF": "refs/heads/upstream-mirror"}):
            with self.assertRaisesRegex(sync.SyncError, "main"):
                sync.synchronize(self.fork)
        self.assertEqual(self.prs, [])
        self.assertFalse(any(args[0] == "push" for args in self.git_calls))

    def test_retagged_current_release_refused(self):
        self.real_git(self.upstream, "tag", "v1.15.0", self.upstream_commit)
        def retagged(cwd, *args):
            if args == ("api", f"repos/{sync.UPSTREAM}/releases/latest"):
                return json.dumps({"tag_name": "v1.15.0", "draft": False, "prerelease": False})
            return self.gh(cwd, *args)
        with patch.object(sync, "gh", side_effect=retagged):
            with self.assertRaisesRegex(sync.SyncError, "retagged"):
                sync.synchronize(self.fork)
        self.assertEqual(self.pushes, [])

    def test_older_release_refused(self):
        self.real_git(self.upstream, "tag", "v1.14.0", self.upstream_commit)
        def older(cwd, *args):
            if args == ("api", f"repos/{sync.UPSTREAM}/releases/latest"):
                return json.dumps({"tag_name": "v1.14.0", "draft": False, "prerelease": False})
            return self.gh(cwd, *args)
        with patch.object(sync, "gh", side_effect=older):
            with self.assertRaisesRegex(sync.SyncError, "older"):
                sync.synchronize(self.fork)
        self.assertEqual(self.pushes, [])

    def test_upstream_url_rewrite_refused(self):
        original = self.git
        def redirected(cwd, *args):
            if args[:2] == ("ls-remote", "--get-url"):
                return "https://github.com/other/upstream.git"
            return original(cwd, *args)
        with patch.object(sync, "git", side_effect=redirected):
            with self.assertRaisesRegex(sync.SyncError, "upstream URL"):
                sync.synchronize(self.fork)
        self.assertEqual(self.pushes, [])

    def test_mirror_divergence_refused_without_force(self):
        self.real_git(self.fork, "push", "origin", self.base + ":" + sync.MIRROR_REF)
        before = self.refs()
        with self.assertRaisesRegex(sync.SyncError, "rewritten"):
            sync.synchronize(self.fork)
        self.assertEqual(self.refs(), before)
        self.assertEqual(self.pushes, [])
        self.assert_pristine()

    def test_main_advance_after_mirror_prevents_candidate_publication(self):
        def move_main(cwd, head, ref, *, mirror):
            self.push(cwd, head, ref, mirror=mirror)
            if mirror:
                self.real_git(self.origin, "update-ref", "refs/heads/main", head)
        with patch.object(sync, "authenticated_push", side_effect=move_main):
            with self.assertRaisesRegex(sync.SyncError, "main moved"):
                sync.synchronize(self.fork)
        self.assertEqual([(ref, mirror) for _, ref, mirror in self.pushes], [(sync.MIRROR_REF, True)])
        self.assertEqual(self.prs, [])
        self.assert_pristine()

    def test_candidate_branch_drift_prevents_pr_creation(self):
        def drift(cwd, head, ref, *, mirror):
            self.push(cwd, head, ref, mirror=mirror)
            if not mirror:
                self.real_git(self.origin, "update-ref", ref, self.base)
        with patch.object(sync, "authenticated_push", side_effect=drift):
            with self.assertRaisesRegex(sync.SyncError, "Candidate branch changed"):
                sync.synchronize(self.fork)
        self.assertEqual(self.prs, [])
        self.assert_pristine()

    def test_foreign_head_repository_cannot_auto_merge(self):
        def foreign(cwd, *args):
            response = self.gh(cwd, *args)
            if args == ("api", f"repos/{sync.REPO}/pulls/17"):
                pr = json.loads(response)
                pr["head"]["repo"]["id"] = 999
                return json.dumps(pr)
            return response
        with patch.object(sync, "gh", side_effect=foreign):
            with self.assertRaisesRegex(sync.SyncError, "PR identity changed"):
                sync.synchronize(self.fork)
        self.assertFalse(any(args[:2] == ("pr", "merge") for args in self.calls))
        self.assert_pristine()

    def test_workflow_changes_require_review_and_no_candidate_publication(self):
        path = self.upstream / ".github/workflows/new.yml"
        path.parent.mkdir(parents=True)
        self.upstream_commit = self.commit(self.upstream, ".github/workflows/new.yml", "name: Example")
        self.real_git(self.upstream, "tag", "-f", "v1.16.0")
        before = self.refs()
        with contextlib.redirect_stdout(io.StringIO()) as output:
            sync.synchronize(self.fork, check_only=True)
        self.assertEqual(json.loads(output.getvalue())["status"], "REVIEW_REQUIRED")
        self.assertEqual(self.refs(), before)
        with self.assertRaisesRegex(sync.SyncError, "owner review"):
            sync.synchronize(self.fork)
        self.assertEqual([(ref, mirror) for _, ref, mirror in self.pushes], [(sync.MIRROR_REF, True)])
        self.assertEqual(self.prs, [])
        self.assert_pristine()

    def test_closed_pr_with_deleted_branch_is_not_recreated(self):
        with contextlib.redirect_stdout(io.StringIO()):
            sync.synchronize(self.fork)
        self.prs[0]["state"] = "CLOSED"
        self.real_git(self.origin, "update-ref", "-d", "refs/heads/" + self.pr_branch)
        self.calls.clear()
        self.pushes.clear()
        before = self.refs()
        with contextlib.redirect_stdout(io.StringIO()) as output:
            sync.synchronize(self.fork)
        self.assertIn("respecting its disposition", output.getvalue())
        self.assertEqual(self.refs(), before)
        self.assertEqual(self.pushes, [])
        self.assertEqual([args[1] for args in self.calls if args[0] == "pr"], ["list"])
        self.assert_pristine()

    def test_owner_draft_pr_is_not_auto_merged(self):
        self.draft = True
        with contextlib.redirect_stdout(io.StringIO()) as output:
            sync.synchronize(self.fork)
        self.assertIn("is a draft", output.getvalue())
        self.assertFalse(any(args[:2] == ("pr", "merge") for args in self.calls))
        self.assert_pristine()

    def test_new_pr_reconciled_before_protected_auto_merge_and_reused(self):
        with contextlib.redirect_stdout(io.StringIO()):
            sync.synchronize(self.fork)
        route = [args[1] for args in self.calls if args[0] == "pr"]
        self.assertEqual(route, ["list", "create", "list", "view", "merge", "view"])
        self.assertEqual([(ref, mirror) for _, ref, mirror in self.pushes], [(sync.MIRROR_REF, True), ("refs/heads/sync/v1.16.0-" + self.upstream_commit[:12] + "-" + self.base[:12], False)])
        head = self.prs[0]["headRefOid"]
        self.assertEqual(self.real_git(self.origin, "show", "-s", "--format=%P", head).split(), [self.base, self.upstream_commit])
        before = self.refs()
        self.calls.clear()
        self.pushes.clear()
        with contextlib.redirect_stdout(io.StringIO()):
            sync.synchronize(self.fork)
        self.assertEqual([args[1] for args in self.calls if args[0] == "pr"], ["list", "view"])
        self.assertEqual(self.refs(), before)
        self.assertEqual(self.pushes, [])
        self.assert_pristine()


class SyncTokenTests(unittest.TestCase):
    def test_push_auth_scope_and_readback(self):
        import base64
        head = "a" * 40
        with patch.dict(os.environ, {"GH_TOKEN": "candidate-fixture", "INSTADMX_MIRROR_TOKEN": "mirror-fixture"}), patch.object(sync, "verify_origin", return_value=sync.ORIGIN_URL), patch.object(sync, "run") as run, patch.object(sync, "remote_ref", return_value=head):
            for ref, mirror, expected in ((sync.MIRROR_REF, True, "mirror-fixture"), ("refs/heads/sync/v1.16.0-a-b", False, "candidate-fixture")):
                sync.authenticated_push(ROOT, head, ref, mirror=mirror)
                args = run.call_args.args
                env = run.call_args.kwargs["env"]
                self.assertEqual(args[-1], head + ":" + ref)
                self.assertIn("--no-follow-tags", args)
                self.assertNotIn("--force", args)
                self.assertNotIn(expected, str(args))
                self.assertEqual(env["GIT_CONFIG_KEY_1"], f"http.{sync.ORIGIN_URL}.extraHeader")
                self.assertEqual(env["GIT_CONFIG_VALUE_1"], "AUTHORIZATION: basic " + base64.b64encode(("x-access-token:" + expected).encode()).decode())
            with patch.object(sync, "remote_ref", return_value="b" * 40), self.assertRaisesRegex(sync.SyncError, "readback"):
                sync.authenticated_push(ROOT, head, sync.MIRROR_REF, mirror=True)
            with self.assertRaisesRegex(sync.SyncError, "destination"):
                sync.authenticated_push(ROOT, head, sync.MAIN_REF, mirror=False)

    def test_git_children_do_not_receive_token_variables(self):
        with patch.dict(os.environ, {"GH_TOKEN": "candidate-fixture", "INSTADMX_MIRROR_TOKEN": "mirror-fixture", "GITHUB_TOKEN": "github-fixture"}), patch.object(sync.subprocess, "run", return_value=subprocess.CompletedProcess([], 0, "", "")) as run:
            sync.run(ROOT, "git", "status")
            args = run.call_args.args[0]
            self.assertIn("core.hooksPath=/dev/null", args)
            env = run.call_args.kwargs["env"]
            self.assertTrue({"GH_TOKEN", "INSTADMX_MIRROR_TOKEN", "GITHUB_TOKEN"}.isdisjoint(env))


class WorkflowTests(unittest.TestCase):
    def test_required_workflow_keeps_old_gates_and_orders_new_ones(self):
        workflow = (ROOT / ".github/workflows/instadmx-ci.yml").read_text()
        self.assertIn("name: InstaDMX required CI", workflow)
        ordered = ("instadmx_compat.py source --ci", "instadmx_m18.py --verify-checkout --verify-equivalence", "scripts/instadmx_regressions.py", "go build ./...", "go vet ./...", "go test ./...", "Set up Android SDK", "build-android-aar.sh", "instadmx_compat.py bridge --receipt", ":app:testDebugUnitTest :app:assembleDebug :app:assembleDev :app:assembleDemo :app:assembleDebugAndroidTest", "instadmx_compat.py build", "actions/upload-artifact@v4")
        indexes = [workflow.index(item) for item in ordered]
        self.assertEqual(indexes, sorted(indexes))
        self.assertIn('--receipt "$RUNNER_TEMP/instadmx-bridge.json"', workflow)
        self.assertIn('--report "$RUNNER_TEMP/instadmx-ci-report.json"', workflow)
        self.assertIn("name: instadmx-ci-evidence", workflow)
        self.assertIn("fetch-depth: 0", workflow)
        self.assertIn("persist-credentials: false", workflow)

    def test_check_only_dispatch_has_no_dedicated_write_token(self):
        workflow = (ROOT / ".github/workflows/instadmx-sync.yml").read_text()
        regular, rehearsal = workflow.split("  compatibility:\n", 1)
        self.assertIn("default: true", regular)
        self.assertIn("github.event_name == 'schedule' || !inputs.check_only", regular)
        self.assertIn("GH_TOKEN: ${{ github.token }}", rehearsal)
        self.assertIn("INSTADMX_MIRROR_TOKEN: ${{ secrets.INSTADMX_MIRROR_WRITE_TOKEN || github.token }}", regular)
        self.assertIn("GH_TOKEN: ${{ secrets.INSTADMX_SYNC_TOKEN }}", regular)
        self.assertEqual(workflow.count("secrets.INSTADMX_MIRROR_WRITE_TOKEN"), 1)
        self.assertIn("contents: write", regular)
        self.assertIn("github.ref == 'refs/heads/main'", regular)
        self.assertIn("github.ref == 'refs/heads/main'", rehearsal)
        self.assertNotIn("INSTADMX_MIRROR_TOKEN", rehearsal)
        self.assertNotIn("token: ${{ secrets.INSTADMX_SYNC_TOKEN }}", regular)
        self.assertIn("persist-credentials: false", regular)
        self.assertIn("--check-only", rehearsal)
        self.assertNotIn("INSTADMX_SYNC_TOKEN", rehearsal)
        self.assertIn("persist-credentials: false", rehearsal)
