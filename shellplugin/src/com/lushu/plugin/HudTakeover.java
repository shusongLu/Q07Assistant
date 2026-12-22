package com.lushu.plugin;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.TextureView;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;

/**
 * 常驻接管 HUD 图像流：
 *   - 左 250x220：从原车 10002 WebSocket 截获的原生 SR/地图帧（原样拷贝，保留地图模式）
 *   - 右 503x254：非转向时显示输出功率仪表；转向时显示补盲摄像头 + 功率角标
 * VPN sink 只读走原生帧不转发到真实 HUD，本类把合成后的 753x254 RGB565 帧推回真实 HUD。
 */
final class HudTakeover {
    private static final String TAG = "Q07HudTakeover";

    static final int W = 753, H = 254, TARGET_FPS = 30;
    private static final int LANE_W = 250, LANE_H = 220;
    static final int POWER_W = 320, POWER_H = 54;
    private static final int CAM_W = 452, CAM_H = 254, CAM_X = W - CAM_W;
    static final int BADGE_W = 196, BADGE_H = 46;
    static final int DEF_POWER_X = W - POWER_W - 24, DEF_POWER_Y = (H - POWER_H) / 2;
    static final int DEF_BADGE_X = W - BADGE_W - 8, DEF_BADGE_Y = H - BADGE_H - 8;
    static final String PREF_POWER_X = "hud_power_x", PREF_POWER_Y = "hud_power_y";
    static final String PREF_BADGE_X = "hud_badge_x", PREF_BADGE_Y = "hud_badge_y";
    private static final int CAP_W = 640, CAP_H = 360;
    private static final int CAM_CAPTURE_FPS = 60;

    interface Listener { void onStatus(String text); }

    private static HudTakeover current;

    static synchronized void start(Context ctx, CameraOverlay camera, float brightness, Listener l) {
        stopLocked();
        HudTakeover p = new HudTakeover(ctx, camera, brightness, l);
        current = p;
        HudProxyVpnService.setNativeFrameListener(p::onNativeFrame);
        p.begin();
    }

    static synchronized void stop() {
        stopLocked();
    }

    private static void stopLocked() {
        HudTakeover p = current;
        current = null;
        HudProxyVpnService.setNativeFrameListener(null);
        if (p != null) p.shutdown();
    }

    static synchronized boolean isRunning() {
        return current != null && current.running;
    }

    static void setCameraSide(int side) {
        HudTakeover p = current;
        if (p != null) p.requestCameraSide(side);
    }

    static void updatePower(float watts, String dir) {
        HudTakeover p = current;
        if (p != null) p.setPower(watts, dir);
    }

    private static int clamp(int v, int max) {
        return Math.max(0, Math.min(Math.max(0, max), v));
    }

    static void getLayout(Context ctx, int[] out) {
        SharedPreferences sp = ctx.getSharedPreferences("q07plugin", Context.MODE_PRIVATE);
        out[0] = clamp(sp.getInt(PREF_POWER_X, DEF_POWER_X), W - POWER_W);
        out[1] = clamp(sp.getInt(PREF_POWER_Y, DEF_POWER_Y), H - POWER_H);
        out[2] = clamp(sp.getInt(PREF_BADGE_X, DEF_BADGE_X), W - BADGE_W);
        out[3] = clamp(sp.getInt(PREF_BADGE_Y, DEF_BADGE_Y), H - BADGE_H);
    }

    static void saveLayout(Context ctx, int px, int py, int bx, int by) {
        px = clamp(px, W - POWER_W);
        py = clamp(py, H - POWER_H);
        bx = clamp(bx, W - BADGE_W);
        by = clamp(by, H - BADGE_H);
        ctx.getSharedPreferences("q07plugin", Context.MODE_PRIVATE).edit()
                .putInt(PREF_POWER_X, px).putInt(PREF_POWER_Y, py)
                .putInt(PREF_BADGE_X, bx).putInt(PREF_BADGE_Y, by).apply();
        HudTakeover p = current;
        if (p != null) {
            p.powerX = px;
            p.powerY = py;
            p.badgeX = bx;
            p.badgeY = by;
            p.wakeUp();
        }
    }

