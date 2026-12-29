package com.lushu.q07shell;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 只读获取车机“智能识别”已录入的人脸特征。
 *
 * 走 sdkservice 第三进程（action CaSdkService3）的 ICaSdkService，
 * module=wisdom_id, service=face_service：
 *   has_face_data_in_cache -> boolean
 *   get_all_face_id        -> {"code":0,"data":[{"feature":"[512 floats]","userId":"...",...}]}
 *
 * 特征只保存在本机内存，不打印原始数值、不上传。
 */
final class FaceFeatureClient {
    private static final String TAG = "Q07FacePoc";

    private static final String PKG = "com.incall.apps.sdkservice";
    private static final String ACTION3 = "com.incall.app.start.CaSdkService3";
    private static final String IFACE = "com.incall.apps.sdkservice.ICaSdkService";
    private static final String CB_IFACE = "com.incall.apps.sdkservice.ICASdkCallback";

    private static final String MODULE = "wisdom_id";
    private static final String SERVICE = "face_service";

    static final class EnrolledFace {
        final int index;
        final String userId;
        final float[] feature;

        EnrolledFace(int index, String userId, float[] feature) {
            this.index = index;
            this.userId = userId;
            this.feature = feature;
        }
    }

    private FaceFeatureClient() {}

    static List<EnrolledFace> readEnrolledFaces(Context context) throws Exception {
        final Context app = context.getApplicationContext();
        final String caller = app.getPackageName();
        final CountDownLatch boundLatch = new CountDownLatch(1);
        final AtomicReference<IBinder> binderRef = new AtomicReference<>();

        ServiceConnection conn = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                binderRef.set(binder);
                boundLatch.countDown();
            }

            @Override public void onServiceDisconnected(ComponentName name) {
                binderRef.set(null);
            }
        };

        Intent intent = new Intent(ACTION3);
        intent.setPackage(PKG);
        boolean bound = false;
        try {
            try {
                bound = app.bindService(intent, conn, Context.BIND_AUTO_CREATE);
            } catch (Throwable t) {
                throw new IllegalStateException("绑定 CA SDK 失败: " + t, t);
            }
            if (!bound) throw new IllegalStateException("绑定 CA SDK 返回 false");
            if (!boundLatch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("等待 CA SDK 连接超时");
            }
            IBinder binder = binderRef.get();
            if (binder == null || !binder.isBinderAlive()) {
                throw new IllegalStateException("CA SDK 不可用");
            }

            String cache = callSync(binder, caller, "has_face_data_in_cache", "{}");
            Log.i(TAG, "has_face_data_in_cache=" + cache);
            if (!"true".equalsIgnoreCase(String.valueOf(cache).trim())) {
                throw new IllegalStateException("车机尚未录入人脸（has_face_data_in_cache=" + cache
                        + "），请先在车机“智能识别”里录入面容");
            }

            String raw = callAsync(binder, caller, "get_all_face_id", "{}");
            if (raw == null) throw new IllegalStateException("get_all_face_id 返回为空");
            JSONObject root = new JSONObject(raw);
            int code = root.optInt("code", -1);
            if (code != 0) {
                throw new IllegalStateException("get_all_face_id code=" + code
                        + " msg=" + root.optString("msg"));
            }
            JSONArray arr = root.optJSONArray("data");
            List<EnrolledFace> out = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject item = arr.optJSONObject(i);
                    if (item == null) continue;
                    String featureStr = item.optString("feature", "");
                    if (featureStr.isEmpty()) continue;
                    JSONArray fa = new JSONArray(featureStr);
                    float[] feature = new float[fa.length()];
                    for (int j = 0; j < fa.length(); j++) {
                        feature[j] = (float) fa.optDouble(j, 0.0);
                    }
                    if (feature.length == 0) continue;
                    String userId = item.optString("userId", "");
                    if (userId.isEmpty()) userId = "user" + i;
                    out.add(new EnrolledFace(out.size(), userId, feature));
                }
            }
            if (out.isEmpty()) {
                throw new IllegalStateException("已录入人脸列表为空，请先在车机“智能识别”里录入面容");
            }
            int dim = out.get(0).feature.length;
            for (EnrolledFace f : out) {
                if (f.feature.length != dim) {
                    Log.w(TAG, "feature dim mismatch index=" + f.index
                            + " dim=" + f.feature.length + " expected=" + dim);
                }
            }
            Log.i(TAG, "read enrolled faces count=" + out.size() + " dim=" + dim
                    + " userId=" + out.get(0).userId);
            return out;
        } finally {
            if (bound) {
                try {
                    app.unbindService(conn);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String callSync(IBinder binder, String caller, String method, String json)
            throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(IFACE);
            data.writeString(caller);
            data.writeString(MODULE);
            data.writeString(SERVICE);
            data.writeString(method);
            data.writeString(json);
            if (!binder.transact(2, data, reply, 0)) {
                throw new IllegalStateException("callServiceSync transact=false: " + method);
            }
            reply.readException();
            int present = reply.readInt();
            if (present == 0) return null;
            String type = reply.readString();
            String value = reply.readString();
            Log.i(TAG, "sync " + method + " type=" + type);
            return value;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static String callAsync(IBinder binder, String caller, String method, String json)
            throws Exception {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<String> okRef = new AtomicReference<>();
        final AtomicReference<String> errRef = new AtomicReference<>();
        final IBinder callback = new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                    throws RemoteException {
                if (code == 1 || code == 2) {
                    data.enforceInterface(CB_IFACE);
                    String msg = data.readString();
                    if (code == 1) {
                        okRef.set(msg);
                    } else {
                        errRef.set(msg);
                    }
                    latch.countDown();
                    return true;
                }
                return super.onTransact(code, data, reply, flags);
            }
        };
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(IFACE);
            data.writeString(caller);
            data.writeString(MODULE);
            data.writeString(SERVICE);
            data.writeString(method);
            data.writeString(json);
            data.writeStrongBinder(callback);
            if (!binder.transact(1, data, null, 1)) {
                throw new IllegalStateException("callServiceAsyn transact=false: " + method);
            }
        } finally {
            data.recycle();
        }
        if (!latch.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("等待 face_service 回调超时: " + method);
        }
        if (errRef.get() != null) {
            throw new IllegalStateException("face_service 返回失败(" + method + "): " + errRef.get());
        }
        String result = okRef.get();
        Log.i(TAG, "async " + method + " resultLen=" + (result == null ? -1 : result.length()));
        return result;
    }
}
