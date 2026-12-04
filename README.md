# SwiftCut

Fast, 100% offline Android video editor built with **Kotlin + Jetpack Compose + Media3 + FFmpegKit**, engineered for instant 10-hour video exports via zero-reencode stream-copy muxing (`-c:v copy`).

## Signed Release Builds (GitHub Actions)
Add these 4 repository secrets under **Settings -> Secrets and variables -> Actions**:
- `KEYSTORE_BASE64`
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`

Every push to `main` automatically builds and uploads signed per-ABI Release APKs (`arm64-v8a`, `armeabi-v7a`).
