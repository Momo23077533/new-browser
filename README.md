# Ribat · رِبَاط

Android technical feasibility build · `com.ribat.browser` · ARM64 · Android 8.0 or later.

This diagnostic browser exercises session isolation, an extension revision canary and access to media. The rule primitives have JVM coverage. This build does **not** enforce a blocking policy, guarantee background playback or contain AI models. Use test accounts and non-sensitive pages.

## Build and verify

Use a Linux runner with JDK 21, curl, unzip, Node.js, Python 3, and ANDROID_HOME pointing to the Android SDK. The text bootstrap downloads Gradle 9.6.0 and verifies the published SHA-256. Invoke it with Bash even if the checkout lacks an executable bit.

```sh
sdkmanager "platforms;android-37.2" "build-tools;37.0.0" "platform-tools"
node tools/check_extension.cjs
bash gradlew :core:test :app:assembleDebug :app:assembleRelease :core:lintDebug :app:lintDebug
python3 tools/check_apk.py
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The [runner inventory](https://github.com/actions/runner-images/blob/main/images/ubuntu/Ubuntu2604-Readme.md) includes platform 37.2 and Build Tools 37.0.0. The engine requires minor API 2. [AGP 9.5](https://developer.android.com/build/releases/gradle-plugin) uses Gradle 9.6.0. The workflow tests the SDK files before trying installation. It needs no emulator image.

The debug APK uses a development signature. The optimized release is intentionally unsigned. Only install a release signed by an authorized maintainer. CI rejects release APKs above 110,000,000 bytes, checks ZIP alignment using zipalign -P 16, and independently inspects every native ELF load segment. Compressed native libraries are extracted during installation, so download size and installed size differ. Check the final signed APK again before distribution.

## Diagnostic procedure

1. Switch between Default, Profile A and Profile B. Each owns a persistent random context ID and a stack of live tabs. Use + Tab and Close to exercise a second tab in the same context. Switching preserves in-process navigation. Process death reopens the fixture and retains the IDs and persistent site data. A profile is a site-storage partition, not a separate operating system identity.
2. Open Diagnostics. Compare the global rule revision, background acknowledgement and per-document acknowledgement. Zero means unacknowledged. Select Next revision, switch between tabs and check that the active documents agree. The canary is scoped to top-level HTTP(S) documents and the bundled fixture. It cannot prove subframe or request enforcement.
3. On a controlled HTTPS origin write different cookies, localStorage and IndexedDB values in A and B. Check them on a second A tab and after restart. Repeat with two independent test mail logins. Clear A, confirm the identifier changes and verify B is unaffected. Clearing closes all A sessions before requesting asynchronous data deletion. The old identifier is retired.
4. Enable Audio + frames and reload Fixture. Play the low-volume test tone, seek, record a generated local video with Record for MSE, then Replace player. The local clip uses generated canvas frames and an oscillator. It requires no camera or microphone. Check for nonzero RMS, mask observations, readback status and recovery on a new player. A blob URL on an arbitrary site is only an MSE candidate. The fixture explicitly knows its attachment type.
5. Compare unmodified playback with probe mode on Mobile video and Video. Exercise 20 seeks, history transitions, short-form player replacement and background or screen-off playback where the baseline permits it. Compare foreground, background and post-lock event timestamps. A zero RMS value can mean genuine silence or a source security restriction. The probe never modifies public-site headers. Media element routing may remain attached after disabling the probe. Reload for a clean baseline.
6. Inspect frame, image, poster and CSS background results. The diagnostic mask releases after sampling or a timeout. It can miss initial paint or dynamic content. It does not protect users from unclassified material. The scan is bounded to 600 descendants per inserted subtree. Pixel values are discarded. A protected-media observation, security error or unavailable source is recorded separately.
7. Sync time checks independent HTTPS Date headers. A missing quorum, a reboot or clock drift can leave the display unverified. UTC estimates use elapsed time with a 24-hour anchor lifetime. Anchors are in memory and resampled on process start. These timestamps are estimates rather than signed time proofs.

### Optional controlled response experiment

Run `python3 tools/loopback.py` on the host. Use `adb reverse tcp:8787 tcp:8787` and `adb reverse tcp:8788 tcp:8788`. Open `http://127.0.0.1:8787/fixture.html` in Ribat. With diagnostics enabled, compare a reload before and after switching on Loopback headers. Only a successful top-frame GET of the fixed tone from the second port initiated by this exact fixture can receive the test origin header. Look for the header event and successful playback. Missing request metadata leaves the response untouched. Stop the server and remove both mappings after the test.

## Data and boundaries

- `:core` has no UI or engine dependency. It accepts explicit HTTP(S) DNS-host URLs, normalizes paths and matches exact hosts or leading wildcard subdomains. Unsupported authorities, including IPv6 literals, are rejected. Term matching scans normalized query words.
- `:app` owns one lazy runtime in the launcher process. It stores authenticated policy records in noBackupFilesDir, with edition-scoped names and one non-exportable AES-256-GCM key per committed generation. The highest surviving key generation is the rollback floor. An incomplete key rotation, lost key or authentication failure can require recovery. Uninstallation, cleared app data and a compromised OS are outside this guarantee.
- The extension is packaged locally. Diagnostics start off and apply across profiles. Probing can change playback and re-request image resources. Only short, bounded event strings remain in tab memory. The app does not export media samples, cookies or browsing logs. Time checks contact the three HTTPS hosts listed in Browser.kt on startup and explicit refresh.
- See [LICENSE](LICENSE) and [dependency notices](THIRD_PARTY_NOTICES.md). Runtime authentication libraries have separate terms. No upstream browser UI, codebase or branding was copied.
