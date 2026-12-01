#!/usr/bin/env python3
"""Prepare an exact upstream merge without rewriting either repository's history."""
import argparse
import base64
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
TAG = re.compile(r"v[0-9]+\.[0-9]+\.[0-9]+\Z")
FORK_ID = 1478219820
UPSTREAM_ID = 1436202900
MIRROR_REF = "refs/heads/upstream-mirror"
MAIN_REF = "refs/heads/main"
ORIGIN_URL = f"https://github.com/{REPO}.git"
PROVENANCE = "config/instadmx-assets/instadmx-upstream.json"


class SyncError(RuntimeError):
    pass


def run(cwd, *args, allowed=(0,), env=None):
    operation = f"{args[0]} {args[1]}"
    if env is None:
        env = os.environ.copy()
    if args[0] == "git":
        env = env.copy()
        for key in ("GH_TOKEN", "INSTADMX_MIRROR_TOKEN", "GITHUB_TOKEN"):
            env.pop(key, None)
        env["GIT_TERMINAL_PROMPT"] = "0"
        # Repository-controlled operations must not execute local Git hooks.
        args = ("git", "-c", "core.hooksPath=/dev/null", *args[1:])
    elif args[0] == "gh":
        env = env.copy()
        env.pop("INSTADMX_MIRROR_TOKEN", None)
        env.pop("GITHUB_TOKEN", None)
    result = subprocess.run(args, cwd=cwd, text=True, capture_output=True, timeout=120, env=env)
    if result.returncode not in allowed:
        # Never print credentials, command arguments or raw subprocess output.
        raise SyncError(f"{operation} failed ({result.returncode})")
    return result


def git(cwd, *args):
    return run(cwd, "git", *args).stdout.strip()


def ancestor(cwd, older, newer):
    return run(cwd, "git", "merge-base", "--is-ancestor", older, newer, allowed=(0, 1)).returncode == 0


def provenance_path(cwd):
    path = cwd
    for component in Path(PROVENANCE).parts[:-1]:
        path = path / component
        if path.is_symlink() or (path.exists() and not path.is_dir()):
            raise SyncError("Unsafe upstream provenance directory")
        path.mkdir(exist_ok=True)
    path = path / Path(PROVENANCE).name
    if path.is_symlink() or (path.exists() and not path.is_file()):
        raise SyncError("Unsafe upstream provenance file")
    return path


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
        path = provenance_path(cwd)
        path.write_text(json.dumps(provenance, indent=2) + "\n", encoding="utf-8")
        git(cwd, "add", "--", PROVENANCE)
        git(cwd, "commit", "--no-gpg-sign", "-m", f"chore: synchronize upstream {tag}")
    except Exception:
        git(cwd, "merge", "--abort")
        raise
    head = git(cwd, "rev-parse", "HEAD")
    if git(cwd, "show", "-s", "--format=%P", head).split() != [base, upstream]:
        raise SyncError("Unexpected merge ancestry")
    return head


def gh(cwd, *args):
    return run(cwd, "gh", *args).stdout



def maybe_enable_auto_merge(cwd, number, head, *, base=None):
    if not SHA.fullmatch(head) or type(number) is not int or number <= 0:
        raise SyncError("Invalid PR identity")
    identity = json.loads(gh(cwd, "api", f"repos/{REPO}"))
    if not identity.get("allow_auto_merge"):
        print("Auto-merge disabled by repository configuration; PR retained")
        return
    # A missing/denied branch protection read must fail closed rather than infer
    # protection from a successful check or a repository preference.
    try:
        protection = json.loads(gh(cwd, "api", f"repos/{REPO}/branches/main/protection/required_status_checks"))
    except SyncError:
        print("Cannot verify required branch protection; PR retained for manual review")
        return
    checks = set(protection.get("contexts", [])) | {item.get("context") for item in protection.get("checks", [])}
    if "InstaDMX required CI" not in checks or protection.get("strict") is not True:
        print("Strict required CI check 'InstaDMX required CI' not configured; PR retained")
        return
    # GitHub enforces reviews and required checks on the exact candidate head.
    pr = json.loads(gh(cwd, "pr", "view", str(number), "--repo", REPO, "--json", "headRefOid,baseRefName,state,autoMergeRequest"))
    if pr.get("headRefOid") != head or pr.get("baseRefName") != "main" or pr.get("state") != "OPEN":
        raise SyncError("PR identity changed")
    if pr.get("autoMergeRequest") is not None:
        print(f"Auto-merge already enabled for PR {number}")
        return
    if base is not None:
        ensure_current_base(cwd, base)
    gh(cwd, "pr", "merge", str(number), "--repo", REPO, "--auto", "--merge", "--match-head-commit", head)
    print(f"Protected auto-merge requested for PR {number}")


