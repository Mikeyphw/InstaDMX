#!/usr/bin/env python3
"""Read-only upstream-main compatibility; never publish or update stable provenance.

The only optional checkout is an independently verified eligible tree on a
read-only hosted runner. Local rehearsal writes Git objects, never refs,
index, checkout contents, or upstream provenance.
"""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys

import instadmx_sync as sync

UPSTREAM_URL = f"https://github.com/{sync.UPSTREAM}.git"
SCHEMA = "instadmx.main-compatibility.v1"


def require(ok, reason):
    if not ok:
        raise sync.SyncError(reason)


def verify_local(cwd, base, upstream):
    require(all(isinstance(x, str) and sync.SHA.fullmatch(x) for x in (base, upstream)), "Invalid exact commit identity")
    sync.graph_check(cwd)
    require(sync.git(cwd, "rev-parse", "HEAD") == base and not sync.git(cwd, "status", "--porcelain"), "Rehearsal requires exact clean base")
    for commit in (base, upstream):
        require(sync.git(cwd, "cat-file", "-t", commit) == "commit", "Expected commit object")
    # merge-tree may execute configured external merge drivers. Refuse them,
    # and refuse configured checkout filters before any candidate checkout.
    config = sync.run(cwd, "git", "config", "--get-regexp", r"^(merge\..*\.driver|filter\..*\.(smudge|clean|process))$", allowed=(0, 1))
    require(config.returncode == 1 and not config.stdout, "Custom merge/checkout drivers refused")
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
    return report


def remote_commit(cwd, repository):
    value = json.loads(sync.gh(cwd, "api", f"repos/{repository}/branches/main"))
    commit = value["commit"]["sha"]
    require(isinstance(commit, str) and sync.SHA.fullmatch(commit), "Invalid remote main identity")
    return commit


def hosted_pins(cwd):
    require(os.environ.get("GITHUB_REPOSITORY") == sync.REPO and os.environ.get("GITHUB_REF") == sync.MAIN_REF and bool(os.environ.get("GH_TOKEN")), "Exact read-only fork workflow required")
    require(not os.environ.get("INSTADMX_MIRROR_TOKEN"), "Mirror credential refused in rehearsal")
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


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", type=Path, default=Path.cwd())
    parser.add_argument("--report", type=Path, required=True)
    parser.add_argument("--base")
    parser.add_argument("--upstream")
    parser.add_argument("--hosted", action="store_true")
    parser.add_argument("--candidate", type=Path)
    args = parser.parse_args()
    try:
        require((args.hosted and args.base is None and args.upstream is None) or (not args.hosted and args.base and args.upstream and args.candidate is None), "Select hosted discovery or exact local commits")
        root = args.repo.resolve()
        base, upstream = hosted_pins(root) if args.hosted else (args.base, args.upstream)
        report = rehearse(root, base, upstream)
        if args.hosted:
            require(remote_commit(root, sync.UPSTREAM) == upstream and remote_commit(root, sync.REPO) == base, "Source moved during rehearsal")
        if args.candidate is not None and report["build_eligible"]:
            prepare_candidate(root, report, args.candidate)
        sync.emit_review(report, args.report)
        if args.hosted and os.environ.get("GITHUB_OUTPUT"):
            with Path(os.environ["GITHUB_OUTPUT"]).open("a", encoding="utf-8") as stream:
                stream.write("build=" + ("true" if report["candidate"] else "false") + "\n")
                stream.write("candidate=" + (report["candidate"] or "") + "\n")
        return 0 if report["status"] in ("BUILD_ELIGIBLE", "ALREADY_INTEGRATED") else 3
    except (sync.SyncError, OSError, ValueError, KeyError, TypeError, subprocess.SubprocessError) as exc:
        # Fixed error type only; subprocess output and credentials stay private.
        print("Main compatibility refused: " + type(exc).__name__, file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
