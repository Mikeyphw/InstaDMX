"""Prepare an exact upstream merge without rewriting either repository's history."""
import argparse
import base64
import hashlib
import json
import os
import re
import stat
import subprocess
import sys
import tempfile
from pathlib import Path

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
    def __init__(self, message, *, status=None):
        super().__init__(message)
        self.status = status


class PushFailure(SyncError):
    """A fixed diagnostic, never a raw provider message or command environment."""
    def __init__(self, reason, exit_code, *, rejected):
        super().__init__(f"Git push failed: {reason} ({exit_code})", status="INFRASTRUCTURE_FAILURE")
        self.reason = reason
        self.exit_code = exit_code
        self.rejected = rejected


def classify_push_failure(result, ref):
    # Only an exact porcelain rejection for the requested destination is
    # evidence that the provider rejected the update. Never retain the text.
    rejected = False
    status = ""
    for line in result.stdout.splitlines():
        fields = line.split("\t", 2)
        if (len(fields) == 3 and fields[0] == "!"
                and fields[1].endswith(":" + ref)
                and fields[2].startswith(("[rejected]", "[remote rejected]"))):
            rejected = True
            status = fields[2].lower()
            break
    error = result.stderr.lower() + "\n" + status
    reason = "REMOTE_REJECTED" if rejected else "UNCLASSIFIED_PUSH_FAILURE"
    if rejected:
        if ("refusing to allow" in error and "workflow" in error
                and "permission" in error):
            reason = "WORKFLOW_PERMISSION_REQUIRED"
        elif "non-fast-forward" in status or "fetch first" in status:
            reason = "NON_FAST_FORWARD"
        elif "gh006" in error or "gh013" in error or "protected branch" in error:
            reason = "REPOSITORY_RULE_REJECTED"
    elif ("authentication failed" in error or "returned error: 401" in error
          or "returned error: 403" in error or "write access to repository not granted" in error):
        # Authentication messages are diagnostic only, not proof that the
        # remote did not accept an update before a transport error.
        reason = "AUTHORIZATION_REJECTED"
    elif "could not resolve host" in error:
        reason = "DNS_FAILURE"
    return PushFailure(reason, result.returncode, rejected=rejected)


FAILURES = (SyncError, OSError, ValueError, KeyError, TypeError, subprocess.SubprocessError)


class ReviewReceipt:
    """Reserve an exclusive report before work and retain the observed final outcome."""
    def __init__(self, path, report):
        self.path = Path(path).absolute() if path is not None else None
        self.report = report
        self.identity = None

    def payload(self):
        return (json.dumps(self.report, sort_keys=True) + "\n").encode("utf-8")

    @staticmethod
    def file_identity(value):
        if not stat.S_ISREG(value.st_mode):
            raise SyncError("Unsafe review report file")
        return value.st_dev, value.st_ino

    def __enter__(self):
        if self.path is not None:
            if any(parent.is_symlink() for parent in self.path.parents):
                raise SyncError("Unsafe review report directory")
            fd = os.open(self.path, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o600)
            with os.fdopen(fd, "wb") as stream:
                self.identity = self.file_identity(os.fstat(stream.fileno()))
                stream.write(self.payload())
                stream.flush()
                os.fsync(stream.fileno())
        return self

    def checkpoint(self):
        if self.path is None:
            return
        if any(parent.is_symlink() for parent in self.path.parents):
            raise SyncError("Unsafe review report directory")
        if self.file_identity(self.path.lstat()) != self.identity:
            raise SyncError("Review report identity changed")
        # The last complete checkpoint survives an interrupted update. The
        # private sibling is never a publication candidate or a second report.
        fd, name = tempfile.mkstemp(prefix=".instadmx-receipt-", dir=self.path.parent)
        temporary = Path(name)
        try:
            with os.fdopen(fd, "wb") as stream:
                stream.write(self.payload())
                stream.flush()
                os.fsync(stream.fileno())
                next_identity = self.file_identity(os.fstat(stream.fileno()))
            if self.file_identity(self.path.lstat()) != self.identity:
                raise SyncError("Review report identity changed")
            os.replace(temporary, self.path)
            self.identity = next_identity
        finally:
            temporary.unlink(missing_ok=True)

    def stage(self, name):
        self.report["stage"] = name
        self.checkpoint()

    def begin_action(self, operation, **identity):
        row = dict(operation=operation, state="ATTEMPTED", **identity)
        self.report["remote_actions"].append(row)
        self.checkpoint()
        return row

    def verify_action(self, row):
        row["state"] = "VERIFIED"
        self.checkpoint()

    def __exit__(self, kind, error, traceback):
        if error is not None:
            uncertain = False
            for action in self.report.get("remote_actions", ()):
                if action["state"] == "ATTEMPTED":
                    action["state"] = "UNCERTAIN"
                    uncertain = True
            status = getattr(error, "status", None)
            if uncertain:
                status = "REMOTE_OUTCOME_UNCERTAIN"
            elif status is None:
                if not isinstance(error, SyncError):
                    status = "INFRASTRUCTURE_FAILURE"
                elif self.report["stage"] in ("credential_preflight", "git_preflight", "source_preflight", "rehearsal", "hosted_pins", "reviewed_merge"):
                    status = "PREFLIGHT_REFUSED"
                else:
                    status = "OPERATION_REFUSED"
            if status.endswith("REVIEW_REQUIRED"):
                self.report["review_required"] = True
            if "build_eligible" in self.report:
                self.report["build_eligible"] = False
            self.report.update(status=status, result="FAILED" if uncertain or status == "INFRASTRUCTURE_FAILURE" else "REFUSED",
                               error_type=type(error).__name__)
        else:
            self.report["result"] = "REVIEW_REQUIRED" if self.report.get("review_required") else "COMPLETE"
        self.report["complete"] = True
        self.checkpoint()
        print(json.dumps(self.report, sort_keys=True), flush=True)
        return False