def verify_origin(cwd):
    allowed = {ORIGIN_URL, ORIGIN_URL.removesuffix(".git")}
    for flags in (("--all",), ("--push", "--all")):
        urls = git(cwd, "remote", "get-url", *flags, "origin").splitlines()
        if len(urls) != 1 or urls[0] not in allowed:
            raise SyncError("Unexpected origin fetch or push URL")
    return urls[0]


def remote_ref(cwd, ref):
    rows = git(cwd, "ls-remote", "--refs", "origin", ref).splitlines()
    if not rows:
        return None
    fields = rows[0].split("\t")
    if len(rows) != 1 or len(fields) != 2 or fields[1] != ref or not SHA.fullmatch(fields[0]):
        raise SyncError("Ambiguous remote ref identity")
    return fields[0]


def ensure_current_base(cwd, base):
    if remote_ref(cwd, MAIN_REF) != base:
        raise SyncError("Fork main moved; rerun synchronization from the new base")


def authenticated_push(cwd, head, ref, *, mirror):
    push_url = verify_origin(cwd)
    token = os.environ.get("INSTADMX_MIRROR_TOKEN" if mirror else "GH_TOKEN", "")
    if not token:
        raise SyncError("Missing authorized push token")
    if not SHA.fullmatch(head) or (ref != MIRROR_REF if mirror else not ref.startswith("refs/heads/sync/")):
        raise SyncError("Invalid synchronization push destination")
    # Keep the secret out of argv, URLs, persisted checkout credentials and logs.
    # The mirror uses GitHub's workflow token; a PAT could trigger upstream workflows.
    env = os.environ.copy()
    for key in list(env):
        if key.startswith(("GIT_CONFIG_KEY_", "GIT_CONFIG_VALUE_")) or key == "GIT_CONFIG_COUNT":
            env.pop(key)
    header = base64.b64encode(("x-access-token:" + token).encode()).decode()
    settings = (("http.extraHeader", ""), (f"http.{push_url}.extraHeader", "AUTHORIZATION: basic " + header),
                ("credential.helper", ""), ("http.followRedirects", "false"))
    env["GIT_CONFIG_COUNT"] = str(len(settings))
    for i, (key, value) in enumerate(settings):
        env[f"GIT_CONFIG_KEY_{i}"] = key
        env[f"GIT_CONFIG_VALUE_{i}"] = value
    run(cwd, "git", "push", "--no-follow-tags", "--recurse-submodules=no", "origin", f"{head}:{ref}", env=env)
    if remote_ref(cwd, ref) != head:
        raise SyncError("Remote push readback differs from intended commit")


def verify_pr(cwd, number, branch, head, base, *, expected_state="open"):
    if type(number) is not int or number <= 0:
        raise SyncError("Invalid synchronization PR number")
    pr = json.loads(gh(cwd, "api", f"repos/{REPO}/pulls/{number}"))
    actual_head = pr.get("head") or {}
    actual_base = pr.get("base") or {}
    if (pr.get("state") != expected_state or pr.get("number") != number
            or (actual_head.get("repo") or {}).get("id") != FORK_ID
            or (actual_base.get("repo") or {}).get("id") != FORK_ID
            or actual_head.get("ref") != branch or actual_head.get("sha") != head
            or actual_base.get("ref") != "main" or actual_base.get("sha") != base):
        raise SyncError("Synchronization PR identity changed")
    ensure_current_base(cwd, base)
    return pr


def candidate_workflow_changes(cwd, base, head):
    # Do not automatically publish unreviewed workflow/composite-action changes
    # using the PR token (same-repository PRs are not fork-sandboxed).
    return git(cwd, "diff", "--name-only", base, head, "--", ".github/workflows", ".github/actions")


