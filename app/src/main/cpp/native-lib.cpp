#include <jni.h>
#include <android/bitmap.h>
#include <algorithm>
#include <cmath>
#include <cstdint>

namespace {
inline uint8_t clamp8(float x) { return static_cast<uint8_t>(std::clamp(x, 0.0f, 255.0f) + 0.5f); }
}

// Fast 8-bit raster preview/export transform. RAW development must later feed a
// scene-linear float pipeline; this path intentionally does not claim RAW fidelity.
extern "C" JNIEXPORT jboolean JNICALL
Java_dev_cinerawedit_NativeImageEngine_processBitmap(JNIEnv* env, jobject, jobject bitmap,
                                                       jfloat exposure, jfloat contrast,
                                                       jfloat saturation, jfloat warmth,
                                                       jfloat highlights, jfloat shadows,
                                                       jfloat tint) {
    AndroidBitmapInfo info{};
    if (!bitmap || AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
        info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || info.width == 0 || info.height == 0) return JNI_FALSE;
    void* raw = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &raw) != ANDROID_BITMAP_RESULT_SUCCESS || !raw) return JNI_FALSE;
    const float gain = std::exp2(std::clamp(exposure, -5.0f, 5.0f));
    const float c = std::clamp(contrast, -1.0f, 1.0f) * 0.75f + 1.0f;
    const float s = std::clamp(saturation, -1.0f, 1.0f) + 1.0f;
    const float w = std::clamp(warmth, -1.0f, 1.0f) * 24.0f;
    const float t = std::clamp(tint, -1.0f, 1.0f) * 18.0f;
    const float hi = std::clamp(highlights, -1.0f, 1.0f);
    const float sh = std::clamp(shadows, -1.0f, 1.0f);
    auto* base = static_cast<uint8_t*>(raw);
    for (uint32_t y = 0; y < info.height; ++y) {
        // Android's RGBA_8888 storage is byte-ordered R, G, B, A (not an
        // endian-dependent packed ARGB integer).
        auto* row = base + y * info.stride;
        for (uint32_t x = 0; x < info.width; ++x) {
            auto* pixel = row + x * 4u;
            float r = static_cast<float>(pixel[0]) * gain;
            float g = static_cast<float>(pixel[1]) * gain;
            float b = static_cast<float>(pixel[2]) * gain;
            const float l = 0.2126f*r + 0.7152f*g + 0.0722f*b;
            const float n = l / 255.0f;
            const float shadowMask = (1.0f - n) * (1.0f - n);
            const float highlightMask = n * n;
            const float toneShift = 72.0f * (sh * shadowMask + hi * highlightMask);
            r = ((l + (r-l)*s - 128.0f)*c + 128.0f) + w + t + toneShift;
            g = ((l + (g-l)*s - 128.0f)*c + 128.0f) - t * 0.35f + toneShift;
            b = ((l + (b-l)*s - 128.0f)*c + 128.0f) - w - t + toneShift;
            pixel[0] = clamp8(r);
            pixel[1] = clamp8(g);
            pixel[2] = clamp8(b);
        }
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jfloat JNICALL
Java_dev_cinerawedit_NativeImageEngine_applyExposure(JNIEnv*, jobject, jfloat value, jfloat ev) {
    if (!std::isfinite(value) || !std::isfinite(ev)) return 0.0f;
    return value * std::exp2(std::clamp(ev, -20.0f, 20.0f));
}
extern "C" JNIEXPORT jint JNICALL
Java_dev_cinerawedit_NativeImageEngine_version(JNIEnv*, jobject) { return 2; }
