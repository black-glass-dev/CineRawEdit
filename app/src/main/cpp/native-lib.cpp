#include <jni.h>
#include <android/bitmap.h>
#include <libraw/libraw.h>
#include <libraw/libraw_types.h>
#include <algorithm>
#include <cmath>
#include <cstdint>

namespace {
inline uint8_t clamp8(float x) { return static_cast<uint8_t>(std::clamp(x, 0.0f, 255.0f) + 0.5f); }

jobject makeBitmap(JNIEnv* env, int width, int height) {
    jclass configClass = env->FindClass("android/graphics/Bitmap$Config");
    jfieldID argbField = env->GetStaticFieldID(configClass, "ARGB_8888", "Landroid/graphics/Bitmap$Config;");
    jobject config = env->GetStaticObjectField(configClass, argbField);
    jclass bitmapClass = env->FindClass("android/graphics/Bitmap");
    jmethodID factory = env->GetStaticMethodID(bitmapClass, "createBitmap", "(IILandroid/graphics/Bitmap$Config;)Landroid/graphics/Bitmap;");
    return env->CallStaticObjectMethod(bitmapClass, factory, width, height, config);
}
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

// Decode camera RAW (including supported DNG mosaics) into an 8-bit display preview.
// LibRaw's output is deliberately treated as a preview; this is not a scene-linear
// archival decode or a DNG writer. Input is capped to bound untrusted file memory use.
extern "C" JNIEXPORT jobject JNICALL
Java_dev_cinerawedit_NativeImageEngine_decodeRaw(JNIEnv* env, jobject, jbyteArray input, jint maxEdge) {
    if (!input) return nullptr;
    const jsize length = env->GetArrayLength(input);
    if (length <= 0 || length > 512 * 1024 * 1024) return nullptr;
    jbyte* bytes = env->GetByteArrayElements(input, nullptr);
    if (!bytes) return nullptr;
    LibRaw processor;
    processor.imgdata.params.output_bps = 8;
    processor.imgdata.params.output_color = 1; // sRGB display preview
    processor.imgdata.params.use_camera_wb = 1;
    processor.imgdata.params.no_auto_bright = 1;
    processor.imgdata.params.half_size = 1;
    processor.imgdata.params.user_flip = 0;
    int status = processor.open_buffer(bytes, static_cast<size_t>(length));
    if (status == LIBRAW_SUCCESS) status = processor.unpack();
    if (status == LIBRAW_SUCCESS) status = processor.dcraw_process();
    int memoryError = 0;
    libraw_processed_image_t* image = status == LIBRAW_SUCCESS ? processor.dcraw_make_mem_image(&memoryError) : nullptr;
    env->ReleaseByteArrayElements(input, bytes, JNI_ABORT);
    if (!image || memoryError != LIBRAW_SUCCESS || image->type != LIBRAW_IMAGE_BITMAP ||
        image->colors < 3 || image->width == 0 || image->height == 0) {
        if (image) LibRaw::dcraw_clear_mem(image);
        return nullptr;
    }
    const int edgeLimit = std::clamp(maxEdge, 256, 8192);
    const float scale = std::min(1.0f, static_cast<float>(edgeLimit) /
        static_cast<float>(std::max(image->width, image->height)));
    const int width = std::max(1, static_cast<int>(image->width * scale));
    const int height = std::max(1, static_cast<int>(image->height * scale));
    jobject bitmap = makeBitmap(env, width, height);
    if (!bitmap || env->ExceptionCheck()) {
        env->ExceptionClear();
        LibRaw::dcraw_clear_mem(image);
        return nullptr;
    }
    AndroidBitmapInfo info{};
    void* pixels = nullptr;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
        AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS || !pixels) {
        LibRaw::dcraw_clear_mem(image);
        return nullptr;
    }
    const auto* src = image->data;
    auto* dst = static_cast<uint8_t*>(pixels);
    const size_t channels = static_cast<size_t>(image->colors);
    for (int y = 0; y < height; ++y) {
        const uint32_t sy = std::min<uint32_t>(image->height - 1, static_cast<uint32_t>(y / scale));
        auto* row = dst + static_cast<size_t>(y) * info.stride;
        for (int x = 0; x < width; ++x) {
            const uint32_t sx = std::min<uint32_t>(image->width - 1, static_cast<uint32_t>(x / scale));
            const size_t offset = (static_cast<size_t>(sy) * image->width + sx) * channels;
            auto* pixel = row + static_cast<size_t>(x) * 4u;
            pixel[0] = src[offset]; pixel[1] = src[offset + 1]; pixel[2] = src[offset + 2]; pixel[3] = 255;
        }
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    LibRaw::dcraw_clear_mem(image);
    return bitmap;
}

extern "C" JNIEXPORT jfloat JNICALL
Java_dev_cinerawedit_NativeImageEngine_applyExposure(JNIEnv*, jobject, jfloat value, jfloat ev) {
    if (!std::isfinite(value) || !std::isfinite(ev)) return 0.0f;
    return value * std::exp2(std::clamp(ev, -20.0f, 20.0f));
}
extern "C" JNIEXPORT jint JNICALL
Java_dev_cinerawedit_NativeImageEngine_version(JNIEnv*, jobject) { return 2; }