def release_version(tag):
    return tuple(int(part) for part in tag[1:].split("."))


def verify_upstream_continuity(cwd, base, upstream, mirror, tag):
    try:
        prior = json.loads(git(cwd, "show", f"{base}:{PROVENANCE}"))
    except (ValueError, SyncError) as exc:
        raise SyncError("Missing or invalid committed upstream provenance") from exc
    if (not isinstance(prior, dict) or set(prior) != {"repository", "tag", "commit", "tree"}
            or prior["repository"] != UPSTREAM
            or not isinstance(prior["tag"], str) or not TAG.fullmatch(prior["tag"])
            or any(not isinstance(prior[k], str) or not SHA.fullmatch(prior[k]) for k in ("commit", "tree"))):
        raise SyncError("Invalid committed upstream provenance")
    previous = prior["commit"]
    if (git(cwd, "cat-file", "-t", previous) != "commit"
            or git(cwd, "rev-parse", previous + "^{tree}") != prior["tree"] or not ancestor(cwd, previous, base)):
        raise SyncError("Committed upstream provenance does not match fork ancestry")
    if release_version(tag) < release_version(prior["tag"]):
        raise SyncError("Upstream advertises an older stable release")
    if release_version(tag) == release_version(prior["tag"]) and previous != upstream:
        raise SyncError("Upstream retagged the recorded stable release")
    if not ancestor(cwd, previous, upstream) or not ancestor(cwd, previous, mirror):
        raise SyncError("Upstream history no longer descends from recorded provenance")

