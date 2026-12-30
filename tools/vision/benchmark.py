# SPDX-License-Identifier: Apache-2.0
"""Opt-in desktop benchmark. Fetches verified models and includes classical nude paintings.
Use an empty temporary folder by default or supply a local cache. Never copies test files into the app.
"""
import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile

intel = "https://storage.openvinotoolkit.org/repositories/open_model_zoo/2022.3/models_bin/1/"
examples = "https://raw.githubusercontent.com/openvinotoolkit/open_model_zoo/master/models/intel/"
age = examples + "age-gender-recognition-retail-0013/assets/age-gender-recognition-retail-"
skimage = "https://raw.githubusercontent.com/scikit-image/scikit-image/v0.24.0/skimage/data/"
commons = "https://upload.wikimedia.org/wikipedia/commons/"


def thumb(path):
    return commons + "thumb/" + path + "/500px-" + path.split("/")[-1]


def retail(name):
    return intel + name + "/FP16/" + name + ".bin"


fixtures = {
    "ort.jar": ("https://repo.maven.apache.org/maven2/com/microsoft/onnxruntime/onnxruntime/1.22.0/onnxruntime-1.22.0.jar",
                "41bb3b51b6a2e489cd39f538d5a1c74e4333845ab1ccad63e752b6f19ebeee45"),
    "person.weights": (retail("person-detection-retail-0013"), "4f7b51a97be06dbd6f4171832b3413e56bae3e71b89f60f3579949635ae53534"),
    "gender.weights": (retail("age-gender-recognition-retail-0013"), "59095b3440e09d93e92c5ee79cafeeafc11a3c292a5d6133efe6a34b9d554916"),
    "face.weights": (retail("face-detection-retail-0004"), "ae161abd6a462ead7f92522634bbb3cc862675c76bba89f324d7a3262d2fbd10"),
    "safety.weights": ("https://huggingface.co/Marqo/nsfw-image-detection-384/resolve/0c26ec22111b83f106d72a55f611ec35962bcb65/model.safetensors",
                       "6bf2e0f64a1d20169736c2836e3a787b12379fdc08ba87f7d94a7a3d58eeefce"),
    "female.jpg": (age + "0001.jpg", "b5459363071ff3cb6f9a6459f5951ba54081e71b1408d3bd2e87df93cce3d6a6"),
    "male.png": (age + "0002.png", "e6acbb7bfebf43960cb4196878efedab095ac75f0dd6e3ae0db1039940c38510"),
    "man.png": (age + "0003.png", "bdf96f4daf3299d2cf87080553603ce1b058e2cf19e8dfc3a828bbc20720d175"),
    "field.jpg": (skimage+"grass.png", "b6b6022426b38936c43a4ac09635cd78af074e90f42ffa8227ac8b7452d39f89"),
    "astronaut.png": (skimage+"astronaut.png", "88431cd9653ccd539741b555fb0a46b61558b301d4110412b5bc28b5e3ea6cb5"),
    "person.jpg": (examples+"person-detection-retail-0013/assets/person-detection-retail-0013.png",
                   "2be4dfa4d874e5f7929bebd1baf401e2ee630c4bf36cead7a2f8d5421d583959"),
    "portrait.jpg": (commons+"8/8d/President_Barack_Obama.jpg","744dd848fbb0584229169e01c4944664957c62495fb9e8af514a088ebca43e19"),
    "500.jpg": (thumb("0/0b/Sandro_Botticelli_-_La_nascita_di_Venere_-_Google_Art_Project_-_edited.jpg"),
                "39e51104accef1a309f60bd23d35a015f9d1f772140f9b1e43ce3348d6a053c3"),
    "cabanel.jpg": (thumb("b/b2/Alexandre_Cabanel_-_The_Birth_of_Venus_-_Google_Art_Project_2.jpg"),
                    "11270a73b4bd36625107898b47d83b813813d231b74ba81d2426f91e8ca63b58"),
    "titian.jpg": (thumb("b/bb/Tiziano_-_Venere_di_Urbino_-_Google_Art_Project.jpg"),
                   "12a0b67058a0884b80c136325a9848ace999171ae576bc13940452681365b614"),
    "olympia.jpg": (thumb("c/c5/Edouard_Manet_-_Olympia_-_Google_Art_ProjectFXD.jpg"),
                    "f66c6909ee6697cbc2b1f7318e0771f01165bfa8236484f0027774974207c5f0"),
}


def run(folder):
    folder.mkdir(exist_ok=True, parents=True)
    for name, (url, sha) in fixtures.items():
        target = folder/name
        if not target.exists():
            subprocess.run(["curl", "-fsSL", "--retry", "2", "--proto", "=https", "--max-time", "150",
                            url, "-o", str(target)], check=True)
        if hashlib.sha256(target.read_bytes()).hexdigest() != sha:
            raise ValueError("Digest mismatch for " + name)
        print("SHA-256 verified", name, flush=True)
    gradle = Path(os.environ.get("GRADLE_USER_HOME",Path.home()/".gradle"))
    stdlib = next((gradle/"caches/modules-2").rglob("kotlin-stdlib-2.4.21.jar"))
    classes = "build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes"
    path = os.pathsep.join(map(str,[folder/"ort.jar",stdlib,Path("app")/classes,Path("core")/classes]))
    subprocess.run(["java","-Djava.awt.headless=true","-cp",path,"tools/vision/Benchmark.java",folder],check=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache",type=Path)
    args = parser.parse_args()
    with tempfile.TemporaryDirectory() as tmp:
        run(args.cache or Path(tmp))
