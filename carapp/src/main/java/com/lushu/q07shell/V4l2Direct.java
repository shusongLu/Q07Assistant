package com.lushu.q07shell;

import android.view.Surface;

/** 直接 V4L2 采集，不经过全景影像/行车记录仪任何服务。 */
final class V4l2Direct {
    static {
        System.loadLibrary("q07v4l2");
    }

    private V4l2Direct() {
    }

    static native int nativeStart(String path, Surface surface, int reqWidth, int reqHeight);

    static native void nativeStop();
}
