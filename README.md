# CineRawEdit

Android-first, non-destructive photo editor with a C++20/NDK image-processing core. The current commit establishes the Android project, first editor shell, native float-domain exposure primitive, and APK release workflow. This is an early foundation—not yet a production RAW converter or exporter.

## Build

Open the repository in Android Studio (JDK 17; Android SDK 35; NDK 27.2.12479018; CMake 3.22.1), or run `gradle assembleDebug`. The APK is written to `app/build/outputs/apk/debug/`. A version tag (`v*`) builds an APK and publishes it in GitHub Releases; a manual Actions run builds and stores an artifact. Release signing is intentionally not configured yet; production distribution needs a protected signing key in GitHub Actions secrets.

## Product plan

See [docs/ROADMAP.md](docs/ROADMAP.md) for the technical research, staged delivery plan, format scope, risks, and decisions. Key principles: preserve the original, edit in scene-linear float, tile large images under memory limits, and separate decode / processing / export backends.

## Current foundation

- Android app skeleton (min API 26), Kotlin + Compose editor surface, system document picker.
- C++20 NDK shared library with native RGBA raster processing for exposure, contrast, saturation and warmth.
- Light / Tone / Color controls are connected to the native raster preview: exposure, contrast, highlights, shadows, saturation, temperature and tint.
- Center crop presets (free, 1:1, 4:5, 3:2, 16:9), 90-degree rotation, before/after, reset and JPEG/PNG export are wired for decoded raster images.
- Raster preview is capped at 4096 pixels on its longest side to limit memory. Export currently writes that rendered preview size, not full-resolution RAW.
- GitHub Actions APK build/release workflow.

RAW decode, actual preview processing, editing history, crop, color tools, and export are planned, not claimed as implemented. See roadmap before selecting/packaging third-party decoders; their licenses and Android build requirements must be reviewed.
