"""Fork release versioning, exact APK verification and immutable publication."""
import hashlib
import importlib.util
import json
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

# Resolve the sibling compatibility verifier by path, including when tests load this
# module via importlib rather than executing it as a script.
_spec = importlib.util.spec_from_file_location("instadmx_compat", Path(__file__).with_name("instadmx_compat.py"))
compat = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(compat)

REPOSITORY = "Mikeyphw/InstaDMX"
PACKAGE = "io.github.mikeyphw.instadmx"
MAX_APK_BYTES = 512 * 1024 * 1024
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
        if path.is_symlink() or not path.is_file() or not 0 < path.stat().st_size <= MAX_APK_BYTES:
            raise ValueError("Missing or unsafe APK: " + name)
        with path.open("rb") as file:
            digest = hashlib.file_digest(file, "sha256").hexdigest()
        apks[abi] = {"url": f"https://github.com/{REPOSITORY}/releases/download/instadmx-v{version}/{name}",
                     "size": path.stat().st_size, "sha256": digest}
    if {p.name for p in dist.glob("*.apk")} != {f"instadmx-{version}-{abi}.apk" for abi in ABIS}:
        raise ValueError("Unexpected APK inventory")
    return {"version": version, "versionCode": code, "notes": "", "apks": apks}


def verify_release_badging(text, version, code, abi):
    compat.verify_badging(text, "release")
    lines = text.splitlines()
    package = next(line for line in lines if line.startswith("package:"))
    for field, expected in (("versionCode", str(code)), ("versionName", version)):
        values = re.findall(r"(?:^|\s)" + field + r"='([^']*)'", package)
        if values != [expected]:
            raise ValueError("APK version identity mismatch: " + abi)
    native = [line for line in lines if line.startswith("native-code:")]
    if len(native) != 1 or native[0] != f"native-code: '{abi}'":
        raise ValueError("APK ABI identity mismatch: " + abi)


def signer_digest(text):
    digests = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})\s*$", text, re.MULTILINE)
    if len(digests) != 1:
        raise ValueError("Expected exactly one APK signer certificate")
    return digests[0].lower()


def verify(dist, version, code):
    result = manifest(dist, version, code)
    root = Path.cwd()
    compat.verify_source(root)
    bridge = compat.verify_aar(root / "app/libs/igcore.aar")
    provenance = (root / compat.PROVENANCE).read_bytes()
    expected_signer = os.environ.get("INSTADMX_EXPECTED_SIGNER_SHA256", "").lower()
    if not re.fullmatch(r"[0-9a-f]{64}", expected_signer):
        raise ValueError("Missing independently derived signing certificate fingerprint")
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools" / os.environ["BUILD_TOOLS"]
    for abi in ABIS:
        apk = dist / f"instadmx-{version}-{abi}.apk"
        digest = compat.verify_apk_archive(apk, provenance, {abi: bridge[abi]}, abis={abi})
        if digest != result["apks"][abi]["sha256"]:
            raise ValueError("APK changed during qualification: " + abi)
        path = str(apk)
        signer = command(str(tools / "apksigner"), "verify", "--print-certs", "--min-sdk-version", "24", path)
        if signer_digest(signer) != expected_signer:
            raise ValueError("APK signer differs from configured fork signing certificate: " + abi)
        command(str(tools / "zipalign"), "-c", "-P", "16", "-v", "4", path)
        verify_release_badging(command(str(tools / "aapt2"), "dump", "badging", path), version, code, abi)
        if compat.file_sha256(apk) != digest:
            raise ValueError("APK changed during verification: " + abi)
    expected_sums = {f"./instadmx-{version}-{abi}.apk": result["apks"][abi]["sha256"] for abi in ABIS}
    actual_sums = {}
    sums = dist / "SHA256SUMS"
    if not sums.is_file() or sums.is_symlink():
        raise ValueError("Missing or unsafe APK checksum manifest")
    for line in sums.read_text().splitlines():
        digest, path = line.split(maxsplit=1)
        if path in actual_sums:
            raise ValueError("Duplicate checksum entry")
        actual_sums[path] = digest
    if actual_sums != expected_sums:
        raise ValueError("APK checksum manifest mismatch")
    return result