def run(cwd, *args, allowed=(0,), env=None, binary=False):
    operation = f"{args[0]} {args[1]}"
    push_ref = args[-1].rsplit(":", 1)[-1] if operation == "git push" and "--porcelain" in args else None
    if env is None:
        env = os.environ.copy()
    if args[0] == "git":
        env = env.copy()
        for key in tuple(env):
            if key.startswith("GIT_TRACE") or key in ("GIT_CURL_VERBOSE", "GH_TOKEN", "INSTADMX_MIRROR_TOKEN", "GITHUB_TOKEN"):
                env.pop(key, None)
        env["GIT_TERMINAL_PROMPT"] = "0"
        env["GIT_NO_REPLACE_OBJECTS"] = "1"
        # Repository-controlled operations must not execute local Git hooks.
        args = ("git", "-c", "core.hooksPath=/dev/null", *args[1:])
    elif args[0] == "gh":
        env = env.copy()
        env.pop("INSTADMX_MIRROR_TOKEN", None)
        env.pop("GITHUB_TOKEN", None)
        env.pop("GH_ENTERPRISE_TOKEN", None)
        env.pop("GH_DEBUG", None)
        env["GH_HOST"] = "github.com"
        env["GH_PROMPT_DISABLED"] = "1"
    try:
        result = subprocess.run(args, check=False, cwd=cwd, text=not binary, capture_output=True, timeout=120, env=env)
    except subprocess.TimeoutExpired:
        if push_ref is not None:
            raise PushFailure("TRANSPORT_TIMEOUT", 124, rejected=False) from None
        raise
    if result.returncode not in allowed:
        if push_ref is not None:
            raise classify_push_failure(result, push_ref)
        # Never print credentials, command arguments or raw subprocess output.
        raise SyncError(f"{operation} failed ({result.returncode})", status="INFRASTRUCTURE_FAILURE")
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


def git_execution_preflight(cwd):
    forbidden = {"GIT_DIR", "GIT_WORK_TREE", "GIT_COMMON_DIR", "GIT_INDEX_FILE",
                 "GIT_OBJECT_DIRECTORY", "GIT_ALTERNATE_OBJECT_DIRECTORIES", "GIT_NAMESPACE",
                 "GIT_CONFIG", "GIT_CONFIG_PARAMETERS", "GIT_CONFIG_COUNT", "GIT_EXTERNAL_DIFF",
                 "GIT_EXEC_PATH", "GIT_SSH", "GIT_SSH_COMMAND", "GIT_PROXY_COMMAND",
                 "GIT_ATTR_SOURCE", "GIT_CONFIG_SYSTEM", "GIT_SSL_NO_VERIFY", "GIT_CURL_VERBOSE"}
    if any(key in forbidden or key.startswith(("GIT_CONFIG_KEY_", "GIT_CONFIG_VALUE_", "GIT_TRACE"))
           for key in os.environ):
        raise SyncError("Inherited Git execution overrides refused")
    config = run(cwd, "git", "config", "--name-only", "--get-regexp",
                 r"^(trace2\..*|merge\..*\.driver|merge\.default|filter\..*\.(smudge|clean|process)|core\.(fsmonitor|attributesfile|worktree)|remote\..*\.(uploadpack|receivepack)|credential(\..*)?\.helper|diff\..*\.(command|textconv)|http(\..*)?\.(extraheader|sslverify))$",
                 allowed=(0, 1))
    if config.returncode != 1 or config.stdout:
        raise SyncError("Custom merge/checkout drivers refused (or unsafe Git execution configuration)")
    attributes = Path(git(cwd, "rev-parse", "--path-format=absolute", "--git-path", "info/attributes"))
    if attributes.is_symlink() or (attributes.exists() and (not attributes.is_file() or attributes.stat().st_size)):
        raise SyncError("External repository Git attributes refused")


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


OWNERS = ("protected", "fork", "integration", "upstream")


def matched_owners(path, policy):
    return [owner for owner in OWNERS if path in policy.get(owner + "_paths", ())
            or path.startswith(tuple(policy.get(owner + "_prefixes", ())))]


