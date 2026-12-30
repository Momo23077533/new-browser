# SPDX-License-Identifier: MPL-2.0
"""Package only the runtime, never the DeepFilterNet checkpoint."""
import base64
import hashlib
import io
import os
from pathlib import Path
import subprocess
import tarfile

root = Path(__file__).resolve().parents[2]
out = root / "app/build/generated/voice/assets/extensions/ribat_shield"
out.mkdir(parents=True, exist_ok=True)
url = "https://registry.npmjs.org/@lofcz/deepfilternet-web/-/deepfilternet-web-0.1.0.tgz"
cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home()/".gradle")) / "ribat"
cache.mkdir(parents=True, exist_ok=True)


def checked(data, expected):
    if hashlib.sha256(data).hexdigest() != expected:
        raise ValueError("Voice asset SHA-256 mismatch")
    return data


archive = cache / "deepfilternet-web-0.1.0.tgz"
packed = checked(archive.read_bytes() if archive.exists() else subprocess.check_output(
    ["curl", "-fsSL", "--proto", "=https", "--retry", "3", "--max-time", "120", url]),
    "b8402f1c2c40d3b830925665a9f58824572452c7cf9ad3f5d329fdd4b91323ec")
if not archive.exists():
    archive.write_bytes(packed)
with tarfile.open(fileobj=io.BytesIO(packed), mode="r:gz") as tar:
    blob = bytearray(checked(tar.extractfile("package/dist/df_bg.wasm").read(),
        "596034b83a03b546f33daa14b791bcdb59655cb3a07053ac39ddb0ba42c52fa4"))
offset, size = 17488783, 7983136
checked(blob[offset:offset+size], "c94d91f70911001c946e0fabb4aa9adc37045f45a03b56008cb0c8244cb63616")
blob[offset:offset+size] = bytes(size)
(out / "filter.bin").write_bytes(checked(blob, "7759edba362fed1b39de96b3d964883b9b156b7fa1f5e1390f92be86f9b71400"))
rn = base64.b64decode(Path(__file__).with_name("rn.wasm.b64").read_bytes())
(out / "post.bin").write_bytes(checked(rn, "ee49c22e3e441e896506acef5734807e7c6a3df2c6bdc1fdcf7f0a4ccf488583"))
