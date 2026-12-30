"""Replay the reviewed v1.22.0 delta over the independently verified M18 source."""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import subprocess
import tempfile

import instadmx_m18 as m18
import instadmx_equivalence as equivalence
import instadmx_retained_source as retained
import instadmx_source_drift as drift
from instadmx_reconstruct import export_tree, git, require, text, tree_delta, validate_output

BASE = {"commit": "bbeed7f71fa4812dcc363510d37f0d8559eab354",
        "tree": "8d7d8ae1a60ba2ce3e2c60858f10f147b880ee0a"}
UPSTREAM = {"commit": "ec1ac86e0d92866b609f7798f10ab40dfb1b0661",
            "tree": "b93ba4e291658a9a77c95e2d21270e22fa8d7fdf"}
STACK = "patches/m19/"
LOCK_PATH = STACK + "upstream.lock.json"
ENGINE = "scripts/instadmx_m19.py"
LOCK_SHA256 = "c2e171045f208b645b0b66e944a7efc74f0f6fd11cea1277194c3bc09d712143"


def load_lock(root):
    raw, mode = retained.read_file(root, LOCK_PATH)
    require(mode == "100644" and retained.sha(raw) == LOCK_SHA256, "M19 authority digest differs")
    lock = json.loads(raw, object_pairs_hook=retained.unique)
    require(lock["schema"] == "instadmx.m19.lock.v1" and lock["base"] == BASE
            and lock["upstream"] == UPSTREAM and lock["tag"] == "v1.22.0", "wrong active authority")
    seen = set()
    before = BASE["tree"]
    for i, row in enumerate(lock["patches"], 1):
        require(row["file"] == f"{i:02d}-reviewed.patch" and row["pre_tree"] == before
                and m18.OID.fullmatch(row["post_tree"]) and row["paths"]
                and not (seen & set(row["paths"])) and row["paths"] == sorted(set(row["paths"])),
                "invalid M19 patch chain")
        seen.update(row["paths"])
        before = row["post_tree"]
    require(seen and before == lock["projection_tree"], "incomplete M19 patch chain")
    return lock


