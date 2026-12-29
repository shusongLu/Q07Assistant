package com.lushu.plugin;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.nio.ByteBuffer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 侧摄像头窗口（左右各一个，与 carapp 同款）：
 *  - 预连：留在原位 alpha 0.004 + 64×36，只解码不转像素、不渲染；
 *  - 打灯：放大到 camW×camH、alpha 1，另一侧自动隐藏；
 *  - 可拖动 / 右下角缩放 / 右上角 ✕（本次转向周期内不再弹）；
 *  - 左右可分别设置镜像模式：h(水平) / v(垂直) / hv / none。
 *
 * 解码链路：Q07RtspPlayer → MediaCodec(video/hevc) → ImageReader(YUV_420_888)
 * → libq07cam 在后台线程直接转成 RGBA_8888 Bitmap（含缩放到 ≤960×540）。
 * 显示用自定义 View + Canvas 画这张 Bitmap（镜像也在 Canvas 上做），
 * HUD/推流侧通过 captureFrame() 从同一张 CPU Bitmap 取图 ——
 * 不再经过 TextureView.getBitmap() 的 GPU→CPU 同步回读。
 * 所有窗口操作都在主线程执行（转向灯回调在数据线程里）。
 */
public class CameraOverlay {

    private static final String TAG = "Q07Plugin";
    public static final int SIDE_LEFT = 1;
    public static final int SIDE_RIGHT = 2;

    public static final String SOURCE_PANORAMA = "panorama";
    public static final String SOURCE_BLIND = "blind";
    public static final String PREF_SOURCE = "camera_source";

    private static final String URL_LEFT = "rtsp://172.16.6.26:8888/lt";
    private static final String URL_RIGHT = "rtsp://172.16.6.26:8888/rt";

    // DVR 1007 源：1280×720，底部约 10% 是时间/车速/档位等 OSD。
    private static final int DVR_SRC_W = 1280, DVR_SRC_H = 720;
    private static final float DVR_CONTENT_RATIO = 0.90f;

    private static final float HIDDEN_ALPHA = 0.004f;
    private static final int HIDDEN_W = 64, HIDDEN_H = 36;
    private static final int MIN_W = 480, MAX_W = 2400;
    /** 转码输出最大宽度：1080p 输入降到 960×540，显示/HUD 都够用且 CPU 省 4 倍。 */
    private static final int MAX_OUT_W = 960;

    /** carapp 的默认布局。 */
    private static final int DEF_X = 470, DEF_Y = 745, DEF_W = 960, DEF_H = 540;

    private class Side {
        final int idx;
        FrameLayout root;
        volatile CameraView view;
        TextView closeBtn, resizeBtn;
        WindowManager.LayoutParams lp;
        volatile Q07RtspPlayer player;
        volatile boolean added;
        volatile boolean visible;
        volatile long renderedFrames;
        volatile long lastStartAt;
        volatile boolean starting;
        volatile boolean pendingShow;
        /** 正在给 HUD 推流/抓帧：即使窗口隐藏也要转换出新帧。 */
        volatile boolean captureActive;
        String mirror = "h";

        // ImageReader 输出（后台解码线程使用）
        final Object outputLock = new Object();
        volatile ImageReader reader;
        volatile HandlerThread frameThread;
        volatile Handler frameHandler;
        volatile int outW, outH;
        final Object processLock = new Object();  // 帧处理与关闭输出互斥，避免 close 时缓冲被卸载
        final Object frameLock = new Object();
        Bitmap frontBitmap;   // 已发布给显示/抓帧的最新帧
        Bitmap backBitmap;    // 解码线程正在写入的缓冲
        volatile Bitmap dvrSrcBitmap;  // DVR RGBA 原始帧
        volatile byte[] dvrRowBuf;
        volatile ByteBuffer dvrPackedBuf;
        volatile long lastFrameAt;     // DVR 收到帧的时间
        final Rect dvrSrcRect = new Rect();
        final Rect dvrDstRect = new Rect();
        final Paint dvrPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        final int[] bumpPixel = new int[1];
        final Paint capturePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        final Rect captureDst = new Rect();

        Side(int idx) { this.idx = idx; }
    }

    /** 把解码后的 RGBA Bitmap 画到悬浮窗，镜像在 Canvas 上做。 */
    private final class CameraView extends View {
        final Side side;
        final Rect dst = new Rect();

        CameraView(Context c, Side side) {
            super(c);
            this.side = side;
            setBackgroundColor(0xFF000000);
        }

        @Override protected void onDraw(Canvas canvas) {
            Side s = side;
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            String mode = s.mirror == null ? "h" : s.mirror;
            boolean hz = mode.contains("h");
            boolean vt = mode.contains("v");
            synchronized (s.frameLock) {
                Bitmap b = s.frontBitmap;
                if (b == null) return;
                dst.set(0, 0, w, h);
                canvas.save();
                if (hz || vt) canvas.scale(hz ? -1f : 1f, vt ? -1f : 1f, w / 2f, h / 2f);
                canvas.drawBitmap(b, null, dst, null);
                canvas.restore();
            }
        }
    }

    private final Context ctx;
    private final WindowManager wm;
    private final SharedPreferences sp;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final int screenW, screenH;

    private final Side left = new Side(SIDE_LEFT);
    private final Side right = new Side(SIDE_RIGHT);

    private int camW, camH, camX, camY;
    private volatile int preconnectMask = SIDE_RIGHT;
    private volatile boolean dismissed;
    private boolean healthScheduled;

