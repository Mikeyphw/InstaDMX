"""Owner-only mirror creation from the reviewed stable ancestor."""
import contextlib
import io
import json
import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from tests.test_compatibility import ROOT, isolate_git, sync


class MirrorSeedTests(unittest.TestCase):
    def setUp(self):
        isolate_git(self)
        t = tempfile.TemporaryDirectory()
        self.addCleanup(t.cleanup)
        self.root = Path(t.name)
        self.base = "c" * 40
        self.report = self.root / "seed.json"
        self.env = {key: value for key, value in os.environ.items() if key not in ("GH_TOKEN", "GITHUB_TOKEN", "INSTADMX_MIRROR_TOKEN", "GH_ENTERPRISE_TOKEN", "GITHUB_ACTIONS", "GITHUB_REPOSITORY")}
        self.ref = sync.MIRROR_REF
        self.seed = "0b0234eb4745afe7614d478a62a1016050fdea21"
        self.tree = "fc279a14477b9c8379bf68d3092adece8b2d1434"
        self.workflow = "100644 blob 8ad1d9584c7454444aa2471a6d8ae27b2e8961f3\t.github/workflows/release.yml"
        self.remote = {sync.MAIN_REF: self.base, self.ref: None}
        self.writes = []
        self.owner = "Mikeyphw"
        self.permission = True
        self.ancestry = True
        self.ambiguous = False
        self.fail_create = False
        self.provenance = {"repository": sync.UPSTREAM, "tag": "v1.16.0", "commit": self.seed, "tree": self.tree}
        for p in (patch.dict(os.environ, self.env, clear=True), patch.object(sync, "git_execution_preflight"), patch.object(sync, "graph_check"), patch.object(sync, "verify_origin"), patch.object(sync, "remote_ref", side_effect=lambda cwd, ref: self.remote[ref]), patch.object(sync, "gh", side_effect=self.gh), patch.object(sync, "git", side_effect=self.git), patch.object(sync, "ancestor", side_effect=lambda *a: self.ancestry), patch.object(sync, "recorded_provenance", side_effect=lambda *a: self.provenance)):
            p.start()
            self.addCleanup(p.stop)

    def gh(self, cwd, *args):
        if args == ("api", "user"):
            return json.dumps({"login": self.owner})
        if args == ("api", f"repos/{sync.REPO}"):
            return json.dumps({"id": sync.FORK_ID, "parent": {"id": sync.UPSTREAM_ID}, "default_branch": "main", "permissions": {"push": self.permission}})
        if args[:3] == ("api", "--method", "POST"):
            self.writes.append(args)
            if not self.fail_create:
                self.remote[self.ref] = self.seed
            if self.ambiguous or self.fail_create:
                raise sync.SyncError("controlled transport failure")
            return "{}"
        raise AssertionError(args)

    def git(self, cwd, *args):
        if args == ("rev-parse", self.seed + "^{tree}"):
            return self.tree
        if args == ("ls-tree", "-r", self.seed, "--", ".github/workflows", ".github/actions"):
            return self.workflow
        raise AssertionError(args)

    def call(self):
        with contextlib.redirect_stdout(io.StringIO()):
            sync.seed_mirror(ROOT, report_path=self.report)
        return json.loads(self.report.read_text())

    def test_exact_seed_create_and_repeat_no_write(self):
        report = self.call()
        self.assertEqual(report["status"], "MIRROR_SEED_VERIFIED")
        self.assertEqual(report["remote_actions"][0]["state"], "VERIFIED")
        self.assertEqual(self.writes, [("api", "--method", "POST", "repos/Mikeyphw/InstaDMX/git/refs", "-f", "ref=refs/heads/upstream-mirror", "-f", f"sha={self.seed}")])
        self.report = self.root / "repeat.json"
        self.assertEqual(self.call()["status"], "MIRROR_SEED_ALREADY_PRESENT")
        self.assertEqual(len(self.writes), 1)

    def test_nonowner_or_missing_push_refused(self):
        for owner, permission in [("Other", True), ("Mikeyphw", False)]:
            self.owner, self.permission = owner, permission
            self.report = self.root / f"{owner}.json"
            with self.assertRaises(sync.SyncError):
                self.call()
        self.assertEqual(self.writes, [])

    def test_hosted_or_token_override_refused(self):
        for key in ("GITHUB_ACTIONS", "GITHUB_REPOSITORY", "GH_TOKEN", "GITHUB_TOKEN", "INSTADMX_MIRROR_TOKEN", "GH_ENTERPRISE_TOKEN"):
            self.report = self.root / f"{key}.json"
            with patch.dict(os.environ, {key: "fixture"}), self.assertRaises(sync.SyncError):
                self.call()
        self.assertEqual(self.writes, [])

    def test_changed_workflow_inventory_refused(self):
        self.workflow += "\n100644 blob " + "a" * 40 + "\t.github/workflows/other.yml"
        with self.assertRaises(sync.SyncError):
            self.call()
        self.assertEqual(self.writes, [])

    def test_provenance_or_ancestry_mismatch_refused(self):
        self.provenance = dict(self.provenance, tag="v1.18.0")
        with self.assertRaises(sync.SyncError):
            self.call()
        self.provenance["tag"] = "v1.16.0"
        self.ancestry = False
        self.report = self.root / "ancestry.json"
        with self.assertRaises(sync.SyncError):
            self.call()
        self.assertEqual(self.writes, [])

    def test_existing_other_ref_is_never_changed(self):
        self.remote[self.ref] = "d" * 40
        with self.assertRaises(sync.SyncError):
            self.call()
        self.assertEqual(self.writes, [])
        self.assertEqual(self.remote[self.ref], "d" * 40)

    def test_accepted_lost_response_is_reconciled(self):
        self.ambiguous = True
        self.assertEqual(self.call()["status"], "MIRROR_SEED_VERIFIED")
        self.assertEqual(len(self.writes), 1)

    def test_unaccepted_response_stays_uncertain(self):
        self.fail_create = True
        with self.assertRaises(sync.SyncError):
            self.call()
        self.assertEqual(len(self.writes), 1)
        self.assertEqual(json.loads(self.report.read_text())["status"], "REMOTE_OUTCOME_UNCERTAIN")

    def test_owner_mode_cli_is_explicit(self):
        with patch.object(sync, "seed_mirror") as seed, patch.object(sync, "synchronize") as synchronize, patch("sys.argv", ["instadmx_sync.py", "--seed-mirror", "--report", str(self.report)]):
            self.assertEqual(sync.main(), 0)
        seed.assert_called_once_with(ROOT, report_path=self.report)
        synchronize.assert_not_called()

    def test_seed_cli_cannot_mix_modes(self):
        with patch.object(sync, "seed_mirror") as seed, patch("sys.argv", ["instadmx_sync.py", "--seed-mirror", "--check-only", "--report", str(self.report)]), contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as caught:
            sync.main()
        self.assertEqual(caught.exception.code, 2)
        seed.assert_not_called()


if __name__ == "__main__":
    unittest.main()
