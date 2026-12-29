package com.desaysv.ims;

import com.desaysv.ims.interfaces.CameraDataCallBack;
import java.util.HashMap;
import java.util.Map;

/**
 * Q07 POC：直接声明原厂 ds_ims_perception JNI 入口（与原厂同名同包，供 native 符号查找）。
 * 只用于本地前视人脸识别验证，不修改系统 DMS。
 */
public final class DbusNative {
    public static final long COMB_ID = 1L;
    public static final long SPILT_DMS_ID = 1L;
    public static final long SPILT_OMS_ID = 2L;

    private static final Map<String, DbusNative> INSTANCES = new HashMap<>();

    static {
        System.loadLibrary("GLES_mali");
        System.loadLibrary("qcv3");
        System.loadLibrary("ds_ims_perception");
    }

    public DbusNative() {
    }

    public static synchronized DbusNative getInstance(String key) {
        DbusNative inst = INSTANCES.get(key);
        if (inst == null) {
            inst = new DbusNative();
            INSTANCES.put(key, inst);
        }
        return inst;
    }

    public native int IMSPluginDestroy();
    public native int getIMSPluginAnalyzeStream(long handle, byte[] data, int len, long ts);
    public native int getIMSPluginAnalyzeStreamByBuffer(long handle, byte[] data, int len,
                                                        Object hardwareBuffer, long ts);
    public native int getIMSPluginInitialize(long handle, String modelPath, CameraDataCallBack cb);
    public native int getIMSPluginRelease(long handle);
    public native int getIMSPluginRelease__J(long handle);
}
