package com.lushu.q07shell;

import android.content.Context;
import android.hardware.HardwareBuffer;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.Size;
import android.view.Surface;

import com.desaysv.ims.DbusNative;
import com.desaysv.ims.interfaces.CameraDataCallBack;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 人脸识别 POC：读取车机已录入特征 -> 原厂 front 图 -> 实时摄像头取帧 -> 输出识别结果。
 * 仅做识别验证，不包含任何车门解锁逻辑。
 */
final class FacePocEngine {
    private static final String TAG = "Q07FacePoc";
    private static final Object LOG_LOCK = new Object();

    private static final String FRONT_PBTXT =
            "/vendor/ds_ims/etc/ds_ims_ca_c3b_split_se1000_front_main.pbtxt";
    private static final long HANDLE = 1L; // native 只接受 1/2；原厂 front 测试用 1
    private static final int CAMERA_ID_FRONT_GRAPH = 3;
    private static final int CTRL_VALUE_FRONT = 3; // 原厂 OutsideImageCallback / putDMSImageData front 用 3
    private static final int CTRL_TIMEOUT_MS = 10_000;
    private static final long SESSION_MAX_MS = 120_000L;
    private static final long NO_OUTPUT_RESEND_MS = 12_000L;
    private static final int CTRL_VALUE_NONE = 0;

    interface Listener {
        void onStatus(String status);
        void onDetail(String line);
        void onResult(boolean found, String summary);
    }

    private final Context ctx;
    private final Listener listener;
    private final String cameraId;
    private final Surface previewSurface;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean stopStarted = new AtomicBoolean(false);
    private volatile boolean active;

    private volatile List<FaceFeatureClient.EnrolledFace> faces;
    private volatile String recognizeCommand;
    private volatile DbusNative dbus;
    private volatile boolean pluginInited;

    private volatile HandlerThread camThread;
    private volatile Handler camHandler;
    private volatile CameraManager cameraManager;
    private volatile CameraDevice cameraDevice;
    private volatile CameraCaptureSession captureSession;
    private volatile ImageReader imageReader;

    private final AtomicLong frameCount = new AtomicLong();
    private final AtomicLong outputCount = new AtomicLong();
    private volatile String pendingCommand;
    private volatile long lastCommandSentAt;
    private volatile boolean terminalHandled;
    private volatile int lastLoggedStatus = Integer.MIN_VALUE;
    private volatile int lastTerminalStatus = -1;
    private volatile int lastStatusSeen = -1;
    private volatile boolean found;
    private long sessionDeadline;

    private final CameraDataCallBack nativeCallback = new CameraDataCallBack() {
        @Override public void getDmsCamare(byte[] data, int len, int privateData) {
            onNativeOutput("DMS", data, len, privateData);
        }

        @Override public void getOmsCamare(byte[] data, int len, int privateData) {
            onNativeOutput("OMS", data, len, privateData);
        }
    };

    private final CameraDevice.StateCallback cameraStateCallback = new CameraDevice.StateCallback() {
        @Override public void onOpened(CameraDevice camera) {
            if (!active) {
                try { camera.close(); } catch (Throwable ignored) {}
                return;
            }
            cameraDevice = camera;
            createSession(camera);
        }

        @Override public void onDisconnected(CameraDevice camera) {
            if (cameraDevice == camera) cameraDevice = null;
            try { camera.close(); } catch (Throwable ignored) {}
            fail("前视摄像头被断开");
        }

        @Override public void onError(CameraDevice camera, int error) {
            if (cameraDevice == camera) cameraDevice = null;
            try { camera.close(); } catch (Throwable ignored) {}
            fail("前视摄像头错误: " + error);
        }
    };

    FacePocEngine(Context context, Listener listener, String cameraId, Surface previewSurface) {
        this.ctx = context.getApplicationContext();
        this.listener = listener;
        this.cameraId = (cameraId == null || cameraId.isEmpty()) ? "0" : cameraId;
        this.previewSurface = previewSurface;
    }

    void start() {
        if (active) return;
        active = true;
        postStatus("读取车机已录入人脸…");
        Thread t = new Thread(this::startInternal, "Q07FacePocStart");
        t.start();
    }

