package com.lushu.plugin;

/** Thin JNI bridge to the in-process CAN2DDS subscriber in libq07can.so. */
final class CanSoh {
    private static volatile boolean loaded;
    private static volatile boolean startAttempted;
    private static volatile boolean started;
    private static volatile String lastError = "";

    private static synchronized boolean load() {
        if (loaded) return true;
        try {
            System.loadLibrary("q07can");
            loaded = true;
            return true;
        } catch (Throwable t) {
            lastError = String.valueOf(t);
            return false;
        }
    }

    static synchronized boolean start() {
        if (started) return true;
        if (startAttempted) return false;
        startAttempted = true;
        if (!load()) return false;
        try {
            if (nativeStart() == 0) {
                started = true;
                return true;
            }
            String err = nativeLastError();
            lastError = "nativeStart failed" + (err == null || err.isEmpty() ? "" : ": " + err);
        } catch (Throwable t) {
            lastError = String.valueOf(t);
        }
        return false;
    }

    static boolean isStarted() {
        return started;
    }

    /** Raw BcuSoh in 0.1% units, or -1 when unavailable/stale. */
    static int sohTenths() {
        if (!started) return -1;
        try {
            return nativeSohTenths();
        } catch (Throwable t) {
            lastError = String.valueOf(t);
            return -1;
        }
    }

    static String lastError() {
        return lastError;
    }

    private static native int nativeStart();
    private static native int nativeSohTenths();
    private static native String nativeLastError();
}
