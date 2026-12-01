# OPlus OTA Studio · v2-lite

**Current baseline:** v2-lite replaces the v0.0 prototype and its seven-module design. The old implementation and design are retired and kept only for historical reference.

An unofficial native Android utility for OPPO, OnePlus, and realme OTA packages. Use it to:

- Check for encrypted OTA updates across 12 regions and four server pools, on stable or early access channels. Detect the local OTA version or enter it manually.
- Read package details and update notes, resolve the CDN link and its expiry, and copy it, open it in a browser, or hand the full ZIP to Android's DownloadManager.
- Read OTA metadata and list `payload.bin` partitions over HTTP Range, including from ZIP64 archives. Extract a single partition from a full OTA and verify its SHA-256 before publishing the image.
- Reuse up to 20 recent query configurations. Optional IMEI input is hashed on-device and excluded from history.

## Project layout

| Module | Responsibilities |
|---|---|
| `:core-ota` | Pure Kotlin/JVM: OTA protocol and cryptography, CDN link resolution, HTTP Range, ZIP64, metadata and payload parsing, partition extraction and hashing. |
| `:app` | Native Material 3 (Compose) single screen; English and Simplified Chinese; local device detection, DataStore preferences, DownloadManager and system storage. |

Only `:app` depends on `:core-ota`. The authoritative design is the [v2-lite requirements](docs/specs/v2-lite-requirements.md); see the [refactor plan](docs/plans/v2-lite-refactor-codex.md) for the implementation sequence.

## Files and limits

- **Android 10+**: extracted images appear in `Downloads/OPlusOTAStudio/<otaVersion>/<partition>.img`.
- **Android 8–9**: images go to the app's external Downloads directory. The app displays the actual saved path. No storage permission is requested.
- Range operations require a server that returns HTTP 206 for byte ranges. Partition extraction requires a stored `payload.bin`. It supports `REPLACE`, `REPLACE_BZ`, `REPLACE_XZ`, `ZERO`, and `DISCARD`; source-dependent delta operations are rejected.
- Full package downloads use the system downloader or browser. The app does not flash, patch boot images, or require root. Hash checks cover image integrity; the app does not verify OPlus OTA signatures.

## Build and test

Use JDK 17 or a compatible Android Studio JBR, Android SDK Platform 37.0 and Build Tools 36.0.0. The project uses Gradle Wrapper 9.6.1, AGP 9.2.1, Kotlin 2.4.0, `minSdk = 26`, and `targetSdk = 36`.

On macOS with Android Studio and the SDK in their default locations:

```sh
export ANDROID_HOME="$HOME/Library/Android/sdk"
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$JAVA_HOME/bin:$PATH"

./gradlew :core-ota:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --stacktrace
```

Core protocol and archive tests use local MockWebServer fixtures. The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`.

## License

Apache-2.0. See [LICENSE](LICENSE). OPlus, OnePlus, OxygenOS, and ColorOS are trademarks of their respective owners. This project is independent and is not endorsed by OPlus or OnePlus.
