# SwiftCut (v1.0.06)

Offline Android Studio for ultra-fast **10-hour audiobook, podcast, and loop-video** creation using **Kotlin + Jetpack Compose + Media3 + FFmpegKit**.

## How 10-Hour Instant Export Works
- **Static Image / Loop Video Mode:** Bakes Canvas (16:9 / 9:16 / 1:1, Blur BG), Color Filters, Animated GIF/PNG Stickers (with pinch/rotate), Neon FX, and Multi-Text (with Devanagari/Hindi & custom `.ttf`/`.otf` fonts) once into a short base loop, then muxes with `-stream_loop -1 -c:v copy` against 10+ hours of audio in seconds.
- **Standard Video Mode:** Performs lossless keyframe stream-copy trimming (`-c copy`) and optional audio replacement without re-encoding.
- **Chapter Joiner & Batch Queue:** Merge multiple chapters into one long video with auto-generated YouTube timestamps, or batch-export multiple episodes back-to-back.

## Build & Signing (GitHub Actions)
- Version: set once in `app/build.gradle.kts` (`versionName` / `versionCode`). The in-app About card reads it from there, so update this README title when you bump it.
- Target ABI: `arm64-v8a` (64-bit modern Android devices; `armeabi-v7a` intentionally excluded for smaller APKs).
- GitHub Actions decodes `KEYSTORE_BASE64` into `KEYSTORE_PATH` and signs `assembleRelease` using `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD`.

## Releases
1. Bump `versionName` and `versionCode` in `app/build.gradle.kts` (and this README title), and merge to `main`.
2. Push a tag named `v` + `versionName`, e.g. `git tag v1.0.06 && git push origin v1.0.06`.
3. `build-apk.yml` checks that the tag matches `versionName`, runs the unit tests, builds the signed APK and publishes it on the [Releases page](https://github.com/Nitesh99390/Swifcut/releases) as `SwiftCut-v1.0.06-arm64-v8a.apk` with a `.sha256` checksum. Release builds fail rather than ship unsigned if the keystore secrets are missing.

## Tests & CI
- `engine/FfmpegCommands.kt` builds every FFmpeg command and filter graph without touching Android, so its JVM unit tests (`app/src/test`) check the exact arguments FFmpegKit receives.
- Run locally with `gradle testDebugUnitTest` and `gradle lintDebug`.
- `ci.yml` runs the unit tests and Android lint on every pull request and every push to `main`; test and lint reports are attached to the run.
- **License Note:** Uses `com.antonkarpenko:ffmpeg-kit-full-gpl:2.1.0` (GPLv3). Distribute accordingly under GPL-compatible terms.
