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
