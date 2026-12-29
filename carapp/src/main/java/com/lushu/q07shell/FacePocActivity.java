package com.lushu.q07shell;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.Window;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 前视应急人脸识别 POC 界面：只验证“读取已录入特征 + 原厂算法 + 摄像头实时预览/识别”，
 * 不接车门锁。
 *
 * adb 调试：
 *   adb shell am broadcast -a com.lushu.q07shell.DEBUG -p com.changan.acscenter -f 0x11000000 --es cmd face-poc
 * 可加 --es cam 3 / 1 / 0 选择 Camera 3（车内红外，默认）/ Camera 1（车内）/ Camera 0（车头前视）。
 */
public class FacePocActivity extends Activity {
    private static final String TAG = "Q07FacePoc";
    private static final int REQ_CAMERA = 4201;
    private static final int BG = 0xFF101418;
    private static final int CARD = 0xFF1A2028;
    private static final int TEXT = 0xFFEDF2F7;
    private static final int SUB = 0xFF9FB0C2;
    private static final int ACCENT = 0xFF64B5F6;
    private static final int OK = 0xFF66BB6A;
    private static final int ERR = 0xFFEF5350;

    private TextView statusView;
    private TextView resultView;
    private TextView detailView;
    private Button startButton;
    private Button stopButton;
    private Button camButton;
    private FrameLayout previewBox;
    private TextureView previewView;
    private Surface previewSurface;
    private boolean previewReady;
    private boolean pendingStart;
    private String selectedCameraId = "3";
    private float previewAspect = 16f / 9f;
    private final StringBuilder logBuf = new StringBuilder();
    private FacePocEngine engine;
    private boolean running;
    private boolean autoStart;
    private boolean startAfterPermission;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        Intent it = getIntent();
        autoStart = it != null && it.getBooleanExtra("autostart", false);
        String camExtra = it == null ? null : it.getStringExtra("cam");
        if (camExtra != null && !camExtra.isEmpty()) selectedCameraId = camExtra;
        buildUi();
        if (autoStart) startAfterPermission = true;
        if (startAfterPermission) startPocWhenPermitted();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent == null) return;
        String camExtra = intent.getStringExtra("cam");
        if (camExtra != null && !camExtra.isEmpty() && !running) {
            selectedCameraId = camExtra;
            updateButtons();
        }
        if (intent.getBooleanExtra("autostart", false)) {
            if (running) stopPoc("重新开始");
            startPocWhenPermitted();
        }
    }

    private void startPocWhenPermitted() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
            return;
        }
        startAfterPermission = false;
        if (!previewReady) {
            pendingStart = true;
            statusView.setText("等待预览窗口就绪…");
            return;
        }
        pendingStart = false;
        startPoc();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                                     int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CAMERA) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted && startAfterPermission) {
                startAfterPermission = false;
                startPocWhenPermitted();
            } else if (!granted) {
                appendLog("未授予 CAMERA 权限，无法启动取流");
                statusView.setText("缺少 CAMERA 权限");
            }
        }
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        int pad = dp(14);
        root.setPadding(pad, pad, pad, pad);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("人脸识别 POC（仅识别，不接解锁）");
        title.setTextColor(TEXT);
        title.setTextSize(19);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        titleRow.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(titleRow);

        TextView note = new TextView(this);
        note.setText("读取“智能识别”已录入特征 → 原厂 front 图 → 实时画面 + 识别；识别结果只显示/打日志。");
        note.setTextColor(SUB);
        note.setTextSize(12);
        note.setPadding(0, dp(4), 0, dp(8));
        root.addView(note);

        LinearLayout statusCard = new LinearLayout(this);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setPadding(dp(12), dp(10), dp(12), dp(10));
        statusCard.setBackground(round(CARD, dp(12)));
        statusView = new TextView(this);
        statusView.setText("未开始");
        statusView.setTextColor(TEXT);
        statusView.setTextSize(15);
        statusCard.addView(statusView);

        resultView = new TextView(this);
        resultView.setText("");
        resultView.setTextColor(SUB);
        resultView.setTextSize(14);
        resultView.setPadding(0, dp(4), 0, 0);
        statusCard.addView(resultView);
        root.addView(statusCard, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, dp(8), 0, dp(6));

        startButton = new Button(this);
        startButton.setText("开始识别");
        startButton.setContentDescription("dbg:face-poc-start");
        startButton.setAllCaps(false);
        startButton.setTextColor(TEXT);
        startButton.setTextSize(14);
        startButton.setBackground(round(0xFF2F6FB0, dp(10)));
        startButton.setOnClickListener(v -> startPocWhenPermitted());
        buttons.addView(startButton, new LinearLayout.LayoutParams(0, dp(42), 1f));

        stopButton = new Button(this);
        stopButton.setText("停止");
        stopButton.setContentDescription("dbg:face-poc-stop");
        stopButton.setAllCaps(false);
        stopButton.setTextColor(TEXT);
        stopButton.setTextSize(14);
        stopButton.setBackground(round(0xFF394654, dp(10)));
        stopButton.setOnClickListener(v -> stopPoc("用户停止"));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        slp.leftMargin = dp(8);
        buttons.addView(stopButton, slp);

        camButton = new Button(this);
        camButton.setContentDescription("dbg:face-poc-cam");
        camButton.setAllCaps(false);
        camButton.setTextColor(TEXT);
        camButton.setTextSize(13);
        camButton.setBackground(round(0xFF334155, dp(10)));
        camButton.setOnClickListener(v -> {
            selectedCameraId = "3".equals(selectedCameraId) ? "1"
                    : ("1".equals(selectedCameraId) ? "0" : "3");
            updateButtons();
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(42), 1.1f);
        clp.leftMargin = dp(8);
        buttons.addView(camButton, clp);

        Button back = new Button(this);
        back.setText("返回");
        back.setContentDescription("dbg:back");
        back.setAllCaps(false);
        back.setTextColor(TEXT);
        back.setTextSize(14);
        back.setBackground(round(0xFF394654, dp(10)));
        back.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        blp.leftMargin = dp(8);
        buttons.addView(back, blp);
        root.addView(buttons);

        previewBox = new FrameLayout(this);
        previewBox.setBackground(round(0xFF000000, dp(10)));
        previewView = new TextureView(this);
        previewView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                try {
                    surface.setDefaultBufferSize(1280, 720);
                } catch (Throwable ignored) {
                }
                previewSurface = new Surface(surface);
                previewReady = true;
                applyPreviewLayout();
                if (pendingStart) {
                    pendingStart = false;
                    startPoc();
                }
            }

            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
                applyPreviewLayout();
            }

            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                previewReady = false;
                Surface s = previewSurface;
                previewSurface = null;
                if (s != null) {
                    try { s.release(); } catch (Throwable ignored) {}
                }
                return true;
            }

            @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {
            }
        });
        previewBox.addView(previewView, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        previewBox.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> applyPreviewLayout());
        root.addView(previewBox, new LinearLayout.LayoutParams(-1, 0, 1.6f));

        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(round(0xFF0B0F13, dp(10)));
        scroll.setPadding(dp(8), dp(6), dp(8), dp(6));
        LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(-1, dp(150));
        logLp.topMargin = dp(8);
        detailView = new TextView(this);
        detailView.setTextColor(0xFFB7C7D6);
        detailView.setTextSize(11);
        detailView.setTypeface(android.graphics.Typeface.MONOSPACE);
        detailView.setText("日志：\n");
        scroll.addView(detailView);
        root.addView(scroll, logLp);

        setContentView(root);
        updateButtons();
    }

    private void applyPreviewLayout() {
        if (previewBox == null || previewView == null) return;
        previewBox.post(() -> {
            int boxW = previewBox.getWidth();
            int boxH = previewBox.getHeight();
            if (boxW <= 0 || boxH <= 0) return;
            float aspect = previewAspect > 0 ? previewAspect : 16f / 9f;
            int viewW = boxW;
            int viewH = Math.round(boxW / aspect);
            if (viewH > boxH) {
                viewH = boxH;
                viewW = Math.round(boxH * aspect);
            }
            viewW = Math.max(1, viewW);
            viewH = Math.max(1, viewH);
            previewView.setLayoutParams(new FrameLayout.LayoutParams(viewW, viewH, Gravity.CENTER));
        });
    }

    private void startPoc() {
        if (running) return;
        running = true;
        logBuf.setLength(0);
        detailView.setText("日志：\n");
        resultView.setText("");
        resultView.setTextColor(SUB);
        updateButtons();
        engine = new FacePocEngine(this, new FacePocEngine.Listener() {
            @Override public void onStatus(String status) {
                statusView.setText(status == null ? "" : status);
                if (status != null && status.startsWith("已停止")) {
                    running = false;
                    engine = null;
                    updateButtons();
                }
            }

            @Override public void onDetail(String line) {
                appendLog(line);
            }

            @Override public void onResult(boolean found, String summary) {
                resultView.setTextColor(found ? OK : ERR);
                resultView.setText((found ? "识别成功：" : "结束：") + summary);
            }
        }, selectedCameraId, previewSurface);
        engine.start();
    }

    private void stopPoc(String reason) {
        FacePocEngine e = engine;
        if (e != null) e.stop(reason);
    }

    private void updateButtons() {
        if (startButton != null) startButton.setEnabled(!running);
        if (stopButton != null) stopButton.setEnabled(running);
        if (camButton != null) {
            camButton.setText("摄像头: Camera " + selectedCameraId + "（点击切换）");
            camButton.setEnabled(!running);
        }
    }

    private void appendLog(String line) {
        if (line == null) return;
        detailView.post(() -> {
            if (logBuf.length() > 16000) {
                int cut = logBuf.length() - 8000;
                logBuf.delete(0, cut);
                detailView.setText("日志：\n" + logBuf);
                return;
            }
            logBuf.append(line).append('\n');
            detailView.append(line + "\n");
        });
    }

    @Override protected void onDestroy() {
        FacePocEngine e = engine;
        engine = null;
        if (e != null) e.stop("页面关闭");
        Surface s = previewSurface;
        previewSurface = null;
        if (s != null) {
            try { s.release(); } catch (Throwable ignored) {}
        }
        super.onDestroy();
    }

    private GradientDrawable round(int fill, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        return d;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