def build_signed(root, version, code, receipt_path):
    """Hosted-only signed compilation, after an independently sealed bridge."""
    if os.environ.get("GITHUB_ACTIONS") != "true":
        raise ValueError("Signed compilation is hosted only")
    if code != version_code(version):
        raise ValueError("Version identity mismatch")
    head = os.environ.get("GITHUB_SHA", "")
    if not re.fullmatch(r"[0-9a-f]{40}", head):
        raise ValueError("Missing release checkout SHA")
    dist = root / "build/dist"
    if dist.exists() or dist.is_symlink():
        raise ValueError("Stale release distribution")
    if not receipt_path.is_file() or receipt_path.is_symlink():
        raise ValueError("Missing or unsafe release bridge receipt")
    raw = receipt_path.read_bytes()
    receipt = json.loads(raw)
    if compat.capture_ci_bridge(root, head) != receipt:
        raise ValueError("Pre-compilation bridge receipt differs")
    for name in ("INSTADM_KEYSTORE", "INSTADM_KEYSTORE_PASSWORD", "INSTADM_KEY_ALIAS", "INSTADM_KEY_PASSWORD"):
        if not os.environ.get(name):
            raise ValueError("Missing signing configuration")
    key = Path(os.environ["INSTADM_KEYSTORE"])
    if not key.is_absolute() or not key.is_file() or key.is_symlink():
        raise ValueError("Unsafe signing key path")
    subprocess.run([str(root / "gradlew"), ":app:assembleRelease", "-Pinstadm.abiSplits=true",
                    "--no-daemon", "--no-configuration-cache", "--no-parallel", "--max-workers=1",
                    "-Dorg.gradle.jvmargs=-Xmx6144m -Dfile.encoding=UTF-8",
                    "-Pkotlin.daemon.jvmargs=-Xmx2048m", f"-PversionCode={code}",
                    f"-PversionName={version}"], cwd=root, check=True, timeout=2400)
    if compat.bridge_receipt(root, head) != receipt or receipt_path.read_bytes() != raw:
        raise ValueError("Bridge receipt changed during signed build")
    output = root / "app/build/outputs/apk/release"
    expected = {f"app-{abi}-release.apk": abi for abi in ABIS}
    files = list(output.glob("*.apk"))
    if output.is_symlink() or {p.name for p in files} != set(expected):
        raise ValueError("Unexpected signed APK inventory")
    if any(p.is_symlink() or not p.is_file() or not 0 < p.stat().st_size <= MAX_APK_BYTES for p in files):
        raise ValueError("Unsafe signed APK output")
    dist.mkdir(parents=True, exist_ok=False)
    for path in files:
        destination = dist / f"instadmx-{version}-{expected[path.name]}.apk"
        with path.open("rb") as source, destination.open("xb") as target:
            shutil.copyfileobj(source, target)
        if compat.file_sha256(path) != compat.file_sha256(destination):
            raise ValueError("APK copy changed")
    with (dist / "SHA256SUMS").open("x", encoding="utf-8") as sums:
        for path in sorted(dist.glob("*.apk")):
            sums.write(f"{compat.file_sha256(path)}  ./{path.name}\n")


def json_bytes(value):
    return (json.dumps(value, indent=2, sort_keys=True) + "\n").encode("utf-8")


