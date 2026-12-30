# Ribat · رِبَاط

Sprint 4 · 0.4.0 · `com.ribat.browser` · ARM64 · Android 8.0 or later.

Ribat includes isolated browsing profiles, a global content policy, shared Focus limits and optional media diagnostics. The Compose interface supports English and Arabic, including mirrored navigation gestures. Verify account isolation and real playback on an ARM64 device before production use.

## Build and verify

Use a Linux runner with JDK 21, curl, unzip, Node.js, Python 3, and ANDROID_HOME pointing to the Android SDK. The text bootstrap downloads Gradle 9.6.0 and verifies the published SHA-256. Invoke it with Bash. This script runs without a wrapper JAR or system Gradle. CI records and checks the bootstrapped version before building.

```sh
sdkmanager "platforms;android-37.2" "build-tools;37.0.0" "platform-tools"
node tools/check_extension.cjs
bash gradlew :core:test :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease :core:lintDebug :app:lintDebug
python3 tools/check_apk.py
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The [runner inventory](https://github.com/actions/runner-images/blob/main/images/ubuntu/Ubuntu2604-Readme.md) includes platform 37.2 and Build Tools 37.0.0. The engine requires minor API 2. [AGP 9.5](https://developer.android.com/build/releases/gradle-plugin) uses Gradle 9.6.0. The workflow tests the SDK files before trying installation. It needs no emulator image.

The debug APK uses a development signature. The optimized release is intentionally unsigned. Only install a release signed by an authorized maintainer. CI rejects release APKs above 110,000,000 bytes, checks ZIP alignment using zipalign -P 16, and independently inspects every native ELF load segment. Compressed native libraries are extracted during installation, so download size and installed size differ. Check the final signed APK again before distribution.

### Optional screen tests

Run `bash gradlew -I tools/render.gradle :app:testDebugUnitTest --tests '*RenderTest*'` to draw the production Compose components under Robolectric on API 35 with native graphics. The script adds test dependencies only for this invocation. For offline runs set `RIBAT_ANDROID_JARS` to the directory of cached instrumented SDK jars. Review `app/build/reports/screens` for English and Arabic images. The controls image combines the address bar, menu content and sample tab cards so they can be checked without starting Gecko. The tests check locale, non-blank output and preference persistence. Device testing is required for the compositor, keyboard, gestures, private mode and hardware Keystore.

## Browsing controls

- Tap the start page search bar or the displayed domain to enter an address or query. Swipe the bar sideways for adjacent tabs in the same mode, or up for the tab grid. Edge swipes navigate history where the OS permits. Pull down at the top of an idle HTTPS page to refresh. Downward scrolling hides the bar and upward scrolling restores it.
- Open Browser settings for top or bottom placement, system, dark or light appearance, accent color and style. Dark, bottom and Default Refined are the defaults. Neo-Bold adds outlines to resting controls.
- Use the plus beside Pinned sites to add a shortcut and the pencil to remove one. Pins are saved by profile. The bottom plus creates a tab. Search the grid by title, URL or group. Tap the folder on a card to assign or remove its group. Groups and the twelve most recent ordinary tab thumbnails are in memory only.
- Private tabs require Shield permission for private browsing. They share Focus usage and policy with all other tabs. They skip app history and preview capture. Private mode does not hide traffic from sites or network operators. Bookmarks and history are disabled in the private menu. Sharing an address is an explicit external action and is disabled during a time lock.

## Browser and Shield

- Enter a web address or a search. The address bar sends non-address text to Google Search. The profile chip opens creation, renaming, switching, clearing and deletion. One profile must remain. The last tab closes to a blank tab. Popups use the opener’s profile. External app handoffs are denied across all profiles.
- Each persistent UUID selects its own site-data context, bookmarks and up to 250 recent distinct addresses. The versioned app-private preferences store contains full URLs, including query strings, in plaintext inside the app sandbox. Automatic Android backup is disabled. Live tab stacks last until process exit. The three older IDs migrate in place to Default, Work and Personal.
- Shield settings apply to every profile. The three feed blocks start enabled. Each change saves a new authenticated revision. Navigation waits for the matching background acknowledgement. The extension gates HTTP(S) requests on startup and reconnect, including subresources. A per-document canary is useful for diagnostics and is absent on blank pages.
- The supplied 705 rules always win. Exact hosts include their www spelling. A leading wildcard requires a subdomain. A trailing wildcard matches one or more DNS labels. Host/path rules match prefixes and the supplied query patterns use normalized substring matching. Host indexes are built once per policy load. Explicit terms use normalized words and phrases on hostnames, paths, fragments and recognized query fields.
- Kotlin and the extension enforce strict search URL options on matching routes. Hosts explicitly listed in the base remain blocked, including overlapping search providers. Tests exercise their rewrite behavior separately with an empty base. Provider behavior can change and cannot be guaranteed by URL options alone. The restricted-mode header applies to supported video service pages and verified same-origin API requests. Cross-origin API fetches, ambiguous API requests, preflights and media CDN signatures are left untouched. This avoids introducing a CORS requirement on cross-origin requests. Provider-side account restrictions and serving behavior remain outside the app's control.
- The extension checks selected search POST endpoints for exposed form fields and UTF-8 JSON or form bodies up to 256 KiB. Unavailable, oversized or opaque bodies cannot be classified reliably. Network policy rechecks redirect targets and top-level history changes. Feed styles start at document start. Page-specific controls and provider implementations can change. Content within an otherwise allowed video is outside this URL policy.

## Focus

Open Shield & Focus from the start page or the menu, then select Focus. Enter a host, a host with a path, or select Video, Social or Shopping. The sheet shows the host list for each category. Host matches include subdomains and paths use whole segments. All profiles share the same rules and counters. A site and its category can each consume a separate budget simultaneously.

- **Block** applies continuously. **Daily quota** takes 1–1440 minutes, with one shared allowance per target in the selected time zone. Saving the same quota target changes its limit. The stored zone ID determines the civil day even if the system time zone changes.
- **Schedule** uses selected start days and a half-open interval in local time. A Monday 22:00–07:00 window includes early Tuesday. Repeated minutes during a fall-back transition match twice and skipped minutes never occur. Overlapping blocks accumulate.
- **Time lock** accepts a UTC date and time. After confirmation, additions, shorter quotas and a later expiry are allowed. Removal, a quota increase, a quota zone change, disabling any active feed block and early cancellation are rejected. A backup must satisfy the same restrictions and retain active usage.
- Foreground accounting uses uptime, which excludes deep sleep. A single cursor settles tab and profile changes, profile removal, full-screen panels, pause, stop and screen-off events. UTC day boundaries use verified time, with offset transitions handled separately from uptime. In the rare case where the calendar goes back to an already retired day, the quota pauses closed until the newer date resumes. A 500 ms foreground check also rechecks loaded tabs and updates extension restrictions on policy boundaries. While a quota is in use, checkpoints are queued at most 15 seconds apart, plus lifecycle and navigation checkpoints. The single writer commits in order. Abrupt process termination can lose the last uncommitted interval. Wait for the verified generation before force-stopping.
- Verified UTC is obtained from independent HTTPS Date responses. Clock drift, elapsed-time reversal, a reboot or expiration of the anchor invalidates time until fresh consensus. Time-dependent targets fail closed and active locks remain in force. The app retries and Diagnostics allows manual resampling. An unavailable clock never resets an allowance or expires a lock.

### Persistence and portable backups

On first run after upgrade, an authenticated schema 1 record is re-sealed as schema 2. The local AES-GCM record binds the edition, type, schema, generation and salt. Storage generations can advance without changing the rule revision. A write stages a new generation under a distinct key, syncs the file and directory, then decrypts it before creating a separate Keystore commit marker. The highest commit marker sets the rollback floor. Restart discards uncommitted slots. An unreadable committed generation fails closed. An interrupted legacy single-file rotation can recover the authenticated file with its own key when there is only one newer alias. Legacy records lack an independent commit marker, so a staged successor and an interrupted legacy cleanup cannot always be distinguished. The first successful new-format write retires the legacy file and keys. Deleting application data, reinstalling, root access and modified builds are outside the local lock boundary.

Focus → Export opens the system document picker. Use a unique passphrase of at least 12 characters. The portable file uses PBKDF2-HMAC-SHA256 with 600,000 iterations and a fresh 128-bit salt, then AES-256-GCM with a separate backup domain. Import uses the same picker and passphrase. It restores rules, feed settings, lock and usage under a new local generation. It never imports a trusted clock anchor or replaces the device's generation floor. No credentials, browsing data, context IDs or device keys are exported. Anyone with the passphrase and file can read its contents. The backup cannot recover a forgotten passphrase.

## Device verification

1. Cold-start, open a second tab, switch profiles, rename one and create another. Check that each profile retains its own tabs, bookmarks and history. Test a popup on a controlled HTTPS origin. Process death starts a blank tab and retains the profile catalog.
2. Open Diagnostics. Compare the rule revision, background acknowledgement and per-document acknowledgement. Select Next revision, switch between tabs and verify that active HTTP(S) documents and the fixture agree. Disable each feed block independently, restart, then re-enable with matching tabs open in another profile. Try a blocked address, a search, a redirect, a history transition, Go back and an external app link.
3. On a controlled HTTPS origin write different cookies, localStorage and IndexedDB values in Work and Personal. Check them on a second Work tab and after restart. Repeat with independent test logins. Clear Work, confirm its ID changes and check Personal. Delete a custom profile, recreate its name and check that no data returns. Sessions close before local purge and asynchronous site-data cleanup. A pending context is dispatched again after a clean startup handshake before the pending marker is removed. The catalog bounds the retirement set to 512 IDs and keeps outstanding cleanup separate. New contexts use random UUIDs. The engine offers no completion signal for context cleanup.
4. Enable Audio + frames and reload Fixture. Play the low-volume test tone, seek, record a generated local video with Record for MSE, then Replace player. The local clip uses generated canvas frames and an oscillator. It requires no camera or microphone. Check for nonzero RMS, mask observations, readback status and recovery on a new player. A blob URL on an arbitrary site is only an MSE candidate. The fixture explicitly knows its attachment type.
5. Test ordinary searches, results, player startup and playback on Mobile video and Video with probes off first. Compare with probe mode and temporarily allow Shorts for transition diagnostics. Exercise 20 seeks, history transitions, short-form player replacement and background or screen-off playback where the baseline permits it. Compare foreground, background and post-lock event timestamps. A zero RMS value can mean genuine silence or a source security restriction. The optional CORS experiment is limited to the loopback fixture. The global restricted-mode header is independent of diagnostics. Media element routing may remain attached after disabling the probe. Reload for a clean baseline.
6. Inspect frame, image, poster and CSS background results. The diagnostic mask releases after sampling or a timeout. It can miss initial paint or dynamic content. It does not protect users from unclassified material. The scan is bounded to 600 descendants per inserted subtree. Pixel values are discarded. A protected-media observation, security error or unavailable source is recorded separately.
7. Sync time checks independent HTTPS Date headers. A missing quorum, a reboot or clock drift can leave the display unverified. UTC estimates use elapsed time with a 24-hour anchor lifetime. Anchors are in memory and resampled on process start. These timestamps are estimates rather than signed time proofs.

8. Give a test host one minute. Spend part in Work, pause the app, turn off the screen, resume and finish in Personal. Verify that both profiles are blocked at expiry and that an unrelated tab stays usable. Repeat for a category and a schedule crossing midnight.
9. Export before locking, confirm a short UTC lock, then try importing that earlier backup. Verify rejection, tightening, disabling controls, clock rollback, offline reboot and recovery after consensus. Test a separate portable restore on a clean install. Verify profile cleanup after a second startup and test blocked external file responses.

10. With private permission granted, try a blocked route and an allowed route in a private tab. Close it and check ordinary history, thumbnails and Focus usage. Repeat in a second profile. Check Arabic and English, portrait and landscape, keyboard placement, scroll reveal, find, desktop mode and back navigation.

### Optional controlled response experiment

Run `python3 tools/loopback.py` on the host. Use `adb reverse tcp:8787 tcp:8787` and `adb reverse tcp:8788 tcp:8788`. Open `http://127.0.0.1:8787/fixture.html` in Ribat. With diagnostics enabled, compare a reload before and after switching on Loopback headers. Only a successful top-frame GET of the fixed tone from the second port initiated by this exact fixture can receive the test origin header. Look for the header event and successful playback. Missing request metadata leaves the response untouched. Stop the server and remove both mappings after the test.

## Data and boundaries

- `:core` has no UI or engine dependency. It accepts HTTP(S) DNS names, IDNA hosts and bracketed IPv6 literals, normalizes path segments and rejects unsupported authorities. Both test suites consume the same policy assets and parity fixtures.
- `:app` owns one lazy runtime in the launcher process. It stores authenticated policy records in noBackupFilesDir, with edition-scoped names and one non-exportable AES-256-GCM key per committed generation. A lost committed key or authentication failure stops browsing. A new staged key by itself cannot displace an active lock. Uninstallation, cleared app data and a compromised OS are outside this guarantee.
- The extension is packaged locally. Diagnostics start off and apply across profiles. Probing can change playback and re-request image resources. Only short, bounded event strings remain in tab memory. The app does not export media samples, cookies or browsing logs. Time checks contact the three HTTPS hosts listed in Browser.kt on startup and explicit refresh.
- See [LICENSE](LICENSE) and [dependency notices](THIRD_PARTY_NOTICES.md). Runtime authentication libraries have separate terms. No upstream browser UI, codebase or branding was copied.
