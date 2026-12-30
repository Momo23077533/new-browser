"""Verify packaged ARM64 native objects, APK layout and the merged Android manifest."""
import hashlib
import os
from pathlib import Path
import struct
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile

SDK = Path(os.environ["ANDROID_HOME"]) / "build-tools/37.0.0"
ANDROID = "{http://schemas.android.com/apk/res/android}"
LIMIT = 110_000_000


def check(condition, description):
    if not condition:
        raise ValueError(description)


def check_elf(data, name):
    check(data[:6] == b"\x7fELF\x02\x01", f"{name}: expected little-endian ELF64")
    check(struct.unpack_from("<H", data, 18)[0] == 183, f"{name}: expected AArch64")
    table = struct.unpack_from("<Q", data, 32)[0]
    stride, count = struct.unpack_from("<HH", data, 54)
    alignments = []
    for i in range(count):
        kind, _, offset, address, _, _, _, align = struct.unpack_from(
            "<IIQQQQQQ", data, table + stride * i)
        if kind == 1:
            check(align >= 16384 and align & (align - 1) == 0 and (address - offset) % 16384 == 0,
                  f"{name}: invalid PT_LOAD alignment {align}")
            alignments.append(align)
    check(alignments, f"{name}: no load segments")
    print(f"  {name}: compressed, minimum PT_LOAD alignment {min(alignments)}")


def verify(variant):
    out = Path("app/build/outputs/apk") / variant
    files = list(out.glob("*.apk"))
    check(len(files) == 1, f"{out}: expected a single APK")
    apk = files[0]
    size = apk.stat().st_size
    print(f"{apk}: {size:,} bytes", flush=True)
    if variant == "release":
        check(size <= LIMIT, "Release exceeds 110 decimal MB")
    print("sha256", hashlib.sha256(apk.read_bytes()).hexdigest())
    subprocess.run([SDK / "zipalign", "-c", "-P", "16", "4", apk], check=True)
    if variant == "debug":
        subprocess.run([SDK / "apksigner", "verify", "--verbose", apk], check=True)
    with zipfile.ZipFile(apk) as archive:
        natives = [f for f in archive.infolist() if f.filename.startswith("lib/") and f.filename.endswith(".so")]
        check(len(natives) == 16, f"Expected 16 ARM64 libraries in this engine build, found {len(natives)}")
        check(any(f.filename.endswith("/libxul.so") for f in natives), "Engine missing")
        for item in natives:
            check(item.filename.startswith("lib/arm64-v8a/"), f"Unexpected ABI {item.filename}")
            check(item.compress_type == zipfile.ZIP_DEFLATED, f"Stored library {item.filename}")
            check_elf(archive.read(item), item.filename)
        for asset in ("manifest.json", "probe.js", "rms.js", "background.js", "fixture.html",
                      "requests.js", "policy.js", "shorts.css", "reels.css", "blocked.html",
                      "blocked.js", "bridge.js"):
            name = "assets/extensions/ribat_shield/" + asset
            check(archive.read(name) == (Path("app/src/main") / name).read_bytes(), f"Stale {asset}")
        base = archive.read("assets/policy/ribat_base_blocklist.txt")
        check(hashlib.sha256(base).hexdigest() ==
              "61568fce3500b46f8e6db3d24677ae7868c323f8656f3dc8d87aa4d31cd1747b",
              "Base rules differ from supplied file")
        check(len(set(base.splitlines())) == 705, "Incomplete base rules")
        terms = archive.read("assets/policy/terms.txt")
        check(terms and terms == Path("app/src/main/assets/policy/terms.txt").read_bytes(),
              "Explicit terms missing or stale")
        print("  Verified Shield scripts, styles, 705 original rules and term list")
    manifests = list(Path("app/build/intermediates").glob(
        f"merged_manifest*/{variant}/**/AndroidManifest.xml"))
    check(manifests, "Missing merged manifest")
    for path in manifests:
        root = ET.parse(path).getroot()
        check(root.get("package") == "com.ribat.browser", "Unexpected package")
        sdk = root.find("uses-sdk")
        check(sdk.get(ANDROID + "minSdkVersion") == "26", "Unexpected min SDK")
        check(sdk.get(ANDROID + "targetSdkVersion") == "37", "Unexpected target SDK")
        permissions = {p.get(ANDROID + "name") for p in root.findall("uses-permission")}
        check("android.permission.INTERNET" in permissions, "No networking permission")
        check("android.permission.MANAGE_EXTERNAL_STORAGE" not in permissions, "Broad storage access")
        app = root.find("application")
        check(app.get(ANDROID + "allowBackup") == "false", "Backup enabled")
        check(app.get(ANDROID + "extractNativeLibs") == "true", "Native extraction disabled")
        check(app.get(ANDROID + "supportsRtl") == "true", "RTL disabled")
        launcher = next(a for a in app.findall("activity")
                        if a.get(ANDROID + "name", "").endswith(".MainActivity"))
        check(launcher.get(ANDROID + "launchMode") == "singleTask", "Launcher can create competing owners")
        if variant == "release":
            check(app.get(ANDROID + "debuggable") != "true", "Debuggable release")
        print(f"  Verified {path}")


if __name__ == "__main__":
    for build in sys.argv[1:] or ("debug", "release"):
        verify(build)