    private volatile String source;
    private DvrStreamClient dvrClient;
    private ExecutorService dvrExecutor;
    private volatile int dvrToken;
    private volatile int dvrActiveSide;
    private volatile int dvrOwnerSide;
    private volatile boolean dvrStarting;
    private volatile boolean dvrReady;
    private volatile long dvrStartAt;
    private volatile long dvrTotalFrames;
    private volatile int lastShownSide;

    public CameraOverlay(Context ctx, SharedPreferences sp) {
        this.ctx = ctx;
        this.sp = sp;
        String src = sp.getString(PREF_SOURCE, SOURCE_PANORAMA);
        this.source = SOURCE_BLIND.equals(src) ? SOURCE_BLIND : SOURCE_PANORAMA;
        this.wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        try {
            wm.getDefaultDisplay().getRealMetrics(dm);
        } catch (Throwable t) {
            dm = ctx.getResources().getDisplayMetrics();
        }
        screenW = Math.max(dm.widthPixels, 1280);
        screenH = Math.max(dm.heightPixels, 720);

        reloadLayout();
        left.mirror = sp.getString("mirror_left", "h");
        right.mirror = sp.getString("mirror_right", "h");
        Log.i(TAG, "camera " + camW + "x" + camH + " at " + camX + "," + camY
                + " mirror L=" + left.mirror + " R=" + right.mirror
                + " source=" + this.source);
    }

    private boolean isPanorama() {
        return SOURCE_PANORAMA.equals(source);
    }

    public String getSource() {
        return source;
    }

    /** 切换补盲来源：停止旧来源、移除两侧窗口，由调用方随后重新 preconnect。 */
    public void setSource(final String src) {
        final String norm = SOURCE_BLIND.equals(src) ? SOURCE_BLIND : SOURCE_PANORAMA;
        h.post(() -> {
            if (norm.equals(source)) return;
            Log.i(TAG, "camera source " + source + " -> " + norm);
            source = norm;
            stopDvr(true);
            removeWindow(left);
            removeWindow(right);
        });
    }

    public void reloadLayout() {
        camW = sp.getInt("camW", DEF_W);
        if (camW < MIN_W || camW > MAX_W) camW = DEF_W;
        camH = camW * 9 / 16;
        camX = sp.getInt("camX", DEF_X);
        camY = sp.getInt("camY", DEF_Y);
        clampPos();
    }

    private int dp(float v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }

    private void clampPos() {
        if (camX < 0) camX = 0;
        if (camY < 0) camY = 0;
        int maxX = Math.max(0, screenW - camW);
        int maxY = Math.max(0, screenH - camH);
        if (camX > maxX) camX = maxX;
        if (camY > maxY) camY = maxY;
    }

    private Side side(int s) { return s == SIDE_LEFT ? left : right; }

    private String urlOf(int s) { return s == SIDE_LEFT ? URL_LEFT : URL_RIGHT; }

    // ---------------------------------------------------------------- 镜像

    private void applyMirror(Side s) {
        final CameraView v = s.view;
        if (v != null) v.invalidate();
    }

    public void setMirrorModes(final String leftMode, final String rightMode) {
        h.post(() -> {
            left.mirror = leftMode;
            right.mirror = rightMode;
            sp.edit().putString("mirror_left", leftMode)
                    .putString("mirror_right", rightMode).apply();
            applyMirror(left);
            applyMirror(right);
            Log.i(TAG, "mirror modes L=" + leftMode + " R=" + rightMode);
        });
    }

    // ---------------------------------------------------------------- 建窗口

    private void ensure(final Side s) {
        if (s.root != null) return;
        s.root = new FrameLayout(ctx);
        s.root.setBackgroundColor(0xFF000000);

        final CameraView view = new CameraView(ctx, s);
        s.view = view;
        s.root.addView(view, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        view.setOnTouchListener(new View.OnTouchListener() {
            float lastX, lastY;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        lastX = e.getRawX();
                        lastY = e.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        if (s.lp == null) return true;
                        s.lp.x += (int) (e.getRawX() - lastX);
                        s.lp.y += (int) (e.getRawY() - lastY);
                        lastX = e.getRawX();
                        lastY = e.getRawY();
                        int maxX = Math.max(0, screenW - s.lp.width);
                        int maxY = Math.max(0, screenH - s.lp.height);
                        if (s.lp.x < 0) s.lp.x = 0;
                        if (s.lp.y < 0) s.lp.y = 0;
                        if (s.lp.x > maxX) s.lp.x = maxX;
                        if (s.lp.y > maxY) s.lp.y = maxY;
                        try { wm.updateViewLayout(s.root, s.lp); } catch (Throwable ignored) {}
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        if (s.lp != null) {
                            camX = s.lp.x;
                            camY = s.lp.y;
                            sp.edit().putInt("camX", camX).putInt("camY", camY).apply();
                        }
                        return true;
                }
                return false;
            }
        });

        s.closeBtn = new TextView(ctx);
        s.closeBtn.setText("✕");
        s.closeBtn.setTextSize(20);
        s.closeBtn.setTextColor(Color.WHITE);
        s.closeBtn.setTypeface(Typeface.DEFAULT_BOLD);
        s.closeBtn.setGravity(Gravity.CENTER);
        s.closeBtn.setBackgroundColor(0x99000000);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(dp(48), dp(48));
        clp.gravity = Gravity.TOP | Gravity.END;
        clp.topMargin = dp(8);
        clp.rightMargin = dp(8);
        s.closeBtn.setLayoutParams(clp);
        s.closeBtn.setOnClickListener(v -> dismiss(s.idx));
        s.closeBtn.setVisibility(View.GONE);
        s.root.addView(s.closeBtn);

