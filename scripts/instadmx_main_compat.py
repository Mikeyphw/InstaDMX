#!/usr/bin/env python3
"""Read-only upstream-main compatibility; never publish or update stable provenance.

The only optional checkout is an independently verified eligible tree on a
read-only hosted runner. Local rehearsal writes Git objects, never refs,
index, checkout contents, or upstream provenance.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import sys

import instadmx_sync as sync

UPSTREAM_URL = f"https://github.com/{sync.UPSTREAM}.git"
SCHEMA = "instadmx.main-compatibility.v1"
REVIEW_FIELDS = ("base", "upstream", "tree", "fingerprint")
REVIEW_OWNER = "Mikeyphw"
# Never execute a reviewed replacement for the evidence/control plane itself.
REVIEW_CONTROL_PATHS = {sync.PROVENANCE, sync.OWNERSHIP,
                        "scripts/instadmx_main_compat.py", "scripts/instadmx_sync.py",
                        "scripts/instadmx_compat.py", "scripts/instadmx_release.py"}


def digest_report(report):
    return hashlib.sha256(json.dumps(report, sort_keys=True, separators=(",", ":"),
                                     ensure_ascii=True).encode("ascii")).hexdigest()


def review_binding(report):
    blockers = []
    if report["stable_provenance_changed"]:
        blockers.append("STABLE_PROVENANCE_CHANGED")
    if report["missing_expected_paths"]:
        blockers.append("MISSING_EXPECTED_POSTIMAGE")
    for change in report["result_changes"]:
        path = change["path"]
        if (path in REVIEW_CONTROL_PATHS or path.startswith((".github/", "config/instadmx-assets/"))):
            blockers.append("CONTROL_PATH:" + path)
        if (change["old_mode"] not in ("000000", "100644") or
                change["new_mode"] not in ("000000", "100644") or
                change["status"] == "T" or path.rsplit("/", 1)[-1] in (".gitattributes", ".gitmodules")):
            blockers.append("UNSAFE_POSTIMAGE:" + path)
    binding = {"base": report["base"], "upstream": report["upstream"], "tree": report["tree"],
               "eligible": not blockers, "blockers": sorted(set(blockers))}
    # Hash the entire deterministic review, including policy and exact path deltas.
    binding["fingerprint"] = digest_report(dict(report, review_binding=binding))
    return binding


def review_request(env):
    fields = {key: env.get("REVIEW_" + key.upper(), "") for key in REVIEW_FIELDS}
    if not any(fields.values()):
        return None
    if (env.get("GITHUB_EVENT_NAME") != "workflow_dispatch" or
            env.get("GITHUB_ACTOR") != REVIEW_OWNER or env.get("GITHUB_TRIGGERING_ACTOR") != REVIEW_OWNER or
            env.get("GITHUB_REPOSITORY") != sync.REPO or env.get("GITHUB_REF") != sync.MAIN_REF):
        raise sync.SyncError("Reviewed builds require owner manual dispatch on fork main", status="REVIEW_APPROVAL_REFUSED")
    if (not all(sync.SHA.fullmatch(fields[key]) for key in REVIEW_FIELDS[:-1]) or
            not re.fullmatch(r"[0-9a-f]{64}", fields["fingerprint"])):
        raise sync.SyncError("Incomplete or invalid review binding", status="REVIEW_APPROVAL_REFUSED")
    return dict(fields, actor=REVIEW_OWNER, scope="experimental-build-only")


def approve_review(report, approval):
    binding = report.get("review_binding", {})
    if (report.get("status") != "CLEAN_REVIEW_REQUIRED" or report.get("unsafe_checkout") is not False or
            report.get("conflicts") != [] or report.get("stable_provenance_changed") is not False or
            binding.get("eligible") is not True or binding.get("blockers") != [] or
            approval != dict({key: binding.get(key) for key in REVIEW_FIELDS},
                             actor=REVIEW_OWNER, scope="experimental-build-only")):
        raise sync.SyncError("Review binding differs or candidate is ineligible", status="REVIEW_APPROVAL_REFUSED")
    return dict(report, status="BUILD_ELIGIBLE", build_eligible=True, review_required=False,
                review_approval=dict(approval), review_required_before_approval=True)



def require(ok, reason):
    if not ok:
        raise sync.SyncError(reason)


def verify_local(cwd, base, upstream):
    require(all(isinstance(x, str) and sync.SHA.fullmatch(x) for x in (base, upstream)), "Invalid exact commit identity")
    sync.git_execution_preflight(cwd)
    sync.graph_check(cwd)
    require(sync.git(cwd, "rev-parse", "HEAD") == base and not sync.git(cwd, "status", "--porcelain"), "Rehearsal requires exact clean base")
    for commit in (base, upstream):
        require(sync.git(cwd, "cat-file", "-t", commit) == "commit", "Expected commit object")
    prior = sync.recorded_provenance(cwd, base)
    require(sync.ancestor(cwd, prior["commit"], upstream), "Upstream main rewrote stable ancestry")
    return prior


def merge_tree(cwd, base, upstream):
    result = sync.run(cwd, "git", "merge-tree", "--write-tree", "--messages", "-z", base, upstream, allowed=(0, 1), binary=True)
    parts = result.stdout.split(b"\0")
    tree = parts[0].decode("ascii")
    require(sync.SHA.fullmatch(tree) and sync.git(cwd, "cat-file", "-t", tree) == "tree", "Invalid merge-tree output")
    # Git emits one NUL-delimited index record per conflicted stage, then an
    # empty separator and informational messages. Do not parse human messages.
    conflicts = {}
    for record in parts[1:]:
        if not record:
            break
        match = re.fullmatch(rb"([0-7]{6}) ([0-9a-f]{40}) ([123])\t(.+)", record, re.DOTALL)
        require(match is not None, "Unexpected merge-tree conflict record")
        mode, blob, stage, raw_path = match.groups()
        path = raw_path.decode("utf-8")
        require(sync.safe_policy_path(path), "Unsafe conflict path")
        row = conflicts.setdefault(path, {})
        require(stage.decode() not in row, "Duplicate conflict stage")
        row[stage.decode()] = {"mode": mode.decode(), "blob": blob.decode()}
    require(bool(conflicts) == (result.returncode == 1), "Merge-tree status/index disagreement")
    return tree, [{"path": path, "stages": stages} for path, stages in sorted(conflicts.items())]


def rehearse(cwd, base, upstream):
    prior = verify_local(cwd, base, upstream)
    report = sync.ownership_delta(cwd, base, upstream, prior["commit"], prior["tag"])
    # The stable tag is evidence of the fork baseline, never a label for main.
    report["stable_tag"] = report.pop("tag")
    report.update(schema=SCHEMA, mode="upstream-main", publication_authorized=False,
                  stable_provenance=prior, candidate=None, build_eligible=False)
    if sync.ancestor(cwd, upstream, base):
        report.update(status="ALREADY_INTEGRATED", tree=report["base_tree"])
        return report
    if report["unsafe_checkout"]:
        report.update(status="UNSAFE_REVIEW_REQUIRED")
        return report
    tree, conflicts = merge_tree(cwd, base, upstream)
    if conflicts:
        owners = {row["path"]: row["owner"] for row in report["paths"]}
        report.update(status="CONFLICT_REVIEW_REQUIRED", review_required=True,
                      conflicts=[dict(row, owner=owners.get(row["path"], "unknown")) for row in conflicts])
        # The conflicted result contains marker blobs and is not a candidate.
        return report
    report["tree"] = tree
    paths = {row["path"]: row for row in report["paths"]}
    changes = sync.delta(cwd, base, tree)
    for path, actual in sorted(changes.items()):
        row = paths.get(path, {})
        expected = row.get("upstream")
        matches = expected is not None and all(actual[k] == expected[k] for k in ("new_blob", "new_mode"))
        reason = None if matches and row.get("decision") == "UPSTREAM_ONLY" else "REVIEWED_OR_UNEXPECTED_POSTIMAGE"
        report["result_changes"].append(dict(actual, path=path, matches_upstream=matches, review_reason=reason))
        if reason:
            report["review_required"] = True
    report["missing_expected_paths"] = sorted(p for p, row in paths.items() if row["decision"] == "UPSTREAM_ONLY" and p not in changes)
    if report["missing_expected_paths"]:
        report["review_required"] = True
    # A protected provenance edit may be clean at the Git level but cannot
    # become a build candidate. Keep its review evidence rather than discard it.
    if sync.PROVENANCE in changes:
        report["review_required"] = True
        report["stable_provenance_changed"] = True
    else:
        report["stable_provenance_changed"] = False
    report["build_eligible"] = not report["review_required"]
    report["status"] = "BUILD_ELIGIBLE" if report["build_eligible"] else "CLEAN_REVIEW_REQUIRED"
    if report["review_required"]:
        report["review_binding"] = review_binding(report)
    return report


def remote_commit(cwd, repository):
    value = json.loads(sync.gh(cwd, "api", f"repos/{repository}/branches/main"))
    commit = value["commit"]["sha"]
    require(isinstance(commit, str) and sync.SHA.fullmatch(commit), "Invalid remote main identity")
    return commit


def hosted_pins(cwd):
    require(os.environ.get("GITHUB_REPOSITORY") == sync.REPO and os.environ.get("GITHUB_REF") == sync.MAIN_REF, "Exact read-only fork workflow required")
    if not os.environ.get("GH_TOKEN", "").strip():
        raise sync.SyncError("Missing read-only API token", status="CREDENTIAL_REFUSED")
    require(not os.environ.get("INSTADMX_MIRROR_TOKEN"), "Mirror credential refused in rehearsal")
    sync.git_execution_preflight(cwd)
    identity = json.loads(sync.gh(cwd, "api", f"repos/{sync.REPO}"))
    require(identity.get("id") == sync.FORK_ID and (identity.get("parent") or {}).get("id") == sync.UPSTREAM_ID and identity.get("default_branch") == "main", "Fork identity differs")
    upstream_identity = json.loads(sync.gh(cwd, "api", f"repos/{sync.UPSTREAM}"))
    require(upstream_identity.get("id") == sync.UPSTREAM_ID and upstream_identity.get("default_branch") == "main", "Upstream identity differs")
    sync.verify_origin(cwd)
    base = remote_commit(cwd, sync.REPO)
    require(os.environ.get("GITHUB_SHA") == base and sync.git(cwd, "rev-parse", "HEAD") == base, "Fork main moved; rerun from current main")
    upstream = remote_commit(cwd, sync.UPSTREAM)
    require(sync.git(cwd, "ls-remote", "--get-url", UPSTREAM_URL) == UPSTREAM_URL, "Unexpected upstream URL rewrite")
    # Fetch objects, not a branch, tag, mirror, or FETCH_HEAD update.
    sync.git(cwd, "fetch", "--no-tags", "--no-write-fetch-head", UPSTREAM_URL, sync.MAIN_REF)
    require(remote_commit(cwd, sync.UPSTREAM) == upstream and remote_commit(cwd, sync.REPO) == base, "Source moved during fetch")
    return base, upstream


def prepare_candidate(cwd, report, destination):
    require(report["build_eligible"] and report["status"] == "BUILD_ELIGIBLE" and not report["publication_authorized"], "Candidate build not eligible")
    base, upstream, tree = (report[k] for k in ("base", "upstream", "tree"))
    observed = rehearse(cwd, base, upstream)
    if "review_approval" in report:
        observed = approve_review(observed, report["review_approval"])
    require(observed == report, "Candidate report changed before checkout")
    destination = destination.absolute()
    require(not destination.exists() and not destination.is_symlink() and destination.parent.is_dir() and not any(p.is_symlink() for p in destination.parents) and not destination.is_relative_to(cwd.resolve()), "Unsafe candidate destination")
    # Use only the verified tree. This is a disposable commit object, not a ref.
    stamp = sync.git(cwd, "show", "-s", "--format=%cI", base)
    env = os.environ.copy()
    env.update(GIT_AUTHOR_NAME="InstaDMX Compatibility", GIT_AUTHOR_EMAIL="compat@users.noreply.github.com", GIT_COMMITTER_NAME="InstaDMX Compatibility", GIT_COMMITTER_EMAIL="compat@users.noreply.github.com", GIT_AUTHOR_DATE=stamp, GIT_COMMITTER_DATE=stamp)
    head = sync.run(cwd, "git", "commit-tree", tree, "-p", base, "-p", upstream, "-m", "Read-only upstream main rehearsal", env=env).stdout.strip()
    require(sync.SHA.fullmatch(head) and sync.git(cwd, "show", "-s", "--format=%P", head).split() == [base, upstream] and sync.git(cwd, "rev-parse", head + "^{tree}") == tree, "Candidate object differs")
    sync.git(cwd, "worktree", "add", "--detach", str(destination), head)
    try:
        require(sync.git(destination, "rev-parse", "HEAD") == head and not sync.git(destination, "status", "--porcelain"), "Candidate checkout differs")
    except Exception:
        sync.git(cwd, "worktree", "remove", str(destination))
        raise
    report["candidate"] = head


BUILD_STEPS = (
    ("source_check", "verification"), ("fork_regressions", "verification"),
    ("setup_jdk", "infrastructure"), ("setup_go", "infrastructure"),
    ("go_checks", "verification"), ("setup_android", "infrastructure"),
    ("install_android", "infrastructure"), ("setup_gradle", "infrastructure"),
    ("install_gomobile", "infrastructure"), ("build_bridge", "verification"),
    ("verify_bridge", "verification"), ("android_build", "verification"),
    ("verify_apk", "verification"),
)


def build_outcome(report, candidate, rehearsal, steps):
    """Classify observed hosted step results without conferring publication authority."""
    allowed = {"success", "failure", "cancelled", "skipped", ""}
    result = {"schema": "instadmx.main-build-outcome.v1", "publication_authorized": False,
              "device_qualified": False, "release_qualified": False, "status": "EVIDENCE_UNVERIFIED",
              "rehearsal": rehearsal if rehearsal in allowed else "unknown", "candidate": None,
              "steps": {name: steps.get(name) if steps.get(name) in allowed else "unknown" for name, _ in BUILD_STEPS}}
    if (not isinstance(report, dict) or report.get("schema") != SCHEMA or report.get("complete") is not True
            or report.get("publication_authorized") is not False or rehearsal not in allowed):
        return result
    status = report.get("status")
    if not isinstance(status, str):
        return result
    result["rehearsal_status"] = status
    for name in ("base", "upstream", "tree"):
        value = report.get(name)
        if isinstance(value, str) and sync.SHA.fullmatch(value):
            result[name] = value
    if status != "BUILD_ELIGIBLE" or report.get("build_eligible") is not True:
        if candidate or any(value == "success" for value in result["steps"].values()):
            return result
        if status.endswith("REVIEW_REQUIRED"):
            result["status"] = "REVIEW_REQUIRED"
        elif status == "ALREADY_INTEGRATED" and rehearsal == "success":
            result["status"] = "BUILD_NOT_REQUIRED"
        elif rehearsal in ("failure", "cancelled", "skipped", ""):
            result["status"] = "REHEARSAL_REFUSED" if rehearsal == "failure" else "REHEARSAL_NOT_COMPLETED"
        return result
    if (rehearsal != "success" or not isinstance(candidate, str) or not sync.SHA.fullmatch(candidate)
            or candidate != report.get("candidate") or not all(name in result for name in ("base", "upstream", "tree"))):
        return result
    if "review_binding" in report or "review_approval" in report:
        binding, approval = report.get("review_binding", {}), report.get("review_approval")
        if (not isinstance(binding, dict) or binding.get("eligible") is not True or binding.get("blockers") != [] or
                report.get("review_required_before_approval") is not True or
                approval != dict({key: binding.get(key) for key in REVIEW_FIELDS}, actor=REVIEW_OWNER, scope="experimental-build-only") or
                not isinstance(binding.get("fingerprint"), str) or not re.fullmatch(r"[0-9a-f]{64}", binding["fingerprint"]) or
                any(binding.get(key) != report[key] for key in REVIEW_FIELDS[:-1])):
            return result
        result["review_approval"] = approval
    result["candidate"] = candidate
    for name, kind in BUILD_STEPS:
        outcome = result["steps"][name]
        if outcome == "failure":
            result.update(status="BUILD_INFRASTRUCTURE_FAILURE" if kind == "infrastructure" else "BUILD_FAILED", failed_step=name)
            return result
        if outcome != "success":
            result.update(status="BUILD_NOT_COMPLETED", incomplete_step=name)
            return result
    result["status"] = "BUILD_PASSED"
    return result


def record_build_outcome(report_path, destination):
    try:
        raw = report_path.read_bytes()
        report = json.loads(raw)
        expected = os.environ.get("REHEARSAL_REPORT_SHA256", "")
        # Candidate execution may alter the local receipt. Bind the final
        # outcome to the exact pre-execution receipt, not candidate-written data.
        if (expected or (isinstance(report, dict) and report.get("build_eligible") is True)) and hashlib.sha256(raw).hexdigest() != expected:
            report = None
    except (OSError, ValueError):
        report = None
    observed = build_outcome(report, os.environ.get("CANDIDATE_SHA", ""),
                             os.environ.get("REHEARSAL_OUTCOME", ""),
                             {name: os.environ.get("OUTCOME_" + name.upper(), "") for name, _ in BUILD_STEPS})
    sync.emit_review(observed, destination)
    return 2 if observed["status"] == "EVIDENCE_UNVERIFIED" else 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", type=Path, default=Path.cwd())
    parser.add_argument("--report", type=Path, required=True)
    parser.add_argument("--base")
    parser.add_argument("--upstream")
    parser.add_argument("--hosted", action="store_true")
    parser.add_argument("--candidate", type=Path)
    parser.add_argument("--record-build-outcome", type=Path)
    args = parser.parse_args()
    if args.record_build_outcome is not None:
        try:
            require(not any((args.hosted, args.base, args.upstream, args.candidate)), "Select only build outcome recording")
            return record_build_outcome(args.report, args.record_build_outcome)
        except sync.FAILURES as exc:
            print("Build outcome refused: " + type(exc).__name__, file=sys.stderr)
            return 2
    report = {"schema": SCHEMA, "mode": "upstream-main", "publication_authorized": False,
              "build_eligible": False, "candidate": None, "status": "IN_PROGRESS",
              "stage": "rehearsal", "complete": False, "remote_actions": []}
    try:
        with sync.ReviewReceipt(args.report, report) as receipt:
            require((args.hosted and args.base is None and args.upstream is None) or (not args.hosted and args.base and args.upstream and args.candidate is None), "Select hosted discovery or exact local commits")
            root = args.repo.resolve()
            if args.hosted:
                receipt.stage("hosted_pins")
            base, upstream = hosted_pins(root) if args.hosted else (args.base, args.upstream)
            receipt.stage("rehearsal")
            observed = rehearse(root, base, upstream)
            report.update(observed)
            if args.hosted:
                receipt.stage("review_approval")
                approval = review_request(os.environ)
                if approval is not None:
                    observed = approve_review(observed, approval)
                    report.update(observed)
            if args.hosted:
                require(remote_commit(root, sync.UPSTREAM) == upstream and remote_commit(root, sync.REPO) == base, "Source moved during rehearsal")
            if args.candidate is not None and report["build_eligible"]:
                receipt.stage("candidate_checkout")
                # Rehearsal equality binds only the immutable source report, not receipt lifecycle fields.
                prepare_candidate(root, observed, args.candidate)
                report.update(observed)
            if args.hosted:
                receipt.stage("build_dispatch")
        # The final complete receipt is committed before dispatching candidate
        # execution; its digest is carried as a workflow step output.
        if args.hosted and os.environ.get("GITHUB_OUTPUT"):
            raw = args.report.read_bytes()
            require(raw == receipt.payload(), "Final rehearsal receipt differs")
            with Path(os.environ["GITHUB_OUTPUT"]).open("a", encoding="utf-8") as stream:
                stream.write("build=" + ("true" if report["candidate"] else "false") + "\n")
                stream.write("candidate=" + (report["candidate"] or "") + "\n")
                stream.write("report_sha256=" + hashlib.sha256(raw).hexdigest() + "\n")
        return 0 if report["status"] in ("BUILD_ELIGIBLE", "ALREADY_INTEGRATED") else 3
    except sync.FAILURES as exc:
        print("Main compatibility refused: " + type(exc).__name__, file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