def qualify(dist, version, code, receipt_path, *, existing=False):
    """Bind the release to the pre-build bridge, actual JVM reports and signed bytes."""
    root = Path.cwd()
    head = os.environ.get("GITHUB_SHA", "")
    if not re.fullmatch(r"[0-9a-f]{40}", head):
        raise ValueError("Missing release checkout SHA")
    if not receipt_path.is_file() or receipt_path.is_symlink():
        raise ValueError("Missing or unsafe release bridge receipt")
    receipt_raw = receipt_path.read_bytes()
    receipt = json.loads(receipt_raw)
    if compat.bridge_receipt(root, head) != receipt:
        raise ValueError("Release bridge receipt differs from pre-compilation source or AAR")
    manifest_path = dist / "latest.json"
    evidence_path = dist / "release-evidence.json"
    paths = (manifest_path, evidence_path)
    if not dist.is_dir() or dist.is_symlink():
        raise ValueError("Invalid release distribution directory")
    expected_names = {f"instadmx-{version}-{abi}.apk" for abi in ABIS} | {"SHA256SUMS"}
    if existing:
        expected_names.update(path.name for path in paths)
    elif any(path.exists() or path.is_symlink() for path in paths):
        raise ValueError("Release manifest or evidence already exists")
    if ({path.name for path in dist.iterdir()} != expected_names
            or any(not path.is_file() or path.is_symlink() for path in dist.iterdir())):
        raise ValueError("Unexpected or unsafe release distribution inventory")
    jvm = compat.verify_jvm_reports(root)
    checksum_digest = compat.file_sha256(dist / "SHA256SUMS")
    result = verify(dist, version, code)
    result["notes"] = f"Upstream {receipt['source']['upstream']['tag']} · InstaDMX source {head}"
    encoded = json_bytes(result)
    evidence = {
        "schema": "instadmx.release-evidence.v1",
        "source": receipt["source"], "aar_sha256": receipt["aar_sha256"],
        "bridge": receipt["bridge"], "bridge_receipt_sha256": hashlib.sha256(receipt_raw).hexdigest(),
        "jvm": jvm, "version": version, "versionCode": code,
        "signer_sha256": os.environ["INSTADMX_EXPECTED_SIGNER_SHA256"].lower(),
        "manifest_sha256": hashlib.sha256(encoded).hexdigest(),
        "checksums_sha256": checksum_digest,
        "apks": result["apks"],
    }
    if (compat.bridge_receipt(root, head) != receipt or receipt_path.read_bytes() != receipt_raw
            or compat.verify_jvm_reports(root) != jvm
            or compat.file_sha256(dist / "SHA256SUMS") != checksum_digest
            or manifest(dist, version, code)["apks"] != result["apks"]):
        raise ValueError("Release inputs changed during qualification")
    records = ((manifest_path, encoded), (evidence_path, json_bytes(evidence)))
    if existing:
        for path, expected in records:
            if not path.is_file() or path.is_symlink() or path.read_bytes() != expected:
                raise ValueError(f"Release manifest/evidence mismatch: {path.name}")
    else:
        for path, expected in records:
            with path.open("xb") as stream:
                stream.write(expected)
    return result, evidence


def list_releases():
    pages = json.loads(command("gh", "api", "--paginate", "--slurp", f"repos/{REPOSITORY}/releases?per_page=100"))
    if not isinstance(pages, list) or not all(isinstance(page, list) for page in pages):
        raise ValueError("Invalid release inventory response")
    releases = [row for page in pages for row in page]
    ids = [row["id"] for row in releases]
    if len(ids) != len(set(ids)):
        raise ValueError("Release inventory changed during pagination")
    return releases


def check_release_order(releases, tag, code, *, existing_id=None):
    same = [r for r in releases if r["tag_name"] == tag]
    if existing_id is None and same:
        raise ValueError("Release already exists; reconcile without replacing assets")
    if existing_id is not None and (len(same) != 1 or same[0]["id"] != existing_id):
        raise ValueError("Release identity changed")
    for release in releases:
        name = release["tag_name"]
        if name == tag or not name.startswith("instadmx-v") or release["draft"]:
            continue
        old = name.removeprefix("instadmx-v")
        if VERSION.fullmatch(old) and version_code(old) >= code:
            raise ValueError("Non-monotonic release version")
    return same[0] if same else None


def verify_tag(tag, head, *, required=False):
    refs = command("git", "ls-remote", "origin", f"refs/tags/{tag}", f"refs/tags/{tag}^{{}}")
    if not refs and not required:
        return False
    ref_map = {}
    allowed = {f"refs/tags/{tag}", f"refs/tags/{tag}^{{}}"}
    for line in refs.splitlines():
        sha, ref = line.split()
        if ref not in allowed or ref in ref_map or not re.fullmatch(r"[0-9a-f]{40}", sha):
            raise ValueError("Invalid release tag readback")
        ref_map[ref] = sha
    if ref_map.get(f"refs/tags/{tag}^{{}}", ref_map.get(f"refs/tags/{tag}")) != head:
        raise ValueError("Release tag identifies different or missing source")
    return True


def asset_identity(path):
    if not path.is_file() or path.is_symlink():
        raise ValueError("Missing or unsafe release asset")
    with path.open("rb") as stream:
        return (path.stat().st_size, "sha256:" + hashlib.file_digest(stream, "sha256").hexdigest())


def verify_release_assets(row, expected, *, draft):
    if row["draft"] is not draft or row["prerelease"]:
        raise ValueError("Unexpected release visibility")
    remote = {}
    for asset in row["assets"]:
        name = asset["name"]
        if name in remote or asset["state"] != "uploaded":
            raise ValueError("Duplicate or incomplete release asset")
        remote[name] = (asset["size"], asset.get("digest"))
    if remote != expected:
        raise ValueError("Release asset size/digest inventory mismatch")