        s.resizeBtn = new TextView(ctx);
        s.resizeBtn.setText("◢");
        s.resizeBtn.setTextSize(20);
        s.resizeBtn.setTextColor(Color.WHITE);
        s.resizeBtn.setGravity(Gravity.CENTER);
        s.resizeBtn.setBackgroundColor(0x99000000);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(dp(48), dp(48));
        hlp.gravity = Gravity.BOTTOM | Gravity.END;
        s.resizeBtn.setLayoutParams(hlp);
        s.resizeBtn.setOnTouchListener(new View.OnTouchListener() {
            float lastX;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        lastX = e.getRawX();
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        if (s.lp == null) return true;
                        int w = s.lp.width + (int) (e.getRawX() - lastX);
                        lastX = e.getRawX();
                        if (w < MIN_W) w = MIN_W;
                        if (w > MAX_W) w = MAX_W;
                        if (s.lp.x + w > screenW) w = screenW - s.lp.x;
                        s.lp.width = w;
                        s.lp.height = w * 9 / 16;
                        try { wm.updateViewLayout(s.root, s.lp); } catch (Throwable ignored) {}
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        if (s.lp != null) {
                            camW = s.lp.width;
                            camH = s.lp.height;
                            sp.edit().putInt("camW", camW).apply();
                        }
                        return true;
                }
                return false;
            }
        });
        s.resizeBtn.setVisibility(View.GONE);
        s.root.addView(s.resizeBtn);
    }

    private void addWindow(Side s) {
        if (s.added) return;
        ensure(s);
        try {
            s.lp = new WindowManager.LayoutParams(
                    HIDDEN_W, HIDDEN_H,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.OPAQUE);
            s.lp.gravity = Gravity.TOP | Gravity.LEFT;
            s.lp.x = camX;
            s.lp.y = camY;
            s.lp.alpha = HIDDEN_ALPHA;
            wm.addView(s.root, s.lp);
            s.added = true;
            ensureHealthCheck();
            Log.i(TAG, "camera window added side=" + s.idx);
        } catch (Throwable t) {
            Log.e(TAG, "addWindow side=" + s.idx, t);
        }
    }

    private void removeWindow(Side s) {
        final Q07RtspPlayer oldPlayer = s.player;
        s.player = null;
        if (dvrActiveSide == s.idx || dvrOwnerSide == s.idx) {
            stopDvr(true);
        }
        s.added = false;
        s.visible = false;
        s.renderedFrames = 0;
        s.lastStartAt = 0;
        s.starting = false;
        s.pendingShow = false;
        s.captureActive = false;
        // 先失活并关闭 ImageReader（不停顿主线程：只置空+close，帧线程自行退出）
        closeOutput(s);
        new Thread(() -> {
            try { if (oldPlayer != null) oldPlayer.stop(); } catch (Throwable ignored) {}
        }, "q07-cam-stop").start();
        try {
            if (s.root != null) wm.removeView(s.root);
        } catch (Throwable ignored) {}
        s.root = null;
        s.view = null;
        s.closeBtn = null;
        s.resizeBtn = null;
        s.lp = null;
    }

    // ---------------------------------------------------------------- ImageReader 输出

    private void closeOutput(Side s) {
        ImageReader r;
        HandlerThread ht;
        synchronized (s.outputLock) {
            r = s.reader;
            s.reader = null;
            ht = s.frameThread;
            s.frameThread = null;
            s.frameHandler = null;
        }
        if (r != null) {
            try { r.setOnImageAvailableListener(null, null); } catch (Throwable ignored) {}
        }
        if (ht != null) {
            try { ht.quitSafely(); } catch (Throwable ignored) {}
        }
        // 等当前正在处理的帧（尤其 copyPixelsFromBuffer）退出后再 close ImageReader，
        // 否则底层 GraphicBuffer 会被提前 unmap，帧线程访问直接 SIGSEGV。
        synchronized (s.processLock) {
            if (r != null) {
                try { r.close(); } catch (Throwable ignored) {}
            }
            synchronized (s.frameLock) {
                s.frontBitmap = null;
                s.backBitmap = null;
                s.dvrSrcBitmap = null;
            }
            s.dvrRowBuf = null;
            s.dvrPackedBuf = null;
            s.lastFrameAt = 0;
        }
    }

    private static void closeResources(ImageReader r, HandlerThread ht) {
        if (r != null) {
            try { r.setOnImageAvailableListener(null, null); } catch (Throwable ignored) {}
            try { r.close(); } catch (Throwable ignored) {}
        }
        if (ht != null) {
            try { ht.quitSafely(); } catch (Throwable ignored) {}
        }
    }

    /** Q07RtspPlayer 解析到 SPS 后回调：创建 ImageReader 作为解码输出。 */
    private Surface openOutput(Side s, int decW, int decH) {
        closeOutput(s);
        if (!s.added) return null;
        int outW = decW, outH = decH;
        if (decW > MAX_OUT_W) {
            outW = MAX_OUT_W;
            outH = Math.max(2, Math.round(decH * (float) MAX_OUT_W / decW));
        }
        Bitmap front, back;
        HandlerThread ht;
        ImageReader reader;
        try {
            front = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
            back = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
            ht = new HandlerThread("q07-cam-frame-" + s.idx);
            ht.start();
            Handler fh = new Handler(ht.getLooper());
            reader = ImageReader.newInstance(decW, decH, ImageFormat.YUV_420_888, 2);
            final int fw = outW, fhgt = outH;
            reader.setOnImageAvailableListener(r -> onImageAvailable(s, r), fh);
            synchronized (s.outputLock) {
                if (!s.added) {
                    closeResources(reader, ht);
                    return null;
                }
                synchronized (s.frameLock) {
                    s.outW = fw;
                    s.outH = fhgt;
                    s.frontBitmap = front;
                    s.backBitmap = back;
                    s.renderedFrames = 0;
                }
                s.reader = reader;
                s.frameThread = ht;
                s.frameHandler = fh;
            }
            Log.i(TAG, "camera output side=" + s.idx + " decode=" + decW + "x" + decH
                    + " convert=" + outW + "x" + outH + " yuv=" + CameraYuv.load());
            return reader.getSurface();
        } catch (Throwable t) {
            Log.e(TAG, "openOutput side=" + s.idx + ": " + t);
            return null;
        }
    }

    private void onImageAvailable(Side s, ImageReader reader) {
        synchronized (s.processLock) {
            handleImageAvailable(s, reader);
        }
    }

    private void handleImageAvailable(Side s, ImageReader reader) {
        if (s.reader != reader) return;
        Image img = null;
        try {
            img = reader.acquireLatestImage();
        } catch (Throwable t) {
            return;
        }
        if (img == null) return;
        try {
            if (s.reader != reader || !s.added) return;
            if (!needRender(s)) return;
            Image.Plane[] planes = img.getPlanes();
            if (planes == null || planes.length < 3) return;
            Image.Plane yp = planes[0], up = planes[1], vp = planes[2];
            ByteBuffer yb = yp.getBuffer(), ub = up.getBuffer(), vb = vp.getBuffer();
            int w = img.getWidth(), hh = img.getHeight();
            Bitmap back;
            synchronized (s.frameLock) {
                back = s.backBitmap;
                if (back == null) return;
            }
            if (!CameraYuv.convert(back,
                    yb, yp.getRowStride(), yp.getPixelStride(),
                    ub, up.getRowStride(), up.getPixelStride(),
                    vb, vp.getRowStride(), vp.getPixelStride(),
                    w, hh)) {
                return;
            }
            // AndroidBitmap lock/unlock 后 HWUI 纹理缓存需要 generationId 变化才会重传；
            // 用 setPixels 回写一个像素触发 notifyPixelsChanged，避免悬浮窗显示旧帧。
            try {
                int[] one = s.bumpPixel;
                one[0] = back.getPixel(0, 0);
                back.setPixels(one, 0, 1, 0, 0, 1, 1);
            } catch (Throwable ignored) {}
            synchronized (s.frameLock) {
                if (s.reader != reader || s.backBitmap == null) return;
                Bitmap oldFront = s.frontBitmap;
                s.frontBitmap = back;
                s.backBitmap = oldFront;
                s.renderedFrames++;
            }
            if (s.pendingShow || s.visible) {
                final CameraView v = s.view;
                if (v != null) {
                    h.post(() -> {
                        if (s.pendingShow) {
                            applyShown(s);
                        } else if (s.visible && s.view == v) {
                            v.invalidate();
                        }
                    });
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "onImage side=" + s.idx + ": " + t);
        } finally {
            try { img.close(); } catch (Throwable ignored) {}
        }
    }

    // ---------------------------------------------------------------- DVR 1007 输出

    /** 创建 RGBA ImageReader 作为 DVR 1007 预览输出。 */
    private Surface openDvrOutput(Side s) {
        closeOutput(s);
        if (!s.added || !isPanorama()) return null;
        int srcW = DVR_SRC_W, srcH = DVR_SRC_H;
        int cropH = Math.max(2, Math.round(srcH * DVR_CONTENT_RATIO));
        int outW = Math.min(MAX_OUT_W, srcW);
        int outH = Math.max(2, Math.round(cropH * (float) outW / srcW));
        Bitmap front, back, src;
        HandlerThread ht;
        ImageReader reader;
        try {
            front = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
            back = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
            src = Bitmap.createBitmap(srcW, srcH, Bitmap.Config.ARGB_8888);
            ht = new HandlerThread("q07-dvr-frame-" + s.idx);
            ht.start();
            Handler fh = new Handler(ht.getLooper());
            reader = ImageReader.newInstance(srcW, srcH, PixelFormat.RGBA_8888, 2);
            final int fw = outW, fhgt = outH;
            reader.setOnImageAvailableListener(r -> onDvrImageAvailable(s, r), fh);
            synchronized (s.outputLock) {
                if (!s.added || !isPanorama()) {
                    closeResources(reader, ht);
                    return null;
                }
                synchronized (s.frameLock) {
                    s.outW = fw;
                    s.outH = fhgt;
                    s.frontBitmap = front;
                    s.backBitmap = back;
                    s.dvrSrcBitmap = src;
                    s.renderedFrames = 0;
                    s.lastFrameAt = 0;
                }
                s.reader = reader;
                s.frameThread = ht;
                s.frameHandler = fh;
            }
            Log.i(TAG, "camera dvr output side=" + s.idx + " src=" + srcW + "x" + srcH
                    + " out=" + outW + "x" + outH + " cropH=" + cropH);
            return reader.getSurface();
        } catch (Throwable t) {
            Log.e(TAG, "openDvrOutput side=" + s.idx + ": " + t);
            return null;
        }
    }

    private void onDvrImageAvailable(Side s, ImageReader reader) {
        synchronized (s.processLock) {
            handleDvrImageAvailable(s, reader);
        }
    }

    private void handleDvrImageAvailable(Side s, ImageReader reader) {
        if (s.reader != reader) return;
        Image img;
        try {
            img = reader.acquireLatestImage();
        } catch (Throwable t) {
            return;
        }
        if (img == null) return;
        try {
            long now = System.currentTimeMillis();
            s.lastFrameAt = now;
            if (s.reader != reader || !s.added) return;
            // 隐藏预连时也要把帧取走，避免 producer 被 BufferQueue 阻塞。
            if (!needRender(s)) return;
            Image.Plane[] planes = img.getPlanes();
            if (planes == null || planes.length < 1) return;
            Image.Plane p = planes[0];
            ByteBuffer buf = p.getBuffer();
            int iw = img.getWidth(), ih = img.getHeight();
            int rowStride = p.getRowStride();
            int pixelStride = p.getPixelStride();
            if (pixelStride != 4) {
                Log.w(TAG, "dvr unexpected pixelStride=" + pixelStride);
                return;
            }
            Bitmap src;
            synchronized (s.frameLock) {
                src = s.dvrSrcBitmap;
                if (src == null || s.reader != reader) return;
                if (src.getWidth() != iw || src.getHeight() != ih) {
                    src = Bitmap.createBitmap(iw, ih, Bitmap.Config.ARGB_8888);
                    s.dvrSrcBitmap = src;
                }
            }
            int rowBytes = iw * 4;
            if (rowStride == rowBytes) {
                buf.rewind();
                src.copyPixelsFromBuffer(buf);
            } else {
                byte[] row = s.dvrRowBuf;
                if (row == null || row.length < rowBytes) {
                    row = new byte[rowBytes];
                    s.dvrRowBuf = row;
                }
                ByteBuffer packed = s.dvrPackedBuf;
                int need = rowBytes * ih;
                if (packed == null || packed.capacity() < need) {
                    packed = ByteBuffer.allocateDirect(need);
                    s.dvrPackedBuf = packed;
                }
                packed.clear();
                for (int y = 0; y < ih; y++) {
                    buf.position(y * rowStride);
                    buf.get(row, 0, rowBytes);
                    packed.put(row, 0, rowBytes);
                }
                packed.position(0);
                packed.limit(need);
                src.copyPixelsFromBuffer(packed);
            }
            int cropH = Math.max(2, Math.min(ih, Math.round(ih * DVR_CONTENT_RATIO)));
            Bitmap back;
            int outW, outH;
            synchronized (s.frameLock) {
                if (s.reader != reader) return;
                back = s.backBitmap;
                if (back == null) return;
                outW = s.outW;
                outH = s.outH;
            }
            s.dvrSrcRect.set(0, 0, iw, cropH);
            s.dvrDstRect.set(0, 0, outW, outH);
            Canvas canvas = new Canvas(back);
            canvas.drawBitmap(src, s.dvrSrcRect, s.dvrDstRect, s.dvrPaint);
            // 触发 Bitmap generationId 变化，避免 HWUI 纹理缓存不更新。
            try {
                int[] one = s.bumpPixel;
                one[0] = back.getPixel(0, 0);
                back.setPixels(one, 0, 1, 0, 0, 1, 1);
            } catch (Throwable ignored) {}
            synchronized (s.frameLock) {
                if (s.reader != reader || s.backBitmap == null) return;
                Bitmap oldFront = s.frontBitmap;
                s.frontBitmap = back;
                s.backBitmap = oldFront;
                s.renderedFrames++;
            }
            dvrTotalFrames++;
            if (s.pendingShow || s.visible) {
                final CameraView v = s.view;
                if (v != null) {
                    h.post(() -> {
                        if (s.pendingShow) {
                            applyShown(s);
                        } else if (s.visible && s.view == v) {
                            v.invalidate();
                        }
                    });
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "onDvrImage side=" + s.idx + ": " + t);
        } finally {
            try { img.close(); } catch (Throwable ignored) {}
        }
    }

    private void runDvr(Runnable r) {
        synchronized (this) {
            if (dvrExecutor == null) {
                dvrExecutor = Executors.newSingleThreadExecutor(t -> {
                    Thread th = new Thread(t, "q07-dvr-ctl");
                    th.setDaemon(true);
                    return th;
                });
            }
            dvrExecutor.execute(r);
        }
    }

    private DvrStreamClient dvrClient() {
        synchronized (this) {
            if (dvrClient == null) dvrClient = new DvrStreamClient();
            return dvrClient;
        }
    }

    private void stopDvr(boolean sendStop) {
        dvrToken++;
        int owner = dvrOwnerSide;
        dvrActiveSide = 0;
        dvrOwnerSide = 0;
        dvrStarting = false;
        dvrReady = false;
        if (owner != 0) {
            Side old = side(owner);
            closeOutput(old);
            old.renderedFrames = 0;
        }
        if (sendStop) {
            final DvrStreamClient client;
            synchronized (this) { client = dvrClient; }
            if (client != null) {
                runDvr(() -> {
                    try { client.stopPreview(); } catch (Throwable ignored) {}
                });
            }
        }
    }

    private void startDvrSession(final Side s) {
        stopDvr(true);
        final int token = dvrToken;
        dvrActiveSide = s.idx;
        dvrOwnerSide = s.idx;
        dvrStarting = true;
        dvrReady = false;
        dvrStartAt = System.currentTimeMillis();
        s.renderedFrames = 0;
        s.lastFrameAt = 0;
        Log.i(TAG, "camera dvr start side=" + s.idx + " token=" + token);
        runDvr(() -> {
            try {
                if (token != dvrToken || !s.added || !isPanorama()) return;
                DvrStreamClient client = dvrClient();
                Surface surface = openDvrOutput(s);
                if (surface == null) {
                    h.post(() -> failDvr(token, s, "output null"));
                    return;
                }
                if (token != dvrToken || !s.added || !isPanorama()) {
                    closeOutput(s);
                    return;
                }
                int camType = s.idx == SIDE_LEFT
                        ? DvrStreamClient.CAMERA_LEFT : DvrStreamClient.CAMERA_RIGHT;
                boolean ok = client.openPreview(surface, camType);
                if (!ok) {
                    try { client.stopPreview(); } catch (Throwable ignored) {}
                    closeOutput(s);
                    h.post(() -> failDvr(token, s, "open failed"));
                    return;
                }
                h.post(() -> {
                    if (token != dvrToken) return;
                    dvrStarting = false;
                    dvrReady = true;
                    dvrStartAt = System.currentTimeMillis();
                    s.lastFrameAt = dvrStartAt;
                    Log.i(TAG, "camera dvr opened side=" + s.idx + " cam=" + camType);
                });
            } catch (Throwable t) {
                Log.e(TAG, "startDvr side=" + s.idx, t);
                try { closeOutput(s); } catch (Throwable ignored) {}
                h.post(() -> failDvr(token, s, String.valueOf(t)));
            }
        });
    }

    private void failDvr(int token, Side s, String why) {
        if (token != dvrToken) return;
        dvrStarting = false;
        dvrReady = false;
        Log.w(TAG, "camera dvr failed side=" + s.idx + " reason=" + why);
    }

    private void ensureDvrSide(Side s) {
        if (!s.added) return;
        if (dvrActiveSide == s.idx) {
            if (dvrStarting) return;
            if (dvrReady && s.reader != null) return;
            startDvrSession(s);
            return;
        }
        startDvrSession(s);
    }

    // ---------------------------------------------------------------- 播放器

    private void startPlayer(final Side s) {
        startPlayer(s, false);
    }

    private void startPlayer(final Side s, boolean force) {
        if (!s.added) return;
        if (s.starting) return;
        if (!force && s.player != null) return;
        s.starting = true;
        s.lastStartAt = System.currentTimeMillis();
        final Q07RtspPlayer old = s.player;
        if (old != null) s.player = null;
        new Thread(() -> {
            try {
                if (old != null) {
                    try { old.stop(); } catch (Throwable ignored) {}
                }
                if (!s.added) return;
                Q07RtspPlayer p = new Q07RtspPlayer(ctx, urlOf(s.idx));
                s.player = p;
                // 隐藏预连不渲染：releaseOutputBuffer(idx,false) 丢输出，不解到 ImageReader，
                // 省掉转换/绘制；打灯或抓帧时切 true，下一帧（~33ms）就出图。
                p.setRender(needRender(s));
                p.start((w, hh) -> openOutput(s, w, hh));
                if (!p.isPlaying() || s.player != p || !s.added) {
                    Log.w(TAG, "camera start failed side=" + s.idx);
                    try { p.stop(); } catch (Throwable ignored) {}
                    if (s.player == p) s.player = null;
                    closeOutput(s);
                } else {
                    Log.i(TAG, "camera start side=" + s.idx);
                }
            } catch (Throwable t) {
                Log.e(TAG, "startPlayer side=" + s.idx, t);
                if (s.player != null && !s.player.isPlaying()) s.player = null;
            } finally {
                s.starting = false;
            }
        }, "q07-cam-start").start();
    }

    private void ensureHealthCheck() {
        if (healthScheduled) return;
        healthScheduled = true;
        h.postDelayed(this::healthTick, 1000L);
    }

    private void healthTick() {
        healthScheduled = false;
        try {
            long now = System.currentTimeMillis();
            checkSideHealth(left, now);
            checkSideHealth(right, now);
            if (left.added || right.added) {
                healthScheduled = true;
                h.postDelayed(this::healthTick, 1000L);
            }
        } catch (Throwable t) {
            Log.w(TAG, "healthTick: " + t);
        }
    }

    private void checkSideHealth(Side s, long now) {
        if (!s.added) return;
        if (isPanorama()) {
            if (dvrActiveSide != s.idx) return;
            if (dvrStarting) {
                if (now - dvrStartAt > 10000) {
                    Log.w(TAG, "camera dvr start timeout side=" + s.idx + " -> retry");
                    dvrStarting = false;
                    startDvrSession(s);
                }
                return;
            }
            if (!dvrReady || s.reader == null) {
                if (now - dvrStartAt > 1500) {
                    Log.i(TAG, "camera dvr retry start side=" + s.idx);
                    startDvrSession(s);
                }
                return;
            }
            long lf = s.lastFrameAt;
            long silent = lf > 0 ? now - lf : now - dvrStartAt;
            if (silent > 8000 && now - dvrStartAt > 4000) {
                Log.w(TAG, "camera dvr stale side=" + s.idx + " silentMs=" + silent + " -> restart");
                startDvrSession(s);
            }
            return;
        }
        if (s.starting) return;
        if (s.player == null) {
            if (now - s.lastStartAt > 1200) {
                Log.i(TAG, "camera retry start side=" + s.idx);
                startPlayer(s, true);
            }
            return;
        }
        Q07RtspPlayer p = s.player;
        if (!p.isPlaying()) {
            if (now - s.lastStartAt > 2000) {
                Log.w(TAG, "camera player stopped side=" + s.idx + " -> restart");
                startPlayer(s, true);
            }
            return;
        }
        long lr = p.lastRecv();
        long silent = lr > 0 ? now - lr : now - s.lastStartAt;
        if (silent > 8000 && now - s.lastStartAt > 4000) {
            Log.w(TAG, "camera stream stale side=" + s.idx + " silentMs=" + silent + " -> restart");
            startPlayer(s, true);
        }
    }

    // ---------------------------------------------------------------- 显示 / 隐藏

    private boolean needRender(Side s) {
        return s.visible || s.pendingShow || s.captureActive;
    }

    private void syncRender(Side s) {
        Q07RtspPlayer p = s.player;
        if (p != null) {
            try { p.setRender(needRender(s)); } catch (Throwable ignored) {}
        }
    }

    private void applyHidden(Side s) {
        if (s.lp == null || s.root == null) return;
        s.visible = false;
        s.pendingShow = false;
        s.renderedFrames = 0;
        try {
            s.lp.width = HIDDEN_W;
            s.lp.height = HIDDEN_H;
            s.lp.x = camX;
            s.lp.y = camY;
            s.lp.alpha = HIDDEN_ALPHA;
            s.lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            if (s.closeBtn != null) s.closeBtn.setVisibility(View.GONE);
            if (s.resizeBtn != null) s.resizeBtn.setVisibility(View.GONE);
            if (s.added) wm.updateViewLayout(s.root, s.lp);
        } catch (Throwable t) {
            Log.e(TAG, "applyHidden side=" + s.idx, t);
        }
        syncRender(s);
    }

    /** 准备显示：先以全尺寸+极低 alpha 隐藏着等第一帧，保证显形时就是全分辨率画面。 */
    private void prepareFullHidden(Side s) {
        if (s.lp == null || s.root == null) return;
        s.visible = false;
        s.pendingShow = false;
        s.renderedFrames = 0;
        try {
            s.lp.width = camW;
            s.lp.height = camH;
            s.lp.x = camX;
            s.lp.y = camY;
            s.lp.alpha = HIDDEN_ALPHA;
            s.lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            if (s.closeBtn != null) s.closeBtn.setVisibility(View.GONE);
            if (s.resizeBtn != null) s.resizeBtn.setVisibility(View.GONE);
            if (s.added) wm.updateViewLayout(s.root, s.lp);
        } catch (Throwable t) {
            Log.e(TAG, "prepareFullHidden side=" + s.idx, t);
        }
    }

    private void applyShown(Side s) {
        if (s.lp == null || s.root == null) return;
        clampPos();
        s.visible = true;
        s.pendingShow = false;
        try {
            s.lp.width = camW;
            s.lp.height = camH;
            s.lp.x = camX;
            s.lp.y = camY;
            s.lp.alpha = 1f;
            s.lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            if (s.closeBtn != null) s.closeBtn.setVisibility(View.VISIBLE);
            if (s.resizeBtn != null) s.resizeBtn.setVisibility(View.VISIBLE);
            if (s.added) wm.updateViewLayout(s.root, s.lp);
            applyMirror(s);
            Log.i(TAG, "camera shown side=" + s.idx + " " + camW + "x" + camH
                    + " at " + camX + "," + camY);
        } catch (Throwable t) {
            Log.e(TAG, "applyShown side=" + s.idx, t);
        }
        syncRender(s);
    }

    private void ensureSideStart(Side s) {
        addWindow(s);
        if (isPanorama()) {
            ensureDvrSide(s);
            return;
        }
        Q07RtspPlayer p = s.player;
        boolean dead = p == null || !p.isPlaying();
        boolean stale = false;
        if (p != null && p.isPlaying()) {
            long lr = p.lastRecv();
            if (lr > 0 && System.currentTimeMillis() - lr > 4000) stale = true;
        }
        if (dead || stale) {
            if (s.renderedFrames > 0 && p != null) {
                s.renderedFrames = 0;
            }
            startPlayer(s, true);
        }
    }

    private int pickDvrPreconnectSide(int mask) {
        if ((mask & SIDE_LEFT) == 0 && (mask & SIDE_RIGHT) == 0) return 0;
        if ((mask & SIDE_LEFT) != 0 && (mask & SIDE_RIGHT) != 0) {
            return lastShownSide == SIDE_RIGHT ? SIDE_RIGHT : SIDE_LEFT;
        }
        return (mask & SIDE_LEFT) != 0 ? SIDE_LEFT : SIDE_RIGHT;
    }

    /** 预连 mask：SIDE_LEFT|SIDE_RIGHT。任何线程可调用。 */
    public void preconnect(final int mask) {
        preconnectMask = mask;
        h.post(() -> {
            if (isPanorama()) {
                if ((mask & SIDE_LEFT) != 0) {
                    addWindow(left);
                    if (!left.visible) applyHidden(left);
                } else if (left.added) {
                    removeWindow(left);
                }
                if ((mask & SIDE_RIGHT) != 0) {
                    addWindow(right);
                    if (!right.visible) applyHidden(right);
                } else if (right.added) {
                    removeWindow(right);
                }
                int active = 0;
                if (left.visible || left.captureActive) active = SIDE_LEFT;
                else if (right.visible || right.captureActive) active = SIDE_RIGHT;
                if (active != 0) {
                    if ((mask & active) != 0) ensureDvrSide(side(active));
                    else stopDvr(true);
                } else {
                    int pre = pickDvrPreconnectSide(mask);
                    if (pre != 0) ensureDvrSide(side(pre));
                    else stopDvr(true);
                }
            } else {
                if (dvrActiveSide != 0 || dvrOwnerSide != 0) stopDvr(true);
                if ((mask & SIDE_LEFT) != 0) ensureSideStart(left); else if (left.added) removeWindow(left);
                if ((mask & SIDE_RIGHT) != 0) ensureSideStart(right); else if (right.added) removeWindow(right);
                if ((mask & SIDE_LEFT) != 0 && !left.visible) applyHidden(left);
                if ((mask & SIDE_RIGHT) != 0 && !right.visible) applyHidden(right);
            }
            Log.i(TAG, "preconnect mask=" + mask + " source=" + source);
        });
    }

    /** 显示某一侧（会隐藏另一侧）。任何线程可调用。 */
    public void show(final int side) {
        h.post(() -> showUi(side));
    }

    private void showUi(int side) {
        if (side == 0) { hideUi(); return; }
        dismissed = false;
        Side s = side(side);
        Side o = side(side == SIDE_LEFT ? SIDE_RIGHT : SIDE_LEFT);
        lastShownSide = side;
        ensureSideStart(s);
        if (o.added) applyHidden(o);
        if (s.pendingShow) return;   // 已在等首帧
        if (isPanorama()) {
            if (!dvrReady || s.reader == null) s.renderedFrames = 0;
        } else if (s.player == null || !s.player.isPlaying()) {
            s.renderedFrames = 0;
        }
        if (s.visible) {
            applyShown(s);
        } else {
            // 先全尺寸极低 alpha 隐藏，打开解码输出，等后台转出第一帧再显形。
            prepareFullHidden(s);
            s.pendingShow = true;
            syncRender(s);
            Log.i(TAG, "camera waiting first frame side=" + side);
        }
    }

    /** 隐藏两侧（保留预连）。任何线程可调用。 */
    public void hide() {
        h.post(this::hideUi);
    }

    private void hideUi() {
        left.captureActive = false;
        right.captureActive = false;
        if (left.added) applyHidden(left);
        if (right.added) applyHidden(right);
    }

    /** 用户点 ✕：本转向灯周期内不再自动弹出。 */
    public void dismiss(final int side) {
        h.post(() -> {
            dismissed = true;
            Log.i(TAG, "camera dismissed side=" + side);
            hideUi();
        });
    }

    public void clearDismiss() { dismissed = false; }

    public boolean isDismissed() { return dismissed; }

    public long frames() {
        if (isPanorama()) return dvrTotalFrames;
        long a = left.player == null ? -1 : left.player.frames();
        long b = right.player == null ? -1 : right.player.frames();
        return Math.max(a, b);
    }

    public int activeSide() {
        if (left.visible) return SIDE_LEFT;
        if (right.visible) return SIDE_RIGHT;
        return 0;
    }

    // ---------------------------------------------------------------- HUD 抓帧复用

    /** 预热一侧用于 HUD 合成：启动解码并等第一帧转换完成，但不显示窗口。 */
    public void warmCapture(final int sideIdx) {
        h.post(() -> {
            try {
                Side s = side(sideIdx);
                s.captureActive = true;
                ensureSideStart(s);
                if (!s.visible) applyHidden(s);
                syncRender(s);
            } catch (Throwable t) {
                Log.e(TAG, "warmCapture", t);
            }
        });
    }

    /**
     * HUD 推画面开始：标记抓帧并确保解码器/输出就绪。
     * 参数据 w/h 保留只为兼容旧调用，输出分辨率由 ImageReader 路径固定（≤960×540）。
     */
    public void captureBoost(final int sideIdx, final int w, final int hh) {
        h.post(() -> {
            try {
                Side s = side(sideIdx);
                s.captureActive = true;
                ensureSideStart(s);
                if (s.added && !s.visible && !s.pendingShow) applyHidden(s);
                syncRender(s);
                Log.i(TAG, "captureBoost side=" + sideIdx + " (requested " + w + "x" + hh + ")");
            } catch (Throwable t) {
                Log.e(TAG, "captureBoost", t);
            }
        });
    }

    /** HUD 推画面结束：停止为抓帧转换新帧。 */
    public void captureRelease(final int sideIdx) {
        h.post(() -> {
            Side s = side(sideIdx);
            s.captureActive = false;
            if ((preconnectMask & sideIdx) == 0) {
                if (s.added) removeWindow(s);
                Log.i(TAG, "captureRelease side=" + sideIdx + " released");
                return;
            }
            if (s.added && !s.visible) {
                applyHidden(s);
                Log.i(TAG, "captureRelease side=" + sideIdx);
            } else {
                syncRender(s);
            }
        });
    }

    /**
     * 把该侧最新一帧画进调用方复用的 dst Bitmap（纯 CPU 软件绘制，任意线程可调用）。
     * 替代 TextureView.getBitmap()：没有 GPU→CPU 同步回读，也不需要主线程。
     */
    public Bitmap captureFrame(int sideIdx, Bitmap dst) {
        if (dst == null) return null;
        Side s = side(sideIdx);
        synchronized (s.frameLock) {
            Bitmap src = s.frontBitmap;
            if (src == null) return null;
            try {
                Canvas c = new Canvas(dst);
                s.captureDst.set(0, 0, dst.getWidth(), dst.getHeight());
                c.drawBitmap(src, null, s.captureDst, s.capturePaint);
                return dst;
            } catch (Throwable t) {
                Log.w(TAG, "captureFrame side=" + sideIdx + ": " + t);
                return null;
            }
        }
    }

    /** 该侧是否已经转换出至少一帧真实画面。 */
    public boolean hasRenderedFrame(int sideIdx) {
        return side(sideIdx).renderedFrames > 0;
    }

    /** 该侧已转换帧计数，用于抓帧时只在解码器出新帧后取图。 */
    public long renderedFrames(int sideIdx) {
        return side(sideIdx).renderedFrames;
    }

    public void release() {
        h.post(() -> {
            removeWindow(left);
            removeWindow(right);
        });
    }
}
