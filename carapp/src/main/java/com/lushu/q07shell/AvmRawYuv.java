package com.lushu.q07shell;

import android.graphics.Bitmap;
import android.util.Log;

import java.nio.ByteBuffer;

/** Thin JNI bridge to libq07raw.so: raw YUYV 4:2:2 -> RGBA_8888 Bitmap. */
final class AvmRawYuv {
    private static final String TAG = "Q07AvmRaw";
    private static volatile boolean tried;
    private static volatile boolean loaded;

    static synchronized boolean load() {
        if (tried) return loaded;
        tried = true;
        try {
            System.loadLibrary("q07raw");
            loaded = true;
        } catch (Throwable t) {
            Log.e(TAG, "load q07raw failed: " + t);
        }
        return loaded;
    }

    static boolean convert(ByteBuffer src, int srcW, int srcH, Bitmap dst) {
        if (!load() || src == null || dst == null) return false;
        if (!src.isDirect()) return false;
        try {
            return nativeConvert(src, srcW, srcH, dst);
        } catch (Throwable t) {
            Log.w(TAG, "convert: " + t);
            return false;
        }
    }

    private static native boolean nativeConvert(ByteBuffer src, int srcW, int srcH, Bitmap dst);
}
