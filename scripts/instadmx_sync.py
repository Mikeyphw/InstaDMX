#!/usr/bin/env python3
"""Prepare an exact upstream merge without rewriting either repository's history."""
import argparse
import base64
import hashlib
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
OWNERSHIP = "config/instadmx-assets/instadmx-sync-ownership.json"


class SyncError(RuntimeError):
    pass


def run(cwd, *args, allowed=(0,), env=None, binary=False):
    operation = f"{args[0]} {args[1]}"
    if env is None:
        env = os.environ.copy()
    if args[0] == "git":
        env = env.copy()
        for key in ("GH_TOKEN", "INSTADMX_MIRROR_TOKEN", "GITHUB_TOKEN"):
            env.pop(key, None)
        env["GIT_TERMINAL_PROMPT"] = "0"
        env["GIT_NO_REPLACE_OBJECTS"] = "1"
        # Repository-controlled operations must not execute local Git hooks.
        args = ("git", "-c", "core.hooksPath=/dev/null", *args[1:])
    elif args[0] == "gh":
        env = env.copy()
        env.pop("INSTADMX_MIRROR_TOKEN", None)
        env.pop("GITHUB_TOKEN", None)
    result = subprocess.run(args, cwd=cwd, text=not binary, capture_output=True, timeout=120, env=env)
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


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise SyncError("Duplicate ownership policy key")
        result[key] = value
    return result


def safe_policy_path(value, *, prefix=False):
    if not isinstance(value, str) or not value or value.endswith("/") != prefix:
        return False
    parts = value.rstrip("/").split("/")
    return all(part and part not in (".", "..") and part.casefold() != ".git"
               and not any(ord(c) < 32 or ord(c) == 127 or c == "\\" for c in part)
               for part in parts)


def ownership_policy(cwd, base):
    """Read policy only from the immutable fork base, never the candidate."""
    fields = {"fork_prefixes", "fork_paths", "integration_paths", "protected_prefixes",
              "protected_paths", "upstream_prefixes", "upstream_paths", "auto_extensions"}
    mode = git(cwd, "ls-tree", base, "--", OWNERSHIP)
    if not mode.startswith("100644 blob "):
        raise SyncError("Missing or unsafe committed ownership policy")
    raw = run(cwd, "git", "show", f"{base}:{OWNERSHIP}", binary=True).stdout
    if len(raw) > 131072:
        raise SyncError("Oversized ownership policy")
    value = json.loads(raw.decode("utf-8"), object_pairs_hook=unique_object)
    if not isinstance(value, dict) or set(value) != fields | {"schema"} or value["schema"] != "instadmx.sync-ownership.v1":
        raise SyncError("Unknown ownership policy schema")
    for key in fields:
        items = value[key]
        if (not isinstance(items, list) or len(items) > 4096
                or any(not isinstance(x, str) for x in items) or items != sorted(set(items))):
            raise SyncError("Invalid ownership rule inventory: " + key)
        if key == "auto_extensions":
            if not all(re.fullmatch(r"\.[a-z0-9]+", x) for x in items):
                raise SyncError("Invalid ownership extension")
        elif not all(safe_policy_path(x, prefix=key.endswith("_prefixes")) for x in items):
            raise SyncError("Invalid ownership path")
    return value, hashlib.sha256(raw).hexdigest()


def graph_check(cwd):
    if git(cwd, "rev-parse", "--is-shallow-repository") != "false":
        raise SyncError("Shallow sync history refused")
    if git(cwd, "for-each-ref", "--format=%(refname)", "refs/replace"):
        raise SyncError("Replacement objects refused")
    graft = Path(git(cwd, "rev-parse", "--path-format=absolute", "--git-path", "info/grafts"))
    if graft.exists() or graft.is_symlink():
        raise SyncError("Grafted sync history refused")


def delta(cwd, older, newer):
    """Lossless path inventory including mode/type changes and rename endpoints."""
    raw = run(cwd, "git", "diff", "--raw", "--no-renames", "--no-ext-diff", "--no-textconv",
              "--abbrev=40", "-z", older, newer, "--").stdout
    if not raw:
        return {}
    if not raw.endswith("\0"):
        raise SyncError("Incomplete Git delta")
    records = raw[:-1].split("\0")
    if len(records) % 2:
        raise SyncError("Malformed Git delta")
    result = {}
    for header, path in zip(records[::2], records[1::2]):
        match = re.fullmatch(r":([0-7]{6}) ([0-7]{6}) ([0-9a-f]{40}) ([0-9a-f]{40}) ([ADMT])", header)
        if not match or path in result or not safe_policy_path(path):
            raise SyncError("Unsupported or unsafe Git delta path")
        old_mode, new_mode, old_blob, new_blob, status = match.groups()
        result[path] = {"status": status, "old_mode": old_mode, "new_mode": new_mode,
                        "old_blob": old_blob, "new_blob": new_blob}
    return result