    static void resetLayout(Context ctx) {
        saveLayout(ctx, DEF_POWER_X, DEF_POWER_Y, DEF_BADGE_X, DEF_BADGE_Y);
    }

    static void setBrightness(float b) {
        HudTakeover p = current;
        if (p != null) p.brightness = Math.max(0.5f, Math.min(3.0f, b));
    }

    // ---------------------------------------------------------------- instance

    private final Context ctx;
    private final CameraOverlay camera;
    private final SharedPreferences sp;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());

    private volatile boolean running = true;
    private volatile float brightness;
    private volatile int cameraSide;
    private volatile int powerX, powerY, badgeX, badgeY;
    private int drawnPowerX = Integer.MIN_VALUE, drawnPowerY, drawnBadgeX, drawnBadgeY;
    private int camDstSide;
    private final Object wakeLock = new Object();
    private volatile long wakeGen;
    private volatile Thread thread;
    private volatile Socket socket;

    private final Object powerLock = new Object();
    private float powerW = Float.NaN;
    private String powerDir = "—";
    private long powerVer;
    private float shownPowerW = Float.NaN;
    private float animFromW, animToW;
    private long animStartNs, animDurNs = 180_000_000L, nextAnimFrameNs;
    private boolean animating;

    private volatile byte[] nativePayload;
    private volatile int nativeW, nativeH;
    private volatile long nativeSeq;

    private long lastNativeSeq = -1;
    private long lastPowerVer = -1;
    private int lastLayoutSide = -2;
    private boolean panelBuilt;
    private float appliedGain = -1f;

    private Bitmap panelBmp;
    private Canvas panelCanvas;
    private byte[] panelPix;
    private Bitmap badgeBmp;
    private Canvas badgeCanvas;
    private byte[] badgePix;
    private Bitmap camDst;
    private Canvas camCanvas;
    private Paint camPaint;
    private byte[] camPix;
    private ByteBuffer camBuf;

    // 摄像头抓帧
    private static final class CamFrame {
        final Bitmap bmp;
        final int side;
        CamFrame(Bitmap bmp, int side) { this.bmp = bmp; this.side = side; }
    }
    private final ArrayBlockingQueue<CamFrame> camQueue = new ArrayBlockingQueue<>(1);
    private final ArrayBlockingQueue<Bitmap> camPool = new ArrayBlockingQueue<>(3);
    private volatile int captureSide;
    private volatile TextureView cameraTexture;
    private long lastCapturedRendered = -1;
    private boolean poolReady;

    private final Runnable captureTick = new Runnable() {
        @Override public void run() {
            if (!running || captureSide == 0 || cameraSide != captureSide) return;
            long t0 = android.os.SystemClock.uptimeMillis();
            try {
                if (camQueue.remainingCapacity() > 0) {
                    TextureView tv = cameraTexture;
                    if ((tv == null || !tv.isAvailable()) && camera != null) {
                        tv = camera.textureOf(captureSide);
                        cameraTexture = tv;
                    }
                    long rendered = camera == null ? -1 : camera.renderedFrames(captureSide);
                    boolean ready = camera == null || rendered > 0;
                    boolean isNew = camera == null || rendered != lastCapturedRendered;
                    if (ready && isNew && tv != null && tv.isAvailable()) {
                        Bitmap bmp = camPool.poll();
                        if (bmp != null) {
                            Bitmap out = null;
                            try { out = tv.getBitmap(bmp); } catch (Throwable ignored) {}
                            if (out != null) {
                                lastCapturedRendered = rendered;
                                if (!running || captureSide != cameraSide || !camQueue.offer(new CamFrame(out, captureSide))) {
                                    recyclePool(out);
                                } else {
                                    wakeUp();
                                }
                            } else {
                                recyclePool(bmp);
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            long spent = android.os.SystemClock.uptimeMillis() - t0;
            long delay = Math.max(0, 1000L / CAM_CAPTURE_FPS - spent);
            if (running && captureSide != 0) main.postDelayed(this, delay);
        }
    };

    private HudTakeover(Context ctx, CameraOverlay camera, float brightness, Listener l) {
        this.ctx = ctx;
        this.camera = camera;
        this.brightness = Math.max(0.5f, Math.min(3.0f, brightness));
        this.listener = l;
        this.sp = ctx.getSharedPreferences("q07plugin", Context.MODE_PRIVATE);
        int[] layout = new int[4];
        getLayout(ctx, layout);
        powerX = layout[0];
        powerY = layout[1];
        badgeX = layout[2];
        badgeY = layout[3];
    }

    private void status(String s) {
        Log.i(TAG, s);
        Listener l = listener;
        if (l != null) {
            try { l.onStatus(s); } catch (Throwable ignored) {}
        }
    }

    private void wakeUp() {
        synchronized (wakeLock) {
            wakeGen++;
            wakeLock.notifyAll();
        }
    }

    private void onNativeFrame(byte[] payload, int w, int h) {
        if (!running || payload == null || w <= 0 || h <= 0) return;
        nativePayload = payload;
        nativeW = w;
        nativeH = h;
        nativeSeq++;
        wakeUp();
    }

    private void setPower(float watts, String dir) {
        String d = dir == null ? "—" : dir;
        synchronized (powerLock) {
            if (powerW == watts && d.equals(powerDir)) return;
            powerW = watts;
            powerDir = d;
            powerVer++;
        }
        wakeUp();
    }

    private void requestCameraSide(int side) {
        if (side != CameraOverlay.SIDE_LEFT && side != CameraOverlay.SIDE_RIGHT) side = 0;
        if (cameraSide == side) return;
        cameraSide = side;
        final int s = side;
        main.post(() -> configureCamera(s));
        wakeUp();
    }

    private void begin() {
        status("启动中：等待原车 HUD 流和本地桥接...");
        Thread t = new Thread(this::run, "q07-hud-takeover");
        thread = t;
        t.start();
    }

    private void shutdown() {
        running = false;
        wakeUp();
        Thread t = thread;
        thread = null;
        Socket s = socket;
        socket = null;
        if (s != null) { try { s.close(); } catch (Throwable ignored) {} }
        if (t != null) {
            try { t.interrupt(); } catch (Throwable ignored) {}
            try { t.join(600); } catch (Throwable ignored) {}
        }
        main.removeCallbacksAndMessages(null);
        main.post(() -> {
            int old = captureSide;
            captureSide = 0;
            cameraTexture = null;
            if (old != 0 && camera != null) {
                try { camera.captureRelease(old); } catch (Throwable ignored) {}
            }
            CamFrame cf;
            while ((cf = camQueue.poll()) != null) recyclePool(cf.bmp);
            recyclePoolAll();
        });
    }

    private void recyclePool(Bitmap b) {
        if (b == null) return;
        if (!camPool.offer(b)) { try { b.recycle(); } catch (Throwable ignored) {} }
    }

    private void recyclePoolAll() {
        Bitmap b;
        while ((b = camPool.poll()) != null) {
            try { b.recycle(); } catch (Throwable ignored) {}
        }
        poolReady = false;
    }

    private void ensurePool() {
        if (poolReady) return;
        while (camPool.size() < 3) {
            try {
                camPool.offer(Bitmap.createBitmap(CAP_W, CAP_H, Bitmap.Config.ARGB_8888));
            } catch (Throwable t) {
                return;
            }
        }
        poolReady = true;
    }

    private void configureCamera(int side) {
        if (!running) return;
        main.removeCallbacks(captureTick);
        int old = captureSide;
        captureSide = 0;
        cameraTexture = null;
        CamFrame cf;
        while ((cf = camQueue.poll()) != null) recyclePool(cf.bmp);
        if (old != 0 && camera != null) {
            try { camera.captureRelease(old); } catch (Throwable ignored) {}
        }
        if (side == 0 || camera == null) return;
        ensurePool();
        captureSide = side;
        lastCapturedRendered = -1;
        try {
            camera.captureBoost(side, CAP_W, CAP_H);
            cameraTexture = camera.textureOf(side);
        } catch (Throwable t) {
            Log.w(TAG, "captureBoost: " + t);
        }
        main.postDelayed(captureTick, 10);
    }

    // ---------------------------------------------------------------- 主循环

    private void run() {
        Socket s = null;
        try {
            byte[] init = new byte[]{0x7F, 0, 0, 0, 0, 1, 0, 0, 0, (byte) 0xFF};
            byte[] close = new byte[]{0x7F, 0, 0, 0, 0, 0};
            byte[] frame = new byte[6 + W * H * 2];
            frame[0] = 0x7F;
            frame[1] = 3;
            frame[2] = (byte) (W & 0xFF);
            frame[3] = (byte) ((W >> 8) & 0xFF);
            frame[4] = (byte) (H & 0xFF);
            frame[5] = (byte) ((H >> 8) & 0xFF);
            int outRowBytes = W * 2;
            byte[] tx = new byte[16 + frame.length];

            long deadline = System.currentTimeMillis() + 7000;
            while (running) {
                Socket cand = new Socket();
                socket = cand;
                try {
                    try { cand.setSendBufferSize(1024 * 1024); } catch (Throwable ignored) {}
                    cand.connect(new InetSocketAddress("127.0.0.1", HudProxyVpnService.PROXY_PORT), 800);
                    try { cand.setTcpNoDelay(true); } catch (Throwable ignored) {}
                    try { cand.setSendBufferSize(1024 * 1024); } catch (Throwable ignored) {}
                    s = cand;
                    break;
                } catch (Throwable e) {
                    try { cand.close(); } catch (Throwable ignored) {}
                    if (socket == cand) socket = null;
                    if (!running) return;
                    if (System.currentTimeMillis() >= deadline) {
                        status("接管失败：HUD 桥接未就绪");
                        running = false;
                        return;
                    }
                    try { Thread.sleep(80); } catch (InterruptedException ie) { return; }
                }
            }
            if (s == null) return;
            OutputStream out = s.getOutputStream();
            InputStream in = s.getInputStream();
            if (!HudTestPush.wsHandshake(out, in)) {
                status("握手失败（10022 未返回 101）");
                running = false;
                return;
            }
            InputStream rxIn = in;
            Thread rx = new Thread(() -> {
                byte[] b = new byte[8192];
                try {
                    while (running && rxIn.read(b) >= 0) {}
                } catch (Throwable ignored) {}
            }, "q07-hud-takeover-rx");
            rx.setDaemon(true);
            rx.start();
            HudTestPush.sendSmall(out, init);

            createBuffers();
            renderPanelBitmap();
            renderBadgeBitmap();
            panelBuilt = false;
            long nextAllowedNs = 0;
            long sent = 0, totalBytes = 0, winSent = 0, winBytes = 0, winNative = 0, winCam = 0;
            long sentNative = 0, sentCam = 0;
            long winStart = System.nanoTime(), lastLog = System.currentTimeMillis();
            boolean dirty = false;
            status("接管中：原车 SR/地图 + 功率仪表");

            while (running) {
                long genAtStart = wakeGen;
                int side = cameraSide;
                int px = powerX, py = powerY, bx = badgeX, by = badgeY;
                long pver;
                float pwatts;
                String pdir;
                synchronized (powerLock) {
                    pver = powerVer;
                    pwatts = powerW;
                    pdir = powerDir;
                }

                // 切换仪表/摄像头布局，或拖动改变自定义位置：整帧清空后重铺并重拷原车左图
                boolean layoutChanged = side != lastLayoutSide
                        || px != drawnPowerX || py != drawnPowerY
                        || bx != drawnBadgeX || by != drawnBadgeY;
                if (layoutChanged) {
                    lastLayoutSide = side;
                    drawnPowerX = px; drawnPowerY = py;
                    drawnBadgeX = bx; drawnBadgeY = by;
                    if (side == 0) renderPanelBitmapFrom(shownPowerW, pdir);
                    else renderBadgeBitmapFrom(shownPowerW, pdir);
                    clearFrame(frame);
                    long ns = nativeSeq;
                    if (copyLatestNative(frame, outRowBytes)) lastNativeSeq = ns;
                    if (side != 0 && camDstSide == side) writeBitmap(frame, outRowBytes, camDst, CAM_X, 0);
                    writeOverlay(frame, outRowBytes, side, px, py, bx, by);
                    panelBuilt = true;
                    dirty = true;
                }

                long nseq = nativeSeq;
                if (nseq != lastNativeSeq && nseq > 0) {
                    if (copyLatestNative(frame, outRowBytes)) {
                        lastNativeSeq = nseq;
                        sentNative++;
                        // 新原车画面会覆盖左侧，自定义功率面板/角标需要重新叠在顶层
                        writeOverlay(frame, outRowBytes, side, px, py, bx, by);
                        dirty = true;
                    }
                }

                long animNow = System.nanoTime();
                if (pver != lastPowerVer) {
                    lastPowerVer = pver;
                    if (!Float.isFinite(pwatts)) {
                        shownPowerW = Float.NaN;
                        animating = false;
                    } else {
                        animFromW = Float.isFinite(shownPowerW) ? shownPowerW : 0f;
                        animToW = pwatts;
                        animStartNs = animNow;
                        animDurNs = 180_000_000L;
                        animating = true;
                        nextAnimFrameNs = 0;
                    }
                    if (side == 0) renderPanelBitmapFrom(shownPowerW, pdir);
                    else renderBadgeBitmapFrom(shownPowerW, pdir);
                    writeOverlay(frame, outRowBytes, side, px, py, bx, by);
                    panelBuilt = true;
                    dirty = true;
                }
                if (animating && animNow >= nextAnimFrameNs) {
                    float f = Math.max(0f, Math.min(1f,
                            (animNow - animStartNs) / (float) animDurNs));
                    // 与数据页相近的缓入缓出，让数字和功率条平滑跟随 5Hz 的 BCU 更新
                    float eased = f < 0.5f ? 2f * f * f
                            : 1f - 2f * (1f - f) * (1f - f);
                    shownPowerW = animFromW + (animToW - animFromW) * eased;
                    if (f >= 1f) {
                        shownPowerW = animToW;
                        animating = false;
                    }
                    if (side == 0) renderPanelBitmapFrom(shownPowerW, pdir);
                    else renderBadgeBitmapFrom(shownPowerW, pdir);
                    writeOverlay(frame, outRowBytes, side, px, py, bx, by);
                    panelBuilt = true;
                    dirty = true;
                    nextAnimFrameNs = animNow + 30_000_000L;
                }
                if (!panelBuilt) {
                    writeOverlay(frame, outRowBytes, side, px, py, bx, by);
                    panelBuilt = true;
                    dirty = true;
                }

                // 摄像头新帧
                CamFrame cf = null, tmp;
                while ((tmp = camQueue.poll()) != null) {
                    if (cf != null) recyclePool(cf.bmp);
                    cf = tmp;
                }
                if (cf != null) {
                    try {
                        if (cf.side == side && side != 0 && camera != null) {
                            if (encodeCamera(cf.bmp, cf.side)) {
                                camDstSide = cf.side;
                                writeBitmap(frame, outRowBytes, camDst, CAM_X, 0);
                                writeOverlay(frame, outRowBytes, side, px, py, bx, by);
                                sentCam++;
                                dirty = true;
                            }
                        }
                    } catch (Throwable t) {
                        Log.w(TAG, "camera encode: " + t);
                    } finally {
                        recyclePool(cf.bmp);
                    }
                } else if (side == 0) {
                    // 没在抓帧时把队列里残余清掉
                    CamFrame old;
                    while ((old = camQueue.poll()) != null) recyclePool(old.bmp);
                }

                long nowNs = System.nanoTime();
                if (dirty && nseq > 0 && nowNs >= nextAllowedNs) {
                    dirty = false;
                    int wrote = HudTestPush.sendRgb565(out, tx, frame);
                    totalBytes += wrote;
                    sent++;
                    nextAllowedNs = nowNs + 1_000_000_000L / TARGET_FPS;
                }

                if (nowNs - winStart >= 1_000_000_000L) {
                    double sec = (nowNs - winStart) / 1e9;
                    long nowMs = System.currentTimeMillis();
                    if (nowMs - lastLog >= 3000) {
                        lastLog = nowMs;
                        Log.i(TAG, "frames=" + sent
                                + " fps=" + String.format(Locale.US, "%.1f", (sent - winSent) / sec)
                                + " nativeFps=" + String.format(Locale.US, "%.1f", (sentNative - winNative) / sec)
                                + " camFps=" + String.format(Locale.US, "%.1f", (sentCam - winCam) / sec)
                                + " bytes/s=" + Math.round((totalBytes - winBytes) / sec));
                    }
                    winStart = nowNs;
                    winSent = sent;
                    winBytes = totalBytes;
                    winNative = sentNative;
                    winCam = sentCam;
                }
                long waitNs = 20_000_000L;
                if (animating) waitNs = Math.min(waitNs, Math.max(0L, nextAnimFrameNs - nowNs));
                if (dirty && nseq > 0 && nowNs < nextAllowedNs) {
                    waitNs = Math.min(waitNs, nextAllowedNs - nowNs);
                }
                if (waitNs > 200_000L) {
                    synchronized (wakeLock) {
                        if (wakeGen == genAtStart) {
                            try {
                                wakeLock.wait(waitNs / 1_000_000L,
                                        (int) (waitNs % 1_000_000L));
                            } catch (InterruptedException ie) {
                                if (!running) break;
                            }
                        }
                    }
                }
            }
            try { HudTestPush.sendSmall(out, close); } catch (Throwable ignored) {}
            Log.i(TAG, "exit sent=" + sent + " bytes=" + totalBytes);
        } catch (Throwable t) {
            if (running) {
                Log.w(TAG, "run: " + t);
                status("接管中断：" + t.getClass().getSimpleName());
            }
        } finally {
            running = false;
            if (socket != null) { try { socket.close(); } catch (Throwable ignored) {} socket = null; }
            if (s != null) { try { s.close(); } catch (Throwable ignored) {} }
        }
    }

    private void createBuffers() {
        panelBmp = Bitmap.createBitmap(POWER_W, POWER_H, Bitmap.Config.RGB_565);
        panelCanvas = new Canvas(panelBmp);
        panelPix = new byte[panelBmp.getRowBytes() * POWER_H];
        badgeBmp = Bitmap.createBitmap(BADGE_W, BADGE_H, Bitmap.Config.RGB_565);
        badgeCanvas = new Canvas(badgeBmp);
        badgePix = new byte[badgeBmp.getRowBytes() * BADGE_H];
        camDst = Bitmap.createBitmap(CAM_W, CAM_H, Bitmap.Config.RGB_565);
        camCanvas = new Canvas(camDst);
        camPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        camPix = new byte[camDst.getRowBytes() * CAM_H];
        camBuf = ByteBuffer.wrap(camPix);
    }

    private boolean copyLatestNative(byte[] frame, int outRowBytes) {
        long ns = nativeSeq;
        byte[] np = nativePayload;
        int nw = nativeW, nh = nativeH;
        if (ns <= 0 || np == null || nw <= 0 || nh <= 0 || np.length < 6 + 2L * nw * nh) return false;
        int lw = Math.min(nw, LANE_W);
        int lh = Math.min(nh, LANE_H);
        int srcRow = nw * 2;
        int copyBytes = lw * 2;
        // 原生帧和 HUD 输出都是底行优先；原生 SR/地图贴底显示在 753x254 的左侧。
        for (int y = 0; y < lh; y++) {
            System.arraycopy(np, 6 + y * srcRow, frame, 6 + y * outRowBytes, copyBytes);
        }
        return true;
    }

    private void clearFrame(byte[] frame) {
        Arrays.fill(frame, 6, frame.length, (byte) 0);
    }

    private void writeOverlay(byte[] frame, int outRowBytes, int side,
                              int px, int py, int bx, int by) {
        if (side == 0) writeBitmap(frame, outRowBytes, panelBmp, px, py);
        else writeBitmap(frame, outRowBytes, badgeBmp, bx, by);
    }

    private void writeBitmap(byte[] frame, int outRowBytes, Bitmap bmp, int left, int top) {
        if (bmp == null) return;
        int bw = bmp.getWidth(), bh = bmp.getHeight();
        int rb = bmp.getRowBytes();
        byte[] dst;
        if (bmp == panelBmp) dst = panelPix;
        else if (bmp == badgeBmp) dst = badgePix;
        else if (bmp == camDst) dst = camPix;
        else return;
        if (dst.length < rb * bh) return;
        ByteBuffer buf = ByteBuffer.wrap(dst);
        bmp.copyPixelsToBuffer(buf);
        int copy = bw * 2;
        for (int y = 0; y < bh; y++) {
            int dy = H - 1 - (top + y);
            if (dy < 0 || dy >= H) continue;
            int dx = left * 2;
            System.arraycopy(dst, y * rb, frame, 6 + dy * outRowBytes + dx, copy);
        }
    }

    private boolean encodeCamera(Bitmap src, int side) {
        if (src == null || camDst == null || camCanvas == null) return false;
        float gain = brightness;
        if (Math.abs(gain - appliedGain) > 0.001f) {
            appliedGain = gain;
            if (Math.abs(gain - 1f) > 0.01f) {
                float bias = (gain - 1f) * 30f;
                ColorMatrix cm = new ColorMatrix(new float[]{
                        gain, 0, 0, 0, bias,
                        0, gain, 0, 0, bias,
                        0, 0, gain, 0, bias,
                        0, 0, 0, 1, 0
                });
                camPaint.setColorFilter(new ColorMatrixColorFilter(cm));
            } else {
                camPaint.setColorFilter(null);
            }
        }
        int sw = src.getWidth(), sh = src.getHeight();
        camCanvas.drawColor(Color.BLACK);
        Rect srcRect = new Rect(0, 0, sw, sh);
        float srcAspect = (float) sw / sh;
        float dstAspect = (float) CAM_W / CAM_H;
        float dw, dh;
        if (srcAspect > dstAspect) {
            dw = CAM_W;
            dh = CAM_W / srcAspect;
        } else {
            dh = CAM_H;
            dw = CAM_H * srcAspect;
        }
        float dx = (CAM_W - dw) / 2f, dy = (CAM_H - dh) / 2f;
        RectF dstRect = new RectF(dx, dy, dx + dw, dy + dh);
        String m = sp.getString(side == CameraOverlay.SIDE_LEFT ? "mirror_left" : "mirror_right", "h");
        boolean mirrorH = m != null && m.contains("h");
        if (mirrorH) {
            camCanvas.save();
            camCanvas.scale(-1f, 1f, CAM_W / 2f, CAM_H / 2f);
            camCanvas.drawBitmap(src, srcRect, dstRect, camPaint);
            camCanvas.restore();
        } else {
            camCanvas.drawBitmap(src, srcRect, dstRect, camPaint);
        }
        camBuf.rewind();
        camDst.copyPixelsToBuffer(camBuf);
        return true;
    }

    // ---------------------------------------------------------------- 仪表绘制

    private static String powerLabel(String dir) {
        if ("放电".equals(dir)) return "输出功率";
        if ("回收".equals(dir) || "能量回收".equals(dir)) return "回收功率";
        if ("充电".equals(dir)) return "充入功率";
        return "电池功率";
    }

    private static int powerColor(String dir) {
        if ("放电".equals(dir)) return 0xFFFF8A2A;
        if ("回收".equals(dir) || "能量回收".equals(dir)) return 0xFF4FE3FF;
        if ("充电".equals(dir)) return 0xFF55FFA3;
        return 0xFFF2F2F2;
    }

    private static String formatPower(float watts) {
        if (!Float.isFinite(watts)) return "—";
        double abs = Math.abs(watts);
        if (abs < 50) return "0.0 kW";
        String sign = watts > 0 ? "+" : "-";
        if (abs < 1000) return String.format(Locale.US, "%s%.0f W", sign, abs);
        double kw = abs / 1000.0;
        if (kw >= 100) return String.format(Locale.US, "%s%.0f kW", sign, kw);
        return String.format(Locale.US, "%s%.1f kW", sign, kw);
    }

    private void renderPanelBitmap() {
        renderPanelBitmapFrom(shownPowerW, powerDir);
    }

    private synchronized void renderPanelBitmapFrom(float watts, String dir) {
        if (panelCanvas == null) return;
        panelCanvas.drawColor(Color.BLACK);
        int color = powerColor(dir);
        int sign = powerDirection(dir);

        // 功率数字在左上角
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        p.setTextAlign(Paint.Align.LEFT);
        String value = formatPower(watts);
        float size = 26f;
        p.setTextSize(size);
        while (p.measureText(value) > POWER_W - 20f && size > 14f) {
            size -= 2f;
            p.setTextSize(size);
        }
        p.setColor(0xFFFFFFFF);
        Paint.FontMetrics fm = p.getFontMetrics();
        float baseline = 4f - fm.ascent;
        panelCanvas.drawText(value, 10f, baseline, p);

        // 细长直线分段功率条：左段=输入，右段=输出；中间为零点
        float left = 10f, right = POWER_W - 10f, top = 31f, bottom = 45f;
        float mid = (left + right) / 2f;
        RectF barRect = new RectF(left, top, right, bottom);
        Path outer = new Path();
        outer.addRoundRect(barRect, 3f, 3f, Path.Direction.CW);
        Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
        bar.setStyle(Paint.Style.FILL);
        bar.setColor(0xFF15181D);
        panelCanvas.drawPath(outer, bar);

        boolean hasData = Float.isFinite(watts) && sign != 0 && Math.abs(watts) >= 30f;
        float tip = mid;
        if (hasData) {
            float frac = Math.min(1f, Math.abs(watts) / 51000f);
            tip = sign < 0 ? mid - (mid - left) * frac : mid + (right - mid) * frac;
            panelCanvas.save();
            panelCanvas.clipPath(outer);
            bar.setColor(color);
            if (sign < 0) panelCanvas.drawRect(tip, top, mid, bottom, bar);
            else panelCanvas.drawRect(mid, top, tip, bottom, bar);

            // 竖向分段格栅
            Paint sep = new Paint(Paint.ANTI_ALIAS_FLAG);
            sep.setStyle(Paint.Style.STROKE);
            sep.setStrokeWidth(1.6f);
            sep.setColor(0xDD090B0E);
            for (float x = left + 8f; x < right; x += 10f) {
                panelCanvas.drawLine(x, top, x, bottom, sep);
            }
            // 当前值前沿高亮
            Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(1.8f);
            edge.setColor(0xFFFFFFFF);
            panelCanvas.drawLine(tip, top, tip, bottom, edge);
            panelCanvas.restore();
        }

        // 外框与零点刻线
        bar.setStyle(Paint.Style.STROKE);
        bar.setStrokeWidth(1.6f);
        bar.setColor(hasData ? color : 0xFF6B7280);
        panelCanvas.drawPath(outer, bar);
        bar.setStrokeWidth(1.3f);
        bar.setColor(0xFFF5F5F5);
        panelCanvas.drawLine(mid, top - 2.5f, mid, bottom + 2.5f, bar);
    }

    /** 输出功率（放电）为 +1 向右，输入（回收/充入）为 -1 向左，其他 0。 */
    private static int powerDirection(String dir) {
        if ("放电".equals(dir)) return 1;
        if ("充电".equals(dir) || "回收".equals(dir) || "能量回收".equals(dir)) return -1;
        return 0;
    }

    private synchronized void renderBadgeBitmap() {
        renderBadgeBitmapFrom(shownPowerW, powerDir);
    }

    private synchronized void renderBadgeBitmapFrom(float watts, String dir) {
        if (badgeCanvas == null) return;
        badgeCanvas.drawColor(Color.BLACK);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2f);
        p.setColor(powerColor(dir));
        badgeCanvas.drawRoundRect(new RectF(2f, 2f, BADGE_W - 2f, BADGE_H - 2f), 8f, 8f, p);
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        p.setTextAlign(Paint.Align.CENTER);
        String label = "输出".equals(powerLabel(dir)) || "输出功率".equals(powerLabel(dir)) ? "输出"
                : "回收功率".equals(powerLabel(dir)) ? "回收"
                : "充入功率".equals(powerLabel(dir)) ? "充入" : "功率";
        String text = label + " " + formatPower(watts);
        float size = 23f;
        p.setTextSize(size);
        while (p.measureText(text) > BADGE_W - 20 && size > 13f) {
            size -= 1f;
            p.setTextSize(size);
        }
        p.setColor(powerColor(dir));
        badgeCanvas.drawText(text, BADGE_W / 2f, BADGE_H / 2f + size * 0.36f, p);
    }
}
