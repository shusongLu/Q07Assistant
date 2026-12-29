package com.lushu.q07shell;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.lushu.plugin.Q07RtspPlayer;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 车机摄像头查看页。
 *
 * 只使用 Android Camera2 的公开相机列表（实测 Q07 为 0/1/2/3/8/9 共 6 路），
 * 一次只打开一路，避免占用冲突。车内 DMS、WisdomId 等服务占用某一路时，
 * CameraDevice 会直接回调错误，页面显示“被占用/不可用”，不会强行抢占。
 */
public class CameraListActivity extends Activity {

    private static final String TAG = "Q07CameraList";
    private static final int REQ_CAMERA = 4102;
    private static CameraListActivity current;

    private static final int BG = 0xFF111315;
    private static final int CARD = 0xFF1D2023;
    private static final int TEXT = 0xFFE9EEF5;
    private static final int SUB = 0xFFA8B3C2;
    private static final int ACCENT = 0xFF7FB2FF;
    private static final String RTSP_LEFT = "rtsp://172.16.6.26:8888/lt";
    private static final String RTSP_RIGHT = "rtsp://172.16.6.26:8888/rt";

    private CameraManager cameraManager;
    private HandlerThread cameraThread;
    private Handler cameraHandler;

    private TextureView previewView;
    private FrameLayout previewBox;
    private TextView statusView;
    private LinearLayout cameraList;

    private final Map<String, CameraCharacteristics> cameras = new LinkedHashMap<>();

    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private Surface previewSurface;
    private Size previewSize;
    private Q07RtspPlayer rtspPlayer;
    private Surface rtspSurface;
    private SurfaceView rawView;
    private boolean rawReady;
    private boolean rawActive;
    private String rawPath;
    private String rawLabel;
    private ImageView avmRawView;
    private boolean avmRawActive;
    private int avmRawIndex = -1;
    private AvmRawSource avmRawSource;
    private final java.util.concurrent.atomic.AtomicBoolean avmRawUiBusy =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private static final String[] AVM_RAW_NAMES = {"前", "后", "左", "右"};

    private String selectedId;
    private String openingId;
    private String pendingId;
    private String initialId;
    private boolean surfaceReady;
    private boolean resumed;
    private String pendingRtsp;