def path_owner(path, policy):
    def matches(name):
        return path in policy.get(name + "_paths", ()) or path.startswith(tuple(policy.get(name + "_prefixes", ())))
    # These safety boundaries are not configurable by upstream or by the policy.
    leaf = path.rsplit("/", 1)[-1]
    if (path.startswith((".github/", "config/", "scripts/", "gradle/", ".agents/"))
            or leaf.startswith(".") or leaf in ("AndroidManifest.xml", "go.mod", "go.sum", "gradlew", "gradlew.bat")
            or leaf.endswith((".gradle", ".gradle.kts", ".sh", ".py", "_test.go"))
            or matches("protected")):
        return "protected"
    if matches("fork"):
        return "fork"
    if matches("integration"):
        return "integration"
    if matches("upstream") and Path(path).suffix in policy["auto_extensions"]:
        return "upstream"
    return "unknown"


def plan_ownership(cwd, base, upstream, tag):
    if not SHA.fullmatch(base) or not SHA.fullmatch(upstream) or not TAG.fullmatch(tag):
        raise SyncError("Invalid source identity")
    graph_check(cwd)
    verify_upstream_continuity(cwd, base, upstream, upstream, tag)
    prior = json.loads(git(cwd, "show", f"{base}:{PROVENANCE}"))["commit"]
    return ownership_delta(cwd, base, upstream, prior, tag)


def ownership_delta(cwd, base, upstream, prior, tag):
    """Classify exact changes after the caller has validated provenance."""
    policy, digest = ownership_policy(cwd, base)
    fork = delta(cwd, prior, base)
    incoming = delta(cwd, prior, upstream)
    rows = []
    for path in sorted(set(fork) | set(incoming)):
        f, u = fork.get(path), incoming.get(path)
        owner = path_owner(path, policy)
        reasons = []
        unsafe = False
        if u:
            if owner != "upstream":
                reasons.append(owner.upper() + "_PATH")
            if f:
                reasons.append("BOTH_CHANGED")
            if u["status"] == "D":
                reasons.append("DELETION_OR_RENAME")
            if (u["new_mode"] not in ("000000", "100644") or u["old_mode"] not in ("000000", "100644")
                    or u["status"] == "T"):
                reasons.append("MODE_OR_TYPE_CHANGE")
                unsafe = True
            # Do not even check out a candidate with changed Git attributes or submodule metadata.
            if path.rsplit("/", 1)[-1] in (".gitattributes", ".gitmodules"):
                unsafe = True
        rows.append({"path": path, "owner": owner, "fork": f, "upstream": u,
                     "decision": "REVIEW" if reasons else "UPSTREAM_ONLY" if u else "KEEP_FORK",
                     "reasons": reasons, "unsafe_checkout": unsafe})
    return {"schema": "instadmx.sync-review.v1", "base": base, "base_tree": git(cwd, "rev-parse", base + "^{tree}"),
            "upstream": upstream, "upstream_tree": git(cwd, "rev-parse", upstream + "^{tree}"),
            "previous_upstream": prior, "tag": tag, "policy_sha256": digest,
            "paths": rows, "conflicts": [], "result_changes": [], "tree": None,
            "review_required": any(row["reasons"] for row in rows),
            "unsafe_checkout": any(row["unsafe_checkout"] for row in rows)}


def conflict_index(cwd):
    raw = run(cwd, "git", "ls-files", "--unmerged", "-z").stdout
    rows = {}
    if raw and not raw.endswith("\0"):
        raise SyncError("Incomplete conflict index")
    for entry in raw.rstrip("\0").split("\0") if raw else ():
        header, path = entry.split("\t", 1)
        match = re.fullmatch(r"([0-7]{6}) ([0-9a-f]{40}) ([123])", header)
        if not match or not safe_policy_path(path):
            raise SyncError("Unsupported conflict entry")
        mode, blob, stage = match.groups()
        stages = rows.setdefault(path, {})
        if stage in stages:
            raise SyncError("Duplicate conflict stage")
        stages[stage] = {"mode": mode, "blob": blob}
    kinds = {frozenset(("2", "3")): "ADD_ADD", frozenset(("1", "2")): "MODIFY_DELETE",
             frozenset(("1", "3")): "DELETE_MODIFY", frozenset(("1", "2", "3")): "CONTENT_OR_MODE"}
    return [{"path": path, "stages": rows[path],
             "kind": kinds.get(frozenset(rows[path]), "OTHER_INDEX_CONFLICT")} for path in sorted(rows)]