def ownership_inventory(cwd, base, policy):
    raw = run(cwd, "git", "ls-tree", "-r", "--name-only", "-z", base, binary=True).stdout
    if raw and not raw.endswith(b"\0"):
        raise SyncError("Incomplete ownership inventory")
    paths = set(raw.decode("utf-8").rstrip("\0").split("\0")) if raw else set()
    if not all(safe_policy_path(path) for path in paths):
        raise SyncError("Unsafe ownership inventory path")
    return {"precedence": ["hardcoded_protection", *OWNERS, "unknown"],
            "absent_explicit_paths": {owner: sorted(set(policy[owner + "_paths"]) - paths) for owner in OWNERS},
            "empty_prefixes": {owner: [prefix for prefix in policy.get(owner + "_prefixes", ())
                                      if not any(path.startswith(prefix) for path in paths)] for owner in OWNERS},
            "shadowed_explicit_paths": {owner: sorted(path for path in policy[owner + "_paths"]
                                                       if path_owner(path, policy) != owner) for owner in OWNERS},
            "unclassified_base_paths": sorted(path for path in paths if path_owner(path, policy) == "unknown")}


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
    git_execution_preflight(cwd)
    graph_check(cwd)
    prior = verify_upstream_continuity(cwd, base, upstream, upstream, tag)["commit"]
    return ownership_delta(cwd, base, upstream, prior, tag)


