# Ribat dependency notices

Ribat is an independent implementation. Project names below identify the software distributed with it. They do not imply endorsement.

## Browser engine

The unmodified [GeckoView ARM64 artifact](https://maven.mozilla.org/maven2/org/mozilla/geckoview/geckoview-arm64-v8a/162.0.20261218144139/) is **162.0.20261218144139**, based on Mozilla Firefox 162.0.2. Copyright Mozilla and contributors. Mozilla Public License 2.0 and included third-party terms apply. See [MPL text](app/LICENSE), [exact corresponding source](https://github.com/mozilla-firefox/firefox/tree/240969af5975604545e2a230c17bcb3868808f45) and [component notices](https://github.com/mozilla-firefox/firefox/blob/240969af5975604545e2a230c17bcb3868808f45/toolkit/content/license.html). The revision comes from buildconfig.html inside the shipped omni.ja. Its embedded license.html includes notices for native and media components.

## Authentication

The engine's [published runtime metadata](https://maven.mozilla.org/maven2/org/mozilla/geckoview/geckoview-arm64-v8a/162.0.20261218144139/geckoview-arm64-v8a-162.0.20261218144139.module) includes **com.google.android.gms:play-services-fido:21.3.1** and supporting Play services libraries. Ribat retains these for WebAuthn and passkey compatibility. No advertising SDK is requested. Their inclusion does not establish compatibility with a particular account, provider or device.

Copyright Google LLC. The [FIDO POM](https://dl.google.com/dl/android/maven2/com/google/android/gms/play-services-fido/21.3.1/play-services-fido-21.3.1.pom) identifies the [Android Software Development Kit License](https://developer.android.com/studio/terms). These binaries are subject to separate terms. The APK is **not an all-open-source distribution**. The original Ribat licenses do not relicense them.

## Other libraries

- AndroidX, including Activity, Compose, Lifecycle and Media3, is provided by the Android Open Source Project contributors under [Apache-2.0](core/LICENSE).
- Kotlin standard library and kotlinx.coroutines are provided by JetBrains and contributors under [Apache-2.0](core/LICENSE).
- SnakeYAML is supplied by its contributors under [Apache-2.0](core/LICENSE).
- JUnit 4.13.2 is test-only, under [EPL-1.0](https://www.eclipse.org/legal/epl-v10.html). Test libraries are excluded from release runtime.
- [Robolectric 4.16.1](https://github.com/robolectric/robolectric) is an optional render-test dependency under the [MIT License](https://opensource.org/licenses/MIT).

The CI reports include the resolved release dependency tree. Before distributing an APK outside the development team, accompany it with these notices, the module licenses, applicable transitive notices and the matching Ribat source snapshot available to every recipient. Private repository access alone does not provide source to outside recipients.

## Voice-only audio in 0.5.0

### Selected code and weights

**DeepFilterNet3.** The upstream [license statement at 7b14b89](https://github.com/Rikorose/DeepFilterNet/blob/7b14b895fe7fc42cab72b4a4c1e49c982bd6404b/README.md#license) explicitly covers both code and model weights under MIT or Apache-2.0. Ribat selects [MIT](app/src/main/assets/extensions/ribat_shield/DeepFilterNet-LICENSE.txt), copyright 2021 Hendrik Schröter. The [official checkpoint](https://github.com/Rikorose/DeepFilterNet/blob/7b14b895fe7fc42cab72b4a4c1e49c982bd6404b/models/DeepFilterNet3_onnx.tar.gz) and the [WebAssembly fork's checkpoint](https://github.com/lofcz/DeepFilterNet/blob/773cf0ca65da1f82bc63ee5d8fd15d9314190231/models/DeepFilterNet3_onnx.tar.gz) share Git blob 1c4f4ffe1015fbb4541433cf291234ca32338871. The [@lofcz/deepfilternet-web 0.1.0](https://www.npmjs.com/package/@lofcz/deepfilternet-web/v/0.1.0) runtime is dual-licensed MIT or Apache-2.0. Ribat selects MIT. The package includes a SIMD build of libDF, tract and FFT dependencies. No package JavaScript is executed at build time. Ribat uses a local ABI adapter.

The build verifies the package, WASM and embedded model, then zeroes the model segment at byte 17,488,783. Only the runtime is packaged. The optional download contains 7,983,136 bytes of model data. The worker only compiles after the reconstructed binary exactly matches the audited package member.

**RNNoise.** [Xiph RNNoise v0.1 at cdf196b](https://github.com/xiph/rnnoise/tree/cdf196b1e9de2f8ff1003328ebf9a4316477429d) distributes code and [the trained parameter arrays as C source](https://github.com/xiph/rnnoise/blob/cdf196b1e9de2f8ff1003328ebf9a4316477429d/src/rnn_data.c) in one BSD-3-Clause source release. The arrays are covered as part of that source, with no separate checkpoint download. This conclusion does not extend to separately hosted modern RNNoise weights. [COPYING and component notices](app/src/main/assets/extensions/ribat_shield/RNNoise-LICENSE.txt) include the individual source notices, including BSD-2-Clause files, and WASI libc terms. The checked-in text encoding of the compiled reactor contains the original parameters and the small Ribat binding in tools/voice/rn.c. Reproduce it with Zig 0.13.0 and `bash tools/voice/rebuild.sh`.

| File or stage | SHA-256 |
|---|---|
| DeepFilterNet3_onnx.tar.gz | `c94d91f70911001c946e0fabb4aa9adc37045f45a03b56008cb0c8244cb63616` |
| deepfilternet-web-0.1.0.tgz | `b8402f1c2c40d3b830925665a9f58824572452c7cf9ad3f5d329fdd4b91323ec` |
| Original and reconstructed df_bg.wasm | `596034b83a03b546f33daa14b791bcdb59655cb3a07053ac39ddb0ba42c52fa4` |
| Packaged filter.bin | `7759edba362fed1b39de96b3d964883b9b156b7fa1f5e1390f92be86f9b71400` |
| RNNoise codeload source archive at cdf196b | `a6f3bd89c5c12546d049bcdcf6d1b58c301fd9c811e760f3087b036a93501d98` |
| RNNoise src/rnn_data.c | `f0cdb52b30501aab489f90fedbc7a023c719d91b337db2da7f26fc3036556b95` |
| Packaged post.bin | `ee49c22e3e441e896506acef5734807e7c6a3df2c6bdc1fdcf7f0a4ccf488583` |

### Excluded alternatives

- [Official GTCRN](https://github.com/Xiaobin-Rong/gtcrn/blob/502ebfab64da7c4a9af78dcb9c6ceef1ebb01c73/LICENSE) uses MIT. The [streaming documentation](https://github.com/Xiaobin-Rong/gtcrn/blob/502ebfab64da7c4a9af78dcb9c6ceef1ebb01c73/stream/README.md) did not provide an explicit weight-specific grant for the ONNX conversion. No checkpoint was fetched.
- [FastEnhancer](https://github.com/aask1357/fastenhancer#license) publishes MIT code and separately warns about noncommercial training sources and commercial use of its weights. No weights were fetched.

### Benchmark attribution

Only the optional benchmark fetches [LibriSpeech SLR12](https://www.openslr.org/12/) excerpts via the librosa data collection under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). [Ashiel Mystery, chapter 2](https://librosa.org/data/audio/5703-47212-0000.txt) is read by Garth Comira. [The Age of Chivalry, chapter 18](https://librosa.org/data/audio/3436-172162-0000.txt) is read by Anders Lankford. The test resamples, trims, scales and mixes these recordings with original synthesized instrumental signals. Additional test speech is generated with FFmpeg's flite filter. The APK contains no benchmark recordings.

## Visual Shield · 0.6.0

### Runtime and conversion

- [ONNX Runtime Android 1.22.0](https://repo.maven.apache.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.22.0/onnxruntime-android-1.22.0.aar), Microsoft Corporation, [MIT](https://github.com/microsoft/onnxruntime/blob/v1.22.0/LICENSE). AAR SHA-256 `04a4617a9c797cf49225595e45b5546081cb34c86ac817581141577d3b7dbfe2`. Only the ARM64 libraries and runtime classes ship. The APK includes the [MIT text](app/src/main/assets/vision/ONNX-Runtime-MIT.txt) and [upstream third-party notices](https://github.com/microsoft/onnxruntime/blob/v1.22.0/ThirdPartyNotices.txt) with whitespace normalized. The desktop 1.22.0 JAR is test-only.
- [ONNX 1.18.0](https://github.com/onnx/onnx/blob/v1.18.0/LICENSE), Apache-2.0, is an optional developer tool for regenerating topology. [Ribat's generator](tools/vision/graphs.py) translates Intel XML operators and constructs the vision transformer using the tensor layout in the pinned safety file. The changes separate code from data, omit age estimation and move detector decoding and suppression to Kotlin. Signed assets under `assets/vision` contain topology, constants such as reshape dimensions, and external file offsets. No learned tensors are embedded. The uncompressed graph digests are registered in [the APK verifier](tools/check_apk.py).
- [Intel Open Model Zoo 2022.3 code](https://github.com/openvinotoolkit/open_model_zoo/blob/2022.3.0/LICENSE) and [the license in the Intel model distribution directory](https://storage.openvinotoolkit.org/repositories/open_model_zoo/2022.3/models_bin/1/LICENSE) are Apache-2.0. Both license files hash to `c71d239df91726fc519c6eb72d318ec65820627232b2f796219e87dcf35d0ab4`. This selection uses Intel-provided models in that distribution. The license does not generalize to third-party models merely supported by the toolkit.
- [Marqo's license declaration for the model](https://huggingface.co/Marqo/nsfw-image-detection-384/blob/0c26ec22111b83f106d72a55f611ec35962bcb65/README.md) is Apache-2.0. Its [configuration](https://huggingface.co/Marqo/nsfw-image-detection-384/blob/0c26ec22111b83f106d72a55f611ec35962bcb65/config.json) specifies the two label indices, normalization and input dimensions. The upstream reference implementation uses [timm, Apache-2.0](https://github.com/huggingface/pytorch-image-models/blob/main/LICENSE). Ribat implements its own graph and resampling. The training dataset is proprietary and is neither downloaded nor redistributed. A copy of [Apache-2.0](app/src/main/assets/vision/Apache-2.0.txt) ships in the APK.

### On-demand Vision Pack · exact inputs

| Author and data | License | Bytes | SHA-256 |
|---|---|---:|---|
| Intel [face-detection-retail-0004 FP16](https://storage.openvinotoolkit.org/repositories/open_model_zoo/2022.3/models_bin/1/face-detection-retail-0004/FP16/face-detection-retail-0004.bin) | Apache-2.0 | 1,176,544 | `ae161abd6a462ead7f92522634bbb3cc862675c76bba89f324d7a3262d2fbd10` |
| Intel [person-detection-retail-0013 FP16](https://storage.openvinotoolkit.org/repositories/open_model_zoo/2022.3/models_bin/1/person-detection-retail-0013/FP16/person-detection-retail-0013.bin) | Apache-2.0 | 1,445,734 | `4f7b51a97be06dbd6f4171832b3413e56bae3e71b89f60f3579949635ae53534` |
| Intel [age-gender-recognition-retail-0013 FP16](https://storage.openvinotoolkit.org/repositories/open_model_zoo/2022.3/models_bin/1/age-gender-recognition-retail-0013/FP16/age-gender-recognition-retail-0013.bin) | Apache-2.0 | 4,276,038 | `59095b3440e09d93e92c5ee79cafeeafc11a3c292a5d6133efe6a34b9d554916` |
| Marqo [nsfw-image-detection-384, revision 0c26ec2](https://huggingface.co/Marqo/nsfw-image-detection-384/resolve/0c26ec22111b83f106d72a55f611ec35962bcb65/model.safetensors) | Apache-2.0 | 22,404,720 | `6bf2e0f64a1d20169736c2836e3a787b12379fdc08ba87f7d94a7a3d58eeefce` |

Offline graph regeneration also uses the following Intel Apache-2.0 source topologies. Each XML sits next to its corresponding binary.

- [Face](https://storage.openvinotoolkit.org/repositories/open_model_zoo/2022.3/models_bin/1/face-detection-retail-0004/FP16/face-detection-retail-0004.xml) · `a6639f8d01ebea0b657411c812e88e3f625646fa713b881c7c022686ef18e990`
- [Person](https://storage.openvinotoolkit.org/repositories/open_model_zoo/2022.3/models_bin/1/person-detection-retail-0013/FP16/person-detection-retail-0013.xml) · `466744938e810e1154c7094503e67971773c1e0bc60c44fbf946ba77508a2efc`
- [Appearance](https://storage.openvinotoolkit.org/repositories/open_model_zoo/2022.3/models_bin/1/age-gender-recognition-retail-0013/FP16/age-gender-recognition-retail-0013.xml) · `347b51acfce3ddf3d9a1e6e1ccd16a1d130c1fb009c647a35243d0919d18c8d4`

### Exclusions and test data

[InsightFace](https://github.com/deepinsight/insightface#license) limits its pretrained models to noncommercial research under the public grant. [Ultralytics](https://github.com/ultralytics/ultralytics/blob/main/LICENSE) uses AGPL-3.0 for the open-source release. Neither model family was fetched or incorporated.

The optional [benchmark](tools/vision/benchmark.py) records test-only source URLs and checksums. It uses Intel reference portraits and a street scene, the scikit-image grass sample, NASA astronaut Eileen Collins, the White House official portrait by Pete Souza and public-domain paintings by Botticelli, Cabanel, Titian and Manet via Wikimedia Commons. These fixtures and the desktop runtime are excluded from APKs and Git.
