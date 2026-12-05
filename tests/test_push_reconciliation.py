"""Credential-safe Git push refusal and reconciliation at the synchronization seam."""
import contextlib
import io
import json
import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from tests.test_compatibility import ROOT, isolate_git, sync


class PushReconciliationTests(unittest.TestCase):
    def setUp(self):
        isolate_git(self)
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.head = "a" * 40
        self.prior = "b" * 40
        self.ref = sync.MIRROR_REF

    def failure(self, message, *, porcelain=True):
        stdout = f"!\t{self.head}:{self.ref}\t[remote rejected] ({message})\n" if porcelain else ""
        return subprocess.CompletedProcess([], 1, stdout, message)

    def publish(self, error, observed, *, before=None):
        path = self.root / "report.json"
        report = {"stage": "mirror_reconciliation", "status": "IN_PROGRESS", "complete": False,
                  "publication_authorized": False, "remote_actions": []}
        with contextlib.redirect_stdout(io.StringIO()), patch.object(sync, "authenticated_push", side_effect=error) as push, patch.object(sync, "remote_ref", side_effect=observed) as read:
            with sync.ReviewReceipt(path, report) as receipt:
                sync.publish_ref(ROOT, receipt, self.head, self.ref, mirror=True, before=before)
            self.assertEqual(push.call_count, 1)
            self.assertEqual(read.call_count, 1)
        return json.loads(path.read_text())

    def test_scope_refusal_exposes_only_fixed_code(self):
        secret = "ghp_fixture_secret_NEVER_RETAIN"
        message = "refusing to allow a GitHub App to create or update workflow `.github/workflows/x.yml` without `workflows` permission " + secret
        # Porcelain may put the provider rejection in stdout rather than stderr.
        failure = self.failure(message)
        failure.stderr = "error: failed to push some refs"
        with patch.object(sync.subprocess, "run", return_value=failure), self.assertRaises(sync.PushFailure) as caught:
            sync.run(ROOT, "git", "push", "--porcelain", "origin", f"{self.head}:{self.ref}")
        err = caught.exception
        self.assertEqual(err.reason, "WORKFLOW_PERMISSION_REQUIRED")
        self.assertTrue(err.rejected)
        self.assertNotIn(secret, str(err))
        with self.assertRaises(sync.SyncError):
            self.publish(err, [None])
        report = json.loads((self.root / "report.json").read_text())
        self.assertEqual(report["status"], "MIRROR_PUSH_REJECTED")
        self.assertEqual(report["remote_actions"][0]["state"], "REJECTED")
        self.assertEqual(report["remote_actions"][0]["reason"], "WORKFLOW_PERMISSION_REQUIRED")
        self.assertNotIn(secret, (self.root / "report.json").read_text())

    def test_lost_response_readback_matches_exact_head(self):
        report = self.publish(sync.PushFailure("TRANSPORT_TIMEOUT", 124, rejected=False), [self.head])
        action = report["remote_actions"][0]
        self.assertEqual(action["state"], "VERIFIED")
        self.assertEqual(action["readback"], "MATCHED_AFTER_FAILURE")

    def test_unconfirmed_timeout_does_not_become_rejection(self):
        with self.assertRaises(sync.SyncError):
            self.publish(sync.PushFailure("TRANSPORT_TIMEOUT", 124, rejected=False), [None])
        report = json.loads((self.root / "report.json").read_text())
        self.assertEqual(report["status"], "REMOTE_OUTCOME_UNCERTAIN")
        self.assertEqual(report["remote_actions"][0]["state"], "UNCERTAIN")

    def test_readback_transport_failure_stays_uncertain(self):
        with self.assertRaises(sync.SyncError):
            self.publish(sync.PushFailure("REMOTE_REJECTED", 1, rejected=True), [sync.SyncError("readback failed")])
        report = json.loads((self.root / "report.json").read_text())
        self.assertEqual(report["status"], "REMOTE_OUTCOME_UNCERTAIN")
        self.assertEqual(report["remote_actions"][0]["readback"], "UNAVAILABLE")

    def test_other_remote_head_is_not_a_rejection_or_success(self):
        with self.assertRaises(sync.SyncError):
            self.publish(sync.PushFailure("REMOTE_REJECTED", 1, rejected=True), ["c" * 40], before=self.prior)
        action = json.loads((self.root / "report.json").read_text())["remote_actions"][0]
        self.assertEqual(action["state"], "UNCERTAIN")
        self.assertEqual(action["readback"], "DIFFERENT")

    def test_unknown_error_has_no_raw_provider_text(self):
        with patch.object(sync.subprocess, "run", return_value=self.failure("arbitrary secret text", porcelain=False)), self.assertRaises(sync.PushFailure) as caught:
            sync.run(ROOT, "git", "push", "--porcelain", "origin", f"{self.head}:{self.ref}")
        self.assertEqual(caught.exception.reason, "UNCLASSIFIED_PUSH_FAILURE")
        self.assertFalse(caught.exception.rejected)
        self.assertNotIn("secret", str(caught.exception))

    def test_git_timeout_is_converted_without_retaining_argv(self):
        with patch.object(sync.subprocess, "run", side_effect=subprocess.TimeoutExpired(["secret-argv"], 120)), self.assertRaises(sync.PushFailure) as caught:
            sync.run(ROOT, "git", "push", "--porcelain", "origin", f"{self.head}:{self.ref}")
        self.assertEqual(caught.exception.reason, "TRANSPORT_TIMEOUT")
        self.assertFalse(caught.exception.rejected)
        self.assertNotIn("secret-argv", str(caught.exception))

    def test_trace_environment_is_not_forwarded_with_auth(self):
        with patch.dict(os.environ, {"GIT_TRACE_CURL": "/tmp/trace", "GIT_TRACE2_ENV_VARS": "GIT_CONFIG_VALUE_1", "GIT_CURL_VERBOSE": "1"}), patch.object(sync.subprocess, "run", return_value=subprocess.CompletedProcess([], 0, "", "")) as run:
            sync.run(ROOT, "git", "push", "--porcelain", "origin", f"{self.head}:{self.ref}")
        env = run.call_args.kwargs["env"]
        self.assertFalse(any(key.startswith("GIT_TRACE") or key == "GIT_CURL_VERBOSE" for key in env))

    def test_real_git_nonfastforward_is_classified(self):
        bare = self.root / "bare"
        local = self.root / "local"
        def git(cwd, *args):
            return subprocess.check_output(["git", *args], cwd=cwd, stderr=subprocess.PIPE, text=True).strip()
        git(self.root, "init", "--bare", str(bare))
        git(self.root, "init", str(local))
        git(local, "config", "user.name", "Fixture")
        git(local, "config", "user.email", "fixture@example.invalid")
        git(local, "commit", "--allow-empty", "-m", "first")
        first = git(local, "rev-parse", "HEAD")
        git(local, "commit", "--allow-empty", "-m", "second")
        second = git(local, "rev-parse", "HEAD")
        git(local, "remote", "add", "origin", str(bare))
        git(local, "push", "origin", f"{second}:{self.ref}")
        with self.assertRaises(sync.PushFailure) as caught:
            sync.run(local, "git", "push", "--porcelain", "origin", f"{first}:{self.ref}")
        self.assertEqual(caught.exception.reason, "NON_FAST_FORWARD")
        self.assertTrue(caught.exception.rejected)
        self.assertEqual(sync.remote_ref(local, self.ref), second)


if __name__ == "__main__":
    unittest.main()
