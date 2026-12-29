// Q07 Assistant: raw AVM camera frame (YUYV 4:2:2) -> RGBA_8888 Bitmap.
//
// caevscore's mdbg camera dump writes 1920x1440 YUYV (packed YUYV 4:2:2) frames
// per AVM split.  This JNI helper converts and downscales straight into a
// reusable Bitmap on the preview thread.

#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>

#include <cstdint>

#define LOG_TAG "Q07AvmRaw"

namespace {

inline int clamp255(int v) {
    return v < 0 ? 0 : (v > 255 ? 255 : v);
}

// BT.601 limited range (video range) YUV -> RGBA bytes.
inline uint32_t yuvToRgba(int y, int u, int v) {
    int yy = y - 16;
    if (yy < 0) yy = 0;
    int uv = u - 128;
    int vv = v - 128;
    int r = clamp255((298 * yy + 409 * vv + 128) >> 8);
    int g = clamp255((298 * yy - 100 * uv - 208 * vv + 128) >> 8);
    int b = clamp255((298 * yy + 516 * uv + 128) >> 8);
    return (uint32_t) r | ((uint32_t) g << 8) | ((uint32_t) b << 16) | 0xFF000000u;
}

// Fast exact 2x downscale: 1920x1440 YUYV -> 960x720 RGBA.
// Each YUYV pair covers 2 source pixels; average luma across the 2x2 block
// and average chroma across both rows.
void convert2x(const uint8_t *src, int srcW, int srcStride,
               uint32_t *dst, int dstStrideBytes, int dstW, int dstH) {
    for (int dy = 0; dy < dstH; ++dy) {
        const uint8_t *r0 = src + (size_t) (dy * 2) * srcStride;
        const uint8_t *r1 = r0 + srcStride;
        uint32_t *out = (uint32_t *) ((uint8_t *) dst + (size_t) dy * dstStrideBytes);
        for (int dx = 0; dx < dstW; ++dx) {
            const uint8_t *p0 = r0 + (size_t) dx * 4;
            const uint8_t *p1 = r1 + (size_t) dx * 4;
            int Y = (p0[0] + p0[2] + p1[0] + p1[2] + 2) >> 2;
            int U = (p0[1] + p1[1] + 1) >> 1;
            int V = (p0[3] + p1[3] + 1) >> 1;
            out[dx] = yuvToRgba(Y, U, V);
        }
    }
}

// Nearest sampling for non-2x destination sizes.
void convertNearest(const uint8_t *src, int srcW, int srcH, int srcStride,
                    uint32_t *dst, int dstStrideBytes, int dstW, int dstH) {
    for (int dy = 0; dy < dstH; ++dy) {
        int sy = (int) ((long long) dy * srcH / dstH);
        const uint8_t *row = src + (size_t) sy * srcStride;
        uint32_t *out = (uint32_t *) ((uint8_t *) dst + (size_t) dy * dstStrideBytes);
        for (int dx = 0; dx < dstW; ++dx) {
            int sx = (int) ((long long) dx * srcW / dstW);
            int pair = sx >> 1;
            const uint8_t *p = row + (size_t) pair * 4;
            int Y = (sx & 1) ? p[2] : p[0];
            out[dx] = yuvToRgba(Y, p[1], p[3]);
        }
    }
}

} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_lushu_q07shell_AvmRawYuv_nativeConvert(
        JNIEnv *env, jclass,
        jobject srcBuf, jint srcW, jint srcH, jobject dstBitmap) {
    if (!srcBuf || !dstBitmap) return JNI_FALSE;
    if (srcW <= 0 || srcH <= 0) return JNI_FALSE;
    uint8_t *src = (uint8_t *) env->GetDirectBufferAddress(srcBuf);
    long long cap = env->GetDirectBufferCapacity(srcBuf);
    if (!src) return JNI_FALSE;
    long long need = (long long) srcW * srcH * 2;
    if (cap > 0 && cap < need) return JNI_FALSE;

    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, dstBitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return JNI_FALSE;
    }
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || info.width <= 0 || info.height <= 0) {
        return JNI_FALSE;
    }
    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, dstBitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS
        || pixels == nullptr) {
        return JNI_FALSE;
    }
    int dstW = (int) info.width;
    int dstH = (int) info.height;
    int srcStride = srcW * 2;
    if (dstW * 2 == srcW && dstH * 2 == srcH) {
        convert2x(src, srcW, srcStride, (uint32_t *) pixels, (int) info.stride, dstW, dstH);
    } else {
        convertNearest(src, srcW, srcH, srcStride, (uint32_t *) pixels, (int) info.stride, dstW, dstH);
    }
    AndroidBitmap_unlockPixels(env, dstBitmap);
    return JNI_TRUE;
}
