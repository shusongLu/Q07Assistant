package com.lushu.plugin;

import android.graphics.Bitmap;
import android.util.Log;

import java.nio.ByteBuffer;

/** Thin JNI bridge to libq07cam.so: YUV_420_888 -> RGBA_8888 Bitmap conversion. */
final class CameraYuv {
    private static final String TAG = "Q07CamYuv";
    private static volatile boolean tried;
    private static volatile boolean loaded;

    static synchronized boolean load() {
        if (tried) return loaded;
        tried = true;
        try {
            System.loadLibrary("q07cam");
            loaded = true;
        } catch (Throwable t) {
            Log.e(TAG, "load q07cam failed: " + t);
        }
        return loaded;
    }

    static boolean convert(Bitmap dst,
                           ByteBuffer y, int yRowStride, int yPixelStride,
                           ByteBuffer u, int uRowStride, int uPixelStride,
                           ByteBuffer v, int vRowStride, int vPixelStride,
                           int srcW, int srcH) {
        if (!load() || dst == null) return false;
        if (y == null || u == null || v == null) return false;
        if (!y.isDirect() || !u.isDirect() || !v.isDirect()) return false;
        try {
            return nativeConvert(dst, y, yRowStride, yPixelStride,
                    u, uRowStride, uPixelStride,
                    v, vRowStride, vPixelStride, srcW, srcH);
        } catch (Throwable t) {
            Log.w(TAG, "convert: " + t);
            return false;
        }
    }

    private static native boolean nativeConvert(Bitmap dst,
                                                ByteBuffer y, int yRowStride, int yPixelStride,
                                                ByteBuffer u, int uRowStride, int uPixelStride,
                                                ByteBuffer v, int vRowStride, int vPixelStride,
                                                int srcW, int srcH);
}
