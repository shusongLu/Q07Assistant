// Q07 Assistant: fast YUV_420_888 (ImageReader / MediaCodec output) -> RGBA_8888 Bitmap.
//
// The camera popup used to decode straight into a TextureView and then call
// TextureView.getBitmap() for HUD compositing. That does a synchronous GPU->CPU
// readback on the main thread (up to 60 fps). Instead the decoder now writes to
// an ImageReader (YUV_420_888) and this library converts + downscales into a
// reusable RGBA_8888 Bitmap in one pass, completely on a background thread.

#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>

#include <cstdint>
#include <cstdlib>
#include <cstring>

#define LOG_TAG "Q07CamYuv"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

inline int clamp255(int v) {
    return v < 0 ? 0 : (v > 255 ? 255 : v);
}

// BT.601 limited range (video range) YUV -> RGBA bytes.
// AndroidBitmap RGBA_8888 is byte-order R, G, B, A in memory.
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

bool buffersFit(const uint8_t *y, long long yCap, const uint8_t *u, long long uCap,
                const uint8_t *v, long long vCap, int yRow, int yPix,
                int uRow, int uPix, int vRow, int vPix, int srcW, int srcH) {
    if (!y || !u || !v) return false;
    long long yNeed = (long long) (srcH - 1) * yRow + (long long) (srcW - 1) * yPix + 1;
    int cw = (srcW + 1) / 2, ch = (srcH + 1) / 2;
    long long uNeed = (long long) (ch - 1) * uRow + (long long) (cw - 1) * uPix + 1;
    long long vNeed = (long long) (ch - 1) * vRow + (long long) (cw - 1) * vPix + 1;
    if (yCap > 0 && yNeed > yCap) return false;
    if (uCap > 0 && uNeed > uCap) return false;
    if (vCap > 0 && vNeed > vCap) return false;
    return true;
}

// Exact 2x downscale (1920x1080 -> 960x540): average the 2x2 luma block and
// sample the matching chroma sample. Specialized for the common Y pixelStride=1
// with planar (UV stride 1) or semi-planar NV12/NV21 (UV stride 2) layouts.
template<int UPIX, int VPIX>
void convert2xPacked(const uint8_t *yBase, int yRow,
                     const uint8_t *uBase, int uRow,
                     const uint8_t *vBase, int vRow,
                     uint32_t *dst, int dstStrideBytes, int dstW, int dstH) {
    for (int dy = 0; dy < dstH; ++dy) {
        const uint8_t *y0 = yBase + (size_t) (dy * 2) * yRow;
        const uint8_t *ur = uBase + (size_t) dy * uRow;
        const uint8_t *vr = vBase + (size_t) dy * vRow;
        uint32_t *out = (uint32_t *) ((uint8_t *) dst + (size_t) dy * dstStrideBytes);
        for (int dx = 0; dx < dstW; ++dx) {
            const uint8_t *p = y0 + dx * 2;
            int Y = (p[0] + p[1] + p[yRow] + p[yRow + 1] + 2) >> 2;
            int U = ur[dx * UPIX];
            int V = vr[dx * VPIX];
            out[dx] = yuvToRgba(Y, U, V);
        }
    }
}

void convert2x(const uint8_t *yBase, int yRow, int yPix,
               const uint8_t *uBase, int uRow, int uPix,
               const uint8_t *vBase, int vRow, int vPix,
               uint32_t *dst, int dstStrideBytes, int dstW, int dstH) {
    for (int dy = 0; dy < dstH; ++dy) {
        int sy = dy * 2;
        const uint8_t *y0 = yBase + (size_t) sy * yRow;
        const uint8_t *y1 = y0 + yRow;
        const uint8_t *ur = uBase + (size_t) dy * uRow;
        const uint8_t *vr = vBase + (size_t) dy * vRow;
        uint32_t *out = (uint32_t *) ((uint8_t *) dst + (size_t) dy * dstStrideBytes);
        for (int dx = 0; dx < dstW; ++dx) {
            int sx = dx * 2;
            int y00 = y0[(size_t) sx * yPix];
            int y01 = y0[(size_t) (sx + 1) * yPix];
            int y10 = y1[(size_t) sx * yPix];
            int y11 = y1[(size_t) (sx + 1) * yPix];
            int Y = (y00 + y01 + y10 + y11 + 2) >> 2;
            int U = ur[(size_t) dx * uPix];
            int V = vr[(size_t) dx * vPix];
            out[dx] = yuvToRgba(Y, U, V);
        }
    }
}