def publish(dist, version, code, receipt_path):
    if os.environ.get("GITHUB_REPOSITORY") != REPOSITORY:
        raise ValueError("Incorrect release repository")
    tag = "instadmx-v" + version
    if os.environ.get("TAG") != tag:
        raise ValueError("Incorrect release tag")
    head = command("git", "rev-parse", "HEAD")
    if os.environ.get("GITHUB_SHA") != head:
        raise ValueError("Release source identity changed")
    allowed_origins = {f"https://github.com/{REPOSITORY}", f"https://github.com/{REPOSITORY}.git"}
    if command("git", "remote", "get-url", "--all", "origin") not in allowed_origins:
        raise ValueError("Unexpected release origin")
    # No clobber, force-push, overwrite or deletion. Failed drafts stay for review.
    check_release_order(list_releases(), tag, code)
    tag_exists = verify_tag(tag, head, required=os.environ.get("GITHUB_REF_TYPE") == "tag")
    result, evidence = qualify(dist, version, code, receipt_path, existing=True)
    names = [dist / f"instadmx-{version}-{abi}.apk" for abi in ABIS] + [
        dist / "SHA256SUMS", dist / "latest.json", dist / "release-evidence.json"]
    expected = {path.name: asset_identity(path) for path in names}
    for abi in ABIS:
        asset = result["apks"][abi]
        if expected[f"instadmx-{version}-{abi}.apk"] != (asset["size"], "sha256:" + asset["sha256"]):
            raise ValueError("APK changed after verification")
    for name, digest in (("SHA256SUMS", evidence["checksums_sha256"]),
                         ("latest.json", evidence["manifest_sha256"]),
                         ("release-evidence.json", hashlib.sha256(json_bytes(evidence)).hexdigest())):
        if expected[name][1] != "sha256:" + digest:
            raise ValueError("Release record changed after verification: " + name)
    command("gh", "release", "create", tag, "--repo", REPOSITORY, "--target", head, "--title", "InstaDMX " + version, "--draft", "--notes", result["notes"], *(("--verify-tag",) if tag_exists else ()))
    # GitHub may not materialize a newly created draft tag until publication;
    # an existing tag must never resolve to a different commit.
    verify_tag(tag, head)
    matching = [row for row in list_releases() if row["tag_name"] == tag]
    draft = matching[0] if len(matching) == 1 else None
    if draft is None or not draft["draft"] or draft["prerelease"] or draft["assets"]:
        raise ValueError("New empty draft could not be reconciled")
    if not verify_tag(tag, head) and draft["target_commitish"] != head:
        raise ValueError("Draft target identity mismatch")
    release_id = draft["id"]
    command("gh", "release", "upload", tag, "--repo", REPOSITORY, *map(str, names))
    draft = check_release_order(list_releases(), tag, code, existing_id=release_id)
    verify_release_assets(draft, expected, draft=True)
    if not verify_tag(tag, head) and draft["target_commitish"] != head:
        raise ValueError("Draft target identity changed")
    command("gh", "release", "edit", tag, "--repo", REPOSITORY, "--draft=false", "--latest")
    published = check_release_order(list_releases(), tag, code, existing_id=release_id)
    verify_release_assets(published, expected, draft=False)
    verify_tag(tag, head, required=True)


def main():
    try:
        action = sys.argv[1]
        if action == "version":
            if os.environ.get("GITHUB_REF_TYPE") == "tag":
                ref = os.environ.get("GITHUB_REF_NAME", "")
                if not ref.startswith("instadmx-v"):
                    raise ValueError("Wrong release tag prefix")
                version = ref.removeprefix("instadmx-v")
            else:
                version = os.environ.get("INPUT_VERSION", "")
            code = version_code(version)
            with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as out:
                out.write(f"version={version}\nversion_code={code}\ntag=instadmx-v{version}\n")
        else:
            version = os.environ["VERSION"]
            code = int(os.environ["VERSION_CODE"])
            dist = Path("build/dist")
            receipt_path = Path(os.environ["INSTADMX_RELEASE_BRIDGE_RECEIPT"])
            if action == "build":
                build_signed(Path.cwd(), version, code, receipt_path)
            elif action == "verify":
                qualify(dist, version, code, receipt_path)
            elif action == "publish":
                publish(dist, version, code, receipt_path)
            else:
                raise ValueError("Unknown release action")
    except (OSError, ValueError, KeyError, IndexError, subprocess.SubprocessError, compat.CompatibilityError) as exc:
        # subprocess errors can contain command arguments; never print them.
        print(f"Release refused: {type(exc).__name__}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