def reconstruct(root, *, expected_commit=None, output=None, reconcile=None):
    root = Path(root).absolute()
    require(text(root, "rev-parse", "--show-toplevel") == str(root.resolve()), "not source root")
    require(text(root, "rev-parse", "--show-object-format") == "sha1", "unsupported object format")
    lock = load_lock(root)
    head = text(root, "rev-parse", "HEAD")
    require(expected_commit is None or expected_commit == head, "checkout SHA differs")
    history = equivalence.verify_history(root, head, {"historical_fork": BASE, "upstream": m18.UPSTREAM})
    require(text(root, "rev-parse", UPSTREAM["commit"] + "^{tree}") == UPSTREAM["tree"], "new upstream tree differs")
    git(root, "merge-base", "--is-ancestor", UPSTREAM["commit"], head)
    committed = drift.entries(root, head)
    migration = {ENGINE, LOCK_PATH} | {STACK + row["file"] for row in lock["patches"]}
    require(migration <= committed.keys(), "missing M19 migration files")
    require({p for p in committed if p.startswith(STACK)} == migration - {ENGINE}, "unexpected M19 files")
    drift.compare(committed, drift.index_entries(root), "index")
    require(not any(git(root, "ls-files", "--others", "-z").split(b"\0")), "untracked or ignored paths")
    captured = {}
    for path, (mode, oid) in committed.items():
        data, actual_mode = retained.read_file(root, path)
        require(actual_mode == mode and retained.blob(data) == oid, f"working-tree drift: {path}")
        captured[path] = data
    require(retained.sha(captured[LOCK_PATH]) == LOCK_SHA256, "authority changed during capture")
    provenance = json.loads(captured["config/instadmx-assets/instadmx-upstream.json"], object_pairs_hook=retained.unique)
    require(provenance == {"repository": "GoldRift/InstaDM", "tag": lock["tag"], **UPSTREAM},
            "active upstream provenance differs")
    expected = {p: entry for p, entry in committed.items() if p not in migration}
    common = Path(text(root, "rev-parse", "--path-format=absolute", "--git-common-dir"))
    dest = validate_output(root, output if output is not None else reconcile, common, existing=reconcile is not None)
    objects = text(root, "rev-parse", "--path-format=absolute", "--git-path", "objects")
    require("\n" not in objects and Path(objects).is_dir(), "invalid object store")
    with tempfile.TemporaryDirectory(prefix="instadmx-m19-") as directory:
        tmp = Path(directory)
        historical = tmp / "historical"
        git(tmp, "init", "--template=", str(historical))
        (historical / ".git/objects/info/alternates").write_text(objects + "\n")
        git(historical, "checkout", "--detach", BASE["commit"])
        old = m18.reconstruct(historical, expected_commit=BASE["commit"])
        repo = tmp / "replay.git"
        git(tmp, "init", "--bare", "--template=", str(repo))
        (repo / "objects/info/alternates").write_text(objects + "\n")
        m18.index_rows(repo, expected)
        reference = text(repo, "write-tree")
        require(reference == lock["projection_tree"], "unreviewed M19 projection tree")
        git(repo, "read-tree", BASE["tree"])
        for row in lock["patches"]:
            require(text(repo, "write-tree") == row["pre_tree"], "wrong M19 patch preimage")
            patch = captured[STACK + row["file"]]
            require(retained.sha(patch) == row["sha256"] and len(patch) == row["bytes"], "M19 patch bytes differ")
            git(repo, "apply", "--cached", "--binary", "--whitespace=nowarn", data=patch)
            actual = text(repo, "write-tree")
            require(actual == row["post_tree"] and sorted(tree_delta(repo, row["pre_tree"], actual)) == row["paths"],
                    "wrong M19 patch result or coverage")
        live = text(repo, "write-tree")
        require(live == reference, "M19 replay differs from committed projection")
        replay_entries = drift.entries(repo, live)
        drift.compare(expected, replay_entries, "replayed projection")
        actual_bytes = equivalence.fingerprint(repo, replay_entries)
        require(actual_bytes == equivalence.fingerprint(root, expected), "replayed M19 bytes differ")
        result = {"schema": "instadmx.m19.reconstruction.v1", "commit": head,
                  "upstream": UPSTREAM, "history": history, "lock_sha256": LOCK_SHA256,
                  "projection_tree": live, "historical_projection": old["projection_tree"],
                  "projected_paths": len(expected), "verified_paths": len(committed),
                  "patch_count": len(lock["patches"]), "content_sha256": equivalence.content_digest(actual_bytes)}
        require(text(root, "rev-parse", "HEAD") == head, "source HEAD changed")
        drift.compare(committed, drift.index_entries(root), "final index")
        require(not any(git(root, "ls-files", "--others", "-z").split(b"\0")), "untracked paths appeared")
        if dest is not None:
            def verify(archive):
                return equivalence.verify_archive(archive, repo, reference)
            if reconcile is not None:
                result["reconciled"] = verify(dest)
            else:
                result["export"] = export_tree(repo, live, dest, verify=verify)
        return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source-root", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--expected-commit")
    parser.add_argument("--verify-checkout", required=True, action="store_true")
    parser.add_argument("--verify-equivalence", required=True, action="store_true")
    group = parser.add_mutually_exclusive_group()
    group.add_argument("--output", type=Path)
    group.add_argument("--reconcile-output", type=Path)
    args = parser.parse_args()
    try:
        print(json.dumps(reconstruct(args.source_root, expected_commit=args.expected_commit,
                                     output=args.output, reconcile=args.reconcile_output), sort_keys=True))
    except (OSError, ValueError, KeyError, TypeError, subprocess.SubprocessError) as exc:
        parser.exit(2, f"Reconstruction refused: {exc}\n")


if __name__ == "__main__":
    main()
