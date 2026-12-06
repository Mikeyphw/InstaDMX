"""Guard the hosted Android memory policy and unchanged build-task roster."""
import json
import shlex
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


class HostedGradleTests(unittest.TestCase):
    def test_all_hosted_android_build_routes_keep_tasks_and_bound_memory(self):
        full = [":app:testDebugUnitTest", ":app:assembleDebug", ":app:assembleDev",
                ":app:assembleDemo", ":app:assembleDebugAndroidTest"]
        release = [":app:testDebugUnitTest", ":app:assembleDebugAndroidTest"]
        for name, tasks in (("instadmx-ci.yml", full), ("instadmx-main-compat.yml", full),
                            ("release.yml", release)):
            with self.subTest(workflow=name):
                workflow = (ROOT / ".github/workflows" / name).read_text()
                commands = [line.strip().removeprefix("run: ")
                            for line in workflow.splitlines()
                            if line.strip().startswith("run: ./gradlew ")]
                self.assertEqual(len(commands), 1)
                expected = ["./gradlew", "--no-daemon", "--no-parallel", "--max-workers=1",
                            "-Dorg.gradle.jvmargs=-Xmx6144m -Dfile.encoding=UTF-8",
                            "-Pkotlin.daemon.jvmargs=-Xmx2048m", *tasks]
                self.assertEqual(shlex.split(commands[0]), expected)
                # Execute only the real workflow shell line, with a private argv
                # recorder instead of Gradle. No Android build runs locally.
                with tempfile.TemporaryDirectory() as tmp:
                    stub = Path(tmp) / "gradlew"
                    stub.write_text('#!/bin/sh\nprintf \'%s\\n\' "$@"\n')
                    stub.chmod(0o700)
                    result = subprocess.run(["sh", "-c", commands[0]], cwd=tmp,
                                            capture_output=True, text=True, check=True, timeout=10)
                    self.assertEqual(result.stdout.splitlines(), expected[1:])
        # Preserve upstream developer defaults and actual build configuration.
        self.assertIn("org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8",
                      (ROOT / "gradle.properties").read_text())
        build = (ROOT / "app/build.gradle.kts").read_text()
        self.assertIn('create("dev")', build)
        self.assertGreaterEqual(build.count("enable = true"), 2)

    def test_hosted_workflow_permissions_and_sync_ownership_are_preserved(self):
        for name in ("instadmx-ci.yml", "instadmx-main-compat.yml"):
            self.assertIn("contents: read", (ROOT / ".github/workflows" / name).read_text())
        policy = json.loads((ROOT / "config/instadmx-assets/instadmx-sync-ownership.json").read_text())
        # CI/release policy is fork-protected, never copied from upstream.
        self.assertIn(".github/", policy["protected_prefixes"])


if __name__ == "__main__":
    unittest.main()
