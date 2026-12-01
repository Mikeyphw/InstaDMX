#!/usr/bin/env python3
"""Prepare an exact upstream merge without rewriting either repository's history."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile

REPO = "Mikeyphw/InstaDMX"
UPSTREAM = "GoldRift/InstaDM"
SHA = re.compile(r"[0-9a-f]{40}\Z")
TAG = re.compile(r"v\d+\.\d+\.\d+\Z")
PROVENANCE = "config/instadmx-assets/instadmx-upstream.json"


class SyncError(RuntimeError):
    pass


def run(cwd, *args, allowed=(0,)):
    result = subprocess.run(args, cwd=cwd, text=True, capture_output=True, timeout=120)
    if result.returncode not in allowed:
        # Never print credentials, command arguments or raw subprocess output.
        raise SyncError(f"{args[0]} {args[1]} failed ({result.returncode})")
    return result


def git(cwd, *args):
    return run(cwd, "git", *args).stdout.strip()


def ancestor(cwd, older, newer):
    return run(cwd, "git", "merge-base", "--is-ancestor", older, newer, allowed=(0, 1)).returncode == 0


def prepare_merge(cwd, base, upstream, tag):
    """In a disposable checkout, create a merge and provenance commit or refuse."""
    if not SHA.fullmatch(base) or not SHA.fullmatch(upstream) or not TAG.fullmatch(tag):
        raise SyncError("Invalid source identity")
    if git(cwd, "status", "--porcelain") or git(cwd, "rev-parse", "HEAD") != base:
        raise SyncError("Expected a clean checkout at the pinned base")
    if ancestor(cwd, upstream, base):
        return None
    result = run(cwd, "git", "merge", "--no-ff", "--no-commit", upstream, allowed=(0, 1))
    if result.returncode:
        conflicts = git(cwd, "diff", "--name-only", "--diff-filter=U")
        git(cwd, "merge", "--abort")
        if git(cwd, "rev-parse", "HEAD") != base or git(cwd, "status", "--porcelain"):
            raise SyncError("Merge abort could not restore the exact base")
        raise SyncError("Upstream merge conflict: " + (conflicts or "unknown paths"))
    try:
        provenance = {"repository": UPSTREAM, "tag": tag, "commit": upstream,
                      "tree": git(cwd, "rev-parse", upstream + "^{tree}")}
        path = cwd / PROVENANCE
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(provenance, indent=2) + "\n", encoding="utf-8")
        git(cwd, "add", "--", PROVENANCE)
        git(cwd, "commit", "-m", f"chore: synchronize upstream {tag}")
    except Exception:
        git(cwd, "merge", "--abort")
        raise
    head = git(cwd, "rev-parse", "HEAD")
    if git(cwd, "show", "-s", "--format=%P", head).split() != [base, upstream]:
        raise SyncError("Unexpected merge ancestry")
    return head


def gh(cwd, *args):
    return run(cwd, "gh", *args).stdout



def maybe_enable_auto_merge(cwd, number, head):
    if not SHA.fullmatch(head) or type(number) is not int or number <= 0:
        raise SyncError("Invalid PR identity")
    identity = json.loads(gh(cwd, "api", f"repos/{REPO}"))
    if not identity.get("allow_auto_merge"):
        print("Auto-merge disabled by repository configuration; PR retained")
        return
    # A missing/denied branch protection read must fail closed rather than infer
    # protection from a successful check or a repository preference.
    protection = json.loads(gh(cwd, "api", f"repos/{REPO}/branches/main/protection/required_status_checks"))
    checks = set(protection.get("contexts", [])) | {item.get("context") for item in protection.get("checks", [])}
    if "InstaDMX required CI" not in checks or not protection.get("strict"):
        print("Strict required CI check 'InstaDMX required CI' not configured; PR retained")
        return
    # GitHub enforces reviews and required checks on the exact candidate head.
    pr = json.loads(gh(cwd, "pr", "view", str(number), "--repo", REPO, "--json", "headRefOid,baseRefName,state,autoMergeRequest"))
    if pr.get("headRefOid") != head or pr.get("baseRefName") != "main" or pr.get("state") != "OPEN":
        raise SyncError("PR identity changed")
    if pr.get("autoMergeRequest") is not None:
        print(f"Auto-merge already enabled for PR {number}")
        return
    gh(cwd, "pr", "merge", str(number), "--repo", REPO, "--auto", "--merge", "--match-head-commit", head)
    print(f"Protected auto-merge requested for PR {number}")


def synchronize(cwd, *, check_only=False):
    if os.environ.get("GITHUB_REPOSITORY") != REPO or not os.environ.get("GH_TOKEN"):
        raise SyncError("The exact fork and an authorized API token are required")
    identity = json.loads(gh(cwd, "api", f"repos/{REPO}"))
    if identity.get("id") != 1478219820 or identity.get("parent", {}).get("id") != 1436202900 or identity.get("default_branch") != "main":
        raise SyncError("Fork identity mismatch")
    if git(cwd, "remote", "get-url", "origin") not in (f"https://github.com/{REPO}", f"https://github.com/{REPO}.git"):
        raise SyncError("Unexpected origin URL")
    # Do not import upstream tags into the fork's release-tag namespace.
    git(cwd, "fetch", "--no-tags", "origin", "main")
    base = git(cwd, "rev-parse", "FETCH_HEAD")
    release = json.loads(gh(cwd, "api", f"repos/{UPSTREAM}/releases/latest"))
    tag = release.get("tag_name", "")
    if not TAG.fullmatch(tag) or release.get("draft") or release.get("prerelease"):
        raise SyncError("No valid stable upstream release")
    url = f"https://github.com/{UPSTREAM}.git"
    git(cwd, "fetch", "--no-tags", url, "refs/heads/main")
    mirror = git(cwd, "rev-parse", "FETCH_HEAD")
    git(cwd, "fetch", "--no-tags", url, f"refs/tags/{tag}")
    upstream = git(cwd, "rev-parse", "FETCH_HEAD^{commit}")
    if not ancestor(cwd, upstream, mirror):
        raise SyncError("Stable release not reachable from upstream main")
    if check_only:
        # A read-only rehearsal may fetch objects and create a temporary local
        # merge, but never publishes the mirror, candidate or pull request.
        with tempfile.TemporaryDirectory(prefix="instadmx-check-") as directory:
            checkout = Path(directory) / "candidate"
            git(cwd, "worktree", "add", "--detach", str(checkout), base)
            try:
                head = prepare_merge(checkout, base, upstream, tag)
                print(json.dumps({"mode": "check-only", "tag": tag, "base": base,
                                  "upstream": upstream, "mirror": mirror,
                                  "status": "MERGE_CLEAN" if head else "ALREADY_SYNCHRONIZED",
                                  "tree": git(cwd, "rev-parse", (head or base) + "^{tree}")}, sort_keys=True))
            finally:
                git(cwd, "worktree", "remove", "--force", str(checkout))
        return
    # Push is non-force, so rewritten upstream history cannot overwrite the mirror.
    git(cwd, "push", "origin", f"{mirror}:refs/heads/upstream-mirror")
    if ancestor(cwd, upstream, base):
        print("Already synchronized with stable upstream " + tag)
        return
    branch = f"sync/{tag}-{upstream[:12]}-{base[:12]}"
    existing = json.loads(gh(cwd, "pr", "list", "--repo", REPO, "--head", branch, "--base", "main", "--state", "open", "--json", "number,headRefOid"))
    if len(existing) > 1:
        raise SyncError("Ambiguous existing synchronization PRs")
    # Worktree isolation keeps the checked-out workflow branch pristine.
    with tempfile.TemporaryDirectory(prefix="instadmx-sync-") as directory:
        checkout = Path(directory) / "candidate"
        git(cwd, "worktree", "add", "--detach", str(checkout), base)
        try:
            head = prepare_merge(checkout, base, upstream, tag)
            if not head:
                return
            remote = git(cwd, "ls-remote", "--heads", "origin", f"refs/heads/{branch}")
            if remote:
                # Recover a previously pushed candidate instead of replacing it.
                git(cwd, "fetch", "--no-tags", "origin", f"refs/heads/{branch}")
                published = git(cwd, "rev-parse", "FETCH_HEAD")
                if git(cwd, "rev-parse", published + "^{tree}") != git(cwd, "rev-parse", head + "^{tree}") or git(cwd, "show", "-s", "--format=%P", published).split() != [base, upstream]:
                    raise SyncError("Existing candidate differs from the exact intended merge")
                head = published
            else:
                if existing:
                    raise SyncError("Open PR has no matching branch")
                git(cwd, "push", "origin", f"{head}:refs/heads/{branch}")
            if existing:
                if existing[0]["headRefOid"] != head:
                    raise SyncError("Open PR head differs from the verified merge")
                maybe_enable_auto_merge(cwd, existing[0]["number"], head)
                return
            print(gh(cwd, "pr", "create", "--repo", REPO, "--base", "main", "--head", branch,
                     "--title", f"Synchronize InstaDM {tag}", "--body", f"Upstream commit `{upstream}`; base `{base}`. Required hosted CI and independent acceptance apply."))
            created = json.loads(gh(cwd, "pr", "list", "--repo", REPO, "--head", branch, "--base", "main", "--state", "open", "--json", "number,headRefOid"))
            if len(created) != 1 or created[0].get("headRefOid") != head:
                raise SyncError("Created PR has not been reconciled with the verified candidate")
            maybe_enable_auto_merge(cwd, created[0]["number"], head)
        finally:
            git(cwd, "worktree", "remove", "--force", str(checkout))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", type=Path, default=Path.cwd())
    parser.add_argument("--check-only", action="store_true", help="Rehearse the stable upstream merge without publishing anything")
    args = parser.parse_args()
    try:
        synchronize(args.repo.resolve(), check_only=args.check_only)
    except (SyncError, OSError, ValueError, subprocess.TimeoutExpired) as exc:
        print(f"Synchronization stopped: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