void convertNearest(const uint8_t *yBase, int yRow, int yPix,
                    const uint8_t *uBase, int uRow, int uPix,
                    const uint8_t *vBase, int vRow, int vPix,
                    uint32_t *dst, int dstStrideBytes, int dstW, int dstH,
                    int srcW, int srcH) {
    for (int dy = 0; dy < dstH; ++dy) {
        int sy = (int) ((long long) dy * srcH / dstH);
        const uint8_t *yr = yBase + (size_t) sy * yRow;
        const uint8_t *ur = uBase + (size_t) (sy >> 1) * uRow;
        const uint8_t *vr = vBase + (size_t) (sy >> 1) * vRow;
        uint32_t *out = (uint32_t *) ((uint8_t *) dst + (size_t) dy * dstStrideBytes);
        for (int dx = 0; dx < dstW; ++dx) {
            int sx = (int) ((long long) dx * srcW / dstW);
            int Y = yr[(size_t) sx * yPix];
            int U = ur[(size_t) (sx >> 1) * uPix];
            int V = vr[(size_t) (sx >> 1) * vPix];
            out[dx] = yuvToRgba(Y, U, V);
        }
    }
}

} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_lushu_plugin_CameraYuv_nativeConvert(
        JNIEnv *env, jclass,
        jobject dstBitmap,
        jobject yBuf, jint yRowStride, jint yPixelStride,
        jobject uBuf, jint uRowStride, jint uPixelStride,
        jobject vBuf, jint vRowStride, jint vPixelStride,
        jint srcW, jint srcH) {
    if (!dstBitmap || !yBuf || !uBuf || !vBuf) return JNI_FALSE;
    if (srcW <= 0 || srcH <= 0) return JNI_FALSE;
    if (yRowStride <= 0 || uRowStride <= 0 || vRowStride <= 0) return JNI_FALSE;
    if (yPixelStride <= 0 || uPixelStride <= 0 || vPixelStride <= 0) return JNI_FALSE;

    uint8_t *y = (uint8_t *) env->GetDirectBufferAddress(yBuf);
    uint8_t *u = (uint8_t *) env->GetDirectBufferAddress(uBuf);
    uint8_t *v = (uint8_t *) env->GetDirectBufferAddress(vBuf);
    long long yCap = env->GetDirectBufferCapacity(yBuf);
    long long uCap = env->GetDirectBufferCapacity(uBuf);
    long long vCap = env->GetDirectBufferCapacity(vBuf);
    if (!buffersFit(y, yCap, u, uCap, v, vCap,
                    yRowStride, yPixelStride, uRowStride, uPixelStride,
                    vRowStride, vPixelStride, srcW, srcH)) {
        LOGE("convert: invalid plane buffers");
        return JNI_FALSE;
    }

    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, dstBitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) {
        LOGE("convert: getInfo failed");
        return JNI_FALSE;
    }
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || info.width <= 0 || info.height <= 0) {
        LOGE("convert: unexpected dst format=%d", (int) info.format);
        return JNI_FALSE;
    }
    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, dstBitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS
        || pixels == nullptr) {
        LOGE("convert: lockPixels failed");
        return JNI_FALSE;
    }

    int dstW = (int) info.width;
    int dstH = (int) info.height;
    int dstStride = (int) info.stride;
    uint32_t *dst = (uint32_t *) pixels;
    if (dstW * 2 == srcW && dstH * 2 == srcH) {
        if (yPixelStride == 1 && uPixelStride == 1 && vPixelStride == 1) {
            convert2xPacked<1, 1>(y, yRowStride, u, uRowStride, v, vRowStride,
                                  dst, dstStride, dstW, dstH);
        } else if (yPixelStride == 1 && uPixelStride == 2 && vPixelStride == 2) {
            convert2xPacked<2, 2>(y, yRowStride, u, uRowStride, v, vRowStride,
                                  dst, dstStride, dstW, dstH);
        } else {
            convert2x(y, yRowStride, yPixelStride, u, uRowStride, uPixelStride,
                      v, vRowStride, vPixelStride, dst, dstStride, dstW, dstH);
        }
    } else {
        convertNearest(y, yRowStride, yPixelStride, u, uRowStride, uPixelStride,
                       v, vRowStride, vPixelStride, dst, dstStride, dstW, dstH,
                       srcW, srcH);
    }

    AndroidBitmap_unlockPixels(env, dstBitmap);
    return JNI_TRUE;
}