def synchronize(cwd, *, check_only=False):
    if os.environ.get("GITHUB_REPOSITORY") != REPO or not os.environ.get("GH_TOKEN"):
        raise SyncError("The exact fork and an authorized API token are required")
    if os.environ.get("GITHUB_REF") != MAIN_REF:
        raise SyncError("Synchronization must run from main")
    if not check_only:
        mirror_token = os.environ.get("INSTADMX_MIRROR_TOKEN", "")
        if not mirror_token or mirror_token == os.environ["GH_TOKEN"]:
            raise SyncError("A separate GitHub workflow mirror token is required")
    identity = json.loads(gh(cwd, "api", f"repos/{REPO}"))
    if identity.get("id") != FORK_ID or (identity.get("parent") or {}).get("id") != UPSTREAM_ID or identity.get("default_branch") != "main":
        raise SyncError("Fork identity mismatch")
    verify_origin(cwd)
    git(cwd, "fetch", "--no-tags", "origin", MAIN_REF)
    base = git(cwd, "rev-parse", "FETCH_HEAD")
    ensure_current_base(cwd, base)
    release = json.loads(gh(cwd, "api", f"repos/{UPSTREAM}/releases/latest"))
    tag = release.get("tag_name", "")
    if not isinstance(tag, str) or not TAG.fullmatch(tag) or release.get("draft") is not False or release.get("prerelease") is not False:
        raise SyncError("No valid stable upstream release")
    url = f"https://github.com/{UPSTREAM}.git"
    if git(cwd, "ls-remote", "--get-url", url) != url:
        raise SyncError("Unexpected upstream URL rewrite")
    git(cwd, "fetch", "--no-tags", url, MAIN_REF)
    mirror = git(cwd, "rev-parse", "FETCH_HEAD")
    git(cwd, "fetch", "--no-tags", url, f"refs/tags/{tag}")
    upstream = git(cwd, "rev-parse", "FETCH_HEAD^{commit}")
    if not ancestor(cwd, upstream, mirror):
        raise SyncError("Stable release not reachable from upstream main")
    verify_upstream_continuity(cwd, base, upstream, mirror, tag)
    # The previously published mirror must be in the new upstream main ancestry.
    previous_mirror = remote_ref(cwd, MIRROR_REF)
    if previous_mirror and previous_mirror != mirror:
        git(cwd, "fetch", "--no-tags", "origin", MIRROR_REF)
        if git(cwd, "rev-parse", "FETCH_HEAD") != previous_mirror or not ancestor(cwd, previous_mirror, mirror):
            raise SyncError("Upstream mirror moved or was rewritten; no force push")
    if not check_only and previous_mirror != mirror:
        ensure_current_base(cwd, base)
        authenticated_push(cwd, mirror, MIRROR_REF, mirror=True)
    if ancestor(cwd, upstream, base):
        if check_only:
            print(json.dumps({"mode": "check-only", "tag": tag, "base": base, "upstream": upstream,
                              "mirror": mirror, "status": "ALREADY_SYNCHRONIZED", "tree": git(cwd, "rev-parse", base + "^{tree}")}, sort_keys=True))
        else:
            print("Already synchronized with stable upstream " + tag)
        return
    branch = f"sync/{tag}-{upstream[:12]}-{base[:12]}"
    ref = "refs/heads/" + branch
    with tempfile.TemporaryDirectory(prefix="instadmx-check-" if check_only else "instadmx-sync-") as directory:
        checkout = Path(directory) / "candidate"
        git(cwd, "worktree", "add", "--detach", str(checkout), base)
        try:
            head = prepare_merge(checkout, base, upstream, tag)
            if not head:
                raise SyncError("Unexpected no-op after merge preflight")
            tree = git(cwd, "rev-parse", head + "^{tree}")
            workflow_changes = candidate_workflow_changes(cwd, base, head)
            if check_only:
                print(json.dumps({"mode": "check-only", "tag": tag, "base": base, "upstream": upstream,
                                  "mirror": mirror, "status": "REVIEW_REQUIRED" if workflow_changes else "MERGE_CLEAN",
                                  "workflow_changes": workflow_changes.splitlines(), "tree": tree}, sort_keys=True))
                return
            if workflow_changes:
                raise SyncError("Upstream candidate changes workflows or composite actions; owner review required before publication")
            ensure_current_base(cwd, base)
            existing = json.loads(gh(cwd, "pr", "list", "--repo", REPO, "--head", branch, "--base", "main", "--state", "all", "--json", "number,headRefOid,state"))
            if not isinstance(existing, list) or len(existing) > 1:
                raise SyncError("Ambiguous existing synchronization PRs")
            if existing and existing[0].get("state") in ("CLOSED", "MERGED"):
                closed_head = existing[0].get("headRefOid", "")
                if not isinstance(closed_head, str) or not SHA.fullmatch(closed_head):
                    raise SyncError("Invalid closed synchronization PR head")
                verify_pr(cwd, existing[0]["number"], branch, closed_head, base, expected_state="closed")
                print("Previous synchronization PR is closed; respecting its disposition")
                return
            if existing and existing[0].get("state") != "OPEN":
                raise SyncError("Unknown synchronization PR state")
            published = remote_ref(cwd, ref)
            if published:
                git(cwd, "fetch", "--no-tags", "origin", ref)
                if (git(cwd, "rev-parse", "FETCH_HEAD") != published
                        or git(cwd, "rev-parse", published + "^{tree}") != tree
                        or git(cwd, "show", "-s", "--format=%P", published).split() != [base, upstream]):
                    raise SyncError("Existing candidate differs from the exact intended merge")
                head = published
            else:
                if existing:
                    raise SyncError("Open PR has no matching branch")
                ensure_current_base(cwd, base)
                authenticated_push(cwd, head, ref, mirror=False)
            ensure_current_base(cwd, base)
            if remote_ref(cwd, ref) != head:
                raise SyncError("Candidate branch changed before PR reconciliation")
            if not existing:
                print(gh(cwd, "pr", "create", "--repo", REPO, "--base", "main", "--head", branch,
                         "--title", f"Synchronize InstaDM {tag}", "--body", f"Upstream commit `{upstream}`; base `{base}`. Required hosted CI and independent acceptance apply."))
                existing = json.loads(gh(cwd, "pr", "list", "--repo", REPO, "--head", branch, "--base", "main", "--state", "all", "--json", "number,headRefOid,state"))
            if (not isinstance(existing, list) or len(existing) != 1
                    or existing[0].get("headRefOid") != head or existing[0].get("state") != "OPEN"):
                raise SyncError("PR has not been reconciled with the verified candidate")
            pr = verify_pr(cwd, existing[0]["number"], branch, head, base)
            if pr.get("draft") is True:
                print("Synchronization PR is a draft; retained for manual review")
                return
            maybe_enable_auto_merge(cwd, existing[0]["number"], head, base=base)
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
