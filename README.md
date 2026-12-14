# SwiftCut (v1.0.05)

Offline Android Studio for ultra-fast **10-hour audiobook, podcast, and loop-video** creation using **Kotlin + Jetpack Compose + Media3 + FFmpegKit**.

## How 10-Hour Instant Export Works
- **Static Image / Loop Video Mode:** Bakes Canvas (16:9 / 9:16 / 1:1, Blur BG), Color Filters, Animated GIF/PNG Stickers (with pinch/rotate), Neon FX, and Multi-Text (with Devanagari/Hindi & custom `.ttf`/`.otf` fonts) once into a short base loop, then muxes with `-stream_loop -1 -c:v copy` against 10+ hours of audio in seconds.
- **Standard Video Mode:** Performs lossless keyframe stream-copy trimming (`-c copy`) and optional audio replacement without re-encoding.
- **Chapter Joiner & Batch Queue:** Merge multiple chapters into one long video with auto-generated YouTube timestamps, or batch-export multiple episodes back-to-back.

## Build & Signing (GitHub Actions)
- Version: set once in `app/build.gradle.kts` (`versionName` / `versionCode`). The in-app About card reads it from there, so update this README title when you bump it.
- Target ABI: `arm64-v8a` (64-bit modern Android devices; `armeabi-v7a` intentionally excluded for smaller APKs).
- GitHub Actions decodes `KEYSTORE_BASE64` into `KEYSTORE_PATH` and signs `assembleRelease` using `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD`.
- **License Note:** Uses `com.antonkarpenko:ffmpeg-kit-full-gpl:2.1.0` (GPLv3). Distribute accordingly under GPL-compatible terms.
