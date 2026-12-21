# CineRawEdit — research notes and delivery plan

**Status:** discovery / foundation. This document records the first research pass and the implementation sequence; it is not a promise that every camera variant or every named output can be supported on every device.

## Product direction

A mobile, non-destructive photo editor focused on camera RAW, especially DNG, with an efficient on-device workflow. The UI should remain approachable while the processing model is serious: immutable source, editable parameter stack, high-quality render/export path, and a fast lower-resolution interactive preview. Android/Kotlin is the platform shell; C++20 and the Android NDK own performance-critical image operations. UI and orchestration remain Kotlin for platform integration, accessibility and maintainability.

## Research findings and constraints

- **RAW is not one format.** Camera vendors ship distinct containers, compression schemes, CFA patterns, metadata and quirks. Supporting a suffix does not guarantee every camera generation or compression mode works.
- **LibRaw is a credible decoder candidate.** Its published documentation describes support for many camera RAW formats including DNG and a C++ API. The current published 0.22 release notes (Jan 2026) mention DNG 1.7 / JPEG-XL support through Adobe DNG SDK integration. That SDK is an optional component, not automatically bundled with LibRaw; SDK licensing, redistribution, build complexity and exact feature coverage need a separate review before inclusion. LibRaw is offered under LGPL-2.1 or CDDL 1.0; selecting a licensing mode has distribution implications. Sources: [LibRaw docs](https://www.libraw.org/docs), [LibRaw downloads / 0.22 release notes](https://www.libraw.org/download), [DNG SDK integration notes](https://github.com/LibRaw/LibRaw/blob/master/README.DNGSDK.txt).
- **DNG is not synonymous with sensor RAW.** DNG can be mosaiced CFA, linear/demosaiced, floating point, compressed, or contain multiple frames and processing opcodes. Need test fixtures from real devices and explicit unsupported-format reporting. “Linear DNG” export means writing a valid DNG container with correct tags, color matrices/profile, metadata and pixel layout—not merely renaming a TIFF.
- **Android memory is a core constraint.** A 24 MP RGB float buffer alone is ~288 MB; intermediate buffers can multiply this. Use bounded tile/strip processing, preview proxies, buffer reuse, cancellation, resolution caps based on memory class, and avoid holding full-resolution duplicate images. Keep interactive preview and export render separate.
- **Color management must be designed, not bolted on.** Track linear-light working values, input camera profile / white balance, output ICC profile and transfer function. Support a wide-gamut working space where feasible. Avoid applying tone curves in gamma-encoded space by accident. HDR / display capabilities vary across Android devices.
- **Formats are capability dependent.** JPEG is 8-bit; PNG supports integer 8/16-bit; TIFF can store 8/16/32-bit integer/float with compression choices but implementation and metadata vary; 16-bit PNG/TIFF need explicit channel/color profile tests. Float/32-bit outputs require formats that truly encode floating point (e.g. TIFF float/EXR where supported), not “32-bit” ambiguously meaning 8 bits per RGBA channel. DNG writing is its own substantial subsystem. Export UI must disclose actual bit depth, color space, alpha, metadata and compression.
- **Licensing and provenance:** before adding codecs/RAW libraries, record source/version, license, notices, patent/redistribution caveats and whether source modifications must be published. Do not vendor Adobe DNG SDK or other restricted assets without a compatibility review.

## Planned architecture

1. **Platform shell (Kotlin):** Storage Access Framework import/export, app lifecycle, permissions-free picker, job progress/cancel, settings, accessibility, editor navigation.
2. **Native engine (C++20 / NDK):** stable C ABI/JNI boundary, float buffers in a documented working space, tiled job scheduler, worker pool, cancellation and bounded allocation. JNI transfers handles / commands rather than copying huge pixel arrays.
3. **Decoder adapters:** first common raster formats through Android platform or a vetted codec; RAW adapter behind a capability interface. Extract embedded previews quickly, then decode RAW for full-quality rendering. Preserve orientation, camera/lens/time metadata, maker notes when possible.
4. **Edit graph:** immutable source + versioned edit parameters, deterministic ordered operations, undo/redo and project serialization. Non-destructive crop/rotation, exposure, WB, tone/color, detail, masks, local adjustments later.
5. **Preview renderer:** reduced-resolution, GPU-assisted display path (evaluate Vulkan/compute or OpenGL ES only after profiling) with CPU fallback. Native CPU reference path is correctness baseline. Preview quality must converge with final render.
6. **Export pipeline:** independent full-resolution renderer, output capability matrix, SAF destination, progress/cancel, safe temporary file + atomic completion, metadata policy and validation.

## Delivery sequence (larger batches; verify after each coherent stage)

### Stage 0 — project foundation (started)
- Android project / NDK / CMake, dark editor shell, image picker, native raster transforms, GitHub Actions APK workflow, this research and plan.
- Remaining: verify build on Android CI/device, fix environment issues, implement proper app icon when supplied, configure signed release only with protected secrets.

### Stage 1 — raster import and preview (starter implementation present)
- The app currently decodes Android-supported raster files, creates an interactive preview capped at 4096 px on the longest edge, and connects exposure / contrast / highlights / shadows / saturation / temperature / tint controls to a C++ RGBA pixel transform. Before/after, reset, center crop aspect presets, quarter-turn rotation, JPEG and PNG output are wired.
- Current export is the processed preview size, not full-resolution; PNG output uses Android Bitmap's standard 8-bit RGBA path. This is not yet RAW development, 16-bit export, color-managed rendering, or a finished non-destructive project format.
- Next: downsample safely on legacy Android paths, show image metadata and dimensions, move preview generation to cancellable/coalesced render jobs, establish native image buffer ownership, and validate source/export fidelity.

### Stage 1b — RAW ingest and robust preview
- **Implemented initial decoder integration:** LibRaw 0.22.3 is pinned and fetched by CMake; Android invokes it on the bounded file buffer for RAW input after platform raster decoding fails. The first output is a half-size 8-bit sRGB preview capped at 4096 px. LibRaw LGPL-2.1/CDDL notices are bundled under app assets/licenses.
- This path is a display preview, not the archival linear sensor data path. LibRaw optional Adobe DNG SDK is not included, so some compressed/modern DNG variants are not supported. Need add a user-visible import mode/capability report, camera metadata, orientation and malformed-file fixtures, and compare against camera reference renderers.
- Remaining: add metadata, cancellation while decoding, persist SAF permissions and confirm previews for diverse RAW/DNG fixtures.

### Stage 2 — core color pipeline
- Establish float scene-linear values, camera white balance, demosaic quality modes, highlight handling and color transform; exposure, contrast, highlights/shadows, whites/blacks, temperature/tint, saturation/vibrance, tone curve and histogram.
- Parameter serialization, undo/redo, reset, before/after and preview/full-render consistency.

### Stage 3 — crop and detail
- Free crop with aspect presets (original, square, 4:5, 3:2, 16:9, custom), rotate/straighten/flip, non-destructive geometry.
- Sharpening, noise reduction, lens/camera metadata hooks, chromatic aberration and distortion correction after source calibration.

### Stage 4 — advanced color and local tools
- HSL/mixer, color grading wheels, curves, split toning, selective masks/gradients/brush, local exposure/color, denoise improvements, presets and copy/paste settings.

### Stage 5 — export
- JPEG/JFIF, PNG 8/16-bit, TIFF 8/16-bit and (if chosen implementation supports reliably) 32-bit float TIFF; preserve/convert ICC profiles, alpha policy, metadata controls, quality/compression, sizing and sharpening.
- DNG write/export is a separately gated milestone: specify mosaiced vs linear DNG, tags/profile/opcodes, compression, metadata, compatibility and round-trip fixtures. Do not label a generic TIFF “DNG”. Evaluate OpenEXR for true float/HDR interchange if justified.

### Stage 6 — performance, reliability and release
- Profile representative low/mid/high Android devices, thermal behavior, peak memory, preview latency and export throughput. SIMD/NEON only behind verified scalar reference. Add crash-safe jobs, recovery, accessibility/localization, privacy/security review, signed builds, release notes and camera-format fixture coverage.

## Explicitly not in the first build

The current repository does **not** yet implement RAW/DNG decoding, crop, tone mapping, full color grading, histogram, edit persistence, PNG/TIFF/DNG export, GPU processing, or signed APK publishing. The initial slider is a visual scaffold; native exposure math is a primitive, not yet applied to pixels. The APK workflow currently produces an unsigned debug APK. Avoid telling users otherwise.

## Acceptance criteria for future milestones

- Every import/export path has explicit capabilities and errors; never silently corrupt or silently downgrade bit depth.
- Edits are reproducible and non-destructive; source remains untouched.
- Float processing is stable on highlights/negative intermediate values; clipping occurs only at a documented output transform.
- Large-image jobs remain bounded in memory and cancellable; no UI-thread decoding/rendering.
- Compare preview and final output with reference fixtures, verify orientation/metadata/profile/bit depth, and test malformed files. The user will perform hands-on app testing, but engineering builds and automated checks remain necessary before claiming a milestone complete.
