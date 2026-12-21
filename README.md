# CineRawEdit

Android-first photo editor with a C++20/NDK raster-processing core and LibRaw camera-RAW preview support. This is an early editor milestone—not a production scene-linear RAW converter or full-format exporter.

## Build

Open the repository in Android Studio (JDK 17; Android SDK 35; NDK 27.2.12479018; CMake 3.22.1), or run `gradle assembleDebug`. The APK is written to `app/build/outputs/apk/debug/`. A version tag (`v*`) builds an APK and publishes it in GitHub Releases; a manual Actions run builds and stores an artifact. Release signing is intentionally not configured yet; production distribution needs a protected signing key in GitHub Actions secrets.

## Product plan

See [docs/ROADMAP.md](docs/ROADMAP.md) for the technical research, staged delivery plan, format scope, risks, and decisions. Key principles: preserve the original, edit in scene-linear float, tile large images under memory limits, and separate decode / processing / export backends.

## Current foundation

- Android app skeleton (min API 26), Kotlin + Compose editor surface, system document picker.
- C++20 NDK shared library with native RGBA raster processing for exposure, contrast, highlights, shadows, saturation, temperature and tint.
- Pinned LibRaw 0.22.3 is fetched by CMake; compatible camera RAW files are decoded to a display preview, with RAW SDK licenses bundled in app assets.
- Center crop presets (free, 1:1, 4:5, 3:2, 16:9), 90-degree rotation, before/after, reset and JPEG/PNG/WebP export are wired for decoded raster images.
- Raster preview is capped at 4096 pixels on its longest side to limit memory. Export currently writes that rendered preview size, not full-resolution RAW.
- GitHub Actions APK build/release workflow.

LibRaw-backed RAW display-preview decoding, raster adjustments, center crop/rotation, and preview-sized JPEG/PNG/WebP writing are implemented. RAW decoding currently renders through LibRaw's 8-bit sRGB processing path; 16-bit/float export, DNG writing, full metadata/profile preservation, local masks, and durable edit-history/project persistence remain future work. The app does not silently claim full-resolution export.