    static CameraListActivity current() {
        return current;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        current = this;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        try {
            initialId = getIntent() == null ? null : getIntent().getStringExtra("camera");
        } catch (Throwable ignored) {
        }
        buildUi();

        cameraThread = new HandlerThread("Q07Camera");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());
        cameraManager = (CameraManager) getSystemService(CAMERA_SERVICE);

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
        } else {
            loadCameras();
        }
        applyDebugIntent(getIntent(), false);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyDebugIntent(intent, true);
    }

    /** adb DebugReceiver 直达：raw / v4l2 / rtsp / camera */
    private void applyDebugIntent(Intent it, boolean direct) {
        if (it == null) return;
        try {
            if (it.hasExtra("raw")) {
                int idx = parseIndex(it, "raw", -1);
                if (idx >= 0 && idx < AVM_RAW_NAMES.length) {
                    selectAvmRaw(idx, AVM_RAW_NAMES[idx] + "视角（原始鱼眼）");
                }
            } else if (it.hasExtra("v4l2")) {
                String path = it.getStringExtra("v4l2");
                if (path != null) selectV4l2(path, path);
            } else if (it.hasExtra("camera")) {
                String id = it.getStringExtra("camera");
                if (id != null) {
                    if (direct && cameras.containsKey(id)) {
                        selectedId = null;
                        selectCamera(id);
                    } else {
                        initialId = id;
                    }
                }
            } else if (it.hasExtra("rtsp")) {
                String side = it.getStringExtra("rtsp");
                boolean left = side == null || !side.toLowerCase().contains("right");
                if (surfaceReady) selectRtsp(left); else pendingRtsp = left ? "left" : "right";
            }
        } catch (Throwable t) {
            Log.w(TAG, "applyDebugIntent: " + t);
        }
    }

    private static int parseIndex(Intent it, String key, int def) {
        try {
            return it.getIntExtra(key, def);
        } catch (Throwable ignored) {
            try {
                return Integer.parseInt(String.valueOf(it.getStringExtra(key)));
            } catch (Throwable ignored2) {
                return def;
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                && cameras.isEmpty()) {
            loadCameras();
        } else if (selectedId != null && surfaceReady && cameraDevice == null) {
            selectCamera(selectedId);
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        closeCamera();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (current == this) current = null;
        closeCamera();
        if (cameraThread != null) {
            cameraThread.quitSafely();
        }
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_CAMERA) return;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            loadCameras();
        } else {
            setStatus("需要 CAMERA 权限才能查看摄像头");
        }
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(18), dp(14), dp(18), dp(12));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("查看摄像头");
        title.setTextColor(TEXT);
        title.setTextSize(24);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        Button back = new Button(this);
        back.setText("返回");
        back.setContentDescription("dbg:back");
        back.setAllCaps(false);
        back.setTextColor(TEXT);
        back.setTextSize(14);
        back.setBackground(round(0xFF273441));
        back.setOnClickListener(v -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(92), dp(44)));
        root.addView(header);

        LinearLayout previewCard = card();
        TextView previewTitle = new TextView(this);
        previewTitle.setText("实时预览");
        previewTitle.setTextColor(ACCENT);
        previewTitle.setTextSize(15);
        previewTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        previewCard.addView(previewTitle);

        previewBox = new FrameLayout(this);
        previewBox.setBackgroundColor(Color.BLACK);
        previewView = new TextureView(this);
        previewBox.addView(previewView, new FrameLayout.LayoutParams(-1, -1));
        rawView = new SurfaceView(this);
        rawView.setVisibility(View.GONE);
        previewBox.addView(rawView, new FrameLayout.LayoutParams(-1, -1));
        avmRawView = new ImageView(this);
        avmRawView.setVisibility(View.GONE);
        avmRawView.setBackgroundColor(Color.BLACK);
        avmRawView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        previewBox.addView(avmRawView, new FrameLayout.LayoutParams(-1, -1));
        rawView.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder holder) {
                rawReady = true;
                if (rawActive) startRaw();
            }

            @Override
            public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            }

            @Override
            public void surfaceDestroyed(SurfaceHolder holder) {
                rawReady = false;
                try {
                    V4l2Direct.nativeStop();
                } catch (Throwable ignored) {
                }
            }
        });
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int previewH = Math.min(dp(720), (int) (screenH * 0.50f));
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(-1, previewH);
        boxLp.topMargin = dp(8);
        previewCard.addView(previewBox, boxLp);

        statusView = new TextView(this);
        statusView.setText("Camera2 枚举中…");
        statusView.setTextColor(SUB);
        statusView.setTextSize(13);
        statusView.setPadding(0, dp(8), 0, 0);
        previewCard.addView(statusView);
        root.addView(previewCard);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        cameraList = new LinearLayout(this);
        cameraList.setOrientation(LinearLayout.VERTICAL);
        cameraList.setPadding(0, dp(4), 0, dp(20));
        scroll.addView(cameraList);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        setContentView(root);

        previewView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                surfaceReady = true;
                if (pendingRtsp != null) {
                    String side = pendingRtsp;
                    pendingRtsp = null;
                    selectRtsp(!"right".equals(side));
                } else if (pendingId != null) {
                    String id = pendingId;
                    pendingId = null;
                    selectCamera(id);
                } else if (resumed && selectedId != null && cameraDevice == null) {
                    selectCamera(selectedId);
                }
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                surfaceReady = false;
                if (!rawActive && !avmRawActive) {
                    closeCamera();
                }
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture surface) {
            }
        });
    }

    private void loadCameras() {
        if (cameraManager == null) return;
        cameraList.removeAllViews();
        cameras.clear();
        try {
            String[] ids = cameraManager.getCameraIdList();
            for (String id : ids) {
                CameraCharacteristics characteristics = cameraManager.getCameraCharacteristics(id);
                cameras.put(id, characteristics);
            }
            addSection("AVM 原始鱼眼四路（caevscore · 实时）");
            addAvmRawCard(0, "前视角（原始鱼眼）");
            addAvmRawCard(1, "后视角（原始鱼眼）");
            addAvmRawCard(2, "左视角（原始鱼眼）");
            addAvmRawCard(3, "右视角（原始鱼眼）");
            addSection("公开 Camera2（0/1/2/3）");
            for (String id : new String[]{"0", "1", "2", "3"}) {
                CameraCharacteristics c = cameras.get(id);
                if (c != null) addCameraCard(id, c);
            }
            addSection("车内 / DMS（Camera2 8/9）");
            for (String id : new String[]{"8", "9"}) {
                CameraCharacteristics c = cameras.get(id);
                if (c != null) addCameraCard(id, c);
            }
            for (Map.Entry<String, CameraCharacteristics> e : cameras.entrySet()) {
                String id = e.getKey();
                if (!"0".equals(id) && !"1".equals(id) && !"2".equals(id)
                        && !"3".equals(id) && !"8".equals(id) && !"9".equals(id)) {
                    addCameraCard(id, e.getValue());
                }
            }
            addSection("V4L2 直读（原始节点）");
            addV4l2Card("/dev/video1cif", "车内红外 1");
            addV4l2Card("/dev/video2cif", "DMS");
            addV4l2Card("/dev/video6cif", "前向 1920×1080");
            addV4l2Card("/dev/video12cif", "前向 Camera2 ID2");
            addV4l2Card("/dev/video19cif", "车内红外 2");
            addV4l2Card("/dev/video20cif", "后排 OMS");
            addSection("侧边摄像头（RTSP H.265）");
            addSideCard("左侧摄像头", true);
            addSideCard("右侧摄像头", false);
            addMappingNote();
            setStatus(cameras.isEmpty() ? "没有可用的 Camera2 摄像头" : "选择下方一路摄像头查看");
            if (initialId != null) {
                String id = initialId;
                initialId = null;
                if (cameras.containsKey(id)) {
                    selectCamera(id);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "enumerate cameras", t);
            setStatus("枚举失败：" + t.getMessage());
        }
    }

    private void addSection(String text) {
        TextView section = new TextView(this);
        section.setText(text);
        section.setTextColor(ACCENT);
        section.setTextSize(14);
        section.setTypeface(null, android.graphics.Typeface.BOLD);
        section.setPadding(0, dp(10), 0, dp(6));
        cameraList.addView(section);
    }

    private void addCameraCard(String id, CameraCharacteristics c) {
        LinearLayout card = card();
        TextView title = new TextView(this);
        title.setText("Camera " + id);
        title.setTextColor(TEXT);
        title.setTextSize(17);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        card.addView(title);

        TextView info = new TextView(this);
        info.setText(cameraInfo(id, c));
        info.setTextColor(SUB);
        info.setTextSize(13);
        info.setPadding(0, dp(4), 0, dp(8));
        card.addView(info);

        Button view = new Button(this);
        view.setText("查看这一路");
        view.setContentDescription("dbg:cam-" + id);
        view.setAllCaps(false);
        view.setTextColor(TEXT);
        view.setTextSize(14);
        view.setBackground(round(0xFF315782));
        view.setOnClickListener(v -> selectCamera(id));
        card.addView(view, new LinearLayout.LayoutParams(-1, dp(46)));

        card.setOnClickListener(v -> selectCamera(id));
        cameraList.addView(card);
    }

    private void addAvmRawCard(int splitIndex, String label) {
        LinearLayout card = card();
        TextView title = new TextView(this);
        title.setText(label);
        title.setTextColor(TEXT);
        title.setTextSize(17);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        card.addView(title);

        TextView info = new TextView(this);
        info.setText("caevscore 原始鱼眼 · 1920×1440 YUYV · 不去畸变/不拼接");
        info.setTextColor(SUB);
        info.setTextSize(13);
        info.setPadding(0, dp(4), 0, dp(8));
        card.addView(info);

        Button view = new Button(this);
        view.setText("实时查看原始画面");
        view.setContentDescription("dbg:avm-raw-" + splitIndex);
        view.setAllCaps(false);
        view.setTextColor(TEXT);
        view.setTextSize(14);
        view.setBackground(round(0xFF315782));
        view.setOnClickListener(v -> selectAvmRaw(splitIndex, label));
        card.addView(view, new LinearLayout.LayoutParams(-1, dp(46)));
        card.setOnClickListener(v -> selectAvmRaw(splitIndex, label));
        cameraList.addView(card);
    }

    private String cameraInfo(String id, CameraCharacteristics c) {
        if (c == null) {
            return "ID " + id + " · 系统隐藏摄像头，公共列表不可见；点击尝试打开";
        }
        Size pixel = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE);
        String resolution = pixel == null ? "分辨率未知"
                : pixel.getWidth() + "×" + pixel.getHeight();
        Integer facing = c.get(CameraCharacteristics.LENS_FACING);
        String facingText = "未知方向";
        if (facing != null) {
            if (facing == CameraCharacteristics.LENS_FACING_FRONT) facingText = "前置";
            else if (facing == CameraCharacteristics.LENS_FACING_BACK) facingText = "后置";
            else if (facing == CameraCharacteristics.LENS_FACING_EXTERNAL) facingText = "外置";
        }
        String hint = "";
        if ("8".equals(id) || "9".equals(id)) {
            hint = " · DMS 常占用";
        } else if ("3".equals(id)) {
            hint = " · WisdomId 常占用";
        } else if ("1".equals(id)) {
            hint = " · 系统相机常占用";
        }
        return "ID " + id + " · " + resolution + " · " + facingText + hint;
    }

    private void addSideCard(String title, boolean left) {
        LinearLayout card = card();
        TextView name = new TextView(this);
        name.setText(title);
        name.setTextColor(TEXT);
        name.setTextSize(17);
        name.setTypeface(null, android.graphics.Typeface.BOLD);
        card.addView(name);

        TextView info = new TextView(this);
        info.setText("H.265 RTSP · 原车侧摄像头流 · " + (left ? RTSP_LEFT : RTSP_RIGHT));
        info.setTextColor(SUB);
        info.setTextSize(13);
        info.setPadding(0, dp(4), 0, dp(8));
        card.addView(info);

        Button view = new Button(this);
        view.setText("查看这一路");
        view.setContentDescription("dbg:rtsp-" + (left ? "left" : "right"));
        view.setAllCaps(false);
        view.setTextColor(TEXT);
        view.setTextSize(14);
        view.setBackground(round(0xFF315782));
        view.setOnClickListener(v -> selectRtsp(left));
        card.addView(view, new LinearLayout.LayoutParams(-1, dp(46)));
        card.setOnClickListener(v -> selectRtsp(left));
        cameraList.addView(card);
    }

    private void addV4l2Card(String path, String label) {
        LinearLayout card = card();
        TextView title = new TextView(this);
        title.setText(label);
        title.setTextColor(TEXT);
        title.setTextSize(17);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        card.addView(title);

        TextView info = new TextView(this);
        info.setText("V4L2 直读 · UYVY · " + path);
        info.setTextColor(SUB);
        info.setTextSize(13);
        info.setPadding(0, dp(4), 0, dp(8));
        card.addView(info);

        Button view = new Button(this);
        view.setText("查看这一路");
        view.setContentDescription("dbg:v4l2-" + path);
        view.setAllCaps(false);
        view.setTextColor(TEXT);
        view.setTextSize(14);
        view.setBackground(round(0xFF315782));
        view.setOnClickListener(v -> selectV4l2(path, label));
        card.addView(view, new LinearLayout.LayoutParams(-1, dp(46)));
        card.setOnClickListener(v -> selectV4l2(path, label));
        cameraList.addView(card);
    }

    private void addMappingNote() {
        addSection("映射说明");
        LinearLayout card = card();
        TextView t1 = new TextView(this);
        t1.setText("AVM 原始四路 → caevscore mdbg 实时导出（前/后/左/右，原始鱼眼）\n公开 Camera2 → 0 / 1 / 2 / 3\nDMS → 8 / 9\n左右侧 → RTSP /lt、/rt");
        t1.setTextColor(TEXT);
        t1.setTextSize(14);
        card.addView(t1);
        TextView t2 = new TextView(this);
        t2.setText("AVM 原始四路为 1920×1440 YUYV 鱼眼帧，不去畸变、不拼接；仅当前查看的一路写入预览缓存。");
        t2.setTextColor(SUB);
        t2.setTextSize(13);
        t2.setPadding(0, dp(6), 0, 0);
        card.addView(t2);
        cameraList.addView(card);
    }

    private void selectAvmRaw(int index, String label) {
        if (avmRawActive) {
            avmRawIndex = index;
            if (avmRawSource != null) avmRawSource.setIndex(index);
            setStatus("AVM 原始鱼眼 · " + label + "（实时）");
            return;
        }
        closeCamera();
        selectedId = null;
        avmRawActive = true;
        avmRawIndex = index;
        if (previewView != null) previewView.setVisibility(View.GONE);
        if (rawView != null) rawView.setVisibility(View.GONE);
        if (avmRawView != null) {
            avmRawView.setImageDrawable(null);
            avmRawView.setVisibility(View.VISIBLE);
        }
        if (avmRawSource == null) avmRawSource = new AvmRawSource(this);
        setStatus("准备 AVM 原始鱼眼 · " + label + "…");
        avmRawSource.start(index, new AvmRawSource.Listener() {
            @Override
            public void onStatus(String msg) {
                runOnUiThread(() -> {
                    if (!avmRawActive) return;
                    if (statusView != null) statusView.setText(msg);
                });
            }

            @Override
            public void onError(String msg) {
                runOnUiThread(() -> {
                    if (!avmRawActive) return;
                    setStatus(msg);
                });
            }

            @Override
            public void onFrame(Bitmap bmp, int idx, float fps) {
                // UI 线程还没画完上一帧时直接丢掉新帧，避免队列堆积造成 lag
                if (!avmRawUiBusy.compareAndSet(false, true)) return;
                runOnUiThread(() -> {
                    try {
                        if (!avmRawActive || avmRawView == null) return;
                        if (avmRawView.getVisibility() != View.VISIBLE) {
                            avmRawView.setVisibility(View.VISIBLE);
                        }
                        avmRawView.setImageBitmap(bmp);
                    } finally {
                        avmRawUiBusy.set(false);
                    }
                });
            }

            @Override
            public void onInfo(int idx, float fps) {
                runOnUiThread(() -> {
                    if (!avmRawActive) return;
                    String n = idx >= 0 && idx < AVM_RAW_NAMES.length ? AVM_RAW_NAMES[idx] : String.valueOf(idx);
                    if (statusView != null) {
                        statusView.setText(String.format(java.util.Locale.US,
                                "AVM 原始鱼眼 · %s · %.1f fps · 1920×1440 YUYV", n, fps));
                    }
                });
            }
        });
    }

    private void closeAvmRaw() {
        avmRawActive = false;
        avmRawIndex = -1;
        avmRawUiBusy.set(false);
        if (avmRawSource != null) {
            try {
                avmRawSource.stop();
            } catch (Throwable ignored) {
            }
        }
        if (avmRawView != null) {
            avmRawView.setVisibility(View.GONE);
            avmRawView.setImageDrawable(null);
        }
    }

    private void selectV4l2(String path, String label) {
        closeCamera();
        selectedId = null;
        rawPath = path;
        rawLabel = label;
        previewView.setVisibility(View.GONE);
        rawView.setVisibility(View.VISIBLE);
        rawActive = true;
        if (rawReady) {
            startRaw();
        } else {
            setStatus("等待原生预览窗口…");
        }
    }

    private void startRaw() {
        if (!rawActive || rawPath == null || rawView == null) return;
        Surface surface = rawView.getHolder().getSurface();
        if (surface == null || !surface.isValid()) {
            rawReady = false;
            return;
        }
        int ret;
        try {
            ret = V4l2Direct.nativeStart(rawPath, surface, 0, 0);
        } catch (Throwable t) {
            Log.w(TAG, "v4l2 start", t);
            ret = -1;
        }
        setStatus(ret == 0
                ? "V4L2 直读：" + rawLabel
                : "V4L2 打开失败：" + rawLabel + "（" + ret + "）");
    }

    private void closeV4l2() {
        if (rawActive) {
            try {
                V4l2Direct.nativeStop();
            } catch (Throwable ignored) {
            }
            rawActive = false;
        }
        if (rawView != null) rawView.setVisibility(View.GONE);
        if (previewView != null) previewView.setVisibility(View.VISIBLE);
    }

    private void selectCamera(String id) {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
            return;
        }
        if (!cameras.containsKey(id)) return;
        if (!surfaceReady) {
            pendingId = id;
            setStatus("等待预览窗口…");
            return;
        }
        if (id.equals(selectedId) && cameraDevice != null) return;

        closeCamera();
        selectedId = id;
        openingId = id;
        setStatus("正在打开 Camera " + id + "…");
        try {
            cameraManager.openCamera(id, cameraStateCallback, cameraHandler);
        } catch (CameraAccessException | SecurityException | IllegalArgumentException e) {
            Log.w(TAG, "open camera " + id, e);
            openingId = null;
            setStatus("Camera " + id + " 打开失败：" + friendlyError(e));
        }
    }

    private void selectRtsp(boolean left) {
        closeCamera();
        selectedId = null;
        SurfaceTexture texture = previewView.getSurfaceTexture();
        if (texture == null) {
            setStatus("预览窗口尚未就绪");
            return;
        }
        applyPreviewLayout(new Size(1920, 1080));
        texture.setDefaultBufferSize(1920, 1080);
        final Surface surface = new Surface(texture);
        rtspSurface = surface;
        final Q07RtspPlayer player = new Q07RtspPlayer(
                this, left ? RTSP_LEFT : RTSP_RIGHT);
        rtspPlayer = player;
        player.setOnFirstFrame(() -> setStatus((left ? "左侧" : "右侧") + "摄像头预览中"));
        setStatus("正在连接" + (left ? "左侧" : "右侧") + "摄像头…");
        new Thread(() -> {
            try {
                player.start(surface);
            } catch (Throwable t) {
                Log.w(TAG, "rtsp start " + (left ? "left" : "right"), t);
                setStatus((left ? "左侧" : "右侧") + "摄像头连接失败：" + friendlyError(t));
            }
        }, "Q07RtspPreview").start();
    }

    private final CameraDevice.StateCallback cameraStateCallback =
            new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice camera) {
                    if (!camera.getId().equals(openingId)) {
                        camera.close();
                        return;
                    }
                    cameraDevice = camera;
                    startPreview(camera);
                }

                @Override
                public void onDisconnected(CameraDevice camera) {
                    if (cameraDevice == camera) {
                        cameraDevice = null;
                    }
                    camera.close();
                    openingId = null;
                    setStatus("Camera " + camera.getId() + " 已断开");
                }

                @Override
                public void onError(CameraDevice camera, int error) {
                    if (cameraDevice == camera) {
                        cameraDevice = null;
                    }
                    camera.close();
                    openingId = null;
                    setStatus("Camera " + camera.getId() + " 不可用：" + cameraErrorText(error));
                }
            };

    private void startPreview(CameraDevice camera) {
        if (camera != cameraDevice) return;
        SurfaceTexture texture = previewView.getSurfaceTexture();
        if (texture == null) {
            setStatus("预览窗口尚未就绪");
            return;
        }
        try {
            CameraCharacteristics c = cameras.get(camera.getId());
            previewSize = choosePreviewSize(c);
            if (previewSize == null) previewSize = new Size(1280, 720);
            applyPreviewLayout(previewSize);
            texture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
            previewSurface = new Surface(texture);

            CaptureRequest.Builder request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            request.addTarget(previewSurface);

            camera.createCaptureSession(Collections.singletonList(previewSurface),
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession session) {
                            if (camera != cameraDevice) {
                                session.close();
                                return;
                            }
                            captureSession = session;
                            try {
                                session.setRepeatingRequest(request.build(), null, cameraHandler);
                                setStatus("Camera " + camera.getId() + " 预览中 · "
                                        + previewSize.getWidth() + "×" + previewSize.getHeight());
                            } catch (CameraAccessException e) {
                                setStatus("Camera " + camera.getId() + " 预览启动失败："
                                        + friendlyError(e));
                            }
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession session) {
                            session.close();
                            setStatus("Camera " + camera.getId() + " 创建预览会话失败");
                        }
                    }, cameraHandler);
        } catch (CameraAccessException | IllegalStateException e) {
            setStatus("Camera " + camera.getId() + " 预览失败：" + friendlyError(e));
        }
    }

    private Size choosePreviewSize(CameraCharacteristics c) {
        if (c == null) return null;
        StreamConfigurationMap map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        if (map == null) return null;
        Size[] sizes = map.getOutputSizes(SurfaceTexture.class);
        if (sizes == null || sizes.length == 0) return null;
        Size best = null;
        long bestArea = -1;
        for (Size s : sizes) {
            int w = s.getWidth();
            int h = s.getHeight();
            if (w > 1920 || h > 1920) continue;
            long area = (long) w * h;
            if (area > bestArea) {
                bestArea = area;
                best = s;
            }
        }
        return best != null ? best : sizes[0];
    }

    /** 让 TextureView 按相机实际比例居中显示，避免铺满卡片造成的横向拉伸。 */
    private void applyPreviewLayout(final Size size) {
        if (size == null || previewView == null || previewBox == null
                || size.getWidth() <= 0 || size.getHeight() <= 0) {
            return;
        }
        previewView.post(() -> {
            if (previewBox == null) return;
            int boxW = previewBox.getWidth();
            int boxH = previewBox.getHeight();
            if (boxW <= 0 || boxH <= 0) return;
            float aspect = size.getWidth() / (float) size.getHeight();
            int viewW = boxW;
            int viewH = Math.round(boxW / aspect);
            if (viewH > boxH) {
                viewH = boxH;
                viewW = Math.round(boxH * aspect);
            }
            viewW = Math.max(1, viewW);
            viewH = Math.max(1, viewH);
            previewView.setLayoutParams(new FrameLayout.LayoutParams(
                    viewW, viewH, Gravity.CENTER));
        });
    }

    private void closeCamera() {
        CameraCaptureSession session = captureSession;
        captureSession = null;
        if (session != null) {
            try {
                session.close();
            } catch (Throwable ignored) {
            }
        }
        CameraDevice device = cameraDevice;
        cameraDevice = null;
        if (device != null) {
            try {
                device.close();
            } catch (Throwable ignored) {
            }
        }
        Surface surface = previewSurface;
        previewSurface = null;
        if (surface != null) {
            try {
                surface.release();
            } catch (Throwable ignored) {
            }
        }
        openingId = null;
        closeRtsp();
        closeV4l2();
        closeAvmRaw();
    }

    private void closeRtsp() {
        Q07RtspPlayer player = rtspPlayer;
        rtspPlayer = null;
        if (player != null) {
            try {
                player.stop();
            } catch (Throwable ignored) {
            }
        }
        Surface surface = rtspSurface;
        rtspSurface = null;
        if (surface != null) {
            try {
                surface.release();
            } catch (Throwable ignored) {
            }
        }
    }

    private String friendlyError(Throwable t) {
        String msg = t == null ? null : t.getMessage();
        return msg == null || msg.isEmpty() ? (t == null ? "未知错误" : t.getClass().getSimpleName())
                : msg;
    }

    private String cameraErrorText(int error) {
        switch (error) {
            case CameraDevice.StateCallback.ERROR_CAMERA_IN_USE:
                return "被其他应用占用";
            case CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE:
                return "并发摄像头数量已满";
            case CameraDevice.StateCallback.ERROR_CAMERA_DISABLED:
                return "摄像头被禁用";
            case CameraDevice.StateCallback.ERROR_CAMERA_DEVICE:
                return "摄像头设备错误";
            case CameraDevice.StateCallback.ERROR_CAMERA_SERVICE:
                return "摄像头服务异常";
            default:
                return "错误 " + error;
        }
    }

    private void setStatus(String text) {
        Log.i(TAG, text);
        runOnUiThread(() -> {
            if (statusView != null) statusView.setText(text);
        });
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(CARD));
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        card.setLayoutParams(lp);
        return card;
    }

    private GradientDrawable round(int fill) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(16));
        return d;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