def candidate_review(cwd, report, head):
    """An auto candidate must change only expected upstream-only postimages and provenance."""
    base, upstream = report["base"], report["upstream"]
    if git(cwd, "show", "-s", "--format=%P", head).split() != [base, upstream]:
        raise SyncError("Unexpected merge ancestry")
    changes = delta(cwd, base, head)
    paths = {row["path"]: row for row in report["paths"]}
    for path, actual in sorted(changes.items()):
        expected = paths.get(path, {}).get("upstream")
        matches = (expected is not None and actual["new_mode"] == expected["new_mode"]
                   and actual["new_blob"] == expected["new_blob"])
        reason = None
        if path != PROVENANCE:
            if not matches:
                reason = "UNEXPECTED_POSTIMAGE"
            elif paths[path]["decision"] != "UPSTREAM_ONLY":
                reason = "REVIEWED_PATH_CHANGED"
        if reason:
            report["review_required"] = True
        report["result_changes"].append({"path": path, **actual, "matches_upstream": matches,
                                         "review_reason": reason})
    report["missing_expected_paths"] = sorted(path for path, row in paths.items()
                                               if row["decision"] == "UPSTREAM_ONLY" and path not in changes)
    if report["missing_expected_paths"]:
        report["review_required"] = True
    expected = {"repository": UPSTREAM, "tag": report["tag"], "commit": upstream,
                "tree": report["upstream_tree"]}
    if (not git(cwd, "ls-tree", head, "--", PROVENANCE).startswith("100644 blob ")
            or json.loads(git(cwd, "show", f"{head}:{PROVENANCE}")) != expected):
        raise SyncError("Candidate provenance differs")
    report["tree"] = git(cwd, "rev-parse", head + "^{tree}")
    report["candidate"] = head
    return report


def inspect_reviewed_merge(cwd, base, upstream, tag, head, tree):
    """Read-only evidence for owner-resolved merges. Never grants publication approval."""
    if not SHA.fullmatch(head) or not SHA.fullmatch(tree):
        raise SyncError("Invalid reviewed commit identity")
    report = plan_ownership(cwd, base, upstream, tag)
    if git(cwd, "rev-parse", head + "^{tree}") != tree:
        raise SyncError("Reviewed tree differs")
    candidate_review(cwd, report, head)
    report.update(status="REVIEWED_TREE_INSPECTED", candidate=head,
                  publication_authorized=False, review_required=True)
    return report


def prepare_merge(cwd, base, upstream, tag, *, report=None):
    """In a disposable checkout, create a merge and provenance commit or refuse."""
    if not SHA.fullmatch(base) or not SHA.fullmatch(upstream) or not TAG.fullmatch(tag):
        raise SyncError("Invalid source identity")
    graph_check(cwd)
    if git(cwd, "status", "--porcelain") or git(cwd, "rev-parse", "HEAD") != base:
        raise SyncError("Expected a clean checkout at the pinned base")
    if ancestor(cwd, upstream, base):
        return None
    result = run(cwd, "git", "merge", "--no-ff", "--no-commit", upstream, allowed=(0, 1))
    if result.returncode:
        try:
            conflicts = conflict_index(cwd)
            if report is not None:
                owners = {row["path"]: row["owner"] for row in report["paths"]}
                report["conflicts"] = [dict(row, owner=owners.get(row["path"], "unknown")) for row in conflicts]
                report["review_required"] = True
        finally:
            if run(cwd, "git", "rev-parse", "--verify", "MERGE_HEAD", allowed=(0, 128)).returncode == 0:
                git(cwd, "merge", "--abort")
        if git(cwd, "rev-parse", "HEAD") != base or git(cwd, "status", "--porcelain"):
            raise SyncError("Merge abort could not restore the exact base")
        raise SyncError("Upstream merge conflict; exact index evidence recorded" if conflicts else "Upstream merge failed without conflict index")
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
    try:
        admins = json.loads(gh(cwd, "api", f"repos/{REPO}/branches/main/protection/enforce_admins"))
    except SyncError:
        print("Cannot verify administrator enforcement; PR retained for manual review")
        return
    if admins.get("enabled") is not True or identity.get("allow_merge_commit") is not True:
        print("Protected merge commits unavailable; PR retained for manual review")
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


def recorded_provenance(cwd, base):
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
    return prior


