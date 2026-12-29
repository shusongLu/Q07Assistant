package com.desaysv.ims.interfaces;

/** 与原厂 DMS 保持同名同包，native 初始化时会回调这两个方法。 */
public interface CameraDataCallBack {
    void getDmsCamare(byte[] data, int len, int privateData);
    void getOmsCamare(byte[] data, int len, int privateData);
}
