#!/usr/bin/env python3
"""Check source provenance and actual hosted build outputs before accepting CI."""
import argparse
import hashlib
import io
import json
import os
import re
import struct
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

PACKAGE = "io.github.mikeyphw.instadmx"
PROVENANCE = "config/instadmx-assets/instadmx-upstream.json"
ABIS = {"armeabi-v7a": (1, 40), "arm64-v8a": (2, 183), "x86": (1, 3), "x86_64": (2, 62)}
VARIANTS = {"debug": PACKAGE, "dev": PACKAGE + ".dev", "demo": PACKAGE + ".demo"}
AAR = "app/libs/igcore.aar"
JVM_REPORTS = "app/build/test-results/testDebugUnitTest"
REQUIRED_JVM_SUITES = frozenset({
    "com.goldrift.instadm.AppSettingsTest",
    "com.goldrift.instadm.BackgroundSyncTest",
    "com.goldrift.instadm.AttachmentShapeTest",
    "com.goldrift.instadm.AvatarCropMathTest",
    "com.goldrift.instadm.GroupMembershipTest",
    "com.goldrift.instadm.ImageCompressionPolicyTest",
    "com.goldrift.instadm.MessageSearchTest",
    "com.goldrift.instadm.ProfileMappingTest",
    "com.goldrift.instadm.ReadStatusTest",
    "com.goldrift.instadm.ReplyAttachmentWidthTest",
    "com.goldrift.instadm.VideoTranscodePolicyTest",
    "com.goldrift.instadm.SettingsStoreTest",
    "com.goldrift.instadm.ProtocolRepositoryConcurrencyTest",
    "com.goldrift.instadm.update.UpdateManifestTest",
    "io.github.mikeyphw.instadmx.appearance.AppearanceProfileTest",
    "io.github.mikeyphw.instadmx.appearance.ConversationAppearanceTest",
    "io.github.mikeyphw.instadmx.appearance.InboxAppearanceTest",
    "io.github.mikeyphw.instadmx.media.LimitedMediaPolicyTest",
    "io.github.mikeyphw.instadmx.media.MediaReliabilityTest",
    "io.github.mikeyphw.instadmx.media.MediaExportPolicyTest",
    "io.github.mikeyphw.instadmx.updater.UpdateSecurityTest",
    "io.github.mikeyphw.instadmx.settings.BoundedDocumentTest",
    "io.github.mikeyphw.instadmx.sync.AdaptiveSyncTest",
})


class CompatibilityError(RuntimeError):
    pass


def require(condition, message):
    if not condition:
        raise CompatibilityError(message)


def command(*args, cwd=None):
    result = subprocess.run(args, check=False, cwd=cwd, capture_output=True, text=True, timeout=180)
    require(result.returncode == 0, f"{Path(args[0]).name} {args[1]} failed ({result.returncode})")
    return result.stdout.strip()


def verify_source(root):
    path = root / PROVENANCE
    require(path.is_file() and not path.is_symlink(), "Missing upstream provenance")
    record = json.loads(path.read_text(encoding="utf-8"))
    require(isinstance(record, dict) and set(record) == {"repository", "tag", "commit", "tree"}, "Invalid provenance fields")
    require(record["repository"] == "GoldRift/InstaDM", "Wrong upstream repository")
    require(isinstance(record["tag"], str) and re.fullmatch(r"v\d+\.\d+\.\d+", record["tag"]), "Invalid stable tag")
    for field in ("commit", "tree"):
        require(isinstance(record[field], str) and re.fullmatch(r"[0-9a-f]{40}", record[field]), f"Invalid upstream {field}")
    require(command("git", "cat-file", "-t", record["commit"], cwd=root) == "commit", "Upstream object is not a commit")
    require(command("git", "rev-parse", record["commit"] + "^{tree}", cwd=root) == record["tree"], "Upstream tree mismatch")
    result = subprocess.run(["git", "merge-base", "--is-ancestor", record["commit"], "HEAD"], check=False, cwd=root, capture_output=True, timeout=60)
    require(result.returncode == 0, "Recorded upstream commit is not an ancestor of this source")
    committed = subprocess.run(["git", "show", "HEAD:" + PROVENANCE], check=False, cwd=root, capture_output=True, timeout=60)
    require(committed.returncode == 0 and committed.stdout == path.read_bytes(), "Upstream provenance is not the committed record")
    return record


def inventory(z):
    names = z.namelist()
    require(len(names) == len(set(names)), "Archive contains duplicate member names")
    for name in names:
        require(not name.startswith("/") and "\\" not in name and all(part not in ("", ".", "..") for part in name.rstrip("/").split("/")), "Unsafe archive member")
    require(z.testzip() is None, "Archive CRC verification failed")
    return set(names)