def verify_upstream_continuity(cwd, base, upstream, mirror, tag):
    prior = recorded_provenance(cwd, base)
    previous = prior["commit"]
    if release_version(tag) < release_version(prior["tag"]):
        raise SyncError("Upstream advertises an older stable release")
    if release_version(tag) == release_version(prior["tag"]) and previous != upstream:
        raise SyncError("Upstream retagged the recorded stable release")
    if not ancestor(cwd, previous, upstream) or not ancestor(cwd, previous, mirror):
        raise SyncError("Upstream history no longer descends from recorded provenance")

def emit_review(review, report_path=None):
    payload = json.dumps(review, sort_keys=True, indent=None) + "\n"
    if report_path is not None:
        report_path = Path(report_path).absolute()
        if any(parent.is_symlink() for parent in report_path.parents):
            raise SyncError("Unsafe review report directory")
        fd = os.open(report_path, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o600)
        with os.fdopen(fd, "w", encoding="utf-8") as stream:
            stream.write(payload)
    print(payload, end="", flush=True)


def synchronize(cwd, *, check_only=False, report_path=None):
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
    graph_check(cwd)
    git(cwd, "fetch", "--no-tags", "origin", MAIN_REF)
    base = git(cwd, "rev-parse", "FETCH_HEAD")
    ensure_current_base(cwd, base)
    if git(cwd, "rev-parse", "HEAD") != base or git(cwd, "status", "--porcelain"):
        raise SyncError("Synchronization implementation checkout is not the exact clean fork main")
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
    review = plan_ownership(cwd, base, upstream, tag)
    # The previously published mirror must be in the new upstream main ancestry.
    previous_mirror = remote_ref(cwd, MIRROR_REF)
    if previous_mirror and previous_mirror != mirror:
        git(cwd, "fetch", "--no-tags", "origin", MIRROR_REF)
        if git(cwd, "rev-parse", "FETCH_HEAD") != previous_mirror or not ancestor(cwd, previous_mirror, mirror):
            raise SyncError("Upstream mirror moved or was rewritten; no force push")
    if not check_only and previous_mirror != mirror:
        ensure_current_base(cwd, base)
        authenticated_push(cwd, mirror, MIRROR_REF, mirror=True)
    def emit(status):
        review.update(mode="check-only" if check_only else "synchronize", mirror=mirror, status=status)
        emit_review(review, report_path)
    if ancestor(cwd, upstream, base):
        review["tree"] = review["base_tree"]
        emit("ALREADY_SYNCHRONIZED")
        return
    if review["unsafe_checkout"]:
        emit("REVIEW_REQUIRED")
        if not check_only:
            raise SyncError("Unsafe upstream file type or Git metadata; owner review required before publication")
        return
    branch = f"sync/{tag}-{upstream[:12]}-{base[:12]}"
    ref = "refs/heads/" + branch
    with tempfile.TemporaryDirectory(prefix="instadmx-check-" if check_only else "instadmx-sync-") as directory:
        checkout = Path(directory) / "candidate"
        git(cwd, "worktree", "add", "--detach", str(checkout), base)
        try:
            try:
                head = prepare_merge(checkout, base, upstream, tag, report=review)
            except SyncError:
                if review["conflicts"]:
                    emit("CONFLICT_REVIEW_REQUIRED")
                raise
            if not head:
                raise SyncError("Unexpected no-op after merge preflight")
            candidate_review(checkout, review, head)
            tree = review["tree"]
            workflow_changes = candidate_workflow_changes(cwd, base, head)
            review["workflow_changes"] = workflow_changes.splitlines()
            review["review_required"] = review["review_required"] or bool(workflow_changes)
            emit("REVIEW_REQUIRED" if review["review_required"] else "MERGE_CLEAN")
            if check_only or review["review_required"]:
                if check_only:
                    return
                raise SyncError("Upstream candidate requires owner review before publication")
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
    parser.add_argument("--inspect-reviewed-merge", nargs=5, metavar=("BASE", "UPSTREAM", "TAG", "COMMIT", "TREE"),
                        help="Inspect an exact owner-resolved merge without publishing or changing the checkout")
    parser.add_argument("--report", type=Path, help="Write the immutable review report to a new local file")
    args = parser.parse_args()
    try:
        if args.inspect_reviewed_merge:
            if args.check_only:
                raise SyncError("Select only one read-only mode")
            emit_review(inspect_reviewed_merge(args.repo.resolve(), *args.inspect_reviewed_merge), args.report)
        else:
            synchronize(args.repo.resolve(), check_only=args.check_only, report_path=args.report)
    except (SyncError, OSError, ValueError, subprocess.TimeoutExpired) as exc:
        print(f"Synchronization stopped: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
