# Ribat · رِبَاط

Sprint 2 browser foundation · `com.ribat.browser` · ARM64 · Android 8.0 or later.

Ribat includes isolated browsing profiles, a global content policy and optional media diagnostics. The Compose controls are functional development UI. Verify account isolation and real playback on an ARM64 device before production use.

## Build and verify

Use a Linux runner with JDK 21, curl, unzip, Node.js, Python 3, and ANDROID_HOME pointing to the Android SDK. The text bootstrap downloads Gradle 9.6.0 and verifies the published SHA-256. Invoke it with Bash. This script runs without a wrapper JAR or system Gradle. CI records and checks the bootstrapped version before building.

```sh
sdkmanager "platforms;android-37.2" "build-tools;37.0.0" "platform-tools"
node tools/check_extension.cjs
bash gradlew :core:test :app:assembleDebug :app:assembleRelease :core:lintDebug :app:lintDebug
python3 tools/check_apk.py
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The [runner inventory](https://github.com/actions/runner-images/blob/main/images/ubuntu/Ubuntu2604-Readme.md) includes platform 37.2 and Build Tools 37.0.0. The engine requires minor API 2. [AGP 9.5](https://developer.android.com/build/releases/gradle-plugin) uses Gradle 9.6.0. The workflow tests the SDK files before trying installation. It needs no emulator image.

The debug APK uses a development signature. The optimized release is intentionally unsigned. Only install a release signed by an authorized maintainer. CI rejects release APKs above 110,000,000 bytes, checks ZIP alignment using zipalign -P 16, and independently inspects every native ELF load segment. Compressed native libraries are extracted during installation, so download size and installed size differ. Check the final signed APK again before distribution.

## Browser and Shield

- Enter a web address or a search. The address bar sends non-address text to Google Search. The profile chip opens creation, renaming, switching, clearing and deletion. One profile must remain. The last tab closes to a blank tab. Popups use the opener’s profile. External app handoffs are denied across all profiles.
- Each persistent UUID selects its own site-data context, bookmarks and up to 250 recent distinct addresses. The versioned app-private preferences store contains full URLs, including query strings, in plaintext inside the app sandbox. Backups are disabled. Live tab stacks last until process exit. The three older IDs migrate in place to Default, Work and Personal.
- Shield settings apply to every profile. The three feed blocks start enabled. Each change saves a new authenticated revision. Navigation waits for the matching background acknowledgement. The extension gates HTTP(S) requests on startup and reconnect, including subresources. A per-document canary is useful for diagnostics and is absent on blank pages.
- The supplied 705 rules always win. Exact hosts include their www spelling. A leading wildcard requires a subdomain. A trailing wildcard matches one or more DNS labels. Host/path rules match prefixes and the supplied query patterns use normalized substring matching. Host indexes are built once per policy load. Explicit terms use normalized words and phrases on hostnames, paths, fragments and recognized query fields.
- Kotlin and the extension enforce strict search URL options on matching routes. Hosts explicitly listed in the base remain blocked, including overlapping search providers. Tests exercise their rewrite behavior separately with an empty base. Provider behavior can change and cannot be guaranteed by URL options alone. The browser adds the strict restricted-mode request header to supported video service domains. It leaves media CDN signatures alone.
- The extension checks selected search POST endpoints for exposed form fields and UTF-8 JSON or form bodies up to 256 KiB. Unavailable, oversized or opaque bodies cannot be classified reliably. Network policy rechecks redirect targets and top-level history changes. Feed styles start at document start. Page-specific controls and provider implementations can change. Content within an otherwise allowed video is outside this URL policy.

## Device verification

1. Cold-start, open a second tab, switch profiles, rename one and create another. Check that each profile retains its own tabs, bookmarks and history. Test a popup on a controlled HTTPS origin. Process death starts a blank tab and retains the profile catalog.
2. Open Diagnostics. Compare the rule revision, background acknowledgement and per-document acknowledgement. Select Next revision, switch between tabs and verify that active HTTP(S) documents and the fixture agree. Disable each feed block independently, restart, then re-enable with matching tabs open in another profile. Try a blocked address, a search, a redirect, a history transition, Go back and an external app link.
3. On a controlled HTTPS origin write different cookies, localStorage and IndexedDB values in Work and Personal. Check them on a second Work tab and after restart. Repeat with independent test logins. Clear Work, confirm its ID changes and check Personal. Delete a custom profile, recreate its name and check that no data returns. Sessions close before local purge and asynchronous site-data cleanup. The catalog journals pending dispatch and retires old UUIDs permanently. The engine offers no completion signal for context cleanup.
4. Enable Audio + frames and reload Fixture. Play the low-volume test tone, seek, record a generated local video with Record for MSE, then Replace player. The local clip uses generated canvas frames and an oscillator. It requires no camera or microphone. Check for nonzero RMS, mask observations, readback status and recovery on a new player. A blob URL on an arbitrary site is only an MSE candidate. The fixture explicitly knows its attachment type.
5. Test ordinary searches, results, player startup and playback on Mobile video and Video with probes off first. Compare with probe mode and temporarily allow Shorts for transition diagnostics. Exercise 20 seeks, history transitions, short-form player replacement and background or screen-off playback where the baseline permits it. Compare foreground, background and post-lock event timestamps. A zero RMS value can mean genuine silence or a source security restriction. The optional CORS experiment is limited to the loopback fixture. The global restricted-mode header is independent of diagnostics. Media element routing may remain attached after disabling the probe. Reload for a clean baseline.
6. Inspect frame, image, poster and CSS background results. The diagnostic mask releases after sampling or a timeout. It can miss initial paint or dynamic content. It does not protect users from unclassified material. The scan is bounded to 600 descendants per inserted subtree. Pixel values are discarded. A protected-media observation, security error or unavailable source is recorded separately.
7. Sync time checks independent HTTPS Date headers. A missing quorum, a reboot or clock drift can leave the display unverified. UTC estimates use elapsed time with a 24-hour anchor lifetime. Anchors are in memory and resampled on process start. These timestamps are estimates rather than signed time proofs.

### Optional controlled response experiment

Run `python3 tools/loopback.py` on the host. Use `adb reverse tcp:8787 tcp:8787` and `adb reverse tcp:8788 tcp:8788`. Open `http://127.0.0.1:8787/fixture.html` in Ribat. With diagnostics enabled, compare a reload before and after switching on Loopback headers. Only a successful top-frame GET of the fixed tone from the second port initiated by this exact fixture can receive the test origin header. Look for the header event and successful playback. Missing request metadata leaves the response untouched. Stop the server and remove both mappings after the test.

## Data and boundaries

- `:core` has no UI or engine dependency. It accepts HTTP(S) DNS names, IDNA hosts and bracketed IPv6 literals, normalizes path segments and rejects unsupported authorities. Both test suites consume the same policy assets and parity fixtures.
- `:app` owns one lazy runtime in the launcher process. It stores authenticated policy records in noBackupFilesDir, with edition-scoped names and one non-exportable AES-256-GCM key per committed generation. The highest surviving key generation is the rollback floor. An incomplete key rotation, lost key or authentication failure can require recovery. Uninstallation, cleared app data and a compromised OS are outside this guarantee.
- The extension is packaged locally. Diagnostics start off and apply across profiles. Probing can change playback and re-request image resources. Only short, bounded event strings remain in tab memory. The app does not export media samples, cookies or browsing logs. Time checks contact the three HTTPS hosts listed in Browser.kt on startup and explicit refresh.
- See [LICENSE](LICENSE) and [dependency notices](THIRD_PARTY_NOTICES.md). Runtime authentication libraries have separate terms. No upstream browser UI, codebase or branding was copied.