def ownership_delta(cwd, base, upstream, prior, tag):
    """Classify exact changes after the caller has validated provenance."""
    policy, digest = ownership_policy(cwd, base)
    inventory = ownership_inventory(cwd, base, policy)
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
        rows.append({"path": path, "owner": owner, "matched_owners": matched_owners(path, policy), "fork": f, "upstream": u,
                     "decision": "REVIEW" if reasons else "UPSTREAM_ONLY" if u else "KEEP_FORK",
                     "reasons": reasons, "unsafe_checkout": unsafe})
    return {"schema": "instadmx.sync-review.v1", "base": base, "base_tree": git(cwd, "rev-parse", base + "^{tree}"),
            "upstream": upstream, "upstream_tree": git(cwd, "rev-parse", upstream + "^{tree}"),
            "previous_upstream": prior, "tag": tag, "policy_sha256": digest,
            "paths": rows, "ownership_audit": inventory, "conflicts": [], "result_changes": [], "tree": None,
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


def additive_kotlin_imports(base, fork, upstream):
    """Merge only additive, unaliased imports; all other bytes must agree."""
    pattern = re.compile(rb"(?m)^import ((?:[A-Za-z_][A-Za-z_0-9]*\.)+[A-Za-z_][A-Za-z_0-9]*)\n")
    def split(data):
        matches = list(pattern.finditer(data))
        if not matches or len(matches) != len(re.findall(rb"(?m)^import\b", data)):
            return None
        if any(a.end() != b.start() for a, b in zip(matches, matches[1:])):
            return None
        imports = {m.group(1) for m in matches}
        if len(imports) != len(matches):
            return None
        prefix = data[:matches[0].start()]
        if not re.fullmatch(rb"package [A-Za-z_][A-Za-z_0-9]*(?:\.[A-Za-z_][A-Za-z_0-9]*)*\n\n*", prefix):
            return None
        return prefix, data[matches[-1].end():], imports
    a, b, c = map(split, (base, fork, upstream))
    if not all((a, b, c)) or a[:2] != b[:2] or a[:2] != c[:2]:
        return None
    if not (a[2] <= b[2] and a[2] <= c[2]):
        return None
    imports = b[2] | c[2]
    if len({item.rsplit(b".", 1)[-1] for item in imports}) != len(imports):
        return None
    return a[0] + b"".join(b"import " + item + b"\n" for item in sorted(imports)) + a[1]


def resolve_safe_conflicts(cwd, report, conflicts):
    """Resolve exact regular-file conflicts without discarding shared edits."""
    rows = {row["path"]: row for row in report["paths"]}
    resolved = []
    for conflict in conflicts:
        path, stages = conflict["path"], conflict["stages"]
        row = rows.get(path)
        if (not row or row["unsafe_checkout"] or set(stages) not in ({"1", "2", "3"}, {"2", "3"})
                or any(stage["mode"] != "100644" for stage in stages.values())):
            continue
        f, u = row["fork"], row["upstream"]
        if (not f or not u or f["status"] not in ("A", "M") or u["status"] not in ("A", "M")
                or f["new_blob"] != stages["2"]["blob"] or u["new_blob"] != stages["3"]["blob"]
                or f["new_mode"] != "100644" or u["new_mode"] != "100644"):
            continue
        prior = stages.get("1", {"blob": "0" * 40, "mode": "000000"})
        if any(d["old_blob"] != prior["blob"] or d["old_mode"] != prior["mode"] for d in (f, u)):
            continue
        if row["owner"] == "fork" and set(row["reasons"]) == {"FORK_PATH", "BOTH_CHANGED"}:
            strategy = "KEEP_FORK_OWNED"
            expected = stages["2"]["blob"]
            git(cwd, "--literal-pathspecs", "checkout", "--ours", "--", path)
        elif (row["owner"] in ("integration", "upstream") and path.endswith(".kt") and "1" in stages
              and set(row["reasons"]) <= {"INTEGRATION_PATH", "BOTH_CHANGED"}):
            content = additive_kotlin_imports(*(run(cwd, "git", "cat-file", "blob", stages[s]["blob"],
                                                     binary=True).stdout for s in ("1", "2", "3")))
            if content is None:
                continue
            strategy = "ADDITIVE_KOTLIN_IMPORTS"
            expected = hashlib.sha1(b"blob " + str(len(content)).encode() + b"\0" + content).hexdigest()
            file = cwd / path
            if file.is_symlink() or not file.is_file():
                raise SyncError("Unsafe conflict output path")
            file.write_bytes(content)
        else:
            continue
        git(cwd, "--literal-pathspecs", "add", "--", path)
        if git(cwd, "--literal-pathspecs", "ls-files", "--stage", "--", path) != f"100644 {expected} 0\t{path}":
            raise SyncError("Automatic conflict resolution index differs")
        resolved.append(dict(conflict, owner=row["owner"], strategy=strategy,
                             result_blob=expected, result_mode="100644"))
        row["reasons"] = []
        row["decision"] = "AUTO_RESOLVED"
    report["auto_resolutions"] = resolved
    report["review_required"] = any(row["reasons"] for row in rows.values())
    return conflict_index(cwd)


def candidate_review(cwd, report, head):
    """An auto candidate must change only expected upstream-only postimages and provenance."""
    base, upstream = report["base"], report["upstream"]
    if git(cwd, "show", "-s", "--format=%P", head).split() != [base, upstream]:
        raise SyncError("Unexpected merge ancestry")
    changes = delta(cwd, base, head)
    paths = {row["path"]: row for row in report["paths"]}
    resolutions = {row["path"]: row for row in report.get("auto_resolutions", [])}
    for path, resolution in resolutions.items():
        if git(cwd, "--literal-pathspecs", "ls-tree", head, "--", path) != (
                f'{resolution["result_mode"]} blob {resolution["result_blob"]}\t{path}'):
            raise SyncError("Automatic conflict resolution postimage differs")
    for path, actual in sorted(changes.items()):
        expected = paths.get(path, {}).get("upstream")
        matches = (expected is not None and actual["new_mode"] == expected["new_mode"]
                   and actual["new_blob"] == expected["new_blob"])
        reason = None
        if path != PROVENANCE:
            if path in resolutions:
                pass
            elif not matches:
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
    git_execution_preflight(cwd)
    graph_check(cwd)
    if git(cwd, "status", "--porcelain") or git(cwd, "rev-parse", "HEAD") != base:
        raise SyncError("Expected a clean checkout at the pinned base")
    if ancestor(cwd, upstream, base):
        return None
    if report is not None and report["unsafe_checkout"]:
        raise SyncError("Unsafe candidate checkout refused")
    result = run(cwd, "git", "merge", "--no-ff", "--no-commit", upstream, allowed=(0, 1))
    if result.returncode:
        try:
            conflicts = conflict_index(cwd)
            if report is not None:
                owners = {row["path"]: row["owner"] for row in report["paths"]}
                report["conflicts"] = [dict(row, owner=owners.get(row["path"], "unknown")) for row in conflicts]
                if conflicts:
                    remaining = resolve_safe_conflicts(cwd, report, conflicts)
                    report["conflicts"] = [dict(row, owner=owners.get(row["path"], "unknown")) for row in remaining]
                    if not remaining:
                        conflicts = []
                    else:
                        report["review_required"] = True
            if not conflicts and report is not None and report.get("auto_resolutions"):
                if git(cwd, "rev-parse", "--verify", "MERGE_HEAD") != upstream:
                    raise SyncError("Automatic conflict resolution lost merge ancestry")
            else:
                raise SyncError("Upstream merge conflict; exact index evidence recorded" if conflicts else "Upstream merge failed without conflict index")
        except Exception:
            if run(cwd, "git", "rev-parse", "--verify", "MERGE_HEAD", allowed=(0, 128)).returncode == 0:
                git(cwd, "merge", "--abort")
            if git(cwd, "rev-parse", "HEAD") != base or git(cwd, "status", "--porcelain"):
                raise SyncError("Merge abort could not restore the exact base")
            raise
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



def maybe_enable_auto_merge(cwd, number, head, *, base=None, receipt=None):
    if not SHA.fullmatch(head) or type(number) is not int or number <= 0:
        raise SyncError("Invalid PR identity")
    def retained(reason):
        print(reason)
        return {"status": "PR_RETAINED_PROTECTION_UNVERIFIED", "auto_merge_method": None, "review_required": True}
    identity = json.loads(gh(cwd, "api", f"repos/{REPO}"))
    if not identity.get("allow_auto_merge"):
        return retained("Auto-merge disabled by repository configuration; PR retained")
    try:
        protection = json.loads(gh(cwd, "api", f"repos/{REPO}/branches/main/protection/required_status_checks"))
    except SyncError:
        return retained("Cannot verify required branch protection; PR retained for manual review")
    checks = set(protection.get("contexts", [])) | {item.get("context") for item in protection.get("checks", [])}
    if "InstaDMX required CI" not in checks or protection.get("strict") is not True:
        return retained("Strict required CI check 'InstaDMX required CI' not configured; PR retained")
    try:
        admins = json.loads(gh(cwd, "api", f"repos/{REPO}/branches/main/protection/enforce_admins"))
    except SyncError:
        return retained("Cannot verify administrator enforcement; PR retained for manual review")
    if admins.get("enabled") is not True or identity.get("allow_merge_commit") is not True:
        return retained("Protected merge commits unavailable; PR retained for manual review")

    def observe():
        pr = json.loads(gh(cwd, "pr", "view", str(number), "--repo", REPO, "--json",
                           "headRefOid,baseRefName,state,autoMergeRequest,mergeCommit"))
        if pr.get("headRefOid") != head or pr.get("baseRefName") != "main":
            raise SyncError("PR identity changed")
        if pr.get("state") == "MERGED":
            merged = (pr.get("mergeCommit") or {}).get("oid")
            if not base or not isinstance(merged, str) or not SHA.fullmatch(merged):
                raise SyncError("Completed merge identity unavailable")
            git(cwd, "fetch", "--no-tags", "origin", MAIN_REF)
            observed_main = git(cwd, "rev-parse", "FETCH_HEAD")
            if (remote_ref(cwd, MAIN_REF) != observed_main or not ancestor(cwd, merged, observed_main)
                    or git(cwd, "show", "-s", "--format=%P", merged).split() != [base, head]
                    or git(cwd, "rev-parse", merged + "^{tree}") != git(cwd, "rev-parse", head + "^{tree}")):
                raise SyncError("Completed merge ancestry or tree differs")
            return {"status": "MERGED_VERIFIED", "auto_merge_method": "MERGE", "merge_commit": merged, "pr_state": "MERGED"}
        if pr.get("state") != "OPEN":
            raise SyncError("PR identity changed")
        request = pr.get("autoMergeRequest")
        if request is None:
            return None
        if not isinstance(request, dict) or request.get("mergeMethod") != "MERGE":
            raise SyncError("Existing auto-merge method is not MERGE; owner review required", status="AUTO_MERGE_REVIEW_REQUIRED")
        if base is not None:
            ensure_current_base(cwd, base)
        return {"status": "AUTO_MERGE_REQUEST_VERIFIED", "auto_merge_method": "MERGE"}

    observed = observe()
    if observed is not None:
        return observed
    if base is not None:
        ensure_current_base(cwd, base)
    action = receipt.begin_action("request_auto_merge", pr_number=number, head=head, method="MERGE") if receipt else None
    try:
        gh(cwd, "pr", "merge", str(number), "--repo", REPO, "--auto", "--merge", "--match-head-commit", head)
    except (SyncError, OSError, subprocess.SubprocessError):
        # The provider may have accepted the write before the transport failed.
        # Read back once; never replay an uncertain mutation.
        observed = observe()
        if observed is None:
            raise
    else:
        observed = observe()
        if observed is None:
            raise SyncError("Auto-merge request not observed after mutation")
    if receipt:
        receipt.verify_action(action)
    return observed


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
    # The mirror uses its own credential; an explicitly configured PAT can trigger upstream workflows.
    env = os.environ.copy()
    for key in list(env):
        if key.startswith(("GIT_CONFIG_KEY_", "GIT_CONFIG_VALUE_")) or key in ("GIT_CONFIG_COUNT", "GIT_CONFIG_PARAMETERS"):
            env.pop(key)
    header = base64.b64encode(("x-access-token:" + token).encode()).decode()
    settings = (("http.extraHeader", ""), (f"http.{push_url}.extraHeader", "AUTHORIZATION: basic " + header),
                ("credential.helper", ""), ("http.followRedirects", "false"))
    env["GIT_CONFIG_COUNT"] = str(len(settings))
    for i, (key, value) in enumerate(settings):
        env[f"GIT_CONFIG_KEY_{i}"] = key
        env[f"GIT_CONFIG_VALUE_{i}"] = value
    run(cwd, "git", "push", "--porcelain", "--no-follow-tags", "--recurse-submodules=no", "origin", f"{head}:{ref}", env=env)
    if remote_ref(cwd, ref) != head:
        raise SyncError("Remote push readback differs from intended commit")


def publish_ref(cwd, receipt, head, ref, *, mirror, before):
    action = receipt.begin_action("publish_mirror" if mirror else "publish_candidate", ref=ref, head=head)
    try:
        authenticated_push(cwd, head, ref, mirror=mirror)
    except PushFailure as error:
        action.update(reason=error.reason, push_exit=error.exit_code)
        try:
            observed = remote_ref(cwd, ref)
        except FAILURES:
            action["readback"] = "UNAVAILABLE"
            receipt.checkpoint()
            raise error from None
        action["observed_head"] = observed
        if observed == head:
            action["readback"] = "MATCHED_AFTER_FAILURE"
            receipt.verify_action(action)
            return
        action["readback"] = "UNCHANGED" if observed == before else "DIFFERENT"
        if observed == before and error.rejected:
            action["state"] = "REJECTED"
            receipt.checkpoint()
            raise SyncError(f"Git push rejected: {error.reason}", status="MIRROR_PUSH_REJECTED" if mirror else "CANDIDATE_PUSH_REJECTED") from None
        receipt.checkpoint()
        raise
    receipt.verify_action(action)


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
        if not git(cwd, "ls-tree", base, "--", PROVENANCE).startswith("100644 blob "):
            raise SyncError("Unsafe committed upstream provenance mode")
        prior = json.loads(git(cwd, "show", f"{base}:{PROVENANCE}"), object_pairs_hook=unique_object)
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
    return prior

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
    report = {"schema": "instadmx.sync-review.v1", "mode": "check-only" if check_only else "synchronize",
              "status": "IN_PROGRESS", "stage": "credential_preflight", "complete": False,
              "remote_actions": [], "publication_authorized": False}
    with ReviewReceipt(report_path, report) as receipt:
        _synchronize(cwd, check_only, receipt)
    return report


def _synchronize(cwd, check_only, receipt):
    review = receipt.report
    if os.environ.get("GITHUB_REPOSITORY") != REPO:
        raise SyncError("The exact fork is required")
    if not os.environ.get("GH_TOKEN", "").strip():
        review["credential_reason"] = "MISSING_API_TOKEN" if check_only else "MISSING_INSTADMX_SYNC_TOKEN"
        raise SyncError("The exact fork and an authorized API token are required", status="CREDENTIAL_REFUSED")
    if os.environ.get("GITHUB_REF") != MAIN_REF:
        raise SyncError("Synchronization must run from main")
    if not check_only:
        mirror_token = os.environ.get("INSTADMX_MIRROR_TOKEN", "")
        if not mirror_token.strip() or mirror_token == os.environ["GH_TOKEN"]:
            review["credential_reason"] = "MISSING_OR_NONINDEPENDENT_MIRROR_TOKEN"
            raise SyncError("A separate mirror token is required", status="CREDENTIAL_REFUSED")
    receipt.stage("git_preflight")
    git_execution_preflight(cwd)
    graph_check(cwd)
    receipt.stage("source_preflight")
    identity = json.loads(gh(cwd, "api", f"repos/{REPO}"))
    if identity.get("id") != FORK_ID or (identity.get("parent") or {}).get("id") != UPSTREAM_ID or identity.get("default_branch") != "main":
        raise SyncError("Fork identity mismatch")
    if not check_only and (identity.get("permissions") or {}).get("push") is not True:
        review["credential_reason"] = "FORK_PUSH_PERMISSION_UNVERIFIED"
        raise SyncError("Cannot verify fork push permission for synchronization token", status="CREDENTIAL_REFUSED")
    verify_origin(cwd)
    git(cwd, "fetch", "--no-tags", "origin", MAIN_REF)
    base = git(cwd, "rev-parse", "FETCH_HEAD")
    ensure_current_base(cwd, base)
    if git(cwd, "rev-parse", "HEAD") != base or git(cwd, "status", "--porcelain"):
        raise SyncError("Synchronization implementation checkout is not the exact clean fork main")
    review["base"] = base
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
    prior = verify_upstream_continuity(cwd, base, upstream, mirror, tag)
    review.update(plan_ownership(cwd, base, upstream, tag), mirror=mirror,
                  recorded_provenance=prior, expected_provenance={"repository": UPSTREAM, "tag": tag,
                  "commit": upstream, "tree": git(cwd, "rev-parse", upstream + "^{tree}")})
    integrated = ancestor(cwd, upstream, base)
    if integrated and prior != review["expected_provenance"]:
        review.update(tree=review["base_tree"], review_required=True, status="PROVENANCE_REVIEW_REQUIRED")
        if not check_only:
            raise SyncError("Integrated source has stale stable provenance; owner review required", status="PROVENANCE_REVIEW_REQUIRED")
        return
    receipt.stage("mirror_reconciliation")
    previous_mirror = remote_ref(cwd, MIRROR_REF)
    review["previous_mirror"] = previous_mirror
    if previous_mirror and previous_mirror != mirror:
        git(cwd, "fetch", "--no-tags", "origin", MIRROR_REF)
        if git(cwd, "rev-parse", "FETCH_HEAD") != previous_mirror or not ancestor(cwd, previous_mirror, mirror):
            raise SyncError("Upstream mirror moved or was rewritten; no force push")
    if not check_only and previous_mirror != mirror:
        ensure_current_base(cwd, base)
        publish_ref(cwd, receipt, mirror, MIRROR_REF, mirror=True, before=previous_mirror)
    if integrated:
        review.update(tree=review["base_tree"], status="ALREADY_SYNCHRONIZED", review_required=False)
        return
    if review["unsafe_checkout"]:
        review["status"] = "REVIEW_REQUIRED"
        if not check_only:
            raise SyncError("Unsafe upstream file type or Git metadata; owner review required before publication", status="REVIEW_REQUIRED")
        return
    receipt.stage("candidate_rehearsal")
    branch = f"sync/{tag}-{upstream[:12]}-{base[:12]}"
    ref = "refs/heads/" + branch
    review["candidate_ref"] = ref
    with tempfile.TemporaryDirectory(prefix="instadmx-check-" if check_only else "instadmx-sync-") as directory:
        checkout = Path(directory) / "candidate"
        git_execution_preflight(cwd)
        git(cwd, "worktree", "add", "--detach", str(checkout), base)
        try:
            try:
                head = prepare_merge(checkout, base, upstream, tag, report=review)
            except SyncError as exc:
                if review["conflicts"]:
                    exc.status = "CONFLICT_REVIEW_REQUIRED"
                raise
            if not head:
                raise SyncError("Unexpected no-op after merge preflight")
            candidate_review(checkout, review, head)
            tree = review["tree"]
            workflow_changes = candidate_workflow_changes(cwd, base, head)
            review["workflow_changes"] = workflow_changes.splitlines()
            review["review_required"] = review["review_required"] or bool(workflow_changes)
            review["status"] = "REVIEW_REQUIRED" if review["review_required"] else "MERGE_CLEAN"
            if check_only or review["review_required"]:
                if check_only:
                    return
                raise SyncError("Upstream candidate requires owner review before publication", status="REVIEW_REQUIRED")
            review["publication_authorized"] = True
            receipt.stage("pr_reconciliation")
            ensure_current_base(cwd, base)
            existing = json.loads(gh(cwd, "pr", "list", "--repo", REPO, "--head", branch, "--base", "main", "--state", "all", "--json", "number,headRefOid,state"))
            if not isinstance(existing, list) or len(existing) > 1:
                raise SyncError("Ambiguous existing synchronization PRs")
            if existing and existing[0].get("state") in ("CLOSED", "MERGED"):
                closed_head = existing[0].get("headRefOid", "")
                if not isinstance(closed_head, str) or not SHA.fullmatch(closed_head):
                    raise SyncError("Invalid closed synchronization PR head")
                verify_pr(cwd, existing[0]["number"], branch, closed_head, base, expected_state="closed")
                review.update(status="PR_CLOSED_RETAINED", pr_number=existing[0]["number"], pr_head=closed_head)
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
                publish_ref(cwd, receipt, head, ref, mirror=False, before=published)
            review["candidate"] = head
            ensure_current_base(cwd, base)
            if remote_ref(cwd, ref) != head:
                raise SyncError("Candidate branch changed before PR reconciliation")
            creation = None
            if not existing:
                creation = receipt.begin_action("create_pr", ref=ref, head=head, base=base)
                gh(cwd, "pr", "create", "--repo", REPO, "--base", "main", "--head", branch,
                   "--title", f"Synchronize InstaDM {tag}", "--body", f"Upstream commit `{upstream}`; base `{base}`. Required hosted CI and independent acceptance apply.")
                existing = json.loads(gh(cwd, "pr", "list", "--repo", REPO, "--head", branch, "--base", "main", "--state", "all", "--json", "number,headRefOid,state"))
            if (not isinstance(existing, list) or len(existing) != 1
                    or existing[0].get("headRefOid") != head or existing[0].get("state") != "OPEN"):
                raise SyncError("PR has not been reconciled with the verified candidate")
            pr = verify_pr(cwd, existing[0]["number"], branch, head, base)
            review.update(pr_number=existing[0]["number"], pr_head=head, pr_state="OPEN")
            if creation is not None:
                creation["pr_number"] = existing[0]["number"]
                receipt.verify_action(creation)
            if pr.get("draft") is True:
                review.update(status="PR_DRAFT_RETAINED", review_required=True)
                print("Synchronization PR is a draft; retained for manual review")
                return
            receipt.stage("auto_merge")
            review.update(maybe_enable_auto_merge(cwd, existing[0]["number"], head, base=base, receipt=receipt))
        finally:
            # Preserve the failing operation stage if cleanup itself succeeds.
            try:
                git(cwd, "worktree", "remove", "--force", str(checkout))
            except FAILURES:
                review["cleanup"] = "FAILED"
                raise
            else:
                review["cleanup"] = "VERIFIED"


def seed_mirror(cwd, *, report_path):
    """Create the missing raw mirror once, from the already reviewed stable ancestor."""
    seed = "0b0234eb4745afe7614d478a62a1016050fdea21"
    tree = "fc279a14477b9c8379bf68d3092adece8b2d1434"
    workflow = "100644 blob 8ad1d9584c7454444aa2471a6d8ae27b2e8961f3\t.github/workflows/release.yml"
    report = {"schema": "instadmx.sync-review.v1", "mode": "seed-mirror",
              "stage": "credential_preflight", "status": "IN_PROGRESS", "complete": False,
              "publication_authorized": False, "remote_actions": [], "seed": seed, "seed_tree": tree}
    if report_path is None:
        raise SyncError("Mirror seed requires a new report path")
    with ReviewReceipt(report_path, report) as receipt:
        # Use only the owner's locally authenticated gh account, never either
        # automated synchronization credential or a hosted workflow context.
        if any(key in os.environ for key in ("GITHUB_ACTIONS", "GITHUB_REPOSITORY", "GH_TOKEN",
                                             "GITHUB_TOKEN", "INSTADMX_MIRROR_TOKEN", "GH_ENTERPRISE_TOKEN")):
            raise SyncError("Mirror seed requires the local owner login without token overrides", status="CREDENTIAL_REFUSED")
        if json.loads(gh(cwd, "api", "user")).get("login") != "Mikeyphw":
            raise SyncError("Mirror seed requires the exact owner login", status="CREDENTIAL_REFUSED")
        identity = json.loads(gh(cwd, "api", f"repos/{REPO}"))
        if (identity.get("id") != FORK_ID or (identity.get("parent") or {}).get("id") != UPSTREAM_ID
                or identity.get("default_branch") != "main" or (identity.get("permissions") or {}).get("push") is not True):
            raise SyncError("Mirror seed fork identity or push permission not verified", status="CREDENTIAL_REFUSED")
        receipt.stage("source_preflight")
        git_execution_preflight(cwd)
        graph_check(cwd)
        verify_origin(cwd)
        base = remote_ref(cwd, MAIN_REF)
        expected = {"repository": UPSTREAM, "tag": "v1.16.0", "commit": seed, "tree": tree}
        if (base is None or recorded_provenance(cwd, base) != expected or not ancestor(cwd, seed, base)
                or git(cwd, "rev-parse", seed + "^{tree}") != tree):
            raise SyncError("Mirror seed stable ancestry or provenance differs; owner review required")
        # The pinned release workflow only triggers for v* tags or explicit
        # dispatch. No tag, candidate, workflow file or main update is requested.
        if git(cwd, "ls-tree", "-r", seed, "--", ".github/workflows", ".github/actions") != workflow:
            raise SyncError("Mirror seed workflow inventory differs; owner review required")
        report.update(base=base, seed_workflow_blob=workflow.split()[2], mirror_seed_authorized=True)
        receipt.stage("mirror_reconciliation")
        observed = remote_ref(cwd, MIRROR_REF)
        report["previous_mirror"] = observed
        if observed == seed:
            report["status"] = "MIRROR_SEED_ALREADY_PRESENT"
            return report
        if observed is not None:
            raise SyncError("Mirror already exists at another commit; no update authorized", status="MIRROR_SEED_REVIEW_REQUIRED")
        ensure_current_base(cwd, base)
        action = receipt.begin_action("seed_mirror", ref=MIRROR_REF, head=seed)
        # GitHub create-ref is create-only; it cannot rewind an existing branch.
        # Read back after success or a lost response, never retry the POST.
        try:
            gh(cwd, "api", "--method", "POST", f"repos/{REPO}/git/refs", "-f", f"ref={MIRROR_REF}", "-f", f"sha={seed}")
        except FAILURES:
            if remote_ref(cwd, MIRROR_REF) != seed:
                raise
        else:
            if remote_ref(cwd, MIRROR_REF) != seed:
                raise SyncError("Mirror seed readback differs from exact reviewed commit")
        receipt.verify_action(action)
        report["status"] = "MIRROR_SEED_VERIFIED"
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", type=Path, default=Path.cwd())
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--check-only", action="store_true", help="Rehearse the stable upstream merge without publishing anything")
    modes.add_argument("--seed-mirror", action="store_true", help="Owner-only creation of the missing mirror from the pinned, already integrated v1.16.0 commit")
    modes.add_argument("--inspect-reviewed-merge", nargs=5, metavar=("BASE", "UPSTREAM", "TAG", "COMMIT", "TREE"),
                        help="Inspect an exact owner-resolved merge without publishing or changing the checkout")
    parser.add_argument("--report", type=Path, help="Write the immutable review report to a new local file")
    args = parser.parse_args()
    try:
        if args.seed_mirror:
            seed_mirror(args.repo.resolve(), report_path=args.report)
        elif args.inspect_reviewed_merge:
            report = {"schema": "instadmx.sync-review.v1", "mode": "inspect-reviewed-merge",
                      "stage": "reviewed_merge", "status": "IN_PROGRESS", "complete": False,
                      "remote_actions": [], "publication_authorized": False}
            with ReviewReceipt(args.report, report):
                report.update(inspect_reviewed_merge(args.repo.resolve(), *args.inspect_reviewed_merge))
        else:
            synchronize(args.repo.resolve(), check_only=args.check_only, report_path=args.report)
    except FAILURES as exc:
        # Only controlled SyncError messages may be printed; exceptions from
        # JSON, subprocesses and files can contain credentials or raw input.
        print("Synchronization stopped: " + (str(exc) if isinstance(exc, SyncError) else type(exc).__name__), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
