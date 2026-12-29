package com.lushu.plugin;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;
import android.view.Surface;

import com.changan.evs.ipc.EvsMessage;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 最小化的行车记录仪 DVR 预览客户端（ca.evs.app.service）。
 *
 * 协议：向 IEvsService.sendMessage(5) 发送 EvsMessage：
 *   1007 startPreview(Surface, cameraType: byte, hasWaterMark: byte)
 *   1008 stopPreview()
 *
 * appservice 层按 byte[0]=cameraType、byte[1]=hasWaterMark 解析，再转发给 DVR 渲染层。
 * cameraType: 0 前 / 1 后 / 2 左 / 3 右 / 4 组合 / 5 360。
 * 当前 DVR 服务只保留一路预览输出，调用方需要保证同一时刻只有一路。
 */
final class DvrStreamClient {

    private static final String TAG = "Q07Dvr";
    private static final String DESCRIPTOR = "com.changan.evs.ipc.IEvsService";
    private static final String CALLBACK_DESCRIPTOR = "com.changan.evs.ipc.IEvsServiceCallback";
    private static final int TX_REG_CALLBACK = 1;
    private static final int TX_SUBSCRIBE = 3;
    private static final int TX_SEND_MESSAGE = 5;
    private static final int MSG_DVR_START_PREVIEW = 1007;
    private static final int MSG_DVR_STOP_PREVIEW = 1008;
    private static final int MSG_REMOTE_LIVE_CAMERA_ERROR = 22001;
    private static final String DVR_PACKAGE = "com.incall.apps.dvr";

    public static final int CAMERA_LEFT = 2;
    public static final int CAMERA_RIGHT = 3;

    private final String[] serviceNames = {"ca.evs.app.service", "ca.evs.native.service"};
    private final AtomicInteger requestId = new AtomicInteger(1);
    private IBinder service;
    private Binder callback;

    synchronized boolean openPreview(Surface surface, int cameraType) {
        if (surface == null || !surface.isValid()) return false;
        if (!connect()) return false;
        try {
            Thread.sleep(300L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        // 字节顺序（appservice）：byte[0] = cameraType，byte[1] = hasWaterMark。
        EvsMessage msg = new EvsMessage(MSG_DVR_START_PREVIEW);
        msg.addData(surface).addData((byte) cameraType).addData((byte) 0);
        boolean ok = send(msg);
        Log.i(TAG, "openPreview camera=" + cameraType + " ok=" + ok);
        return ok;
    }

    synchronized boolean stopPreview() {
        if (service == null || !service.isBinderAlive()) {
            service = null;
            return true;
        }
        boolean ok = send(new EvsMessage(MSG_DVR_STOP_PREVIEW));
        Log.i(TAG, "stopPreview ok=" + ok);
        return ok;
    }

    synchronized void release() {
        service = null;
        callback = null;
    }

    private synchronized boolean send(EvsMessage msg) {
        if (!connect()) return false;
        msg.setRequestId(requestId.getAndIncrement());
        msg.setTimeStamp(System.currentTimeMillis());
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(1);
            msg.writeToParcel(data, 0);
            data.writeInt(3000);
            if (!service.transact(TX_SEND_MESSAGE, data, reply, 0)) {
                Log.w(TAG, "sendMessage transact returned false");
                return false;
            }
            reply.readException();
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "sendMessage failed", t);
            service = null;
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private synchronized boolean connect() {
        if (service != null && service.isBinderAlive()) return true;
        service = null;
        callback = null;
        Class<?> sm;
        try {
            sm = Class.forName("android.os.ServiceManager");
        } catch (Throwable t) {
            Log.w(TAG, "ServiceManager unavailable", t);
            return false;
        }
        for (String name : serviceNames) {
            try {
                Object object = sm.getMethod("getService", String.class).invoke(null, name);
                if (!(object instanceof IBinder)) continue;
                service = (IBinder) object;
                if (registerCallback()) {
                    subscribeErrors();
                    Log.i(TAG, "connected to " + name);
                    return true;
                }
                Log.w(TAG, "register callback failed for " + name);
                service = null;
            } catch (Throwable t) {
                Log.w(TAG, "connect " + name + " failed", t);
                service = null;
            }
        }
        return false;
    }

    private boolean registerCallback() {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeString(DVR_PACKAGE);
            callback = new Binder() {
                @Override
                protected boolean onTransact(int code, Parcel d, Parcel r, int flags)
                        throws RemoteException {
                    if (code == 1598968902) {
                        r.writeString(CALLBACK_DESCRIPTOR);
                        return true;
                    }
                    if (code == 1 || code == 2 || code == 3) {
                        try {
                            d.enforceInterface(CALLBACK_DESCRIPTOR);
                            EvsMessage msg = d.readInt() != 0
                                    ? EvsMessage.CREATOR.createFromParcel(d) : null;
                            if (msg != null) {
                                Log.i(TAG, "callback type=" + code + " msgId="
                                        + msg.getMessageId() + " code=" + msg.getCode());
                            }
                        } catch (Throwable t) {
                            Log.w(TAG, "callback parse type=" + code, t);
                        }
                        return true;
                    }
                    return super.onTransact(code, d, r, flags);
                }
            };
            data.writeStrongBinder(callback);
            if (!service.transact(TX_REG_CALLBACK, data, reply, 0)) return false;
            reply.readException();
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "register callback failed", t);
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private void subscribeErrors() {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeIntArray(new int[]{MSG_REMOTE_LIVE_CAMERA_ERROR, 21006, 21008, 21009, 21004, 21001});
            if (service.transact(TX_SUBSCRIBE, data, reply, 0)) {
                reply.readException();
            }
        } catch (Throwable t) {
            Log.w(TAG, "subscribe errors failed", t);
        } finally {
            reply.recycle();
            data.recycle();
        }
    }
}