def validate_bridge(z, names, prefix, abis=None):
    abis = set(ABIS) if abis is None else set(abis)
    require(bool(abis) and abis <= set(ABIS), "Invalid expected ABI inventory")
    expected = {f"{prefix}/{abi}/libgojni.so" for abi in abis}
    actual = {name for name in names if name.startswith(prefix + "/") and name.endswith("/libgojni.so")}
    require(actual == expected, "Go bridge ABI inventory mismatch")
    digests = {}
    for abi in sorted(abis):
        bits, machine = ABIS[abi]
        with z.open(f"{prefix}/{abi}/libgojni.so") as library:
            header = library.read(64)
            require(len(header) >= (64 if bits == 2 else 52) and header[:7] == b"\x7fELF" + bytes((bits, 1, 1)) and struct.unpack_from("<HHI", header, 16) == (3, machine, 1), f"Invalid Go bridge ELF architecture: {abi}")
            digest = hashlib.sha256(header)
            for block in iter(lambda: library.read(1024 * 1024), b""):
                digest.update(block)
            digests[abi] = digest.hexdigest()
    return digests


def verify_aar(path):
    require(path.is_file() and not path.is_symlink(), "Missing generated AAR")
    try:
        with zipfile.ZipFile(path) as z:
            names = inventory(z)
            bridge = validate_bridge(z, names, "jni")
            require("classes.jar" in names, "Missing generated Java bindings")
            with zipfile.ZipFile(io.BytesIO(z.read("classes.jar"))) as jar:
                names = inventory(jar)
                mobile = "com/goldrift/instadm/core/mobile/Mobile.class"
                require(mobile in names and jar.read(mobile).startswith(b"\xca\xfe\xba\xbe"), "Missing generated Mobile class")
            return bridge
    except (zipfile.BadZipFile, OSError) as exc:
        raise CompatibilityError("Invalid generated AAR") from exc


def verify_apk_archive(path, provenance, expected_bridge=None, *, abis=None):
    require(path.is_file() and not path.is_symlink(), "Missing APK")
    try:
        with zipfile.ZipFile(path) as z:
            names = inventory(z)
            bridge = validate_bridge(z, names, "lib", abis)
            if expected_bridge is not None:
                require(bridge == expected_bridge, "APK Go bridge differs from generated AAR")
            require("AndroidManifest.xml" in names, "Missing binary manifest")
            require("classes.dex" in names, "Missing DEX")
            with z.open("classes.dex") as dex:
                require(re.fullmatch(rb"dex\n[0-9]{3}\x00", dex.read(8)), "Invalid DEX header")
            asset = "assets/instadmx-upstream.json"
            require(asset in names and z.read(asset) == provenance, "APK provenance differs from source")
    except (zipfile.BadZipFile, OSError) as exc:
        raise CompatibilityError("Invalid APK archive") from exc
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def require_sdk(lines, names, expected, variant, description):
    # Android AAPT2 changed its minimum-SDK label in AOSP change d228691c8c4e.
    # Recognize either label, but never allow duplicates, malformed values or
    # a missing field to satisfy the exact API-level contract.
    labels = "(?:" + "|".join(map(re.escape, names)) + ")"
    observed = [line for line in lines if re.match(r"^\s*" + labels + r"(?=[:\s]|$)", line)]
    require(len(observed) == 1 and re.fullmatch(labels + rf":'{expected}'", observed[0]),
            f"{variant} APK {description} SDK mismatch: expected exactly one {names[0]} field "
            f"(API {expected}); observed {len(observed)} matching field(s): {repr(observed[:3])[:256]}")


def verify_badging(text, variant):
    require(variant in VARIANTS or variant == "release", "Unknown build variant")
    lines = text.splitlines()
    packages = [re.match(r"package: name='([^']+)'", line) for line in lines if line.startswith("package:")]
    require(len(packages) == 1 and packages[0] and packages[0].group(1) == (PACKAGE if variant == "release" else VARIANTS[variant]),
            f"{variant} APK package identity mismatch")
    require_sdk(lines, ("minSdkVersion", "sdkVersion"), 24, variant, "minimum")
    require_sdk(lines, ("targetSdkVersion",), 37, variant, "target")
    internet = any(re.match(r"uses-permission(?:-[^:]+)?: name='android\.permission\.INTERNET'", line) for line in lines)
    require(internet == (variant != "demo"), f"{variant} APK unexpected INTERNET permission")


def verify_build(root, tools, *, verified_bridge=None):
    verify_source(root)
    bridge = verify_aar(root / AAR) if verified_bridge is None else verified_bridge
    provenance = (root / PROVENANCE).read_bytes()
    result = {}
    for variant, package in VARIANTS.items():
        directory = root / "app/build/outputs/apk" / variant
        apks = sorted(directory.glob("*.apk"))
        require(len(apks) == 1, f"Expected exactly one universal {variant} APK")
        apk = apks[0]
        digest = verify_apk_archive(apk, provenance, bridge)
        verify_badging(command(str(tools / "aapt2"), "dump", "badging", str(apk)), variant)
        command(str(tools / "apksigner"), "verify", "--min-sdk-version", "24", str(apk))
        require(file_sha256(apk) == digest, f"{variant} APK changed during verification")
        result[variant] = {"package": package, "sha256": digest, "abis": sorted(ABIS)}
    return result