    private void startInternal() {
        try {
            resetProbeLog("start camera=" + cameraId);
            long t0 = SystemClock.elapsedRealtime();
            List<FaceFeatureClient.EnrolledFace> loaded = FaceFeatureClient.readEnrolledFaces(ctx);
            if (!active) return;
            faces = loaded;
            int dim = loaded.get(0).feature.length;
            recognizeCommand = buildStructuredCommand(loaded);
            postStatus("已读取 " + loaded.size() + " 张已录入人脸（" + dim + " 维），加载识别算法…");
            postDetail("features=" + loaded.size() + " dim=" + dim
                    + " userId=" + loaded.get(0).userId
                    + " cmdLen=" + recognizeCommand.length());

            DbusNative nativeImpl = new DbusNative();
            int init = nativeImpl.getIMSPluginInitialize(HANDLE, FRONT_PBTXT, nativeCallback);
            postDetail("getIMSPluginInitialize(handle=" + HANDLE + ") -> " + init
                    + " (" + (SystemClock.elapsedRealtime() - t0) + "ms)");
            Log.i(TAG, "getIMSPluginInitialize result=" + init);
            if (init != 1) {
                fail("识别算法初始化失败 result=" + init);
                return;
            }
            dbus = nativeImpl;
            pluginInited = true;
            if (!active) return;

            sessionDeadline = SystemClock.elapsedRealtime() + SESSION_MAX_MS;
            pendingCommand = recognizeCommand;
            postStatus("识别算法就绪，打开 Camera " + cameraId + "…");

            HandlerThread ht = new HandlerThread("Q07FacePocCam");
            ht.start();
            camThread = ht;
            Handler h = new Handler(ht.getLooper());
            camHandler = h;
            cameraManager = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            h.post(this::openCamera);
        } catch (Throwable t) {
            Log.e(TAG, "start failed", t);
            fail("启动失败: " + t);
        }
    }

    private void openCamera() {
        try {
            if (!active) return;
            if (cameraManager == null) {
                fail("CameraManager 不可用");
                return;
            }
            CameraCharacteristics c = cameraManager.getCameraCharacteristics(cameraId);
            StreamConfigurationMap map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size size = chooseSize(map == null ? null : map.getOutputSizes(android.graphics.ImageFormat.YUV_420_888));
            if (size == null) size = new Size(1280, 720);
            int w = size.getWidth();
            int h = size.getHeight();
            postDetail("Camera " + cameraId + " size=" + w + "x" + h + " fmt=YUV_420_888"
                    + " sensorOrientation=" + c.get(CameraCharacteristics.SENSOR_ORIENTATION));
            ImageReader reader = ImageReader.newInstance(w, h, android.graphics.ImageFormat.YUV_420_888, 5);
            reader.setOnImageAvailableListener(this::onImageAvailable, camHandler);
            imageReader = reader;
            postStatus("打开摄像头 Camera " + cameraId + "（" + w + "×" + h + "）…");
            cameraManager.openCamera(cameraId, cameraStateCallback, camHandler);
        } catch (CameraAccessException | SecurityException | IllegalArgumentException e) {
            Log.w(TAG, "openCamera failed", e);
            fail("打开摄像头失败: " + e);
        } catch (Throwable t) {
            Log.w(TAG, "openCamera failed", t);
            fail("打开摄像头失败: " + t);
        }
    }

    private static Size chooseSize(Size[] sizes) {
        if (sizes == null || sizes.length == 0) return null;
        Size best = null;
        long bestArea = -1;
        Size fallback = null;
        long fallbackArea = -1;
        for (Size s : sizes) {
            int w = s.getWidth();
            int h = s.getHeight();
            if (w <= 0 || h <= 0) continue;
            long area = (long) w * h;
            if (area > fallbackArea) {
                fallbackArea = area;
                fallback = s;
            }
            if (w <= 1280 && h <= 720 && area > bestArea) {
                bestArea = area;
                best = s;
            }
        }
        return best != null ? best : fallback;
    }

