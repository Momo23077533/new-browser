"""Verify packaged ARM64 native objects, APK layout and the merged Android manifest."""
import base64
import zlib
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
        check(len(natives) == 18, f"Expected 16 engine libraries and 2 inference libraries, found {len(natives)}")
        for name in ("libonnxruntime.so", "libonnxruntime4j_jni.so"):
            check(any(f.filename.endswith("/"+name) for f in natives), f"Missing runtime {name}")
        check(not any(n.endswith((".weights",".safetensors",".onnx")) for n in archive.namelist()),
              "Unexpected vision model data in base APK")
        for n in archive.namelist():
            if n.endswith(".dex"):
                code = archive.read(n)
                check(b"Lorg/robolectric/" not in code and b"Lorg/junit/" not in code, "Test code in APK")
        for key, expected in {
            "person":"aff7a061e1103be14a0f0ee969056b2c4a7dbf8acf5154b1ba7c4669276757fb",
            "face":"ccfd28716ff2a4f1e683fc007330c865e992c205e8e61f8104a5ffb731c98feb",
            "gender":"7f8beeeb19c64ec9a83c8bc249317273cae627cf74b0c3af6b8ea0d8bdcef951",
            "safety":"08cb0fc8b32de2eaf5809efc57359a4b9a615a5ec5eb82ac5886ffad68c0f7c9"
        }.items():
            graph = zlib.decompress(base64.b64decode(archive.read(f"assets/vision/{key}.txt")))
            check(hashlib.sha256(graph).hexdigest() == expected and (key+".weights").encode() in graph,
                  f"Unexpected vision topology {key}")
        print("  Verified four external-weight graphs, no model pack or test classes")
        check(any(f.filename.endswith("/libxul.so") for f in natives), "Engine missing")
        for item in natives:
            check(item.filename.startswith("lib/arm64-v8a/"), f"Unexpected ABI {item.filename}")
            check(item.compress_type == zipfile.ZIP_DEFLATED, f"Stored library {item.filename}")
            check_elf(archive.read(item), item.filename)
        for name, digest in {
            "filter.bin": "7759edba362fed1b39de96b3d964883b9b156b7fa1f5e1390f92be86f9b71400",
            "post.bin": "ee49c22e3e441e896506acef5734807e7c6a3df2c6bdc1fdcf7f0a4ccf488583",
        }.items():
            asset = archive.getinfo("assets/extensions/ribat_shield/" + name)
            check(hashlib.sha256(archive.read(asset)).hexdigest() == digest, f"Voice runtime mismatch {name}")
            print(f"  Verified {name} compressed size {asset.compress_size:,}")
        for asset in ("vision.js", "vision.css", "vision-host.js", "voice-host.js", "voice-worker.js", "voice-worklet.js", "isolation.js", "voice.js",
                      "RNNoise-LICENSE.txt", "DeepFilterNet-LICENSE.txt", "manifest.json", "probe.js", "rms.js", "background.js", "fixture.html",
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
        for permission in ("FOREGROUND_SERVICE", "FOREGROUND_SERVICE_MEDIA_PLAYBACK"):
            check("android.permission." + permission in permissions, f"Missing {permission}")
        service = next(a for a in app.findall("service") if a.get(ANDROID + "name", "").endswith(".PlaybackService"))
        check(service.get(ANDROID + "foregroundServiceType") == "mediaPlayback" and
              service.get(ANDROID + "exported") == "false", "Invalid playback service")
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
