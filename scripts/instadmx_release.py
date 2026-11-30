#!/usr/bin/env python3
"""Fork release versioning, exact APK verification and immutable publication."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys

REPOSITORY = "Mikeyphw/InstaDMX"
PACKAGE = "io.github.mikeyphw.instadmx"
ABIS = ("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
VERSION = re.compile(r"(0|[1-9][0-9]{0,3})\.(0|[1-9][0-9]?)\.(0|[1-9][0-9]?)-x\.([1-9][0-9]?)\Z")


def version_code(version):
    match = VERSION.fullmatch(version)
    if not match:
        raise ValueError("Invalid fork version")
    major, minor, patch, revision = map(int, match.groups())
    result = major * 1_000_000 + minor * 10_000 + patch * 100 + revision
    if not 0 < result <= 2_100_000_000:
        raise ValueError("Version code out of Android range")
    return result


def command(*args):
    return subprocess.run(args, check=True, capture_output=True, text=True, timeout=180).stdout.strip()


def manifest(dist, version, code):
    if code != version_code(version):
        raise ValueError("Version identity mismatch")
    apks = {}
    for abi in ABIS:
        name = f"instadmx-{version}-{abi}.apk"
        path = dist / name
        if path.is_symlink() or not path.is_file() or path.stat().st_size == 0:
            raise ValueError("Missing or unsafe APK: " + name)
        with path.open("rb") as file:
            digest = hashlib.file_digest(file, "sha256").hexdigest()
        apks[abi] = {"url": f"https://github.com/{REPOSITORY}/releases/download/instadmx-v{version}/{name}",
                     "size": path.stat().st_size, "sha256": digest}
    if {p.name for p in dist.glob("*.apk")} != {f"instadmx-{version}-{abi}.apk" for abi in ABIS}:
        raise ValueError("Unexpected APK inventory")
    return {"version": version, "versionCode": code, "notes": "", "apks": apks}


def verify(dist, version, code):
    result = manifest(dist, version, code)
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools" / os.environ["BUILD_TOOLS"]
    for abi in ABIS:
        path = str(dist / f"instadmx-{version}-{abi}.apk")
        command(str(tools / "apksigner"), "verify", "--min-sdk-version", "24", path)
        command(str(tools / "zipalign"), "-c", "-P", "16", "-v", "4", path)
        badging = command(str(tools / "aapt2"), "dump", "badging", path)
        for expected in (f"package: name='{PACKAGE}'", f"versionCode='{code}'", f"versionName='{version}'", f"native-code: '{abi}'"):
            if expected not in badging:
                raise ValueError("APK identity mismatch: " + abi)
    expected_sums = {f"./instadmx-{version}-{abi}.apk": result["apks"][abi]["sha256"] for abi in ABIS}
    actual_sums = {}
    for line in (dist / "SHA256SUMS").read_text().splitlines():
        digest, path = line.split(maxsplit=1)
        if path in actual_sums:
            raise ValueError("Duplicate checksum entry")
        actual_sums[path] = digest
    if actual_sums != expected_sums:
        raise ValueError("APK checksum manifest mismatch")
    return result


def publish(dist, version, code):
    if os.environ.get("GITHUB_REPOSITORY") != REPOSITORY:
        raise ValueError("Incorrect release repository")
    tag = "instadmx-v" + version
    if os.environ.get("TAG") != tag:
        raise ValueError("Incorrect release tag")
    head = command("git", "rev-parse", "HEAD")
    if os.environ.get("GITHUB_SHA") != head:
        raise ValueError("Release source identity changed")
    # No clobber, force-push, overwrite or deletion. A failed draft remains for review.
    releases = json.loads(command("gh", "release", "list", "--repo", REPOSITORY, "--limit", "100", "--json", "tagName,isDraft"))
    if any(r["tagName"] == tag for r in releases):
        raise ValueError("Release already exists; reconcile without replacing assets")
    for release in releases:
        old = release["tagName"].removeprefix("instadmx-v")
        if VERSION.fullmatch(old) and not release["isDraft"] and version_code(old) >= code:
            raise ValueError("Non-monotonic release version")
    result = verify(dist, version, code)
    provenance = json.loads(Path("config/instadmx-assets/instadmx-upstream.json").read_text())
    result["notes"] = f"Upstream {provenance['tag']} · InstaDMX source {head}"
    (dist / "latest.json").write_text(json.dumps(result, indent=2) + "\n")
    # A tag that already exists must resolve to this exact source, including annotated tags.
    refs = command("git", "ls-remote", "origin", f"refs/tags/{tag}", f"refs/tags/{tag}^{{}}")
    if refs:
        ref_map = {line.split()[1]: line.split()[0] for line in refs.splitlines()}
        if ref_map.get(f"refs/tags/{tag}^{{}}", ref_map.get(f"refs/tags/{tag}")) != head:
            raise ValueError("Existing release tag identifies different source")
    command("gh", "release", "create", tag, "--repo", REPOSITORY, "--target", head, "--title", "InstaDMX " + version, "--draft", "--notes", result["notes"])
    names = [str(dist / f"instadmx-{version}-{abi}.apk") for abi in ABIS] + [str(dist / "SHA256SUMS"), str(dist / "latest.json")]
    command("gh", "release", "upload", tag, "--repo", REPOSITORY, *names)
    # Query the actual draft inventory before making it visible to the updater.
    draft = json.loads(command("gh", "release", "view", tag, "--repo", REPOSITORY, "--json", "isDraft,assets"))
    local = {Path(name).name: Path(name).stat().st_size for name in names}
    remote = {a["name"]: a["size"] for a in draft["assets"]}
    if not draft["isDraft"] or remote != local:
        raise ValueError("Draft asset inventory mismatch")
    command("gh", "release", "edit", tag, "--repo", REPOSITORY, "--draft=false", "--latest")


def main():
    try:
        action = sys.argv[1]
        if action == "version":
            version = os.environ.get("GITHUB_REF_NAME", "").removeprefix("instadmx-v") if os.environ.get("GITHUB_REF_TYPE") == "tag" else os.environ.get("INPUT_VERSION", "")
            code = version_code(version)
            with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as out:
                out.write(f"version={version}\nversion_code={code}\ntag=instadmx-v{version}\n")
        else:
            version = os.environ["VERSION"]
            code = int(os.environ["VERSION_CODE"])
            dist = Path("build/dist")
            if action == "verify":
                verify(dist, version, code)
            elif action == "publish":
                publish(dist, version, code)
            else:
                raise ValueError("Unknown release action")
    except (OSError, ValueError, KeyError, IndexError, subprocess.SubprocessError) as exc:
        # subprocess errors can contain command arguments; never print them.
        print(f"Release refused: {type(exc).__name__}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
