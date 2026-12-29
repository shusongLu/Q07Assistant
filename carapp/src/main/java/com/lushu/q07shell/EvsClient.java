package com.lushu.q07shell;

import android.content.Context;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;
import android.view.Surface;

import com.changan.evs.ipc.EvsMessage;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 极简 EVS 环视客户端。
 *
 * 不走 System UID 的 Camera2 隐藏相机 4-7，而是复刻全景影像的
 * LiveEvsManager.sendOpenLive()：向 ca.evs.native.service 发送
 * NATIVE_REMOTE_LIVE_OPEN(2021)，参数为 Surface、EVS cameraId、宽、高。
 */
final class EvsClient {
    private static final String TAG = "Q07EvsClient";
    private static final String DESCRIPTOR = "com.changan.evs.ipc.IEvsService";
    private static final String CALLBACK_DESCRIPTOR = "com.changan.evs.ipc.IEvsServiceCallback";
    private static final int TX_REG_CALLBACK = 1;
    private static final int TX_SUBSCRIBE = 3;
    private static final int TX_SEND_MESSAGE = 5;
    private static final int MSG_REMOTE_LIVE_CAMERA_ERROR = 22001;
    private static final int MSG_REMOTE_LIVE_OPEN = 2021;
    private static final int MSG_REMOTE_LIVE_CLOSE = 2022;
    private static final int MSG_REMOTE_LIVE_SWITCH_VIEW = 2023;
    private static final int MSG_DVR_START_PREVIEW = 1007;
    private static final int MSG_DVR_STOP_PREVIEW = 1008;
    private static final String EVS_PACKAGE = "com.changan.evs.appservice";
    private static final String DVR_PACKAGE = "com.incall.apps.dvr";

    private final Context context;
    private final String[] serviceNames;
    private final String clientPackage;
    private final boolean dvrMode;
    private final AtomicInteger requestId = new AtomicInteger(1);
    private IBinder service;
    private boolean registered;
    private Binder callback;

    EvsClient(Context context, boolean dvrMode) {
        this.context = context.getApplicationContext();
        this.dvrMode = dvrMode;
        this.serviceNames = dvrMode
                ? new String[]{"ca.evs.app.service", "ca.evs.native.service"}
                : new String[]{"ca.evs.native.service", "ca.evs.app.service"};
        this.clientPackage = dvrMode ? DVR_PACKAGE : EVS_PACKAGE;
    }

    synchronized boolean open(Surface surface, int cameraId, int width, int height) {
        if (!connect()) return false;
        try {
            Thread.sleep(300L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        EvsMessage msg = new EvsMessage(MSG_REMOTE_LIVE_OPEN);
        msg.addData(surface).addData(cameraId).addData(width).addData(height);
        boolean opened = send(msg);
        if (opened) {
            send(new EvsMessage(MSG_REMOTE_LIVE_SWITCH_VIEW).addData(cameraId));
        }
        return opened;
    }

    synchronized boolean closeLive() {
        return send(new EvsMessage(MSG_REMOTE_LIVE_CLOSE));
    }

    synchronized boolean switchView(int cameraId) {
        return send(new EvsMessage(MSG_REMOTE_LIVE_SWITCH_VIEW).addData(cameraId));
    }

    synchronized boolean openDvr(Surface surface, int cameraType) {
        if (!connect()) return false;
        try {
            Thread.sleep(300L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        EvsMessage msg = new EvsMessage(MSG_DVR_START_PREVIEW);
        msg.addData(surface).addData((byte) cameraType);
        return send(msg);
    }

    synchronized boolean stopDvr() {
        return send(new EvsMessage(MSG_DVR_STOP_PREVIEW));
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
                Log.w(TAG, "EVS sendMessage transact returned false");
                return false;
            }
            reply.readException();
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "EVS sendMessage failed", t);
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private synchronized boolean connect() {
        if (service != null) return true;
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
                registered = false;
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
            data.writeString(clientPackage);
            callback = new Binder() {
                @Override
                protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                        throws RemoteException {
                    if (code == 1 || code == 2 || code == 3) {
                        try {
                            data.enforceInterface(CALLBACK_DESCRIPTOR);
                            EvsMessage msg = data.readInt() != 0
                                    ? EvsMessage.CREATOR.createFromParcel(data) : null;
                            if (msg != null) {
                                Log.i(TAG, "EVS callback type=" + code
                                        + " msgId=" + msg.getMessageId()
                                        + " code=" + msg.getCode());
                            } else {
                                Log.i(TAG, "EVS callback type=" + code + " msg=null");
                            }
                        } catch (Throwable t) {
                            Log.w(TAG, "EVS callback parse type=" + code, t);
                        }
                        return true;
                    }
                    if (code == 1598968902) {
                        reply.writeString(CALLBACK_DESCRIPTOR);
                        return true;
                    }
                    return super.onTransact(code, data, reply, flags);
                }
            };
            data.writeStrongBinder(callback);
            if (!service.transact(TX_REG_CALLBACK, data, reply, 0)) {
                return false;
            }
            reply.readException();
            registered = true;
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "EVS register callback failed", t);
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
            data.writeIntArray(dvrMode
                    ? new int[]{MSG_REMOTE_LIVE_CAMERA_ERROR, 21006, 21008, 21009, 21004, 21001}
                    : new int[]{MSG_REMOTE_LIVE_CAMERA_ERROR, 21002, 20003});
            if (service.transact(TX_SUBSCRIBE, data, reply, 0)) {
                reply.readException();
            }
        } catch (Throwable t) {
            Log.w(TAG, "EVS subscribe failed", t);
        } finally {
            reply.recycle();
            data.recycle();
        }
    }
}