def file_sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def ci_source(root, expected_sha=None):
    provenance = verify_source(root)
    commit = command("git", "rev-parse", "HEAD", cwd=root)
    tree = command("git", "rev-parse", "HEAD^{tree}", cwd=root)
    require(not command("git", "status", "--porcelain", "--untracked-files=no", cwd=root),
            "CI source contains tracked changes")
    require(expected_sha is None or expected_sha == commit, "CI source differs from workflow checkout SHA")
    return {"commit": commit, "tree": tree, "upstream": provenance}


def bridge_receipt(root, expected_sha=None):
    source = ci_source(root, expected_sha)
    aar = root / AAR
    bridge = verify_aar(aar)
    return {"schema": "instadmx.ci-bridge.v1", "source": source,
            "aar_sha256": file_sha256(aar), "bridge": bridge}


def capture_ci_bridge(root, expected_sha=None):
    # Capture only before any Android build or test output exists. A rerun must
    # start with a fresh checkout, not silently reuse a prior variant or report.
    for directory in (root / "app/build/outputs/apk", root / JVM_REPORTS):
        require(not directory.exists() and not directory.is_symlink(),
                f"Refusing stale Android outputs: {directory.relative_to(root)}")
    return bridge_receipt(root, expected_sha)


def verify_jvm_reports(root):
    directory = root / JVM_REPORTS
    require(directory.is_dir() and not directory.is_symlink(), "Missing JVM test reports")
    paths = sorted(directory.glob("TEST-*.xml"))
    require(bool(paths), "Missing JVM test reports")
    suites = {}
    evidence = {}
    for path in paths:
        require(path.is_file() and not path.is_symlink(), "Invalid JVM report file")
        raw = path.read_bytes()
        try:
            suite = ET.fromstring(raw)
            name = suite.attrib["name"]
            counts = {key: int(suite.attrib[key]) for key in ("tests", "failures", "errors", "skipped")}
        except (ET.ParseError, KeyError, ValueError) as exc:
            raise CompatibilityError(f"Malformed JVM report: {path.name}") from exc
        cases = suite.findall("testcase")
        require(suite.tag == "testsuite" and name not in suites and name and
                counts["tests"] == len(cases) and counts["tests"] > 0 and
                all(counts[key] == 0 for key in ("failures", "errors", "skipped")) and
                all(case.get("classname") == name and case.get("name") and
                    all(case.find(tag) is None for tag in ("failure", "error", "skipped")) for case in cases),
                f"JVM suite failed, skipped, duplicated or inconsistent: {path.name}")
        suites[name] = counts["tests"]
        evidence[path.name] = hashlib.sha256(raw).hexdigest()
    missing = REQUIRED_JVM_SUITES - suites.keys()
    require(not missing, "Missing required JVM suites: " + ", ".join(sorted(missing)))
    return {"suites": suites, "tests": sum(suites.values()), "reports_sha256": evidence}


def verify_ci_build(root, tools, receipt, expected_sha=None):
    current = bridge_receipt(root, expected_sha)
    require(current == receipt, "CI bridge receipt differs from pre-compilation source or AAR")
    jvm = verify_jvm_reports(root)
    apks = verify_build(root, tools, verified_bridge=current["bridge"])
    require(ci_source(root, expected_sha) == current["source"] and
            file_sha256(root / AAR) == current["aar_sha256"],
            "CI bridge receipt changed during verification")
    return {"schema": "instadmx.ci-build.v1", **{k: current[k] for k in ("source", "aar_sha256", "bridge")},
            "jvm": jvm, "apks": apks}


def write_json_exclusive(path, value):
    with path.open("x", encoding="utf-8") as stream:
        json.dump(value, stream, indent=2, sort_keys=True)
        stream.write("\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("stage", choices=("source", "bridge", "build"))
    parser.add_argument("--repo", type=Path, default=Path.cwd())
    parser.add_argument("--build-tools", type=Path)
    parser.add_argument("--receipt", type=Path)
    parser.add_argument("--report", type=Path)
    parser.add_argument("--ci", action="store_true", help="Bind source preflight to the clean workflow checkout")
    args = parser.parse_args()
    try:
        root = args.repo.resolve()
        expected_sha = os.environ.get("GITHUB_SHA")
        if args.stage == "source":
            print(json.dumps(ci_source(root, expected_sha) if args.ci else verify_source(root), sort_keys=True))
        elif args.stage == "bridge":
            if args.receipt is not None:
                write_json_exclusive(args.receipt, capture_ci_bridge(root, expected_sha))
            else:
                verify_aar(root / AAR)
            print("Generated bridge inventory and class binding verified")
        else:
            require(args.build_tools is not None and args.receipt is not None and args.report is not None,
                    "Android build-tools directory, pre-compilation bridge receipt and report path required")
            require(args.receipt.is_file() and not args.receipt.is_symlink(), "Missing CI bridge receipt")
            receipt = json.loads(args.receipt.read_text(encoding="utf-8"))
            result = verify_ci_build(root, args.build_tools.resolve(), receipt, expected_sha)
            write_json_exclusive(args.report, result)
            print(json.dumps(result, sort_keys=True))
    except (CompatibilityError, OSError, ValueError, subprocess.TimeoutExpired) as exc:
        print(f"Compatibility refused: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