    private void createSession(CameraDevice camera) {
        try {
            Handler h = camHandler;
            ImageReader reader = imageReader;
            if (h == null || reader == null) return;
            CaptureRequest.Builder request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            request.addTarget(reader.getSurface());
            List<Surface> targets = new ArrayList<>();
            targets.add(reader.getSurface());
            Surface preview = previewSurface;
            if (preview != null && preview.isValid()) {
                request.addTarget(preview);
                targets.add(preview);
            }
            camera.createCaptureSession(targets,
                    new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession session) {
                            if (!active || camera != cameraDevice) {
                                try { session.close(); } catch (Throwable ignored) {}
                                return;
                            }
                            captureSession = session;
                            try {
                                session.setRepeatingRequest(request.build(), null, h);
                                postStatus("取流中（Camera " + cameraId + "），请让已录入人脸正对摄像头…");
                                postDetail("repeating request started");
                            } catch (Throwable t) {
                                Log.w(TAG, "setRepeatingRequest failed", t);
                                fail("取流启动失败: " + t);
                            }
                        }

                        @Override public void onConfigureFailed(CameraCaptureSession session) {
                            try { session.close(); } catch (Throwable ignored) {}
                            fail("摄像头会话创建失败");
                        }
                    }, h);
        } catch (Throwable t) {
            Log.w(TAG, "createSession failed", t);
            fail("摄像头会话创建失败: " + t);
        }
    }

    private void onImageAvailable(ImageReader reader) {
        Image image = null;
        try {
            image = reader.acquireLatestImage();
            if (image == null || !active) return;
            long now = SystemClock.elapsedRealtime();
            if (now >= sessionDeadline) {
                postStatus("POC 会话超时结束");
                stop("会话超时");
                return;
            }
            long seq = frameCount.incrementAndGet();
            if (seq == 1) {
                postDetail("first frame " + image.getWidth() + "x" + image.getHeight()
                        + " format=" + image.getFormat());
            }

            String frameCmd;
            int ctrlValue;
            int ctrlExt;
            if (pendingCommand != null) {
                frameCmd = pendingCommand;
                pendingCommand = null;
                lastCommandSentAt = now;
                terminalHandled = false;
                lastLoggedStatus = Integer.MIN_VALUE;
                lastTerminalStatus = -1;
                lastStatusSeen = -1;
                ctrlValue = CTRL_VALUE_FRONT;
                ctrlExt = CTRL_TIMEOUT_MS;
                postDetail("下发 Recognize，指令长度=" + frameCmd.length());
            } else if (lastCommandSentAt > 0 && now - lastCommandSentAt > NO_OUTPUT_RESEND_MS
                    && lastStatusSeen != FaceProto.STATUS_RECOGNIZE_RUNNING && !found) {
                frameCmd = recognizeCommand;
                lastCommandSentAt = now;
                terminalHandled = true;
                lastTerminalStatus = 0;
                lastStatusSeen = -1;
                ctrlValue = CTRL_VALUE_FRONT;
                ctrlExt = CTRL_TIMEOUT_MS;
                postDetail("超过 " + NO_OUTPUT_RESEND_MS + "ms 无终态，重发 Recognize");
            } else {
                // 原厂 front 图 GateCalculator 需要 ctrl_signal 才会持续放行帧；
                // 后续帧只送空 ctrl_signal，不重复触发识别命令。
                frameCmd = "";
                ctrlValue = CTRL_VALUE_NONE;
                ctrlExt = 0;
            }

            int w = image.getWidth();
            int h = image.getHeight();
            DbusNative d = dbus;
            if (d == null) return;
            byte[] input = FaceProto.buildDsInput(
                    w, h, w * 3, CAMERA_ID_FRONT_GRAPH, SystemClock.uptimeMillis(), 0f,
                    frameCmd, ctrlValue, ctrlExt);
            HardwareBuffer hb = image.getHardwareBuffer();
            int ret;
            try {
                ret = d.getIMSPluginAnalyzeStreamByBuffer(HANDLE, input, input.length, hb, 1L);
            } finally {
                if (hb != null) {
                    try { hb.close(); } catch (Throwable ignored) {}
                }
            }
            if (ctrlValue != CTRL_VALUE_NONE || seq <= 3 || seq % 150 == 0) {
                postDetail("frame #" + seq + " " + w + "x" + h
                        + " sendCmd=" + (ctrlValue != CTRL_VALUE_NONE)
                        + " hb=" + (hb != null) + " analyzeRet=" + ret);
            }
        } catch (Throwable t) {
            if (frameCount.get() <= 3) {
                Log.w(TAG, "frame error", t);
                postDetail("frame error: " + t);
            }
        } finally {
            if (image != null) {
                try { image.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private void onNativeOutput(String source, byte[] data, int len, int privateData) {
        if (!active || found) return;
        long outSeq = outputCount.incrementAndGet();
        FaceProto.Result r = FaceProto.parseDsOutput(data, len);
        if (r == null) {
            if (outSeq <= 5) {
                postDetail("输出解析失败 src=" + source + " len=" + len + " private=" + privateData
                        + " hex=" + hexPrefix(data, len, 24));
            }
            return;
        }
        if (!r.hasRecognition) {
            if (outSeq <= 5 || outSeq % 100 == 0) {
                postDetail("输出 #" + outSeq + " src=" + source + " hasResult=" + r.hasResult
                        + " hasFaceInfo=" + r.hasFaceInfo + " hasRecognition=false len=" + len);
            }
            return;
        }

        int st = r.status;
        if (outSeq <= 3 || st != lastLoggedStatus) {
            postDetail("输出 #" + outSeq + " src=" + source
                    + " status=" + r.statusName() + "(" + st + ")"
                    + " code=" + r.statusCodeName() + "(" + r.statusCode + ")"
                    + " id=" + r.id + " name=" + r.name
                    + " conf=" + r.confidence + " feat=" + r.featureCount
                    + " userFeatureLen=" + (r.userFeature == null ? -1 : r.userFeature.length()));
        }
        lastLoggedStatus = st;
        lastStatusSeen = st;

        if (st == FaceProto.STATUS_RECOGNIZE_RUNNING) {
            terminalHandled = false;
            lastTerminalStatus = -1;
            return;
        }

        if (st == FaceProto.STATUS_RECOGNIZE_DONE_FOUND) {
            found = true;
            final String summary = summarizeMatch(r);
            postStatus("识别成功: " + summary);
            postDetail("RESULT FOUND " + summary + " rawId=" + r.id + " rawName=" + r.name
                    + " conf=" + r.confidence + " featureDim=" + r.featureCount);
            mainHandler.post(() -> listener.onResult(true, summary));
            mainHandler.postDelayed(() -> stop("识别成功"), 200L);
            return;
        }

        if (st == FaceProto.STATUS_RECOGNIZE_DONE_NOT_FOUND
                || st == FaceProto.STATUS_RECOGNIZE_DONE_TIMEOUT
                || st == FaceProto.STATUS_RECOGNIZE_DONE_FAKE_FACE) {
            if (!terminalHandled || lastTerminalStatus != st) {
                terminalHandled = true;
                lastTerminalStatus = st;
                if (active && !found) {
                    pendingCommand = recognizeCommand;
                    postDetail("上次识别结束（" + r.statusName() + "），重新下发 Recognize");
                }
            }
        }
    }

    private String summarizeMatch(FaceProto.Result r) {
        List<FaceFeatureClient.EnrolledFace> fs = faces;
        int idx = -1;
        if (r.name != null && r.name.startsWith("User")) {
            try {
                idx = Integer.parseInt(r.name.substring(4));
            } catch (Throwable ignored) {
            }
        }
        if (idx < 0 && fs != null && r.id >= 0 && r.id < fs.size()) {
            idx = r.id;
        }
        String userId = "unknown";
        if (fs != null && idx >= 0 && idx < fs.size()) {
            userId = fs.get(idx).userId;
        }
        return "userId=" + userId + " index=" + idx + " confidence=" + r.confidence;
    }

    private static String buildStructuredCommand(List<FaceFeatureClient.EnrolledFace> list) {
        // 与原厂 FloatArrayJsonMapper.toStructuredJson 输出格式保持一致：
        // [{"id":0,"name":"User0","valueList":[{"original":[f0,f1,...]}]}]
        StringBuilder sb = new StringBuilder(list.size() * 6000 + 64);
        sb.append('[');
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"id\":").append(i)
                    .append(",\"name\":\"User").append(i)
                    .append("\",\"valueList\":[{\"original\":[");
            float[] f = list.get(i).feature;
            for (int j = 0; j < f.length; j++) {
                if (j > 0) sb.append(',');
                float v = f[j];
                if (Float.isNaN(v) || Float.isInfinite(v)) v = 0f;
                sb.append(Float.toString(v));
            }
            sb.append("]}]}");
        }
        sb.append(']');
        return "Recognize#" + sb.toString();
    }

    void stop(String reason) {
        if (!stopStarted.compareAndSet(false, true)) return;
        active = false;
        postStatus("正在停止: " + reason);
        Log.i(TAG, "stop: " + reason);
        Thread t = new Thread(() -> stopInternal(reason), "Q07FacePocStop");
        t.start();
    }

    private void stopInternal(String reason) {
        Handler h = camHandler;
        HandlerThread ht = camThread;
        camHandler = null;
        camThread = null;
        if (h != null) {
            CountDownLatch latch = new CountDownLatch(1);
            boolean posted = h.post(() -> {
                closeCameraOnHandler();
                latch.countDown();
            });
            if (posted) {
                try {
                    latch.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                }
            }
        }
        if (ht != null) {
            try { ht.quitSafely(); } catch (Throwable ignored) {}
        }

        synchronized (this) {
            DbusNative d = dbus;
            dbus = null;
            if (d != null) {
                if (pluginInited) {
                    try {
                        int rel = d.getIMSPluginRelease(HANDLE);
                        Log.i(TAG, "getIMSPluginRelease result=" + rel);
                        postDetail("getIMSPluginRelease -> " + rel);
                    } catch (Throwable t) {
                        Log.w(TAG, "release failed", t);
                    }
                }
                pluginInited = false;
            }
        }
        faces = null;
        recognizeCommand = null;
        pendingCommand = null;
        postDetail("stopped: " + reason);
        postStatus("已停止: " + reason);
    }

    private void closeCameraOnHandler() {
        CameraCaptureSession s = captureSession;
        captureSession = null;
        if (s != null) {
            try { s.close(); } catch (Throwable ignored) {}
        }
        CameraDevice dev = cameraDevice;
        cameraDevice = null;
        if (dev != null) {
            try { dev.close(); } catch (Throwable ignored) {}
        }
        ImageReader r = imageReader;
        imageReader = null;
        if (r != null) {
            try { r.setOnImageAvailableListener(null, null); } catch (Throwable ignored) {}
            try { r.close(); } catch (Throwable ignored) {}
        }
    }

    private void fail(String msg) {
        Log.e(TAG, msg);
        postStatus(msg);
        postDetail("FAILED: " + msg);
        mainHandler.post(() -> listener.onResult(false, msg));
        stop(msg);
    }

    private void postStatus(String s) {
        Log.i(TAG, "status: " + s);
        appendProbeLog("STATUS " + s);
        if (listener == null) return;
        mainHandler.post(() -> listener.onStatus(s));
    }

    private void postDetail(String s) {
        Log.i(TAG, "detail: " + s);
        appendProbeLog("DETAIL " + s);
        if (listener == null) return;
        mainHandler.post(() -> listener.onDetail(s));
    }

    private File probeLogFile() {
        File dir = ctx.getExternalFilesDir(null);
        return new File(dir != null ? dir : ctx.getFilesDir(), "face_poc.log");
    }

    private void resetProbeLog(String header) {
        synchronized (LOG_LOCK) {
            try (FileOutputStream out = new FileOutputStream(probeLogFile(), false)) {
                out.write((System.currentTimeMillis() + " === " + header + " ===\n")
                        .getBytes(StandardCharsets.UTF_8));
            } catch (Throwable ignored) {
            }
        }
    }

    private void appendProbeLog(String msg) {
        synchronized (LOG_LOCK) {
            try (FileOutputStream out = new FileOutputStream(probeLogFile(), true)) {
                out.write((System.currentTimeMillis() + " " + msg + "\n")
                        .getBytes(StandardCharsets.UTF_8));
            } catch (Throwable ignored) {
            }
        }
    }

    private static String hexPrefix(byte[] data, int len, int max) {
        if (data == null) return "null";
        if (len <= 0 || len > data.length) len = data.length;
        int n = Math.min(Math.min(len, max), data.length);
        StringBuilder sb = new StringBuilder(n * 2);
        for (int i = 0; i < n; i++) {
            sb.append(String.format("%02x", data[i] & 0xff));
        }
        return sb.toString();
    }
}
