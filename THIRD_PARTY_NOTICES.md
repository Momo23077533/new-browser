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
