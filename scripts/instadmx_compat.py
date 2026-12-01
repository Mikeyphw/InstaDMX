#!/usr/bin/env python3
"""Check source provenance and actual hosted build outputs before accepting CI."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import struct
import subprocess
import sys
import zipfile

PACKAGE = "io.github.mikeyphw.instadmx"
PROVENANCE = "config/instadmx-assets/instadmx-upstream.json"
ABIS = {"armeabi-v7a": (1, 40), "arm64-v8a": (2, 183), "x86": (1, 3), "x86_64": (2, 62)}
VARIANTS = {"debug": PACKAGE, "dev": PACKAGE + ".dev", "demo": PACKAGE + ".demo"}


class CompatibilityError(RuntimeError):
    pass


def require(condition, message):
    if not condition:
        raise CompatibilityError(message)


def command(*args, cwd=None):
    result = subprocess.run(args, cwd=cwd, capture_output=True, text=True, timeout=180)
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
    result = subprocess.run(["git", "merge-base", "--is-ancestor", record["commit"], "HEAD"], cwd=root, capture_output=True, timeout=60)
    require(result.returncode == 0, "Recorded upstream commit is not an ancestor of this source")
    committed = subprocess.run(["git", "show", "HEAD:" + PROVENANCE], cwd=root, capture_output=True, timeout=60)
    require(committed.returncode == 0 and committed.stdout == path.read_bytes(), "Upstream provenance is not the committed record")
    return record


def inventory(z):
    names = z.namelist()
    require(len(names) == len(set(names)), "Archive contains duplicate member names")
    for name in names:
        require(not name.startswith("/") and "\\" not in name and all(part not in ("", ".", "..") for part in name.rstrip("/").split("/")), "Unsafe archive member")
    require(z.testzip() is None, "Archive CRC verification failed")
    return set(names)


def validate_bridge(z, names, prefix):
    expected = {f"{prefix}/{abi}/libgojni.so" for abi in ABIS}
    actual = {name for name in names if name.startswith(prefix + "/") and name.endswith("/libgojni.so")}
    require(actual == expected, "Go bridge ABI inventory mismatch")
    digests = {}
    for abi, (bits, machine) in ABIS.items():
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


def verify_apk_archive(path, provenance, expected_bridge=None):
    require(path.is_file() and not path.is_symlink(), "Missing APK")
    try:
        with zipfile.ZipFile(path) as z:
            names = inventory(z)
            bridge = validate_bridge(z, names, "lib")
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
    require(variant in VARIANTS, "Unknown build variant")
    lines = text.splitlines()
    packages = [re.match(r"package: name='([^']+)'", line) for line in lines if line.startswith("package:")]
    require(len(packages) == 1 and packages[0] and packages[0].group(1) == VARIANTS[variant],
            f"{variant} APK package identity mismatch")
    require_sdk(lines, ("minSdkVersion", "sdkVersion"), 24, variant, "minimum")
    require_sdk(lines, ("targetSdkVersion",), 37, variant, "target")
    internet = any(re.match(r"uses-permission(?:-[^:]+)?: name='android\.permission\.INTERNET'", line) for line in lines)
    require(internet == (variant != "demo"), f"{variant} APK unexpected INTERNET permission")


def verify_build(root, tools):
    verify_source(root)
    bridge = verify_aar(root / "app/libs/igcore.aar")
    provenance = (root / PROVENANCE).read_bytes()
    result = {}
    for variant in VARIANTS:
        directory = root / "app/build/outputs/apk" / variant
        apks = sorted(directory.glob("*.apk"))
        require(len(apks) == 1, f"Expected exactly one universal {variant} APK")
        apk = apks[0]
        digest = verify_apk_archive(apk, provenance, bridge)
        verify_badging(command(str(tools / "aapt2"), "dump", "badging", str(apk)), variant)
        command(str(tools / "apksigner"), "verify", "--min-sdk-version", "24", str(apk))
        result[variant] = {"package": VARIANTS[variant], "sha256": digest, "abis": sorted(ABIS)}
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("stage", choices=("source", "bridge", "build"))
    parser.add_argument("--repo", type=Path, default=Path.cwd())
    parser.add_argument("--build-tools", type=Path)
    args = parser.parse_args()
    try:
        root = args.repo.resolve()
        if args.stage == "source":
            print(json.dumps(verify_source(root), sort_keys=True))
        elif args.stage == "bridge":
            verify_aar(root / "app/libs/igcore.aar")
            print("Generated bridge inventory and class binding verified")
        else:
            require(args.build_tools is not None, "Android build-tools directory required")
            print(json.dumps(verify_build(root, args.build_tools.resolve()), sort_keys=True))
    except (CompatibilityError, OSError, ValueError, subprocess.TimeoutExpired) as exc:
        print(f"Compatibility refused: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
