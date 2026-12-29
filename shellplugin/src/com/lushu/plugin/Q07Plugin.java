package com.lushu.plugin;


import android.app.ActivityOptions;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.provider.Settings;
import android.text.InputType;
import android.util.Log;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import com.lushu.q07shell.api.Host;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import com.lushu.q07shell.api.Plugin;

import java.io.File;
import java.io.FileInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Q07 助手插件：界面与 carapp 完全对齐（数据 / 悬浮窗 / 摄像头 / 副驾屏 / 设置）。
 *
 * 壳不动，插件随 plugin.dex 热更。
 */
public class Q07Plugin implements Plugin {

    private static final String TAG = "Q07Plugin";

    private static final int ID_VEH_SPD = 0x00418006;
    private static final int ID_GEAR_POSN = 0x00418037;
    private static final int ID_POWER_SHIFT = 0x00408004;
    private static final int ID_PT_LAMP = 0x00419788;
    private static final int ID_BCU_OPER = 0x00419307;
    private static final int ID_PDU_OPER = 0x00419309;
    private static final int ID_RESI_MILG = 0x00412055;
    private static final int ID_TOTAL_MILG = 0x00501000;
    private static final int ID_REEV_OPER = 0x00413072;
    private static final int ID_ENG_THML = 0x0041317B;
    private static final int ID_VCU_STS = 0x00419310;
    private static final int ID_TURN_LI = 0x00415244;

    // 订阅必须用事件 id，不是读取用的 get id（来自 SoaBridge*ClientManager 常量）。
    private static final int EV_VEH_SPD = 0x00418005;
    private static final int EV_GEAR_POSN = 0x00418045;
    private static final int EV_POWER_SHIFT = 0x00408003;
    private static final int EV_PT_LAMP = 0x00419787;
    private static final int EV_BCU_OPER = 0x00419301;
    private static final int EV_PDU_OPER = 0x00419303;
    private static final int EV_RESI_MILG = 0x00412054;
    private static final int EV_TOTAL_MILG = 0x00501001;
    private static final int EV_REEV_OPER = 0x00413071;
    private static final int EV_ENG_THML = 0x0041317C;
    private static final int EV_VCU_STS = 0x00419304;

    private static final int[] SOA_POLL_IDS = {
            ID_VEH_SPD, ID_GEAR_POSN, ID_POWER_SHIFT, ID_PT_LAMP, ID_BCU_OPER,
            ID_PDU_OPER, ID_RESI_MILG, ID_TOTAL_MILG, ID_REEV_OPER, ID_ENG_THML, ID_VCU_STS
    };
    private static final int[] SOA_EVENT_IDS = {
            EV_VEH_SPD, EV_GEAR_POSN, EV_POWER_SHIFT, EV_PT_LAMP, EV_BCU_OPER,
            EV_PDU_OPER, EV_RESI_MILG, EV_TOTAL_MILG, EV_REEV_OPER, EV_ENG_THML, EV_VCU_STS
    };

    private static int soaReadIdForEvent(int eventId) {
        switch (eventId) {
            case EV_VEH_SPD: return ID_VEH_SPD;
            case EV_GEAR_POSN: return ID_GEAR_POSN;
            case EV_POWER_SHIFT: return ID_POWER_SHIFT;
            case EV_PT_LAMP: return ID_PT_LAMP;
            case EV_BCU_OPER: return ID_BCU_OPER;
            case EV_PDU_OPER: return ID_PDU_OPER;
            case EV_RESI_MILG: return ID_RESI_MILG;
            case EV_TOTAL_MILG: return ID_TOTAL_MILG;
            case EV_REEV_OPER: return ID_REEV_OPER;
            case EV_ENG_THML: return ID_ENG_THML;
            case EV_VCU_STS: return ID_VCU_STS;
            default: return -1;
        }
    }

    private static final String[] TABS = {"数据", "接口", "悬浮窗", "摄像头", "副驾屏", "HUD", "自定义音效", "设置"};
    private static final String[] TAB_IDS = {"data", "api", "panel", "camera", "passenger", "hud", "sound", "settings"};
    private static final String THEME_SYSTEM = "system", THEME_DARK = "dark", THEME_LIGHT = "light";

    private Host host;
    private Context ctx;
    private SharedPreferences sp;
    private ViewGroup container;

    /** 按屏宽整体放大，和 carapp 的 attachBaseContext 一个效果。 */
    private float SCALE = 1.7f;

    private Object soa;
    private Method mGet, mVal, mPropId, mSoaSetListener, mSoaSubscribe, mSoaUnsubscribe;
    private Object soaHalListener;
    private boolean soaReady;
    private volatile boolean soaEventSeen;
    private long soaLastPollAt;
    private final Object soaSubLock = new Object();
    private final boolean[] soaEventSubscribed = new boolean[SOA_EVENT_IDS.length];
    private final Object soaRenderLock = new Object();
    private boolean soaRenderPending;
    private final Runnable soaRender = new Runnable() {
        @Override public void run() {
            synchronized (soaRenderLock) { soaRenderPending = false; }
            if (running) render();
        }
    };

    private CameraOverlay camera;
    private FloatingPanel panel;
    private android.app.Presentation presentation;
    private int presentationDisplayId = -1;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean running;
    private Thread worker;
    private Thread turnWorker;
    private BroadcastReceiver simReceiver;
    private BroadcastReceiver screenReceiver;
    private volatile boolean screenOn = true;
    private volatile boolean uiVisible;
    private static final String BL_PATH = "/sys/class/backlight/panel0/bl_power";

    // ---------------- 数据 ----------------
    private volatile float speed;
    private volatile long panelSocAt, panelPowerAt, panelChargeAt, panelGearAt;
    private volatile int gear, gearInvalid, powerShift, soc, range, odo;
    private volatile float packVolt;          // BCU[0] * 0.1 V
    private volatile float bcuCurrent;        // (10000 - BCU[1]) * 0.1 A，显示语义 正=充电，负=放电
    private volatile float bcuPowerW;         // packVolt * bcuCurrent（有符号 W，正=充电，负=放电）
    private volatile int bcuRemainMin = -1;   // BCU[9] 预计放电时间（分钟）
    private volatile int bcuEnergyX10 = -1;   // BCU[4] 剩余可用能量（0.1 kWh）
    // 电池健康度 SOH：来自独立的 CAN2DDS 订阅，不走 SoA。
    private volatile boolean canSohStartTried;
    private volatile long canSohStartedAt;
    private volatile int sohTenths = -1;       // 0.1% 单位，-1=无数据
    private volatile int lastLoggedSoh = -1;
    private volatile long sohPollAt;
    private volatile boolean sohConfigRunning;
    private volatile long sohConfigLastAt;
    private volatile int sohConfigAttempts;
    private volatile int vcuSts0 = -1, vcuSts21 = -1;
    private volatile int busX10;
    private static final class EngineSample {
        final int actual, target;
        final long at;

        EngineSample(int actual, int target, long at) {
            this.actual = actual >= 0 && actual <= 9999 ? actual : -1;
            this.target = target;
            this.at = at;
        }
    }
    private volatile EngineSample engineSample = new EngineSample(-1, -1, 0);
    private final int[] reev = new int[8];
    private volatile boolean charging;
    private volatile int turn;
    private volatile long camFrames;

    // ---------------- CA SDK：电池总电流/总压（直连 sdkservice） ----------------
    /** 服务端只校验 caller 包名字符串：借 carapp 已授权的包名（壳自己的包名会 -1001）。 */
    private static final String CA_CALLER = "com.changan.acscenter";
    private static final String CA_IFACE = "com.incall.apps.sdkservice.ICaSdkService";
    private static final String CA_ACTION = "com.incall.app.start.CaSdkService";
    private static final String CA_ACTION2 = "com.incall.app.start.CaSdkService2";
    private static final String CA_ACTION3 = "com.incall.app.start.CaSdkService3";
    private static final String CA_PKG = "com.incall.apps.sdkservice";
    private static final String CA_EVENT_IFACE = "com.incall.apps.sdkservice.ICaSdkEventListener";
    /** 虚拟车车灯服务：转向灯真实状态（int[]{左,右}），事件名就是 key。 */
    private static final String CA_TURN_EVENT_KEY = "vehicle.light.turnLiInfo";

    private final android.os.Binder caTurnEventBinder = new android.os.Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws android.os.RemoteException {
            if (code == 1) {
                data.enforceInterface(CA_EVENT_IFACE);
                String event = data.readString();
                String msg = data.readString();
                onCaTurnEvent(event, msg);
                return true;
            }
            return super.onTransact(code, data, reply, flags);
        }
    };

    private static String caParams(java.util.Collection<String> list) {
        StringBuilder sb = new StringBuilder("{\"pkeys\":[");
        boolean first = true;
        for (String k : list) {
            if (k == null || k.isEmpty()) continue;
            if (!first) sb.append(',');
            sb.append('"').append(k).append('"');
            first = false;
        }
        return sb.append("]}").toString();
    }

    // ================================================================ 接口浏览模型
    // 模块 -> 服务 -> 详细数据；数据来自 shellplugin/api-model.json（tools/build-api-model.py 生成）

    private static final class ApiKey {
        String k, label, desc, unit, section;
        int set = -1, param = -1;
    }

    private static final class ApiParam {
        String key, label, type, desc, kind, unit, keyName;
        boolean required;
        double min, max, step = 1;
        boolean hasRange;
        Object example;
        final List<String[]> options = new ArrayList<>();

        boolean isSlider() { return "slider".equals(kind) && hasRange && max > min; }
    }

    private static final class ApiSet {
        String label, module, service, method, json, paramsText;
        final List<String> keys = new ArrayList<>();
        final List<ApiParam> params = new ArrayList<>();
    }

    private static final class SheetWidget {
        ApiParam p;
        int index;
        String selectedOption;
        EditText input;
        SeekBar slider;
        TextView valueLabel;
        Switch sw;
        double sliderValue;
        final List<String[]> options = new ArrayList<>();
        final List<TextView> chips = new ArrayList<>();
    }

    private static final class ApiService {
        String name, summary;
        final List<ApiKey> keys = new ArrayList<>();
        final List<ApiSet> sets = new ArrayList<>();
    }

    private static final class ApiModule {
        String name;
        final List<ApiService> services = new ArrayList<>();
    }

    private static final int TAB_API = 1;
    private final List<ApiModule> apiModules = new ArrayList<>();
    private volatile String apiModelError = "";
    private int apiLevel;               // 0=模块 1=服务 2=详细数据
    private ApiModule apiModule;
    private ApiService apiService;
    private LinearLayout apiPage;
    private TextView apiStatusTv;
    private boolean apiSetsOpen;
    private final java.util.concurrent.ConcurrentHashMap<String, TextView> apiValViews =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, String> apiVals =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** null = 不取车辆数据；只有详细数据页可见时才非 null。 */
    private volatile List<String> apiPoll;
    private long apiLastLog;
    /** 接口页各层滚动位置：key 形如 "0" / "1|模块" / "2|模块|服务"。 */
    private String apiLastCtx;
    private int apiRenderSeq;
    private final LinkedHashMap<String, Integer> apiScroll = new LinkedHashMap<>();

    // 控制弹层状态
    private View apiSheet;
    private ApiSet sheetSet;
    private boolean sheetJsonMode;
    private boolean sheetHasForm;
    private EditText sheetJsonEt;
    private LinearLayout sheetForm;
    private TextView sheetStatus;
    private final List<SheetWidget> sheetWidgets = new ArrayList<>();
    private final long[] sheetSendArmedAt = new long[]{0};

    private volatile IBinder caBinder;
    private volatile boolean caOk;
    private volatile IBinder caBinder2;
    private volatile boolean caOk2;
    private volatile IBinder caBinder3;
    private volatile boolean caOk3;
    private volatile float caCurrent, caVoltage;
    private ServiceConnection caConn, caConn2, caConn3;
    private long caLastTry, caLastTry2, caLastTry3, caLastRead, caLastLog;
    private boolean caBinding, caBinding2, caBinding3;
    private volatile android.os.Binder caPendingCallback;
    private volatile String caAsyncLast = "";
    private volatile String caLastRaw = "";

    // ---------------- UI 状态 ----------------
    private int curTab;
    private LinearLayout[] pages = new LinearLayout[TABS.length];
    private TextView[] tabViews = new TextView[TABS.length];

    private final LinkedHashMap<String, TextView> liveVals = new LinkedHashMap<>();
    private final LinkedHashMap<String, List<TextView>> liveAll = new LinkedHashMap<>();
    private LinearLayout tabBarRef, contentRef;
    /** 二级页打开时的透明按键层：接住系统返回键，避免直接退出壳 Activity。 */
    private View backCatcher;
    private WindowManager backWm;
    private TextView tvStatus, tvCamStatus, tvPanelStatus, tvAdbState, tvKeepState;
    private EditText hudW, hudH, hudFps, hudBright;
    private RadioGroup rgHudSrc;
    private TextView tvHudStatus;
    private HudPreviewView hudPreview;
    private TextView hudPreviewHint;
    private Switch swHudSniff;
    private TextView tvHudSniff;
    private Switch swHudTakeover;
    private TextView tvHudTakeover;
    private TextView tvHudPowerStyle;
    private volatile boolean syncingTakeoverSwitch;
    private boolean hudTakeoverRetryPending;
    private int hudTakeoverRetryCount;
    private static final long HUD_TAKEOVER_MAX_RETRY = 8;
    private final Runnable hudTakeoverRetryTask = () -> {
        hudTakeoverRetryPending = false;
        if (!sp.getBoolean("hud_takeover", false)) return;
        if (!screenOn || HudTakeover.isRunning() || HudProxyVpnService.isSniffRunning()) return;
        autoStartHudTakeoverIfNeeded();
    };
    private TextView tvHudNav;
    private volatile boolean syncingSniffSwitch;
    private String hudStatusText = "未开始";
    private boolean hudDebugAuto;
    private boolean hudDebugManual;
    private boolean hudAutoPaused;
    private volatile int hudAutoSide;
    private volatile boolean hudAutoViaBridge;
    private volatile boolean hudAutoSuppressed;
    private volatile boolean hudAutoPlainFallback;
    private long hudAutoOffAt;
    private final LaneSrCapture.Listener laneListener = new LaneSrCapture.Listener() {
        @Override public void onFirstFrame(LaneSrCapture self, int w, int h) {
            Log.i(TAG, "Lane SR first frame " + w + "x" + h);
        }

        @Override public void onTimeout(LaneSrCapture self) {
            ui.post(() -> onLaneUnavailable(self, "timeout"));
        }

        @Override public void onError(LaneSrCapture self, String msg) {
            ui.post(() -> onLaneUnavailable(self, "error: " + msg));
        }
    };
    private int hudRunW = 753, hudRunH = 254, hudRunFps = 30;
    private float hudRunBright = 1.5f;
    private static final int CAM_HUD_W = 452, CAM_HUD_H = 254, CAM_HUD_FPS = 30;
    private TextView tvPackPowerLabel;
    private LinearLayout powerCardPanel;
    private TextView tvMusic;
    private String musicText = "♪ --";
    private Switch swCamera, swCameraScreen, swCameraHud, swHudSr, swBoot;
    private RadioGroup rgPre;
    private String preconnect = "both";
    private volatile int delayMs;

    private String themeMode = THEME_SYSTEM;
    private boolean darkNow;
    private long lastKeepAt;
    private Switch panelVisibility, panelEdit;

    // 页内已有同款预览，只有编辑位置时才叠加真实窗口。
    private void syncPanelVisibility() {
        if (panel == null) return;
        boolean wanted = sp.getBoolean("panel", true);
        boolean allowed = Settings.canDrawOverlays(ctx);
        boolean display = wanted && allowed && (!uiVisible || (curTab == 2 && sp.getBoolean("edit", false)));
        if (display && !panel.isShown()) panel.show();
        if (!display && panel.isShown()) panel.hide();
        if (panelVisibility == null) return;
        boolean enabled = wanted && allowed && (!display || panel.isShown());
        syncingPanel = true;
        panelVisibility.setChecked(enabled);
        panelEdit.setEnabled(enabled);
        panelEdit.setAlpha(enabled ? 1f : .45f);
        panelEdit.setChecked(enabled && sp.getBoolean("edit", false));
        syncingPanel = false;
    }

    private boolean syncingPanel;

    // ---------------- 主题色 ----------------
    private int cBg, cCard, cBorder, cText, cSub, cAccent, cOff, cRipple, cTabBg;

    @Override
    public int apiVersion() {
        return 1;
    }

    @Override
    public String version() {
        return "3.23-bundled-enc";
    }

    private String appVersionName() {
        try {
            String v = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0).versionName;
            if (v != null && !v.isEmpty()) return v;
        } catch (Throwable ignored) {
        }
        return version();
    }

    // ================================================================ 生命周期

    @Override
    public void onCreate(Context ctx, Host host, ViewGroup container) {
        this.ctx = ctx;
        this.host = host;
        this.container = container;
        // 运行中热重载时 Activity 已在前台，不一定再次收到 onResume。
        uiVisible = host.activity() != null;
        this.sp = ctx.getSharedPreferences("q07plugin", Context.MODE_PRIVATE);

        try {
            android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int wDp = (int) (dm.widthPixels / Math.max(1f, dm.density));
            SCALE = Math.max(1f, Math.min(2.4f, wDp / 1200f));
        } catch (Throwable ignored) {
        }

        migratePrefs();
        resolveTheme();
        applyPalette();
        try { cleanupOrphanSoundAssets(); } catch (Throwable t) { Log.w(TAG, "sound orphan cleanup: " + t); }

        try {
            android.os.PowerManager pm =
                    (android.os.PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            screenOn = pm == null || pm.isInteractive();
        } catch (Throwable ignored) {
        }

        camera = new CameraOverlay(ctx, sp);
        panel = new FloatingPanel(ctx, sp);
        panel.setDark(darkNow);
        panel.setEditMode(sp.getBoolean("edit", false));
        preconnect = sp.getString("preconnect", "both");
        delayMs = sp.getInt("delay", 0);

        loadApiModel();
        buildUi(container);
        applyPerfTuningOnce();
        applyDiagServiceSetting(sp.getBoolean("perf_stop_diag", true));

        // 调试：模拟打灯 / 模拟转向灯状态（后台线程调用，和真实路径一致）
        try {
            simReceiver = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    String action = i == null ? "" : String.valueOf(i.getAction());
                    if (action.endsWith(".QNX_EVENT")) {
                        String module = i.getStringExtra("module");
                        String ev = i.getStringExtra("event");
                        String data = i.getStringExtra("data");
                        String b64 = i.getStringExtra("data_b64");
                        if (b64 != null && !b64.isEmpty()) {
                            try {
                                data = new String(android.util.Base64.decode(b64,
                                        android.util.Base64.NO_WRAP), "UTF-8");
                            } catch (Throwable ignored) {
                            }
                        }
                        try {
                            Intent si = new Intent();
                            si.setComponent(new ComponentName("com.incall.apps.sdkservice",
                                    "com.incall.apps.sdkservice.CaSdkService2"));
                            si.putExtra("cmd", "post_event");
                            si.putExtra("module", module == null ? "event_module" : module);
                            si.putExtra("event", ev == null ? "qnx_0x8010" : ev);
                            si.putExtra("data", data == null ? "" : data);
                            ctx.startService(si);
                            Log.i(TAG, "QNX_EVENT posted " + ev + " data=" + data);
                        } catch (Throwable t) {
                            Log.w(TAG, "QNX_EVENT: " + t);
                        }
                        return;
                    }
                    if (action.endsWith(".NAVI_HUD")) {
                        final int code = i.getIntExtra("code", 62);
                        final int mapId = i.getIntExtra("mapId", 2);
                        new Thread(() -> NaviHudControl.callMapBinder(ctx, code, mapId),
                                "q07-navihud").start();
                        return;
                    }
                    if (action.endsWith(".HUD_TEST")) {
                        int w = i.getIntExtra("w", 753);
                        int h = i.getIntExtra("h", 254);
                        int fps = i.getIntExtra("fps", 30);
                        int src = Math.max(0, Math.min(3, i.getIntExtra("source", 0)));
                        float bright = i.getFloatExtra("bright", sp.getFloat("hud_bright", 1.5f));
                        bright = Math.max(0.5f, Math.min(3.0f, bright));
                        w = Math.max(64, Math.min(1920, w));
                        h = Math.max(64, Math.min(1200, h));
                        fps = Math.max(1, Math.min(1000, fps));
                        // 摄像头/转向灯联动固定 16:9 原比例，高度撑满，宽度按比例自动算（254 -> 452）
                        if (src != 0) w = Math.round(h * 16f / 9f);
                        boolean composite = i.getIntExtra("composite", 0) == 1 && src != 0 && src != 3;
                        if (src == 3) {
                            hudRunW = w; hudRunH = h; hudRunFps = fps; hudRunBright = bright;
                            hudDebugAuto = true;
                            hudDebugManual = false;
                            hudAutoPaused = false;
                            hudAutoSide = 0;
                            hudAutoSuppressed = false;
                            hudAutoPlainFallback = false;
                            hudAutoOffAt = 0;
                            HudTestPush.stop();
                            suppressNaviHud(false);
                            handleHudTurn();
                            if (turn == 0 || hudAutoSide == 0) {
                                hudStatusAsync("转向灯联动（调试）已开启：等待打灯（当前不压制系统 SR）");
                            }
                            return;
                        }
                        hudDebugAuto = false;
                        hudDebugManual = true;
                        hudAutoPaused = false;
                        hudAutoSide = 0;
                        hudAutoSuppressed = false;
                        hudAutoPlainFallback = false;
                        hudAutoOffAt = 0;
                        boolean mh = true;
                        if (src == 1) {
                            String m = sp.getString("mirror_left", "h");
                            mh = m != null && m.contains("h");
                        } else if (src == 2) {
                            String m = sp.getString("mirror_right", "h");
                            mh = m != null && m.contains("h");
                        }
                        LaneSrCapture.stop();
                        if (composite) {
                            HudTestPush.setMaskOnly(i.getIntExtra("mask", 0) == 1);
                            try { HudProxyVpnService.start(ctx); } catch (Throwable ignored) {}
                            LaneSrCapture lane = LaneSrCapture.ensure(ctx,
                                    sp.getInt("lane_view", LaneSrCapture.VIEW_HUD),
                                    250, 220, laneListener);
                            if (lane != null) {
                                Log.i(TAG, "HUD_TEST composite src=" + src + " laneView=" + lane.getViewId());
                                HudTestPush.start(camera, src, 753, 254, fps, mh, bright, () -> {
                                    Log.i(TAG, "HUD_TEST first composite frame sent");
                                }, lane);
                                return;
                            }
                        }
                        suppressNaviHud(true);
                        HudTestPush.start(camera, src, w, h, fps, mh, bright);
                        return;
                    }
                    if (action.endsWith(".HUD_TEST_STOP")) {
                        hudDebugAuto = false;
                        hudDebugManual = false;
                        hudAutoPaused = true;
                        hudAutoSide = 0;
                        hudAutoSuppressed = false;
                        hudAutoPlainFallback = false;
                        hudAutoOffAt = 0;
                        hudAutoViaBridge = false;
                        HudTestPush.stop();
                        suppressNaviHud(false);
                        hudStatusAsync("已停止（系统 SR 推流已恢复）");
                        return;
                    }
                    if (action.endsWith(".LANE_TEST")) {
                        String op = i.getStringExtra("op");
                        if (op == null) op = "start";
                        if ("stop".equals(op)) {
                            LaneSrCapture.stop();
                            Log.i(TAG, "LANE_TEST stop");
                        } else if ("snap".equals(op)) {
                            LaneSrCapture.saveSnapshot(ctx, "lane_sr_manual.png");
                            Log.i(TAG, "LANE_TEST snap frames=" + LaneSrCapture.frameCount());
                        } else if ("enter".equals(op)) {
                            int r = LaneSrCapture.enterHd();
                            Log.i(TAG, "LANE_TEST enter ret=" + r);
                        } else if ("exit".equals(op)) {
                            int r = LaneSrCapture.exitHd();
                            Log.i(TAG, "LANE_TEST exit ret=" + r);
                        } else if ("attach".equals(op)) {
                            Log.i(TAG, "LANE_TEST attach -> " + LaneSrCapture.attachNow());
                        } else if ("reset1".equals(op)) {
                            LaneSrCapture.resetNativeSurface(ctx, 1, 250, 220);
                            Log.i(TAG, "LANE_TEST reset1");
                        } else if ("call".equals(op)) {
                            int code = i.getIntExtra("code", 33);
                            int[] a = new int[]{
                                    i.getIntExtra("a", 0), i.getIntExtra("b", 0),
                                    i.getIntExtra("c", 0), i.getIntExtra("d", 0), i.getIntExtra("e", 0)};
                            int argc = i.getIntExtra("argc", 0);
                            int[] use = argc == 0 ? new int[0] : java.util.Arrays.copyOf(a, Math.min(5, argc));
                            int ret = LaneSrCapture.callLane(code, use);
                            Log.i(TAG, "LANE_TEST call code=" + code + " argc=" + argc + " ret=" + ret);
                        } else if ("drive".equals(op)) {
                            final int code = i.getIntExtra("code", 33);
                            final int argc = i.getIntExtra("argc", 0);
                            final int[] a = new int[]{
                                    i.getIntExtra("a", 0), i.getIntExtra("b", 0),
                                    i.getIntExtra("c", 0), i.getIntExtra("d", 0), i.getIntExtra("e", 0)};
                            final int ms = Math.max(10, i.getIntExtra("ms", 50));
                            final int count = Math.max(1, i.getIntExtra("count", 20));
                            new Thread(() -> {
                                int[] use = argc == 0 ? new int[0] : java.util.Arrays.copyOf(a, Math.min(5, argc));
                                for (int k = 0; k < count; k++) {
                                    int ret = LaneSrCapture.callLane(code, use);
                                    if (k == 0 || k == count - 1) {
                                        Log.i(TAG, "LANE_TEST drive code=" + code + " k=" + k + " ret=" + ret);
                                    }
                                    try { Thread.sleep(ms); } catch (Throwable ignored) {}
                                }
                            }, "q07-lane-drive").start();
                        } else {
                            int view = i.getIntExtra("view",
                                    sp.getInt("lane_view", LaneSrCapture.VIEW_HUD));
                            int lw = i.getIntExtra("w", 250);
                            int lh = i.getIntExtra("h", 220);
                            sp.edit().putInt("lane_view", view).apply();
                            LaneSrCapture.stop();
                            LaneSrCapture lane = LaneSrCapture.ensure(ctx, view, lw, lh, laneListener);
                            Log.i(TAG, "LANE_TEST start view=" + view + " " + lw + "x" + lh
                                    + " lane=" + lane);
                            LaneSrCapture.attachNow();
                        }
                        return;
                    }
                    if (action.endsWith(".HUD_CAM")) {
                        String side = i.getStringExtra("side");
                        boolean right = side == null || !"l".equalsIgnoreCase(side);
                        int size = i.getIntExtra("size", 1);
                        int seconds = i.getIntExtra("seconds", 0);
                        boolean fit = i.getIntExtra("fit", 0) == 1;
                        String me = i.getStringExtra("mirror");
                        String m = me != null ? me
                                : sp.getString(right ? "mirror_right" : "mirror_left", "h");
                        boolean mirrorH = m != null && m.contains("h");
                        HudCameraPush.start(ctx, camera, right, size, mirrorH, fit, seconds);
                        return;
                    }
                    if (action.endsWith(".HUD_CAM_STOP")) {
                        HudCameraPush.stop();
                        return;
                    }
                    if (action.endsWith(".WS_HUD")) {
                        final String host = i.getStringExtra("ip") == null
                                ? "172.16.119.2" : i.getStringExtra("ip");
                        final int port = i.getIntExtra("port", 10002);
                        final int seconds = i.getIntExtra("seconds", 15);
                        final int variant = i.getIntExtra("variant", 0);
                        new Thread(() -> HudWsTest.run(host, port, seconds, variant),
                                "q07-wshud").start();
                        return;
                    }
                    if (action.endsWith(".TEST_CA")) {
                        String pkg = i == null ? null : i.getStringExtra("pkg");
                        String keys = i == null ? null : i.getStringExtra("keys");
                        testCa(pkg == null || pkg.isEmpty() ? ctx.getPackageName() : pkg,
                                keys == null || keys.trim().isEmpty() ? null : keys);
                        return;
                    }
                    if (action.endsWith(".HUD_TAKEOVER")) {
                        final boolean on = i.getIntExtra("on", 1) != 0;
                        ui.post(() -> {
                            sp.edit().putBoolean("hud_takeover", on).commit();
                            syncingTakeoverSwitch = true;
                            if (swHudTakeover != null) swHudTakeover.setChecked(on);
                            syncingTakeoverSwitch = false;
                            if (on) {
                                hudTakeoverRetryCount = 0;
                                startHudTakeover();
                            } else {
                                stopHudTakeover();
                            }
                        });
                        return;
                    }
                    if (action.endsWith(".API_RELOAD")) {
                        ui.post(() -> {
                            loadApiModel();
                            apiLevel = 0;
                            apiModule = null;
                            apiService = null;
                            syncApiPolling();
                            renderApi();
                            toast("接口模型已重载");
                        });
                        return;
                    }
                    if (action.endsWith(".API_OPEN")) {
                        final String module = i.getStringExtra("module");
                        final String service = i.getStringExtra("service");
                        ui.post(() -> openApiByName(module, service));
                        return;
                    }
                    if (action.endsWith(".API_SETS")) {
                        final String module = i.getStringExtra("module");
                        final String service = i.getStringExtra("service");
                        ui.post(() -> {
                            openApiByName(module, service);
                            apiSetsOpen = true;
                            renderApi();
                        });
                        return;
                    }
                    if (action.endsWith(".API_SEND")) {
                        final String module = i.getStringExtra("module");
                        final String service = i.getStringExtra("service");
                        final String method = i.getStringExtra("method");
                        String json = i.getStringExtra("json");
                        String b64 = i.getStringExtra("json_b64");
                        if (b64 != null && !b64.isEmpty()) {
                            try {
                                json = new String(android.util.Base64.decode(b64,
                                        android.util.Base64.NO_WRAP), "UTF-8");
                            } catch (Throwable ignored) {
                            }
                        }
                        final String body = json == null || json.trim().isEmpty() ? "{}" : json;
                        new Thread(() -> {
                            if ("local_shell".equals(module)) {
                                String out = host.shell().exec(body);
                                Log.i(TAG, "SHELL_OUT " + out);
                                ui.post(() -> toast(out == null ? "null" : out.trim()));
                                return;
                            }
                            boolean async = "cloud_service".equals(module)
                                    && "single_alarm_service".equals(service)
                                    && ("apply_single_alarm".equals(method)
                                        || "download_single_alarm".equals(method)
                                        || "pause_download_single_alarm".equals(method)
                                        || "cancel_download_single_alarm".equals(method)
                                        || "delete_already_download_single_alarm".equals(method));
                            String err = async ? caCallAsync(module, service, method, body)
                                    : caControl(module, service, method, body);
                            final String ret = err == null ? "ok" : err;
                            Log.i(TAG, "API SEND " + module + "/" + service + "/" + method
                                    + " " + body + " -> " + ret);
                            ui.post(() -> toast(err == null
                                    ? "已发送 " + method
                                    : "失败：" + err));
                        }, "q07-set").start();
                        return;
                    }
                    if (action.endsWith(".SOA_GET")) {
                        final int id = i.getIntExtra("id", -1);
                        new Thread(() -> {
                            try {
                                if (soa == null) initSoa();
                                if (soa == null || mGet == null) {
                                    Log.w(TAG, "SOA_GET no soa");
                                    return;
                                }
                                Object p = mGet.invoke(soa, id);
                                Object v = p == null ? null : mVal.invoke(p);
                                String out;
                                if (v instanceof int[]) out = java.util.Arrays.toString((int[]) v);
                                else if (v instanceof long[]) out = java.util.Arrays.toString((long[]) v);
                                else if (v instanceof Object[]) out = java.util.Arrays.toString((Object[]) v);
                                else out = String.valueOf(v);
                                Log.i(TAG, "SOA_GET id=0x" + Integer.toHexString(id) + " val=" + out);
                                ui.post(() -> toast("SOA " + id + " = " + out));
                            } catch (Throwable t) {
                                Log.w(TAG, "SOA_GET ERR " + t);
                            }
                        }, "q07-soa-get").start();
                        return;
                    }
                    if (action.endsWith(".API_BACK")) {
                        ui.post(() -> apiBack());
                        return;
                    }
                    if (action.endsWith(".SIMTURN")) {
                        final int t = i.getIntExtra("turn", 2);
                        Log.i(TAG, "SIMTURN turn=" + t);
                        new Thread(() -> {
                            long now = System.currentTimeMillis();
                            if (t == 0) {
                                lastOnAt = now - 6000;
                            } else {
                                lastOnAt = now;
                                lastOnTurn = t;
                            }
                            turn = t;
                            lastTurn = -1;
                            handleTurn();
                        }, "q07-simturn").start();
                        return;
                    }
                    final int side = i.getIntExtra("side", CameraOverlay.SIDE_RIGHT);
                    Log.i(TAG, "SIMCAM side=" + side);
                    new Thread(() -> camera.show(side), "q07-simcam").start();
                }
            };
            IntentFilter simf = new IntentFilter();
            simf.addAction("com.lushu.q07shell.SIMCAM");
            simf.addAction("com.lushu.q07shell.SIMTURN");
            simf.addAction("com.lushu.q07shell.TEST_CA");
            simf.addAction("com.lushu.q07shell.WS_HUD");
            simf.addAction("com.lushu.q07shell.HUD_CAM");
            simf.addAction("com.lushu.q07shell.HUD_CAM_STOP");
            simf.addAction("com.lushu.q07shell.HUD_TEST");
            simf.addAction("com.lushu.q07shell.HUD_TEST_STOP");
            simf.addAction("com.lushu.q07shell.LANE_TEST");
            simf.addAction("com.lushu.q07shell.NAVI_HUD");
            simf.addAction("com.lushu.q07shell.QNX_EVENT");
            simf.addAction("com.lushu.q07shell.HUD_TAKEOVER");
            simf.addAction("com.lushu.q07shell.API_RELOAD");
            simf.addAction("com.lushu.q07shell.API_OPEN");
            simf.addAction("com.lushu.q07shell.API_SETS");
            simf.addAction("com.lushu.q07shell.API_SEND");
            simf.addAction("com.lushu.q07shell.SOA_GET");
            simf.addAction("com.lushu.q07shell.API_BACK");
            ctx.registerReceiver(simReceiver, simf);
        } catch (Throwable ignored) {
        }

        // 闭锁/解锁：灭屏释放摄像头，亮屏自动重连预连
        try {
            screenReceiver = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    String a = i == null ? null : i.getAction();
                    if (Intent.ACTION_CONFIGURATION_CHANGED.equals(a)) {
                        if (THEME_SYSTEM.equals(themeMode)) {
                            boolean previous = darkNow;
                            resolveTheme();
                            if (previous != darkNow) {
                                applyPalette();
                                panel.setDark(darkNow);
                                rebuildUi();
                            }
                        }
                    } else if (Intent.ACTION_SCREEN_OFF.equals(a)) {
                        screenOn = false;
                        Log.i(TAG, "screen off: release cameras");
                        camera.hide();
                        camera.release();
                    } else if (Intent.ACTION_SCREEN_ON.equals(a)
                            || Intent.ACTION_USER_PRESENT.equals(a)) {
                        if (!screenOn) {
                            screenOn = true;
                            Log.i(TAG, "screen on: preconnect cameras");
                            camera.clearDismiss();
                            camera.reloadLayout();
                            camera.preconnect(preconnectMask());
                        }
                        if (sp.getBoolean("hud_takeover", false) && !HudTakeover.isRunning()
                                && !hudTakeoverRetryPending) {
                            hudTakeoverRetryCount = 0;
                            ui.postDelayed(() -> autoStartHudTakeoverIfNeeded(), 1200L);
                        }
                    }
                }
            };
            IntentFilter sf = new IntentFilter();
            sf.addAction(Intent.ACTION_SCREEN_OFF);
            sf.addAction(Intent.ACTION_SCREEN_ON);
            sf.addAction(Intent.ACTION_CONFIGURATION_CHANGED);
            sf.addAction(Intent.ACTION_USER_PRESENT);
            ctx.registerReceiver(screenReceiver, sf);
        } catch (Throwable ignored) {
        }

        syncPanelVisibility();
        restoreAux();
        if (sp.getBoolean("boot", true) && screenOn) camera.preconnect(preconnectMask());

        // 媒体回调
        try {
            host.notifications().setListener((pkg, nTitle, nText, nBig, nSub,
                                              mTitle, artist, album, lyric,
                                              playing, pos, dur) -> {
                String line;
                if (mTitle != null) line = (playing ? "▶ " : "⏸ ") + mTitle + (artist != null ? " - " + artist : "");
                else if (nBig != null || nText != null) line = (nTitle != null ? nTitle + " · " : "") + (nBig != null ? nBig : nText);
                else return;
                final String s = line.length() > 80 ? line.substring(0, 80) + "…" : line;
                musicText = "♪ " + s;
            });
        } catch (Throwable ignored) {
        }

        running = true;
        worker = new Thread(this::loop, "q07-data");
        worker.start();
        startTurnWorker();
        if (sp.getBoolean("hud_takeover", false)) {
            ui.postDelayed(this::autoStartHudTakeoverIfNeeded, 1500L);
        }
        Log.i(TAG, "plugin created v" + version());
    }

    @Override
    public void onResume() {
        running = true;
        uiVisible = true;
        syncPanelVisibility();
        if (worker == null || !worker.isAlive()) {
            worker = new Thread(this::loop, "q07-data");
            worker.start();
        }
        startTurnWorker();
        syncApiPolling();
        syncBackCatcher();
        syncSoaSubscriptions();
        if (sp.getBoolean("hud_takeover", false) && !HudTakeover.isRunning()) {
            cancelHudTakeoverRetry();
            hudTakeoverRetryCount = 0;
            ui.postDelayed(this::autoStartHudTakeoverIfNeeded, 800L);
        }
    }

    @Override
    public void onPause() {
        stopSound();
        uiVisible = false;
        syncApiPolling();
        closeApiSheet();
        hideBackCatcher();
        syncPanelVisibility();
        syncSoaSubscriptions();
    }

    @Override
    public void onDestroy() {
        stopSound(); stopUploadServer(); soundList = null;
        running = false;
        if (worker != null) worker.interrupt();
        worker = null;
        if (turnWorker != null) turnWorker.interrupt();
        turnWorker = null;
        caUnregisterTurnEvent();
        teardownSoaListener();
        soa = null;
        if (simReceiver != null) {
            try { ctx.unregisterReceiver(simReceiver); } catch (Throwable ignored) {}
            simReceiver = null;
        }
        if (screenReceiver != null) {
            try { ctx.unregisterReceiver(screenReceiver); } catch (Throwable ignored) {}
            screenReceiver = null;
        }
        hideBackCatcher();
        if (caConn != null) {
            try { ctx.unbindService(caConn); } catch (Throwable ignored) {}
            caConn = null;
        }
        if (caConn2 != null) {
            try { ctx.unbindService(caConn2); } catch (Throwable ignored) {}
            caConn2 = null;
        }
        if (caConn3 != null) {
            try { ctx.unbindService(caConn3); } catch (Throwable ignored) {}
            caConn3 = null;
        }
        caBinder = null;
        caOk = false;
        caBinder2 = null;
        caOk2 = false;
        caBinder3 = null;
        caOk3 = false;
        hudDebugAuto = false;
        hudDebugManual = false;
        hudAutoPaused = false;
        hudAutoSide = 0;
        hudAutoSuppressed = false;
        hudAutoPlainFallback = false;
        hudAutoOffAt = 0;
        HudCameraPush.stop();
        if (HudTakeover.isRunning()) {
            HudTakeover.stop();
            HudProxyVpnService.stop();
        }
        HudTestPush.stop();
        HudProxyVpnService.setSniffListener(null);
        suppressNaviHud(false);
        if (camera != null) camera.release();
        if (panel != null) panel.release();
        dismissPresentation();
    }

    private void migratePrefs() {
        if (!sp.contains("mirror_left") && !sp.contains("mirror_right")) {
            boolean m = sp.getBoolean("mirror", true);
            sp.edit().putString("mirror_left", m ? "h" : "none")
                    .putString("mirror_right", m ? "h" : "none").apply();
        }
        if (!sp.contains("panel")) sp.edit().putBoolean("panel", true).apply();
        int d = sp.getInt("delay", 0);
        if (d != 0 && d != 500 && d != 1000 && d != 2000 && d != 3000) {
            sp.edit().putInt("delay", 1000).apply();
        }
        // 旧版默认宽高迁移为摄像头 16:9 比例（高 254 撑满 -> 宽 452）
        int hw = sp.getInt("hud_w", 0), hh = sp.getInt("hud_h", 0);
        if (hw > 0 && hh > 0 && (hw == 753 || hw == 250 || hw == 660 || hw == 730 || hw == 243
                || hh == 220 || hh == 200 || (hh == 254 && hw != 452))) {
            sp.edit().putInt("hud_w", 452).putInt("hud_h", 254).apply();
        }
    }

    // ================================================================ 主题 / 样式

    private void resolveTheme() {
        themeMode = sp.getString("theme", THEME_SYSTEM);
        if (THEME_DARK.equals(themeMode)) {
            darkNow = true;
        } else if (THEME_LIGHT.equals(themeMode)) {
            darkNow = false;
        } else {
            int mode = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            darkNow = mode == Configuration.UI_MODE_NIGHT_YES;
        }
    }

    private void applyPalette() {
        if (darkNow) {
            cBg = 0xFF111315; cCard = 0xFF1D2023; cBorder = 0xFF30353A; cTabBg = 0xFF273441;
            cText = 0xFFDCE2EA; cSub = 0xFFA8B2C1; cAccent = 0xFF94B5DB;
            cOff = 0xFF6B7684; cRipple = 0x20FFFFFF;
        } else {
            cBg = 0xFFF3F5F8; cCard = 0xFFFFFFFF; cBorder = 0xFFE3E8EF; cTabBg = 0xFFE8F0FF;
            cText = 0xFF182230; cSub = 0xFF526173; cAccent = 0xFF245DC8;
            cOff = 0xFF9CA3AF; cRipple = 0x22000000;
        }
    }

    private static final int POWER_MODE_IDLE = 0;
    private static final int POWER_MODE_DISCHARGE = 1;
    private static final int POWER_MODE_CHARGE = 2;
    private static final int POWER_MODE_REGEN = 3;

    /** 功率四态强调色：放电暖橙、驻车充电薄荷绿、行驶回收青蓝、静置中性灰蓝。 */
    private int powerAccentColor(int mode) {
        if (mode == POWER_MODE_DISCHARGE) return darkNow ? 0xFFFFBB70 : 0xFFAE5007;
        if (mode == POWER_MODE_CHARGE) return darkNow ? 0xFF5FE1BF : 0xFF00785F;
        if (mode == POWER_MODE_REGEN) return darkNow ? 0xFF72D9F5 : 0xFF0B79A3;
        return cSub;
    }

    /** 与左右卡同亮度等级的柔光渐变起点；回收偏青蓝，与右侧电量的绿色区分。 */
    private int powerTintColor(int mode) {
        if (mode == POWER_MODE_DISCHARGE) return darkNow ? 0xFF2E261E : 0xFFFFF1E4;
        if (mode == POWER_MODE_CHARGE) return darkNow ? 0xFF17302D : 0xFFE7F7F1;
        if (mode == POWER_MODE_REGEN) return darkNow ? 0xFF152D3A : 0xFFE4F2FD;
        return darkNow ? 0xFF232A33 : 0xFFF1F4FA;
    }

    private static int blendColor(int from, int to, float fraction) {
        float f = Math.max(0f, Math.min(1f, fraction));
        int a = (int)(((from >>> 24) & 0xFF) + (((to >>> 24) & 0xFF) - ((from >>> 24) & 0xFF)) * f + .5f);
        int r = (int)(((from >>> 16) & 0xFF) + (((to >>> 16) & 0xFF) - ((from >>> 16) & 0xFF)) * f + .5f);
        int g = (int)(((from >>> 8) & 0xFF) + (((to >>> 8) & 0xFF) - ((from >>> 8) & 0xFF)) * f + .5f);
        int b = (int)((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * f + .5f);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private void applyPowerCardTintColors(int tintColor, int cardColor) {
        if (powerCardPanel == null) return;
        GradientDrawable background = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{tintColor, cardColor});
        background.setCornerRadius(dp(18));
        powerCardPanel.setBackground(background);
    }

    private void applyPowerCardTint(int mode) {
        applyPowerCardTintColors(powerTintColor(mode), cCard);
    }

    private ColorStateList tint() {
        return new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{cAccent, cOff});
    }

    private int dp(float v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density * SCALE + 0.5f);
    }

    private TextView tv(String text, float size, int color, boolean bold) {
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextSize(size * SCALE);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(2), 0, dp(2));
        return t;
    }

    private GradientDrawable round(int fill, int stroke, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    private LinearLayout card(String title) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(round(cCard, 0, 16));
        int pad = dp(16);
        box.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        box.setLayoutParams(lp);
        box.addView(tv(title, 19, cText, true));
        return box;
    }

    private void note(LinearLayout parent, String s) {
        TextView t = tv(s, 14, cSub, false);
        t.setLineSpacing(dp(3), 1f);
        t.setPadding(0, dp(8), 0, dp(8));
        parent.addView(t);
    }

    private LinearLayout hrow(LinearLayout parent) {
        LinearLayout r = new LinearLayout(ctx);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(10), 0, 0);
        parent.addView(r);
        return r;
    }

    private void styleSwitch(Switch sw, String text) {
        sw.setText(text);
        sw.setMinHeight(dp(64));
        sw.setTextSize(16 * SCALE);
        sw.setTextColor(cText);
        sw.setPadding(0, dp(8), 0, dp(8));
        sw.setSwitchPadding(dp(12));
        sw.setSwitchMinWidth(dp(50));
        sw.setThumbTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{cAccent, cOff}));
        sw.setTrackTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{darkNow ? 0xFF395B82 : 0xFFB8D3FA, darkNow ? 0xFF434C59 : 0xFFDCE2EA}));
    }

    private Button mkButton(String text, boolean primary) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setContentDescription("dbg:btn:" + text);
        b.setAllCaps(false);
        b.setTextSize(14 * SCALE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setMinHeight(dp(52));
        b.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{cSub, primary ? (darkNow ? cText : Color.WHITE) : cAccent}));
        b.setBackground(new RippleDrawable(
                ColorStateList.valueOf(cRipple),
                round(primary ? (darkNow ? 0xFF315782 : cAccent) : cTabBg, 0, 14),
                null));
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        b.setStateListAnimator(null);
        return b;
    }

    private Button primary(String text, View.OnClickListener l) {
        Button b = mkButton(text, true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        b.setLayoutParams(lp);
        b.setOnClickListener(l);
        return b;
    }

    private Button ghost(String text, View.OnClickListener l) {
        Button b = mkButton(text, false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        b.setLayoutParams(lp);
        b.setOnClickListener(l);
        return b;
    }

    private void addWide(LinearLayout row, View v, float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, weight);
        lp.rightMargin = dp(8);
        v.setLayoutParams(lp);
        row.addView(v);
    }

    private RadioButton radio(String text, int id, boolean checked) {
        RadioButton rb = new RadioButton(ctx);
        rb.setText(text);
        rb.setMinHeight(dp(48));
        rb.setTextSize(15 * SCALE);
        rb.setPadding(dp(6), dp(6), dp(8), dp(6));
        rb.setTextColor(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{cAccent, cText}));
        android.graphics.drawable.StateListDrawable option = new android.graphics.drawable.StateListDrawable();
        option.addState(new int[]{android.R.attr.state_checked}, round(cTabBg, 0, 12));
        option.addState(new int[]{}, round(Color.TRANSPARENT, 0, 12));
        rb.setBackground(new RippleDrawable(ColorStateList.valueOf(cRipple), option, null));
        rb.setButtonTintList(tint());
        rb.setId(id);
        rb.setChecked(checked);
        return rb;
    }

    // ================================================================ 界面骨架

    // 24-unit outline symbols, rendered at the host density.
    private android.graphics.drawable.Drawable symbol(int id, int color, int size) {
        int px = dp(size);
        Bitmap bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bitmap);
        c.scale(px / 24f, px / 24f);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeWidth(1.75f);
        p.setColor(color);
        switch (id) {
            case 0: // dial
                c.drawArc(2, 3, 22, 23, 145, 250, false, p);
                c.drawLine(12, 13, 17, 8, p);
                c.drawCircle(12, 13, 1, p);
                c.drawLine(6, 19, 18, 19, p);
                break;
            case 1: // connectors
                c.drawLines(new float[]{8,6,2,12, 2,12,8,18, 16,6,22,12, 22,12,16,18, 10,19,14,5}, p);
                break;
            case 2:
                c.drawRoundRect(2, 4, 22, 20, 3, 3, p);
                c.drawRoundRect(11, 10, 19, 17, 1, 1, p);
                break;
            case 3:
                c.drawRoundRect(2, 5, 22, 19, 3, 3, p);
                c.drawCircle(12, 12, 4, p);
                c.drawPoint(18, 8, p);
                break;
            case 4:
                c.drawRoundRect(2, 3, 22, 17, 3, 3, p);
                c.drawLine(8, 21, 16, 21, p);
                break;
            case 5:
                c.drawLines(new float[]{2,10,4,5, 4,5,20,5, 20,5,22,10, 3,18,21,18,
                        9,12,12,9, 12,9,15,12, 12,9,12,15}, p);
                break;
            case 6:
                int[] heights = {3, 7, 10, 5, 2};
                for (int i = 0; i < heights.length; i++) {
                    int h = heights[i];
                    c.drawLine(4 + i * 4, 12 - h, 4 + i * 4, 12 + h, p);
                }
                break;
            case 7:
                for (int y = 6; y <= 18; y += 6) {
                    int x = y == 12 ? 16 : 8;
                    c.drawLine(3, y, x - 2, y, p);
                    c.drawCircle(x, y, 2, p);
                    c.drawLine(x + 2, y, 21, y, p);
                }
                break;
            case 8:
                c.drawRoundRect(2, 6, 19, 18, 2, 2, p);
                c.drawLine(22, 10, 22, 14, p);
                break;
            case 9:
                c.drawLines(new float[]{4,20,9,4, 20,20,15,4, 12,6,12,9, 12,14,12,18}, p);
                break;
        }
        android.graphics.drawable.BitmapDrawable icon =
                new android.graphics.drawable.BitmapDrawable(ctx.getResources(), bitmap);
        icon.setBounds(0, 0, px, px);
        return icon;
    }

    private int pageWidth;

    private LinearLayout column() {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        return box;
    }

    private void pair(LinearLayout parent, View first, View second) {
        if (pageWidth < dp(680)) {
            parent.addView(first);
            parent.addView(second);
            return;
        }
        LinearLayout row = new LinearLayout(ctx);
        parent.addView(row);
        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, -2, 1);
        left.rightMargin = dp(16);
        left.topMargin = dp(16);
        row.addView(first, left);
        LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, -2, 1);
        right.topMargin = dp(16);
        row.addView(second, right);
    }

    private void buildUi(ViewGroup host) {
        hideBackCatcher();
        host.setBackgroundColor(cBg);
        LinearLayout rootAll = new LinearLayout(ctx);
        host.addView(rootAll, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        int width = host.getWidth() - host.getPaddingLeft() - host.getPaddingRight();
        if (width <= 0) width = Math.round(ctx.getResources().getConfiguration().screenWidthDp
                * ctx.getResources().getDisplayMetrics().density);
        boolean side = width >= dp(720);
        int rail = side ? dp(width >= dp(960) ? 176 : 144) : 0;
        pageWidth = width - rail - dp(40);
        rootAll.setOrientation(side ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        LinearLayout nav = column();
        nav.setBackgroundColor(cCard);
        rootAll.addView(nav, new LinearLayout.LayoutParams(side ? rail : -1, side ? -1 : -2));
        tabBarRef = nav;
        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(side ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(14), dp(10), dp(10), dp(8));
        head.addView(tv("Q07", 24, cText, true));
        tvStatus = tv("  ·  v" + appVersionName(), 14, cSub, false);
        head.addView(tvStatus);
        nav.addView(head);

        FrameLayout viewport = side ? new ScrollView(ctx) : new android.widget.HorizontalScrollView(ctx);
        nav.addView(viewport, side ? new LinearLayout.LayoutParams(-1, 0, 1)
                : new LinearLayout.LayoutParams(-1, -2));
        LinearLayout tabBar = new LinearLayout(ctx) {
            private final GradientDrawable marker = round(cTabBg, 0, 12);
            @Override protected void dispatchDraw(Canvas canvas) {
                View active = tabViews[curTab];
                if (active != null && active.getParent() == this) {
                    marker.setBounds(active.getLeft(), active.getTop(), active.getRight(), active.getBottom());
                    canvas.save();
                    canvas.translate(navOffsetX, navOffsetY);
                    marker.draw(canvas);
                    canvas.restore();
                }
                super.dispatchDraw(canvas);
            }
        };
        tabBar.setOrientation(side ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        viewport.addView(tabBar, new FrameLayout.LayoutParams(side ? -1 : -2, -2));
        tabBar.setPadding(dp(8), dp(4), dp(8), dp(8));
        for (int idx : new int[]{0, 2, 3, 4, 5, 6, 1, 7}) {
            TextView t = tv(TABS[idx], 16, cSub, false);
            t.setContentDescription("dbg:tab:" + TAB_IDS[idx]);
            t.setGravity(side ? Gravity.START | Gravity.CENTER_VERTICAL : Gravity.CENTER);
            t.setCompoundDrawables(symbol(idx, cSub, 21), null, null, null);
            t.setCompoundDrawablePadding(dp(8));
            t.setFocusable(true);
            t.setMinHeight(dp(56));
            t.setPadding(dp(10), dp(8), dp(10), dp(8));
            t.setOnClickListener(v -> switchTab(idx));
            tabBar.addView(t, new LinearLayout.LayoutParams(side ? -1 : -2, -2));
            tabViews[idx] = t;
        }

        LinearLayout body = column();
        rootAll.addView(body, side ? new LinearLayout.LayoutParams(0, -1, 1)
                : new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout content = column();
        body.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        contentRef = content;

        for (int i = 0; i < TABS.length; i++) {
            ScrollView sc = new ScrollView(ctx);
            LinearLayout page = new LinearLayout(ctx);
            page.setOrientation(LinearLayout.VERTICAL);
            page.setPadding(dp(20), dp(12), dp(20), dp(28));
            if (i > 1) page.addView(tv(TABS[i], 24, cText, true));
            sc.addView(page);
            sc.setVisibility(i == 0 ? View.VISIBLE : View.GONE);
            content.addView(sc, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
            pages[i] = page;
        }

        liveVals.clear();
        liveAll.clear();
        buildDataPage(pages[0]);
        buildApiPage(pages[1]);
        buildPanelPage(pages[2]);
        buildCameraPage(pages[3]);
        buildDisplayPage(pages[4]);
        buildHudPage(pages[5]);
        buildSoundSettings(pages[6]);
        buildSettingsPage(pages[7]);
        switchTab(Math.max(0, Math.min(curTab, TABS.length - 1)));
    }

    private float navOffsetX, navOffsetY;
    private android.animation.ValueAnimator navMotion;

    private void switchTab(int idx) {
        stopSound();
        boolean moving = idx != curTab && tabViews[idx].isLaidOut()
                && android.animation.ValueAnimator.areAnimatorsEnabled();
        if (navMotion != null) navMotion.cancel();
        TextView next = tabViews[idx];
        float dx = tabViews[curTab].getX() + navOffsetX - next.getX();
        float dy = tabViews[curTab].getY() + navOffsetY - next.getY();
        navOffsetX = navOffsetY = 0;
        if (moving) {
            navMotion = android.animation.ValueAnimator.ofFloat(1, 0);
            navMotion.setDuration(180);
            navMotion.addUpdateListener(a -> {
                float fraction = (float) a.getAnimatedValue();
                navOffsetX = dx * fraction;
                navOffsetY = dy * fraction;
                if (next.getParent() instanceof View) ((View) next.getParent()).invalidate();
            });
            navMotion.start();
        }
        curTab = idx;
        if (uiVisible) syncPanelVisibility();
        for (int i = 0; i < TABS.length; i++) {
            ScrollView sc = (ScrollView) pages[i].getParent();
            sc.setVisibility(i == idx ? View.VISIBLE : View.GONE);
            boolean on = i == idx;
            sc.animate().cancel();
            sc.setAlpha(on && moving ? .55f : 1f);
            if (on && moving) sc.animate().alpha(1f).setDuration(180).start();
            TextView tab = tabViews[i];
            tab.setSelected(on);
            tab.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tab.setTextColor(on ? cAccent : cSub);
            tab.getCompoundDrawables()[0].setTint(on ? cAccent : cSub);
            tab.setBackground(new RippleDrawable(ColorStateList.valueOf(cRipple),
                    round(Color.TRANSPARENT, 0, 12), null));
            if (on) tab.post(() -> tab.requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, tab.getWidth(), tab.getHeight()), true));
        }
        if (idx == 5) {
            try { HudProxyVpnService.replaySniff(); } catch (Throwable ignored) {}
        }
        syncApiPolling();
        syncBackCatcher();
    }

    private void rebuildUi() {
        if (container == null) return;
        apiSheet = null;
        sheetSet = null;
        sheetJsonEt = null;
        sheetForm = null;
        sheetStatus = null;
        sheetWidgets.clear();
        container.removeAllViews();
        pages = new LinearLayout[TABS.length];
        tabViews = new TextView[TABS.length];
        buildUi(container);
    }

    // ================================================================ 数据页

    private EnergyFlow flow;
    private MeterStrip batteryLevel, speedLevel;

    private final class MeterStrip extends View {
        private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean battery;
        private float fraction;
        private int tint;

        MeterStrip(boolean battery) {
            super(ctx);
            this.battery = battery;
        }

        void display(float value) {
            setVisibility(Float.isFinite(value) ? VISIBLE : INVISIBLE);
            if (!Float.isFinite(value)) return;
            fraction = Math.max(0, Math.min(1, value / (battery ? 100f : 240f)));
            tint = battery ? (value <= 20 ? (darkNow ? 0xFFFFBC75 : 0xFFAA5009)
                    : (darkNow ? 0xFF68D5BA : 0xFF00785F)) : cAccent;
            if (battery) liveVals.get("电量").setTextColor(tint);
            invalidate();
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            if (!battery && w > 0) ink.setShader(new android.graphics.LinearGradient(
                    0, 0, w, 0, cAccent, darkNow ? 0xFF75D5D1 : 0xFF16AFA8,
                    android.graphics.Shader.TileMode.CLAMP));
        }

        @Override protected void onDraw(Canvas canvas) {
            float y = getHeight() * .5f, half = dp(battery ? 6 : 3);
            int count = battery ? 20 : 1;
            float pitch = getWidth() / (float) count;
            float gap = battery ? dp(2) : 0;
            android.graphics.Shader gradient = ink.getShader();
            for (int i = 0; i < count; i++) {
                float left = i * pitch, right = left + pitch - gap;
                ink.setShader(null);
                ink.setColor(darkNow ? 0xFF394149 : 0xFFD6E1E7);
                canvas.drawRoundRect(left, y - half, right, y + half, dp(2), dp(2), ink);
                float fill = Math.min(1, fraction * count - i);
                if (fill <= 0) continue;
                ink.setShader(gradient);
                ink.setColor(tint);
                canvas.drawRoundRect(left, y - half, left + (right - left) * fill,
                        y + half, dp(2), dp(2), ink);
            }
            ink.setShader(gradient);
        }
    }

    // Direction comes from the existing BCU status, including its idle dead band.
    private final class EnergyFlow extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int direction;
        private int mode = POWER_MODE_IDLE;
        private String lastState;
        private long lastFrame;
        private float phase, rate;
        private int currentAccent;
        private int currentTint;
        private android.animation.ValueAnimator colorAnimator;
        private final Paint icon = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path body = new android.graphics.Path();
        private final android.graphics.Path bolt = new android.graphics.Path();

        private void drawEndpoints(Canvas c, float x, float y) {
            icon.setColor(cText);
            icon.setStyle(Paint.Style.STROKE);
            icon.setStrokeWidth(2.0f);
            icon.setStrokeJoin(Paint.Join.ROUND);
            icon.setStrokeCap(Paint.Cap.ROUND);
            c.save();
            c.translate(x, y);
            c.scale(dp(44) / 52f, dp(44) / 52f);
            c.drawPath(body, icon);
            c.drawCircle(-14, 7, 4.5f, icon);
            c.drawCircle(14, 7, 4.5f, icon);
            c.drawLine(-18, -2, 13, -2, icon);
            c.drawLine(-4, -10, -4, -2, icon);
            c.drawLine(19, 1, 23, 1, icon);
            c.restore();
            c.save();
            c.translate(getWidth() - x, y);
            c.scale(dp(44) / 52f, dp(44) / 52f);
            c.drawRoundRect(-20, -12, 17, 12, 4, 4, icon);
            c.drawLine(21, -4, 21, 4, icon);
            icon.setStyle(Paint.Style.FILL);
            icon.setColor(direction == 0 ? cSub : paint.getColor());
            icon.setAlpha(255);
            c.drawPath(bolt, icon);
            c.restore();
        }

        EnergyFlow() {
            super(ctx);
            body.moveTo(-19, 7);
            body.lineTo(-24, 6);
            body.lineTo(-24, -3);
            body.lineTo(-14, -10);
            body.quadTo(-6, -13, 4, -10);
            body.lineTo(14, -3);
            body.quadTo(25, -2, 24, 6);
            body.lineTo(19, 7);
            body.moveTo(-9, 7);
            body.lineTo(9, 7);
            bolt.moveTo(1, -9);
            bolt.lineTo(-9, 2);
            bolt.lineTo(-3, 2);
            bolt.lineTo(-5, 9);
            bolt.lineTo(6, -2);
            bolt.lineTo(0, -2);
            bolt.close();
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(dp(2));
            currentAccent = powerAccentColor(POWER_MODE_IDLE);
            currentTint = powerTintColor(POWER_MODE_IDLE);
        }

        void display(String state) {
            if (state.equals(lastState)) return;
            lastState = state;
            int nextMode;
            if ("放电".equals(state)) {
                direction = -1;
                nextMode = POWER_MODE_DISCHARGE;
            } else if ("回收".equals(state) || "能量回收".equals(state)) {
                direction = 1;
                nextMode = POWER_MODE_REGEN;
            } else if ("充电".equals(state)) {
                direction = 1;
                nextMode = POWER_MODE_CHARGE;
            } else {
                direction = 0;
                nextMode = POWER_MODE_IDLE;
            }
            mode = nextMode;
            tvPackPowerLabel.setText(mode == POWER_MODE_CHARGE ? "充入功率"
                    : mode == POWER_MODE_REGEN ? "回收功率"
                    : mode == POWER_MODE_DISCHARGE ? "输出功率" : "电池功率");
            setContentDescription(mode == POWER_MODE_CHARGE ? "充电设备向电池充电"
                    : mode == POWER_MODE_REGEN ? "行驶中能量回收，动能流向电池"
                    : mode == POWER_MODE_DISCHARGE ? "电池向车辆供电"
                    : "—".equals(state) ? "暂无车辆功率数据" : "电池静置");
            // 能量流直接绘制在功率卡片上，不再套一层厚重的独立灰底盒子。
            setBackground(null);
            animateAppearance(powerAccentColor(mode), powerTintColor(mode));
        }

        /** 底色、主数字、流线、状态胶囊共用 240ms 过渡，方向仍立即切换以保持数据实时性。 */
        private void animateAppearance(int targetAccent, int targetTint) {
            if (colorAnimator != null) colorAnimator.cancel();
            final int fromAccent = currentAccent;
            final int fromTint = currentTint;
            if ((fromAccent == targetAccent && fromTint == targetTint) || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
                applyAppearance(targetAccent, targetTint);
                return;
            }
            colorAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f);
            colorAnimator.setDuration(240L);
            colorAnimator.setInterpolator(new android.view.animation.DecelerateInterpolator());
            colorAnimator.addUpdateListener(a -> {
                float f = (Float)a.getAnimatedValue();
                applyAppearance(blendColor(fromAccent, targetAccent, f), blendColor(fromTint, targetTint, f));
            });
            colorAnimator.start();
        }

        private void applyAppearance(int accent, int tintColor) {
            currentAccent = accent;
            currentTint = tintColor;
            paint.setColor(accent);
            applyPowerCardTintColors(tintColor, cCard);
            TextView status = liveVals.get("充放电方向");
            if (status != null) {
                status.setTextColor(accent);
                status.setBackground(round((accent & 0xFFFFFF) | 0x19000000, 0, 12));
            }
            TextView powerValue = liveVals.get("电池功率");
            if (powerValue != null) powerValue.setTextColor(mode == POWER_MODE_IDLE ? cText : accent);
            invalidate();
        }

        @Override protected void onDetachedFromWindow() {
            if (colorAnimator != null) colorAnimator.cancel();
            colorAnimator = null;
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas canvas) {
            // 不再绘制“车辆 / 电池”文字，两端图标整体垂直居中，留出更干净的横向能量流区域。
            float y = getHeight() / 2f;
            float edge = dp(32);
            drawEndpoints(canvas, edge, y);
            float left = edge + dp(30);
            float length = getWidth() - 2 * left;
            if (length <= 0) return;
            if (direction < 0) canvas.scale(-1, 1, getWidth() / 2f, y);
            paint.setAlpha(direction == 0 ? 65 : 45);
            canvas.drawLine(left, y, left + length, y, paint);
            if (direction == 0) return;
            boolean moving = android.animation.ValueAnimator.areAnimatorsEnabled() && isShown();
            long now = getDrawingTime();
            if (moving) phase = (phase + Math.min(64L, now - lastFrame) * rate / 1000f) % 1f;
            else phase = .5f;
            lastFrame = now;
            int count = Math.max(2, Math.round(length / dp(26)));
            for (int i = 0; i < count; i++) {
                float progress = (i + phase) / count;
                float x = left + progress * length;
                float fade = Math.min(1, 6 * Math.min(progress, 1 - progress));
                paint.setAlpha((int) (35 * fade));
                canvas.drawCircle(x, y, dp(6), paint);
                paint.setAlpha((int) (255 * fade));
                canvas.drawLine(x - dp(3), y - dp(5), x + dp(2), y, paint);
                canvas.drawLine(x - dp(3), y + dp(5), x + dp(2), y, paint);
            }
            if (moving) postInvalidateOnAnimation();
        }
    }

    private TextView reading(String key, int size, int color) {
        TextView value = tv("—", size, color, true);
        value.setFontFeatureSettings("tnum");
        liveVals.put(key, value);
        List<TextView> bound = liveAll.get(key);
        if (bound == null) {
            bound = new ArrayList<>();
            liveAll.put(key, bound);
        }
        bound.add(value);
        return value;
    }

    private LinearLayout metricPanel(LinearLayout strip, boolean wide, String title, int icon, int tint) {
        LinearLayout box = column();
        box.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable background = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{tint, cCard});
        background.setCornerRadius(dp(18));
        box.setBackground(background);
        box.setElevation(dp(2));
        box.setOutlineAmbientShadowColor(0x332B4660);
        box.setOutlineSpotShadowColor(0x222B4660);
        TextView label = tv(title, 16, cSub, true);
        label.setCompoundDrawables(symbol(icon, cSub, 21), null, null, null);
        label.setCompoundDrawablePadding(dp(8));
        if (title.equals("电池功率") || title.equals("车速")) {
            boolean gear = title.equals("车速");
            if (!gear) tvPackPowerLabel = label;
            LinearLayout top = new LinearLayout(ctx);
            top.setGravity(Gravity.CENTER_VERTICAL);
            top.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
            TextView state = reading(gear ? "挡位" : "充放电方向", gear ? 15 : 13, gear ? cAccent : cSub);
            if (gear) {
                state.setBackground(round(cCard, 0, 9));
                state.setGravity(Gravity.CENTER);
                state.setMinWidth(dp(38));
            }
            state.setPadding(dp(8), dp(2), dp(8), dp(2));
            top.addView(state, new LinearLayout.LayoutParams(-2, -2));
            box.addView(top);
        } else {
            box.addView(label);
        }
        LinearLayout.LayoutParams lp = wide ? new LinearLayout.LayoutParams(0, -1, 1)
                : new LinearLayout.LayoutParams(-1, -2);
        if (strip.getChildCount() > 0) {
            if (wide) lp.leftMargin = dp(12); else lp.topMargin = dp(10);
        }
        strip.addView(box, lp);
        return box;
    }

    private void headline(LinearLayout box, String key, int size, int color) {
        TextView value = reading(key, size, color);
        value.setTag(new NumericTransition(value, key));
        value.setGravity(Gravity.CENTER_VERTICAL);
        value.setMaxLines(1);
        value.setAutoSizeTextTypeUniformWithConfiguration(dp(16), dp(size), 1,
                android.util.TypedValue.COMPLEX_UNIT_PX);
        box.addView(value, new LinearLayout.LayoutParams(-1, dp(82)));
    }

    private void dataRow(LinearLayout parent, String key) {
        LinearLayout line = hrow(parent);
        line.setPadding(0, dp(5), 0, dp(5));
        line.setMinimumHeight(dp(44));
        addWide(line, tv(key, 15, cSub, false), 1);
        boolean range = "剩余里程".equals(key);
        TextView value = reading(key, range ? 24 : 19, range ? cAccent : cText);
        if (!"充电状态".equals(key) && !"预计放电时间".equals(key)
                && !"电源".equals(key) && !"转向灯".equals(key)
                && !"电池健康度".equals(key)) {
            value.setTag(new NumericTransition(value, key));
        }
        value.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        line.addView(value, new LinearLayout.LayoutParams(0, -2, 1.2f));
    }

    private LinearLayout dataGroup(String name, String... keys) {
        LinearLayout box = card(name);
        for (int i = 0; i < keys.length; i++) {
            if (i > 0) {
                View divider = new View(ctx);
                divider.setBackgroundColor(cBorder);
                box.addView(divider, new LinearLayout.LayoutParams(-1, 1));
            }
            dataRow(box, keys[i]);
        }
        return box;
    }

    private void buildDataPage(LinearLayout page) {
        LinearLayout header = hrow(page);
        addWide(header, tv("车辆数据", 24, cText, true), 1);
        boolean wide = pageWidth >= dp(690);
        LinearLayout strip = new LinearLayout(ctx);
        strip.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        page.addView(strip);
        LinearLayout drive = metricPanel(strip, wide, "车速", 9, darkNow ? 0xFF202C39 : 0xFFEAF2FD);
        headline(drive, "车速", 58, cAccent);
        speedLevel = new MeterStrip(false);
        drive.addView(speedLevel, new LinearLayout.LayoutParams(-1, dp(44)));
        dataRow(drive, "总里程");

        LinearLayout power = metricPanel(strip, wide, "电池功率", 0, powerTintColor(POWER_MODE_IDLE));
        powerCardPanel = power;
        applyPowerCardTint(POWER_MODE_IDLE);
        headline(power, "电池功率", 48, cText);
        flow = new EnergyFlow();
        // 与左右卡的 44dp 进度条占同一行，底部再对齐一行辅助数据，三张卡共用同一三段式节奏。
        power.addView(flow, new LinearLayout.LayoutParams(-1, dp(44)));
        dataRow(power, "电池电流");

        int green = darkNow ? 0xFF5FE1BF : 0xFF00785F;
        LinearLayout battery = metricPanel(strip, wide, "电量", 8, darkNow ? 0xFF1B302C : 0xFFEAF8F3);
        headline(battery, "电量", 50, green);
        batteryLevel = new MeterStrip(true);
        battery.addView(batteryLevel, new LinearLayout.LayoutParams(-1, dp(44)));
        dataRow(battery, "剩余里程");

        strip.setAlpha(0f);
        strip.setTranslationY(dp(8));
        strip.animate().alpha(1f).translationY(0).setDuration(350).start();
        TextView details = tv("速度条满格为 240 km/h，电量条每格 5%。\n正值充电，负值放电。方向按电池电流判断，包含能量回收。\n电池功率 = 电池总压 × 总电流（BCU 实时）\n电池健康度 SOH 来自 BCU 的 BcuSoh 信号（CAN 0x2A5）。\nSOA 0.5 秒刷新，CA 充电功率 2 秒刷新。", 14, cSub, false);
        details.setVisibility(View.GONE);
        TextView toggle = tv("查看公式与刷新频率", 14, cAccent, true);
        toggle.setMinHeight(dp(48));
        toggle.setGravity(Gravity.CENTER_VERTICAL);
        toggle.setOnClickListener(v -> {
            boolean open = details.getVisibility() == View.GONE;
            details.setVisibility(open ? View.VISIBLE : View.GONE);
            toggle.setText(open ? "收起说明" : "查看公式与刷新频率");
        });
        header.addView(toggle);
        page.addView(details);

        pair(page, dataGroup("动力电池", "电池电压", "电池电流", "母线电压", "剩余可用能量", "电池健康度"),
                dataGroup("充电与放电", "充电状态", "充电功率", "充电电流", "预计放电时间"));
        pair(page, dataGroup("车辆状态", "电源", "转向灯"),
                dataGroup("发动机", "发动机转速", "目标转速"));
        for (String key : new String[]{"增程器", "媒体"}) {
            LinearLayout box = card(key);
            box.addView(reading(key, 18, cText));
            page.addView(box);
        }

        LinearLayout st = card("运行状态");
        tvCamStatus = tv("摄像头 --", 15, cText, false);
        st.addView(tvCamStatus);
        page.addView(st);
    }

    // ---------------------------------------------------------------- 二级页：行驶服务

    private void showBackCatcher() {
        if (backCatcher != null) return;
        try {
            if (backWm == null) {
                backWm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            }
            backCatcher = new View(ctx) {
                @Override public boolean dispatchKeyEvent(KeyEvent event) {
                    if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                        if (event.getAction() == KeyEvent.ACTION_UP) {
                            if (apiSheet != null) {
                                closeApiSheet();
                            } else if (curTab == TAB_API && apiLevel > 0) {
                                apiBack();
                            }
                        }
                        return true;
                    }
                    return super.dispatchKeyEvent(event);
                }
            };
            backCatcher.setFocusable(true);
            backCatcher.setFocusableInTouchMode(true);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            backWm.addView(backCatcher, lp);
            backCatcher.requestFocus();
        } catch (Throwable t) {
            Log.w(TAG, "back catcher: " + t);
            backCatcher = null;
        }
    }

    private void hideBackCatcher() {
        if (backCatcher == null) return;
        try { if (backWm != null) backWm.removeView(backCatcher); } catch (Throwable ignored) {}
        backCatcher = null;
    }

    /**
     * 按当前页面决定要不要接住系统返回键：
     * 接口页的服务列表/详细数据页需要；接口页第一层（模块列表）交给系统退出。
     */
    private void syncBackCatcher() {
        boolean api = curTab == TAB_API && apiLevel > 0 && uiVisible;
        if (api || apiSheet != null) {
            showBackCatcher();
            if (backCatcher != null) {
                try { backCatcher.requestFocus(); } catch (Throwable ignored) {}
            }
        } else {
            hideBackCatcher();
        }
    }

    private TextView serviceBtn(String label, Runnable action) {
        TextView b = tv(label + "  →", 16, cAccent, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(cRipple), round(cTabBg, 0, 14), null));
        b.setPadding(dp(10), dp(14), dp(10), dp(14));
        b.setOnClickListener(v -> action.run());
        return b;
    }


    // Interpolate only the displayed readings. Battery power uses watts
    // internally so a W/kW change never changes the scale of the animation.
    private final class NumericTransition implements View.OnAttachStateChangeListener {
        private final TextView view;
        private final String key;
        private final android.animation.ValueAnimator animator =
                android.animation.ValueAnimator.ofFloat(0f, 1f);
        private String target = "";
        private float from, to, shown = Float.NaN;

        NumericTransition(TextView view, String key) {
            this.view = view;
            this.key = key;
            view.addOnAttachStateChangeListener(this);
            // 电池功率/电流高频刷新时缩短过渡，避免数值一直追着旧值跑。
            animator.setDuration(("电池功率".equals(key) || "电池电流".equals(key)) ? 80 : 380);
            animator.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
            animator.addUpdateListener(a -> {
                float f = a.getAnimatedFraction();
                shown = from + (to - from) * f;
                // Even a one-point charge change gets a visible transition,
                // without inventing fractional precision for the battery.
                if ("电量".equals(key)) {
                    view.setAlpha(.65f + .35f * Math.abs(2 * f - 1));
                }
                updateMeter();
                showReading(view, key, f >= 1 ? target : format(shown));
            });
        }

        private void updateMeter() {
            if ("电量".equals(key)) batteryLevel.display(shown);
            if ("车速".equals(key)) speedLevel.display(shown);
            if ("电池功率".equals(key)) flow.rate = Float.isFinite(shown)
                    ? .45f + Math.min(1.7f, Math.abs(shown) / 35000f) : 0;
        }

        private String format(float n) {
            if ("电量".equals(key)) return Math.round(n) + " %";
            if ("车速".equals(key)) return String.format(Locale.US, "%.1f km/h", n);
            if (!"电池功率".equals(key)) {
                if (target.endsWith(" rpm")) return Math.round(n) + " rpm";
                if ("总里程".equals(key) && target.endsWith(" km")) {
                    return String.format(Locale.US, "%.1f km", n);
                }
                if (target.endsWith(" km")) return Math.round(n) + " km";
                if (target.endsWith(" kW")) return String.format(Locale.US, "%.2f kW", n);
                if (target.endsWith(" kWh")) return String.format(Locale.US, "%.1f kWh", n);
                if (target.endsWith(" V")) return String.format(Locale.US, "%.1f V", n);
                if (target.endsWith(" A")) return String.format(Locale.US,
                        "电池电流".equals(key) ? "%+.1f A" : "%.1f A", n);
                return target;
            }
            if (Math.abs(n) >= 1000) return String.format(Locale.US, "%+.2f kW", n / 1000);
            int watts = Math.round(n);
            return watts == 0 ? "0 W" : (watts > 0 ? "+" : "") + watts + " W";
        }

        void update(String text) {
            if (text.equals(target)) return;
            animator.cancel();
            view.setAlpha(1f);
            target = text;
            int split = text.indexOf(' ');
            try {
                to = split < 1 ? Float.NaN : Float.parseFloat(text.substring(0, split));
                if ("电池功率".equals(key) && text.endsWith(" kW")) to *= 1000;
            } catch (NumberFormatException ignored) {
                to = Float.NaN;
            }
            if ("发动机转速".equals(key) || !Float.isFinite(shown) || !Float.isFinite(to) || shown == to
                    || !view.isShown() || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
                shown = to;
                updateMeter();
                showReading(view, key, text);
                return;
            }
            // Never display a previous direction's sign under the new flow label.
            from = ("电池功率".equals(key) || "电池电流".equals(key)) && shown * to < 0 ? 0 : shown;
            animator.start();
        }

        @Override public void onViewAttachedToWindow(View v) {}
        @Override public void onViewDetachedFromWindow(View v) {
            if (animator.isStarted()) animator.end();
        }
    }

    private void setVal(String label, String text) {
        if (!soaReady && ("车速".equals(label) || "剩余里程".equals(label)
                || "电量".equals(label) || "总里程".equals(label) || "挡位".equals(label))) text = "—";
        List<TextView> views = liveAll.get(label);
        if (views == null) return;
        for (TextView t : views) {
            if (t.getTag() instanceof NumericTransition) {
                ((NumericTransition) t.getTag()).update(text);
            } else {
                showReading(t, label, text);
            }
        }
    }

    private void showReading(TextView t, String label, String text) {
        if (text.contentEquals(t.getText())) return;
        int unit = text.lastIndexOf(' ');
        if (unit > 0 && t.getTag() instanceof NumericTransition && Character.isDigit(text.charAt(unit - 1))) {
            android.text.SpannableString reading = new android.text.SpannableString(text);
            reading.setSpan(new android.text.style.RelativeSizeSpan(("车速".equals(label) || "电量".equals(label)
                    || "电池功率".equals(label)) ? .56f : .74f), unit, text.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            t.setText(reading);
        } else {
            t.setText(text);
        }
    }

    // ================================================================ 接口页：模块 -> 服务 -> 详细数据

    private File apiModelFile() {
        File dir = new File(host.pluginDir());
        return new File(dir, "api-model.json");
    }

    private void loadApiModel() {
        apiModules.clear();
        apiModelError = "";
        apiScroll.clear();
        apiLastCtx = null;
        apiRenderSeq++;
        File f = apiModelFile();
        if (!f.isFile()) {
            apiModelError = "缺少 " + f.getAbsolutePath()
                    + "\n把 api-model.json 推到该目录后发广播 com.lushu.q07shell.API_RELOAD";
            Log.w(TAG, "api model missing: " + f);
            return;
        }
        try {
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.max(1024, f.length()));
            byte[] buf = new byte[1 << 15];
            int r;
            while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
            in.close();
            JSONObject root = new JSONObject(new String(bos.toByteArray(), "UTF-8"));
            JSONArray mods = root.optJSONArray("modules");
            if (mods == null) {
                apiModelError = "api-model.json 格式不对：没有 modules";
                return;
            }
            for (int i = 0; i < mods.length(); i++) {
                JSONObject mo = mods.optJSONObject(i);
                if (mo == null) continue;
                ApiModule m = new ApiModule();
                m.name = mo.optString("name");
                JSONArray svcs = mo.optJSONArray("services");
                for (int j = 0; svcs != null && j < svcs.length(); j++) {
                    JSONObject so = svcs.optJSONObject(j);
                    if (so == null) continue;
                    ApiService svc = new ApiService();
                    svc.name = so.optString("name");
                    svc.summary = so.optString("summary");
                    JSONArray ks = so.optJSONArray("keys");
                    for (int k = 0; ks != null && k < ks.length(); k++) {
                        JSONObject ko = ks.optJSONObject(k);
                        if (ko == null) continue;
                        ApiKey ak = new ApiKey();
                        String rawKey = ko.optString("k");
                        // 车端 key 大小写敏感：只把开头的 Vehicle. 改成 vehicle.，其余 camelCase 原样保留
                        if (rawKey.startsWith("Vehicle.")) rawKey = "vehicle." + rawKey.substring(8);
                        ak.k = rawKey;
                        ak.label = ko.optString("label", ak.k);
                        ak.desc = ko.optString("desc");
                        ak.unit = ko.optString("unit");
                        ak.section = ko.optString("section");
                        ak.set = ko.optInt("set", -1);
                        ak.param = ko.optInt("param", -1);
                        if (ak.k.isEmpty()) continue;
                        boolean dup = false;
                        for (ApiKey old : svc.keys) {
                            if (old.k.equals(ak.k)) { dup = true; break; }
                        }
                        if (!dup) svc.keys.add(ak);
                    }
                    JSONArray ss = so.optJSONArray("sets");
                    for (int k = 0; ss != null && k < ss.length(); k++) {
                        JSONObject o = ss.optJSONObject(k);
                        if (o == null) continue;
                        ApiSet as = new ApiSet();
                        as.label = o.optString("label", o.optString("method"));
                        as.module = o.optString("module");
                        as.service = o.optString("service");
                        as.method = o.optString("method");
                        as.json = o.optString("json");
                        as.paramsText = o.optString("params_text");
                        Object rawParams = o.opt("params");
                        if (rawParams instanceof JSONArray) {
                            JSONArray ps = (JSONArray) rawParams;
                            for (int pi = 0; pi < ps.length(); pi++) {
                                JSONObject po = ps.optJSONObject(pi);
                                if (po == null) continue;
                                ApiParam ap = new ApiParam();
                                ap.key = po.optString("key");
                                if (ap.key.isEmpty()) continue;
                                ap.label = po.optString("label", ap.key);
                                ap.type = po.optString("type", "string");
                                ap.desc = po.optString("desc");
                                ap.kind = po.optString("kind", "text");
                                ap.unit = po.optString("unit");
                                ap.keyName = po.optString("key_name");
                                if (ap.keyName.startsWith("Vehicle.")) {
                                    ap.keyName = "vehicle." + ap.keyName.substring(8);
                                }
                                ap.required = po.optBoolean("required", false);
                                if (po.has("min") && !po.isNull("min")) {
                                    ap.min = po.optDouble("min");
                                    ap.hasRange = true;
                                }
                                if (po.has("max") && !po.isNull("max")) {
                                    ap.max = po.optDouble("max");
                                    ap.hasRange = true;
                                }
                                ap.step = po.optDouble("step", 1);
                                if (!(ap.step > 0)) ap.step = 1;
                                Object ex = po.opt("example");
                                ap.example = ex == JSONObject.NULL ? null : ex;
                                JSONArray os = po.optJSONArray("options");
                                for (int oi = 0; os != null && oi < os.length(); oi++) {
                                    JSONArray pair = os.optJSONArray(oi);
                                    if (pair != null && pair.length() >= 2) {
                                        ap.options.add(new String[]{pair.optString(0), pair.optString(1)});
                                    }
                                }
                                if ("bool".equals(ap.type) && ap.options.isEmpty()) {
                                    ap.options.add(new String[]{"true", "开"});
                                    ap.options.add(new String[]{"false", "关"});
                                }
                                as.params.add(ap);
                            }
                        } else if (rawParams instanceof String) {
                            as.paramsText = (String) rawParams;
                        }
                        JSONArray sk = o.optJSONArray("keys");
                        for (int ki = 0; sk != null && ki < sk.length(); ki++) {
                            as.keys.add(sk.optString(ki));
                        }
                        if (!as.method.isEmpty()) svc.sets.add(as);
                    }
                    m.services.add(svc);
                }
                apiModules.add(m);
            }
            Log.i(TAG, "api model loaded: " + apiModules.size() + " modules, "
                    + f.length() + " bytes");
        } catch (Throwable t) {
            apiModelError = "解析失败：" + t.getClass().getSimpleName() + ": " + t.getMessage();
            Log.w(TAG, "api model parse", t);
        }
    }

    private void buildApiPage(LinearLayout page) {
        apiPage = page;
        renderApi();
    }

    private String apiCtxKey() {
        if (apiLevel == 2 && apiModule != null && apiService != null) {
            return "2|" + apiModule.name + "|" + apiService.name;
        }
        if (apiLevel == 1 && apiModule != null) {
            return "1|" + apiModule.name;
        }
        return "0";
    }

    private void renderApi() {
        if (apiPage == null) return;
        ScrollView sv = null;
        try {
            sv = (ScrollView) apiPage.getParent();
        } catch (Throwable ignored) {
        }
        // 先记下当前页面的滚动位置，再重建内容
        if (sv != null && apiLastCtx != null) {
            int y = sv.getScrollY();
            apiScroll.put(apiLastCtx, y);
            if (y > 0) Log.i(TAG, "API scroll save " + apiLastCtx + "=" + y);
        }
        apiPage.removeAllViews();
        apiValViews.clear();
        if (apiLevel == 2 && apiService != null) {
            buildApiDetail();
        } else if (apiLevel == 1 && apiModule != null) {
            buildApiServices();
        } else {
            buildApiModules();
        }
        final String newKey = apiCtxKey();
        Integer saved = apiScroll.get(newKey);
        final int target = saved == null ? 0 : Math.max(0, saved);
        apiLastCtx = newKey;
        if (target > 0) Log.i(TAG, "API scroll restore " + newKey + "=" + target);
        final ScrollView fsv = sv;
        if (fsv != null) {
            final int seq = ++apiRenderSeq;
            if (target == 0) {
                fsv.scrollTo(0, 0);
            } else {
                fsv.scrollTo(0, 0);
                fsv.getViewTreeObserver().addOnGlobalLayoutListener(
                        new ViewTreeObserver.OnGlobalLayoutListener() {
                            @Override public void onGlobalLayout() {
                                try {
                                    if (fsv.getViewTreeObserver().isAlive()) {
                                        fsv.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                                    }
                                } catch (Throwable ignored) {
                                }
                                if (seq != apiRenderSeq || !newKey.equals(apiLastCtx)) return;
                                fsv.scrollTo(0, target);
                            }
                        });
            }
        }
        syncBackCatcher();
    }

    private TextView apiBackRow(String text, Runnable action) {
        TextView back = tv("← " + text, 16, cAccent, true);
        back.setPadding(0, dp(14), 0, dp(6));
        back.setOnClickListener(v -> action.run());
        return back;
    }

    private void apiRow(String title, String sub, Runnable action) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(round(cCard, cBorder, 14));
        box.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        box.setLayoutParams(lp);
        box.addView(tv(title, 19, cText, true));
        if (sub != null && !sub.isEmpty()) box.addView(tv(sub, 14, cSub, false));
        box.setOnClickListener(v -> action.run());
        apiPage.addView(box);
    }

    private int apiKeyCount(ApiModule m) {
        int n = 0;
        for (ApiService s : m.services) n += s.keys.size();
        return n;
    }

    private int apiSetCount(ApiModule m) {
        int n = 0;
        for (ApiService s : m.services) n += s.sets.size();
        return n;
    }

    private int apiSetCount(ApiService s) {
        return s == null ? 0 : s.sets.size();
    }

    private void buildApiModules() {
        apiPage.addView(tv("车控接口", 24, cText, true));
        note(apiPage, "按 模块 → 服务 → 详细数据 浏览。只有打开详细数据页才读取车辆信号，返回后立即停止。");
        if (!apiModelError.isEmpty()) {
            TextView err = tv(apiModelError, 13, 0xFFE57373, false);
            err.setPadding(0, dp(10), 0, dp(10));
            apiPage.addView(err);
            TextView reload = serviceBtn("重新加载模型", () -> {
                loadApiModel();
                apiLevel = 0;
                syncApiPolling();
                renderApi();
            });
            apiPage.addView(reload);
            return;
        }
        for (final ApiModule m : apiModules) {
            String sub = m.services.size() + " 个服务";
            if (apiKeyCount(m) > 0) sub += " · " + apiKeyCount(m) + " 项数据";
            if (apiSetCount(m) > 0) sub += " · " + apiSetCount(m) + " 个控制";
            apiRow(m.name, sub, () -> {
                apiModule = m;
                apiService = null;
                apiLevel = 1;
                syncApiPolling();
                renderApi();
            });
        }
    }

    private void buildApiServices() {
        apiPage.addView(apiBackRow("模块", () -> {
            apiLevel = 0;
            apiModule = null;
            syncApiPolling();
            renderApi();
        }));
        apiPage.addView(tv(apiModule.name, 24, cText, true));
        for (final ApiService s : apiModule.services) {
            String sub = s.keys.size() + " 项数据 · " + s.sets.size() + " 个控制";
            if (s.keys.isEmpty() && s.sets.isEmpty()) {
                if (s.summary != null && !s.summary.isEmpty()) {
                    sub = s.summary.length() > 40 ? s.summary.substring(0, 40) + "…" : s.summary;
                } else {
                    sub = "接口说明 · 点击查看";
                }
            }
            apiRow(s.name, sub, () -> {
                apiScroll.remove("2|" + apiModule.name + "|" + s.name);
                apiService = s;
                apiLevel = 2;
                apiSetsOpen = false;
                syncApiPolling();
                renderApi();
            });
        }
    }

    private void buildApiDetail() {
        apiPage.addView(apiBackRow("服务", () -> {
            apiLevel = 1;
            apiService = null;
            syncApiPolling();
            renderApi();
        }));
        apiPage.addView(tv(apiService.name, 24, cText, true));
        apiStatusTv = tv("", 12, cAccent, false);
        apiStatusTv.setPadding(0, dp(2), 0, dp(2));
        apiPage.addView(apiStatusTv);
        if (!apiService.keys.isEmpty()) {
            note(apiPage, "本页可见时才读取（2 秒一次）；返回/切走/退到后台立即停止取数。");
        }

        final int setCount = apiService.sets.size();
        if (setCount > 0) {
            TextView toggle = tv("控制接口（" + setCount + "）  " + (apiSetsOpen ? "收起 ▲" : "展开 ▼"),
                    16, cAccent, true);
            toggle.setPadding(0, dp(14), 0, dp(6));
            toggle.setOnClickListener(v -> {
                apiSetsOpen = !apiSetsOpen;
                renderApi();
            });
            apiPage.addView(toggle);
            if (apiSetsOpen) {
                note(apiPage, "点开控制项可用表单（滑动条/选项）或 JSON 发送；发送需再点一次确认。");
                for (ApiSet s : apiService.sets) buildApiSetCard(s);
            }
        }

        if (apiService.keys.isEmpty()) {
            String s = apiService.summary;
            note(apiPage, s != null && !s.isEmpty() ? s
                    : "该服务没有可读的虚拟车 key（文档只提供独立回调/事件接口）。");
        } else {
            apiPage.addView(tv("实时数据（" + apiService.keys.size() + " 项）", 16, cText, true));
            buildApiKeyGrid(apiService.keys);
        }
    }

    private void buildApiKeyGrid(List<ApiKey> keys) {
        final int COLS = Math.max(1, Math.min(4, pageWidth / dp(190)));
        for (int start = 0; start < keys.size(); start += COLS) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(8);
            apiPage.addView(row, rlp);
            for (int j = 0; j < COLS; j++) {
                int idx = start + j;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (j > 0) lp.leftMargin = dp(8);
                if (idx >= keys.size()) {
                    row.addView(new View(ctx), lp);
                    continue;
                }
                ApiKey ak = keys.get(idx);
                final ApiSet ctrlSet = (apiService != null && ak.set >= 0
                        && ak.set < apiService.sets.size()) ? apiService.sets.get(ak.set) : null;
                LinearLayout box = new LinearLayout(ctx);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setBackground(round(cCard, ctrlSet != null ? cAccent : cBorder, 12));
                box.setPadding(dp(12), dp(9), dp(12), dp(9));
                TextView label = tv(ak.label, 14, cSub, false);
                label.setMaxLines(2);
                box.addView(label);
                TextView value = tv("—", 14, cText, true);
                value.setSingleLine(false);
                value.setMaxLines(3);
                value.setEllipsize(android.text.TextUtils.TruncateAt.END);
                value.setPadding(0, dp(2), 0, 0);
                box.addView(value);
                if (ak.desc != null && !ak.desc.isEmpty()) {
                    TextView d = tv(ak.desc, 14, cSub, false);
                    d.setMaxLines(1);
                    d.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    box.addView(d);
                }
                if (ctrlSet != null) {
                    box.addView(tv("可调 ▸", 9, cAccent, true));
                    final int pidx = ak.param;
                    box.setOnClickListener(v -> showApiSheet(ctrlSet, pidx, ak));
                }
                row.addView(box, lp);
                apiValViews.put(ak.k, value);
            }
        }
    }

    private void buildApiSetCard(final ApiSet s) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(round(cCard, cBorder, 14));
        box.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        box.setLayoutParams(lp);
        box.addView(tv(s.label, 16, cText, true));
        box.addView(tv(s.module + " / " + s.service + " / " + s.method, 10, cSub, false));
        String hint;
        if (s.params.isEmpty()) hint = "JSON 方式  ▸";
        else if (s.params.size() == 1 && "options".equals(s.params.get(0).kind)) hint = "选项 / JSON  ▸";
        else if (s.params.size() == 1 && s.params.get(0).isSlider()) hint = "滑动条 / JSON  ▸";
        else hint = "表单 / JSON  ▸";
        TextView h = tv(hint, 11, cAccent, true);
        h.setPadding(0, dp(6), 0, 0);
        box.addView(h);
        box.setOnClickListener(v -> showApiSheet(s, -1, null));
        apiPage.addView(box);
    }

    // ---------------------------------------------------------------- 控制弹层（表单 / JSON）

    private void closeApiSheet() {
        if (apiSheet == null) return;
        try {
            ViewGroup p = (ViewGroup) apiSheet.getParent();
            if (p != null) p.removeView(apiSheet);
        } catch (Throwable ignored) {
        }
        apiSheet = null;
        sheetSet = null;
        sheetJsonEt = null;
        sheetForm = null;
        sheetStatus = null;
        sheetWidgets.clear();
        syncBackCatcher();
    }

    private void setSheetTabStyle(TextView active, TextView inactive) {
        active.setBackground(round(cAccent, 0, 10));
        active.setTextColor(cBg);
        inactive.setBackground(round(cTabBg, cBorder, 10));
        inactive.setTextColor(cText);
    }

    private void showApiSheet(final ApiSet set, int focusParam, final ApiKey key) {
        if (set == null) return;
        closeApiSheet();
        sheetSet = set;
        sheetWidgets.clear();
        sheetSendArmedAt[0] = 0;
        sheetHasForm = !set.params.isEmpty()
                && (focusParam < 0 || focusParam < set.params.size());

        final FrameLayout overlay = new FrameLayout(ctx);
        overlay.setBackgroundColor(0x99000000);
        overlay.setClickable(true);
        overlay.setOnClickListener(v -> closeApiSheet());

        ScrollView sv = new ScrollView(ctx);
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(cCard, cBorder, 18));
        card.setPadding(dp(20), dp(16), dp(20), dp(16));
        card.setClickable(true);
        sv.addView(card, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        slp.setMargins(dp(45), dp(36), dp(45), dp(36));
        overlay.addView(sv, slp);

        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = tv(key != null ? key.label : set.label, 20, cText, true);
        head.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView x = tv("✕", 22, cSub, false);
        x.setPadding(dp(14), dp(2), dp(4), dp(2));
        x.setOnClickListener(v -> closeApiSheet());
        head.addView(x);
        card.addView(head);
        card.addView(tv(set.module + " / " + set.service + " / " + set.method, 10, cSub, false));
        if (key != null) {
            String cur = apiVals.get(key.k);
            String ct = (cur == null || cur.isEmpty() || isInvalidSignal(cur)) ? "—"
                    : (key.unit != null && !key.unit.isEmpty() ? cur + " " + key.unit : cur);
            TextView cv = tv("当前值：" + ct, 13, cAccent, true);
            cv.setPadding(0, dp(6), 0, 0);
            card.addView(cv);
        }

        final TextView tabForm = tv("表单", 13, Color.WHITE, true);
        final TextView tabJson = tv("JSON", 13, Color.WHITE, true);
        if (sheetHasForm) {
            LinearLayout tabs = new LinearLayout(ctx);
            tabs.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tl.topMargin = dp(10);
            tabs.setLayoutParams(tl);
            tabForm.setGravity(Gravity.CENTER);
            tabJson.setGravity(Gravity.CENTER);
            tabForm.setPadding(0, dp(8), 0, dp(8));
            tabJson.setPadding(0, dp(8), 0, dp(8));
            tabs.addView(tabForm, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            tabs.addView(tabJson, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            card.addView(tabs);
        }

        sheetForm = new LinearLayout(ctx);
        sheetForm.setOrientation(LinearLayout.VERTICAL);
        card.addView(sheetForm);

        sheetJsonEt = new EditText(ctx);
        sheetJsonEt.setTextSize(12 * SCALE);
        sheetJsonEt.setTextColor(cText);
        sheetJsonEt.setHintTextColor(cOff);
        sheetJsonEt.setBackground(round(cBg, cBorder, 10));
        sheetJsonEt.setPadding(dp(10), dp(8), dp(10), dp(8));
        sheetJsonEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        sheetJsonEt.setMinLines(2);
        sheetJsonEt.setMaxLines(5);
        sheetJsonEt.setOnTouchListener((v, ev) -> { hideBackCatcher(); return false; });
        sheetJsonEt.setOnFocusChangeListener((v, has) -> {
            if (has) hideBackCatcher(); else syncBackCatcher();
        });
        LinearLayout.LayoutParams jlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        jlp.topMargin = dp(10);
        card.addView(sheetJsonEt, jlp);

        if (set.paramsText != null && !set.paramsText.isEmpty()) {
            TextView info = tv("文档参数：" + set.paramsText, 9, cOff, false);
            info.setPadding(0, dp(6), 0, 0);
            info.setMaxLines(4);
            card.addView(info);
        }

        sheetStatus = tv("", 12, cSub, false);
        sheetStatus.setPadding(0, dp(8), 0, dp(2));
        card.addView(sheetStatus);

        final Button send = mkButton("发送", true);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(8);
        card.addView(send, blp);

        if (sheetHasForm) {
            List<ApiParam> show = new ArrayList<>();
            if (focusParam >= 0 && focusParam < set.params.size()) {
                show.add(set.params.get(focusParam));
            } else {
                show.addAll(set.params);
            }
            for (int idx = 0; idx < show.size(); idx++) {
                int pIndex = (focusParam >= 0 && focusParam < set.params.size()) ? focusParam : idx;
                buildSheetWidget(sheetForm, show.get(idx), pIndex);
            }
            sheetJsonMode = false;
            sheetJsonEt.setVisibility(View.GONE);
            setSheetTabStyle(tabForm, tabJson);
            sheetJsonEt.setText(previewJsonFromForm());
            tabForm.setOnClickListener(v -> {
                sheetJsonMode = false;
                sheetJsonEt.setVisibility(View.GONE);
                sheetForm.setVisibility(View.VISIBLE);
                setSheetTabStyle(tabForm, tabJson);
            });
            tabJson.setOnClickListener(v -> {
                sheetJsonMode = true;
                sheetJsonEt.setText(previewJsonFromForm());
                sheetForm.setVisibility(View.GONE);
                sheetJsonEt.setVisibility(View.VISIBLE);
                setSheetTabStyle(tabJson, tabForm);
            });
        } else {
            sheetJsonMode = true;
            sheetForm.setVisibility(View.GONE);
            sheetJsonEt.setText((set.json != null && !set.json.isEmpty()) ? set.json : "{}");
        }

        send.setOnClickListener(v -> {
            String payload;
            if (sheetJsonMode) {
                payload = sheetJsonEt.getText().toString().trim();
                if (payload.isEmpty()) payload = "{}";
                try {
                    if (!"null".equals(payload)) new JSONObject(payload);
                } catch (Throwable t) {
                    sheetStatus.setText("JSON 格式不对：" + t.getMessage());
                    toast("JSON 格式不对");
                    return;
                }
            } else {
                try {
                    payload = buildJsonFromForm(false);
                } catch (Throwable t) {
                    sheetStatus.setText(String.valueOf(t.getMessage()));
                    toast(String.valueOf(t.getMessage()));
                    return;
                }
            }
            long now = System.currentTimeMillis();
            if (now - sheetSendArmedAt[0] > 5000) {
                sheetSendArmedAt[0] = now;
                send.setText("再点一次确认下发");
                sheetStatus.setText("将发送：" + payload);
                ui.postDelayed(() -> {
                    if (System.currentTimeMillis() - sheetSendArmedAt[0] >= 5000) send.setText("发送");
                }, 5200);
                return;
            }
            sheetSendArmedAt[0] = 0;
            send.setText("发送");
            sendApiSet(set, payload, sheetStatus);
        });

        container.addView(overlay, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        apiSheet = overlay;
        if (backCatcher != null) {
            try { backCatcher.requestFocus(); } catch (Throwable ignored) {}
        }
    }

    private void buildSheetWidget(LinearLayout parent, final ApiParam p, int pIndex) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(round(cBg, cBorder, 12));
        box.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(8);
        parent.addView(box, blp);

        String headText = p.label;
        if (p.unit != null && !p.unit.isEmpty()) headText += "（" + p.unit + "）";
        box.addView(tv(headText, 14, cText, true));
        if (p.desc != null && !p.desc.isEmpty()) {
            TextView d = tv(p.desc, 10, cSub, false);
            d.setMaxLines(2);
            d.setEllipsize(android.text.TextUtils.TruncateAt.END);
            box.addView(d);
        }

        final SheetWidget w = new SheetWidget();
        w.p = p;
        w.index = pIndex;
        sheetWidgets.add(w);

        String raw = (p.keyName != null && !p.keyName.isEmpty()) ? apiVals.get(p.keyName) : null;
        if (raw != null && (raw.isEmpty() || isInvalidSignal(raw))) raw = null;
        String ex = p.example == null ? null : String.valueOf(p.example);

        String kind = p.kind == null ? "text" : p.kind;
        if ("bool".equals(p.type) || "bool".equals(kind)) {
            final Switch sw = new Switch(ctx);
            sw.setTextColor(cText);
            sw.setTextSize(12 * SCALE);
            boolean init = parseBool(raw != null ? raw : ex);
            sw.setChecked(init);
            sw.setText(init ? "下发：开" : "下发：关");
            sw.setOnCheckedChangeListener((b, checked) -> b.setText(checked ? "下发：开" : "下发：关"));
            box.addView(sw);
            w.sw = sw;
            return;
        }
        if (p.isSlider()) {
            final double init = pickNumber(raw, ex, p);
            w.sliderValue = init;
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            final TextView val = tv(formatNumber(init, p.step)
                    + (p.unit == null ? "" : " " + p.unit), 16, cAccent, true);
            val.setMinWidth(dp(80));
            val.setGravity(Gravity.END);
            final SeekBar sb = new SeekBar(ctx);
            sb.setMax(1000);
            double span = p.max - p.min;
            int prog = span > 0
                    ? (int) Math.round((clamp(init, p.min, p.max) - p.min) / span * 1000.0) : 0;
            sb.setProgress(Math.max(0, Math.min(1000, prog)));
            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    double v = p.min + (p.max - p.min) * (progress / 1000.0);
                    if (p.step > 0) v = Math.round((v - p.min) / p.step) * p.step + p.min;
                    v = clamp(v, p.min, p.max);
                    w.sliderValue = v;
                    val.setText(formatNumber(v, p.step) + (p.unit == null ? "" : " " + p.unit));
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
            row.addView(sb, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            vlp.leftMargin = dp(10);
            row.addView(val, vlp);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(6);
            box.addView(row, rlp);
            box.addView(tv("范围 " + formatNumber(p.min, p.step) + " ~ "
                    + formatNumber(p.max, p.step)
                    + (p.unit == null ? "" : " " + p.unit), 9, cOff, false));
            w.slider = sb;
            w.valueLabel = val;
            return;
        }
        if ("options".equals(kind) && !p.options.isEmpty()) {
            w.options.addAll(p.options);
            if (raw != null) {
                boolean found = false;
                for (String[] o : w.options) {
                    if (sameOption(o[0], raw)) { found = true; break; }
                }
                if (!found) {
                    String lab = raw;
                    try { lab = String.valueOf((long) Double.parseDouble(raw)); } catch (Throwable ignored) {}
                    w.options.add(0, new String[]{raw, lab + "（当前）"});
                }
            }
            w.selectedOption = pickOption(raw, ex, w.options);
            addOptionChips(box, w);
            return;
        }

        final EditText et = new EditText(ctx);
        et.setTextSize(12 * SCALE);
        et.setTextColor(cText);
        et.setHintTextColor(cOff);
        et.setBackground(round(cBg, cBorder, 10));
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        et.setText(raw != null ? raw : (ex != null ? ex : ""));
        boolean numeric = "number".equals(kind) || "int".equals(p.type) || "number".equals(p.type);
        et.setHint(numeric ? "0" : "文本");
        if (numeric) {
            int it = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED;
            if ("number".equals(p.type) || "number".equals(kind)) it |= InputType.TYPE_NUMBER_FLAG_DECIMAL;
            et.setInputType(it);
        } else {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        }
        et.setSingleLine(numeric);
        et.setMaxLines(numeric ? 1 : 3);
        et.setOnTouchListener((v, ev) -> { hideBackCatcher(); return false; });
        et.setOnFocusChangeListener((v, has) -> {
            if (has) hideBackCatcher(); else syncBackCatcher();
        });
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        elp.topMargin = dp(6);
        box.addView(et, elp);
        w.input = et;
    }

    private void addOptionChips(LinearLayout parent, final SheetWidget w) {
        final List<String[]> options = w.options;
        final int COLS = 3;
        LinearLayout row = null;
        for (int i = 0; i < options.size(); i++) {
            if (i % COLS == 0) {
                row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rlp.topMargin = dp(6);
                parent.addView(row, rlp);
            }
            final String[] opt = options.get(i);
            final TextView chip = tv(opt[1], 12, cText, false);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(6), dp(8), dp(6), dp(8));
            chip.setMaxLines(2);
            chip.setSingleLine(false);
            chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i % COLS > 0) clp.leftMargin = dp(6);
            row.addView(chip, clp);
            w.chips.add(chip);
            chip.setOnClickListener(v -> {
                w.selectedOption = opt[0];
                for (int ci = 0; ci < w.chips.size(); ci++) {
                    styleChip(w.chips.get(ci), options.get(ci)[0].equals(w.selectedOption));
                }
            });
            if (i % COLS == COLS - 1 || i == options.size() - 1) {
                int fill = COLS - (i % COLS) - 1;
                for (int f = 0; f < fill; f++) {
                    LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                    plp.leftMargin = dp(6);
                    row.addView(new View(ctx), plp);
                }
            }
        }
        for (int ci = 0; ci < w.chips.size(); ci++) {
            styleChip(w.chips.get(ci), options.get(ci)[0].equals(w.selectedOption));
        }
    }

    private void styleChip(TextView chip, boolean selected) {
        chip.setBackground(round(selected ? cAccent : cTabBg, selected ? 0 : cBorder, 10));
        chip.setTextColor(selected ? cBg : cText);
        chip.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    }

    private static double clamp(double v, double a, double b) {
        return Math.max(a, Math.min(b, v));
    }

    private static boolean parseBool(String s) {
        if (s == null) return false;
        s = s.trim();
        if (s.equalsIgnoreCase("true") || s.equals("1") || s.equals("开") || s.equals("开启")) return true;
        try {
            return Double.parseDouble(s) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String formatNumber(double v, double step) {
        if (Math.abs(step - Math.rint(step)) < 1e-9) return String.valueOf((long) Math.rint(v));
        String s = String.format(Locale.US, "%.2f", v);
        if (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }

    private static double pickNumber(String raw, String ex, ApiParam p) {
        for (String s : new String[]{raw, ex}) {
            if (s == null) continue;
            try {
                return clamp(Double.parseDouble(s.trim()), p.min, p.max);
            } catch (Throwable ignored) {
            }
        }
        if (p.example instanceof Number) {
            return clamp(((Number) p.example).doubleValue(), p.min, p.max);
        }
        return p.min;
    }

    private static boolean sameOption(String optValue, String val) {
        if (optValue == null || val == null) return false;
        String a = optValue.trim(), b = val.trim();
        if (a.equalsIgnoreCase(b)) return true;
        try {
            return Long.decode(a) == Long.decode(b);
        } catch (Throwable ignored) {
        }
        try {
            return Double.parseDouble(a) == Double.parseDouble(b);
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static String pickOption(String raw, String ex, List<String[]> options) {
        for (String s : new String[]{raw, ex}) {
            if (s == null) continue;
            for (String[] o : options) {
                if (sameOption(o[0], s)) return o[0];
            }
        }
        return options.isEmpty() ? null : options.get(0)[0];
    }

    private static Object optionValue(ApiParam p, String raw) {
        if ("bool".equals(p.type)) return parseBool(raw);
        if ("int".equals(p.type)) {
            try {
                return Long.decode(raw);
            } catch (Throwable t) {
                try {
                    return (long) Double.parseDouble(raw);
                } catch (Throwable t2) {
                    return raw;
                }
            }
        }
        if ("number".equals(p.type)) {
            try {
                return Double.parseDouble(raw);
            } catch (Throwable t) {
                try {
                    return (double) Long.decode(raw);
                } catch (Throwable t2) {
                    return raw;
                }
            }
        }
        return raw;
    }

    private String previewJsonFromForm() {
        try {
            return buildJsonFromForm(true);
        } catch (Throwable t) {
            if (sheetSet != null && sheetSet.json != null && !sheetSet.json.isEmpty()) return sheetSet.json;
            return "{}";
        }
    }

    /** 表单 -> JSON。lenient=true 时跳过空值/非法值（用于 JSON 页预览）。 */
    private String buildJsonFromForm(boolean lenient) throws Exception {
        JSONObject obj = new JSONObject();
        for (SheetWidget w : sheetWidgets) {
            ApiParam p = w.p;
            Object val = null;
            String kind = p.kind == null ? "text" : p.kind;
            if ("bool".equals(p.type) || "bool".equals(kind)) {
                val = w.sw != null && w.sw.isChecked();
            } else if (p.isSlider()) {
                double v = w.sliderValue;
                val = "int".equals(p.type) ? (Object) (long) Math.rint(v) : (Object) v;
            } else if ("options".equals(kind) && !p.options.isEmpty()) {
                if (w.selectedOption == null) {
                    if (lenient) continue;
                    throw new Exception(p.label + " 未选择");
                }
                val = optionValue(p, w.selectedOption);
            } else if (w.input != null) {
                String s = w.input.getText().toString().trim();
                if (s.isEmpty()) {
                    if (lenient) continue;
                    if (p.required) throw new Exception(p.label + " 不能为空");
                    continue;
                }
                if ("json".equals(kind)) {
                    try {
                        val = new JSONArray(s);
                    } catch (Throwable t1) {
                        try {
                            val = new JSONObject(s);
                        } catch (Throwable t2) {
                            val = s;
                        }
                    }
                } else if ("number".equals(kind) || "int".equals(p.type) || "number".equals(p.type)) {
                    try {
                        if ("int".equals(p.type)) val = Long.parseLong(s);
                        else val = Double.parseDouble(s);
                    } catch (Throwable t) {
                        if (lenient) continue;
                        throw new Exception(p.label + " 不是有效数字");
                    }
                } else {
                    val = s;
                }
            }
            if (val != null) obj.put(p.key, val);
        }
        if (obj.length() == 0 && sheetSet != null && sheetSet.json != null && !sheetSet.json.isEmpty()) {
            try {
                return new JSONObject(sheetSet.json).toString();
            } catch (Throwable ignored) {
            }
        }
        return obj.toString();
    }

    private void syncApiPolling() {
        boolean on = apiLevel == 2 && apiService != null && curTab == TAB_API && uiVisible;
        List<String> keys = null;
        if (on && !apiService.keys.isEmpty()) {
            keys = new ArrayList<>(apiService.keys.size());
            for (ApiKey k : apiService.keys) keys.add(k.k);
            caLastRead = 0;   // 进入详细页立即读一次
            apiVals.clear();
        }
        List<String> old = apiPoll;
        apiPoll = keys;
        boolean changed = (old == null) != (keys == null)
                || (keys != null && old != null && keys.size() != old.size());
        if (changed) {
            Log.i(TAG, keys == null ? "API poll stop"
                    : ("API poll start " + apiService.name + " keys=" + keys.size()));
        }
    }

    private void apiBack() {
        if (apiSheet != null) {
            closeApiSheet();
            return;
        }
        if (apiLevel == 2) {
            apiLevel = 1;
            apiService = null;
            syncApiPolling();
            renderApi();
        } else if (apiLevel == 1) {
            apiLevel = 0;
            apiModule = null;
            syncApiPolling();
            renderApi();
        }
    }

    private void openApiByName(String module, String service) {
        if (module == null || service == null) return;
        closeApiSheet();
        for (ApiModule m : apiModules) {
            if (!m.name.equals(module)) continue;
            for (ApiService s : m.services) {
                if (!s.name.equals(service)) continue;
                apiScroll.remove("2|" + m.name + "|" + s.name);
                apiModule = m;
                apiService = s;
                apiLevel = 2;
                apiSetsOpen = false;
                switchTab(TAB_API);
                renderApi();
                syncApiPolling();
                Log.i(TAG, "API open " + module + " / " + service);
                return;
            }
        }
        Log.w(TAG, "API open not found: " + module + " / " + service);
    }

    private void refreshApiValues() {
        if (apiLevel != 2 || apiService == null || apiValViews.isEmpty()) {
            if (apiStatusTv != null && apiLevel == 2 && apiService != null) {
                String s = apiService.keys.isEmpty()
                        ? "○ 无实时数据（该服务只提供控制接口）"
                        : (apiPoll == null ? "○ 已暂停（离开本页即停止取数）" : "");
                if (!s.isEmpty() && !s.contentEquals(apiStatusTv.getText())) apiStatusTv.setText(s);
            }
            return;
        }
        for (ApiKey k : apiService.keys) {
            TextView v = apiValViews.get(k.k);
            if (v == null) continue;
            String raw = apiVals.get(k.k);
            String text;
            if (raw == null || raw.isEmpty()) {
                text = "—";
            } else if (isInvalidSignal(raw)) {
                text = "无效";
            } else if (k.unit != null && !k.unit.isEmpty() && !raw.contains(k.unit)) {
                text = raw + " " + k.unit;
            } else {
                text = raw;
            }
            if (!text.contentEquals(v.getText())) v.setText(text);
        }
        if (apiStatusTv != null) {
            List<String> keys = apiPoll;
            String s = keys == null
                    ? "○ 已暂停（离开本页即停止取数）"
                    : ("● 每 2 秒读取 " + keys.size() + " 项");
            if (!s.contentEquals(apiStatusTv.getText())) apiStatusTv.setText(s);
        }
    }

    private static boolean isInvalidSignal(String raw) {
        try {
            return Double.parseDouble(raw) <= -200d;
        } catch (Throwable t) {
            return false;
        }
    }

    private void sendApiSet(final ApiSet s, String json) {
        sendApiSet(s, json, null);
    }

    private void sendApiSet(final ApiSet s, String json, final TextView status) {
        String body = json == null ? "" : json.trim();
        if (body.isEmpty()) body = "{}";
        final String payload = body;
        new Thread(() -> {
            String err = caControl(s.module, s.service, s.method, payload);
            final boolean ok = err == null;
            final String msg = ok ? "已发送 " + s.method : "失败：" + err;
            Log.i(TAG, "SET " + s.module + "/" + s.service + "/" + s.method
                    + " body=" + payload + " -> " + msg);
            ui.post(() -> {
                toast(msg);
                if (status != null) {
                    status.setText(msg + "  " + payload);
                    status.setTextColor(ok ? 0xFF4CAF50 : 0xFFE53935);
                }
            });
        }, "q07-set").start();
    }

    private static boolean isService2Module(String m) {
        if (m == null) return false;
        switch (m) {
            case "event_module":
            case "net_setting":
            case "audio_module":
            case "phone_service":
            case "phone_setting_service":
            case "business_forward":
            case "gesture_module":
            case "sub_state_module":
            case "easter_egg_module":
            case "assist_service":
            case "personalized_module":
                return true;
        }
        return false;
    }

    private String caControl(String module, String service, String method, String json) {
        IBinder b = caBinder;
        if (isService2Module(module)) {
            IBinder b2 = caBinder2;
            if (b2 != null && b2.isBinderAlive()) b = b2;
        }
        // 云服务/单项迎宾闭锁音效由第三个 sdkservice 进程承载。
        if ("cloud_service".equals(module)) {
            IBinder b3 = caBinder3;
            if (b3 != null && b3.isBinderAlive()) b = b3;
        }
        if (b == null || !b.isBinderAlive()) return "CA 未连接";
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(CA_IFACE);
            data.writeString(CA_CALLER);
            data.writeString(module);
            data.writeString(service);
            data.writeString(method);
            data.writeString(json);
            if (!b.transact(2, data, reply, 0)) return "transact=false";
            reply.readException();
            if (reply.readInt() == 0) return "服务端返回 null";
            reply.readString();
            String s = reply.readString();
            if (s == null) return null;
            s = s.trim();
            caLastRaw = s;
            Log.i(TAG, "SET raw " + module + "/" + service + "/" + method + " -> " + s);
            if (s.startsWith("{")) {
                JSONObject o = new JSONObject(s);
                int code = o.optInt("code", 0);
                if (code != 0) {
                    String m = o.optString("msg");
                    String cm = o.optString("codeMsg");
                    return "code=" + code + (m.isEmpty() ? "" : " " + m) + (cm.isEmpty() ? "" : " " + cm);
                }
                return null;
            }
            try {
                int code = Integer.parseInt(s);
                return code == 0 ? null : "code=" + code;
            } catch (Throwable ignored) {
                return null;   // 非 JSON、非数字：按成功处理，原文已写日志
            }
        } catch (Throwable t) {
            return t.getClass().getSimpleName() + ": " + t.getMessage();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /**
     * ICaSdkService.callServiceAsyn（transaction=1，oneway）：音效的 apply/download 等方法只在异步
     * 分发里实现，callServiceSync 对它们直接返回 0 而不执行。第六个参数必须是 ICASdkCallback Binder。
     */
    private String caCallAsync(String module, String service, String method, final String json) {
        IBinder b = caBinder;
        if (isService2Module(module)) {
            IBinder b2 = caBinder2;
            if (b2 != null && b2.isBinderAlive()) b = b2;
        }
        if ("cloud_service".equals(module)) {
            IBinder b3 = caBinder3;
            if (b3 != null && b3.isBinderAlive()) b = b3;
        }
        if (b == null || !b.isBinderAlive()) return "CA 未连接";
        final String tag = module + "/" + service + "/" + method + " " + json;
        android.os.Binder cb = new android.os.Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                    throws android.os.RemoteException {
                if (code == 1 || code == 2) {
                    data.enforceInterface("com.incall.apps.sdkservice.ICASdkCallback");
                    String msg = data.readString();
                    String line = (code == 1 ? "success " : "failed ") + msg;
                    caAsyncLast = tag + " -> " + line;
                    Log.i(TAG, "CA_ASYNC " + caAsyncLast);
                    if (tag.contains("single_alarm_service/apply_single_alarm")) {
                        int sc = soundBusyScene;
                        if (code == 1) {
                            final String okMsg = sc == 0
                                    ? (soundRestoring ? "车外迎宾已恢复原车「" + builtinSoundLabel(0, getOriginalSoundCode(0)) + "」" : "已应用到车外迎宾")
                                    : sc == 1
                                    ? (soundRestoring ? "闭锁已恢复原车「" + builtinSoundLabel(1, getOriginalSoundCode(1)) + "」" : "已应用到闭锁")
                                    : "音效设置完成";
                            ui.post(() -> toast(okMsg));
                        } else {
                            final String failMsg = (soundRestoring ? "恢复失败：" : "应用失败：") + msg;
                            ui.post(() -> toast(failMsg));
                        }
                        soundNotice = code == 1
                                ? (soundRestoring ? "车机设置恢复成功，正在回读并清空选择…" : "车辆返回成功，正在回读实际状态…")
                                : (soundRestoring ? "恢复车机设置失败：" + msg : "车辆应用失败：" + msg);
                        if (sc == 0 || sc == 1) setSoundStatus(sc, soundNotice);
                        if (code == 1) refreshVehicleSoundState();
                        else {
                            soundBusy = false;
                            soundBusyScene = -1;
                            soundRestoring = false;
                            refreshSoundUiSoon();
                        }
                    }
                    return true;
                }
                return super.onTransact(code, data, reply, flags);
            }
        };
        caPendingCallback = cb;
        caAsyncLast = tag + " -> 已发送，等待回调";
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(CA_IFACE);
            data.writeString(CA_CALLER);
            data.writeString(module);
            data.writeString(service);
            data.writeString(method);
            data.writeString(json);
            data.writeStrongBinder(cb);
            boolean sent = b.transact(1, data, null, 1);
            Log.i(TAG, "CA_ASYNC sent=" + sent + " " + tag);
            return sent ? null : "asyn transact=false";
        } catch (Throwable t) {
            return t.getClass().getSimpleName() + ": " + t.getMessage();
        } finally {
            data.recycle();
        }
    }

    // ================================================================ 悬浮窗页

    // 仅调试包、无车辆服务时允许模拟，不改动首页或真实车辆字段。
    private static final String PANEL_TEMP_KEY = "vehicle.drive.averageTemperature";
    private volatile float panelTemp = Float.NaN;
    private volatile long panelCaAt;
    private boolean simulatePanel;
    private long simulationStart;

    private int sampleScene = -1;
    private static final String[] SAMPLE_SCENES = {"电池放电", "能量流入", "增程放电", "增程回充",
            "低电量", "驻车充电", "接近满电", "静置", "离线"};
    private static final float[] SAMPLE_POWER = {-86.4f, 36.8f, -24.3f, 18.6f, -12.8f, 62.8f, 5.2f, 0, Float.NaN};
    private static final int[] SAMPLE_SOC = {78, 78, 37, 38, 7, 72, 98, 82, -1};
    private static final int[] SAMPLE_RPM = {0, 0, 2150, 2450, 1870, 0, 0, 0, -1};

    private void renderPanelSample() {
        long elapsed = android.os.SystemClock.elapsedRealtime() - simulationStart;
        int scene = sampleScene >= 0 ? sampleScene : (int) ((elapsed / 6000) % SAMPLE_SCENES.length);
        float kw = SAMPLE_POWER[scene];
        int level = SAMPLE_SOC[scene];
        panel.update(kw, level < 0 ? Float.NaN : level * .277f, 29 + Math.abs(kw) / 20,
                level, SAMPLE_RPM[scene], scene == 5 || scene == 6, false);
    }

    private void stripSlider(LinearLayout parent, String key, String title,
                             int min, int max, int step, int initial, String unit) {
        LinearLayout row = hrow(parent);
        TextView label = tv(title + "  " + initial + unit, 14, cText, false);
        addWide(row, label, 1);
        android.widget.SeekBar slider = new android.widget.SeekBar(ctx);
        slider.setMax((max - min) / step);
        slider.setProgress((initial - min) / step);
        slider.setMinimumHeight(dp(44));
        slider.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(android.widget.SeekBar bar, int progress, boolean user) {
                if (!user) return;
                int value = min + step * progress;
                label.setText(title + "  " + value + unit);
                if ("alpha".equals(key)) {
                    sp.edit().putInt("alpha", value).apply();
                    panel.setAlpha(value / 100f);
                } else {
                    sp.edit().putInt(key, value).apply();
                    panel.refreshStyle();
                }
            }
            public void onStartTrackingTouch(android.widget.SeekBar bar) {}
            public void onStopTrackingTouch(android.widget.SeekBar bar) {}
        });
        addWide(row, slider, 1.35f);
    }

    private void requestPanelPermission() {
        try {
            ctx.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + ctx.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable ignored) {
            toast("请在系统设置中授予悬浮窗权限");
        }
    }

    private void buildPanelPage(LinearLayout page) {
        LinearLayout display = card("能量悬浮窗");
        LinearLayout settings = card("外观与位置");
        pair(page, display, settings);
        EnergyStrip preview = new EnergyStrip(ctx);
        panel.bindPreview(preview);
        LinearLayout.LayoutParams sample = new LinearLayout.LayoutParams(-2, -2);
        sample.gravity = Gravity.CENTER_HORIZONTAL;
        sample.setMargins(0, dp(20), 0, dp(12));
        display.addView(preview, sample);
        note(display, "实时功率   /   剩余可用能量   /   电池温度或发动机转速");
        note(display, "← 绿色回收    ·    蓝色输出 →    ·    充电时显示电量进度");
        LinearLayout switches = hrow(settings);
        switches.setPadding(0, dp(8), 0, dp(8));
        switches.setGravity(Gravity.CENTER_VERTICAL);
        panelVisibility = new Switch(ctx);
        styleSwitch(panelVisibility, "显示悬浮窗");
        panelEdit = new Switch(ctx);
        styleSwitch(panelEdit, "编辑位置");
        addWide(switches, panelVisibility, 1);
        View divider = new View(ctx);
        divider.setBackgroundColor(cOff);
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(dp(1), dp(26));
        gap.setMargins(dp(14), 0, dp(22), 0);
        switches.addView(divider, gap);
        addWide(switches, panelEdit, 1);
        panelVisibility.setOnCheckedChangeListener((button, on) -> {
            if (syncingPanel) return;
            sp.edit().putBoolean("panel", on).apply();
            if (on) simulationStart = android.os.SystemClock.elapsedRealtime();
            syncPanelVisibility();
            if (on && !Settings.canDrawOverlays(ctx)) requestPanelPermission();
            else if (on && panelEdit.isChecked() && !panel.isShown()) toast("悬浮窗未能显示，请检查系统权限");
        });
        panelEdit.setOnCheckedChangeListener((button, on) -> {
            if (syncingPanel) return;
            sp.edit().putBoolean("edit", on).apply();
            panel.setEditMode(on);
            syncPanelVisibility();
        });
        syncPanelVisibility();
        stripSlider(settings, "panelScale", "窗口缩放", 70, 140, 5, sp.getInt("panelScale", 100), "%");
        stripSlider(settings, "alpha", "背景不透明度", 0, 100, 1, sp.getInt("alpha", FloatingPanel.DEFAULT_ALPHA), "%");
        settings.addView(ghost("恢复默认位置", v -> {
            sp.edit().remove("panelX").remove("panelY").apply();
            panel.hide();
            panel.reloadLayout();
            syncPanelVisibility();
        }));
        tvPanelStatus = tv("", 14, cSub, false);
        display.addView(tvPanelStatus);
        if (!Settings.canDrawOverlays(ctx))
            display.addView(ghost("授权悬浮窗", v -> requestPanelPermission()));
        if ((ctx.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            Switch samples = new Switch(ctx);
            styleSwitch(samples, "模拟数据（仅未连接车辆时）");
            simulatePanel = sp.getBoolean("panelSamples", true);
            if (simulationStart == 0) simulationStart = android.os.SystemClock.elapsedRealtime();
            Button sceneButton = mkButton("模拟场景 · " + (sampleScene < 0 ? "自动轮播" : SAMPLE_SCENES[sampleScene]), false);
            sceneButton.setEnabled(simulatePanel);
            sceneButton.setOnClickListener(v -> {
                android.app.Activity activity = host.activity();
                if (activity == null || activity.isFinishing()) return;
                int theme = darkNow ? android.R.style.Theme_Material_Dialog_Alert
                        : android.R.style.Theme_Material_Light_Dialog_Alert;
                String[] labels = new String[SAMPLE_SCENES.length + 1];
                labels[0] = "自动轮播";
                System.arraycopy(SAMPLE_SCENES, 0, labels, 1, SAMPLE_SCENES.length);
                new android.app.AlertDialog.Builder(activity, theme).setTitle("模拟场景")
                        .setSingleChoiceItems(labels, sampleScene + 1, (dialog, which) -> {
                            dialog.dismiss();
                            sampleScene = which - 1;
                            simulationStart = android.os.SystemClock.elapsedRealtime();
                            sceneButton.setText("模拟场景 · " + labels[which]);
                        }).show();
            });
            samples.setChecked(simulatePanel);
            samples.setOnCheckedChangeListener((button, on) -> {
                simulatePanel = on;
                sceneButton.setEnabled(on);
                simulationStart = android.os.SystemClock.elapsedRealtime();
                sp.edit().putBoolean("panelSamples", on).apply();
            });
            LinearLayout debug = card("开发调试");
            page.addView(debug);
            LinearLayout controls = hrow(debug);
            addWide(controls, samples, 1);
            addWide(controls, sceneButton, 1);
        }
    }

    // ================================================================ 摄像头页

    // 三个设备页面共用的视觉样式，不参与设备状态与事件处理。
    private void deviceCaption(LinearLayout parent, String text) {
        TextView title = tv(text, 15, cAccent, true);
        title.setPadding(0, dp(14), 0, dp(6));
        parent.addView(title);
    }

    private void deviceInfo(LinearLayout parent, String text) {
        TextView tip = tv(text, 13, cSub, false);
        tip.setLineSpacing(dp(3), 1f);
        tip.setBackground(round(cBg, 0, 10));
        tip.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(10);
        parent.addView(tip, lp);
    }

    private void buildCameraPage(LinearLayout page) {
        LinearLayout viewer = card("查看摄像头");
        note(viewer, "Camera2 共 6 路：0 / 1 / 2 / 3 / 8 / 9；DMS 常占用 8/9，WisdomId 常占用 3，系统相机常占用 1。"
                + "点开后逐路预览，占用或不可用会显示原因；AVM 原始鱼眼 4 路在摄像头列表页实时查看。");
        Button openCameraList = primary("打开摄像头列表", v -> {
            try {
                Intent it = new Intent();
                it.setClassName(ctx, "com.lushu.q07shell.CameraListActivity");
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                ctx.startActivity(it);
            } catch (Throwable t) {
                toast("打开摄像头列表失败：" + t);
            }
        });
        openCameraList.setContentDescription("dbg:open-camera-list");
        viewer.addView(openCameraList);
        page.addView(viewer);

        LinearLayout srcCard = card("补盲摄像头来源");
        note(srcCard, "全景影像摄像头：使用行车记录仪 DVR 流，自动裁剪底部时间 / 车速 / 图标等 OSD 信息。"
                + "盲区摄像头：使用原左右侧 RTSP 摄像头。切换后会重建两侧取流与预连。");
        final String[] srcKeys = {CameraOverlay.SOURCE_PANORAMA, CameraOverlay.SOURCE_BLIND};
        final String[] srcLabels = {"全景影像摄像头（默认）", "盲区摄像头"};
        final String curSrc = cameraSource();
        RadioGroup srcGroup = new RadioGroup(ctx);
        srcGroup.setOrientation(RadioGroup.VERTICAL);
        for (int i = 0; i < srcKeys.length; i++) {
            RadioButton rb = radio(srcLabels[i], i, srcKeys[i].equals(curSrc));
            rb.setTag(srcKeys[i]);
            srcGroup.addView(rb, new RadioGroup.LayoutParams(-1, -2));
        }
        srcGroup.setOnCheckedChangeListener((g, id) -> {
            RadioButton rb = g.findViewById(id);
            if (rb == null) return;
            String val = String.valueOf(rb.getTag());
            if (val.equals(cameraSource())) return;
            sp.edit().putString(CameraOverlay.PREF_SOURCE, val).apply();
            Log.i(TAG, "camera source changed -> " + val);
            if (hudAutoSide != 0) stopHudAutoStream(false);
            if (HudTakeover.isRunning()) {
                try { HudTakeover.setCameraSide(0); } catch (Throwable ignored) {}
            }
            camera.hide();
            lastTurn = 0;
            turnOffAt = 0;
            camera.setSource(val);
            if (!HudTestPush.isRunning()) camera.preconnect(preconnectMask());
            handleTurn();
        });
        srcCard.addView(srcGroup);
        page.addView(srcCard);

        LinearLayout sw = card("转向灯联动");
        swCamera = new Switch(ctx);
        styleSwitch(swCamera, "启用侧摄像头");
        swCamera.setChecked(cameraMasterOn());
        swCamera.setOnCheckedChangeListener((b, checked) -> {
            sp.edit().putBoolean("camera", checked).apply();
            if (!checked) {
                camera.hide();
                lastTurn = 0;
                turnOffAt = 0;
                handleHudTurn();
                if (!HudTestPush.isRunning()) camera.preconnect(0);
            } else {
                if (!HudTestPush.isRunning()) camera.preconnect(preconnectMask());
                handleTurn();
            }
        });
        sw.addView(swCamera);

        swCameraScreen = new Switch(ctx);
        styleSwitch(swCameraScreen, "中控屏显示侧方画面");
        swCameraScreen.setChecked(cameraScreenOn());
        swCameraScreen.setOnCheckedChangeListener((b, checked) -> {
            sp.edit().putBoolean("camera_screen", checked).apply();
            if (!checked) {
                camera.hide();
                lastTurn = 0;
                turnOffAt = 0;
            } else {
                handleTurn();
            }
            if (!HudTestPush.isRunning()) camera.preconnect(preconnectMask());
        });
        sw.addView(swCameraScreen);

        swCameraHud = new Switch(ctx);
        styleSwitch(swCameraHud, "HUD 显示侧方画面");
        swCameraHud.setChecked(cameraHudOn());
        swCameraHud.setOnCheckedChangeListener((b, checked) -> {
            sp.edit().putBoolean("camera_hud", checked).apply();
            if (checked) hudAutoPaused = false;
            handleHudTurn();
            if (!HudTestPush.isRunning()) camera.preconnect(preconnectMask());
        });
        sw.addView(swCameraHud);

        swHudSr = new Switch(ctx);
        styleSwitch(swHudSr, "HUD 保留原车 SR 画面");
        swHudSr.setChecked(hudSrCoexist());
        swHudSr.setOnCheckedChangeListener((b, checked) -> {
            sp.edit().putBoolean("hud_sr_coexist", checked).apply();
            if (checked) hudAutoPaused = false;
            if (hudAutoSide != 0) {
                stopHudAutoStream(false);
                handleHudTurn();
            }
        });
        sw.addView(swHudSr);
        deviceInfo(sw, "打灯时显示对应侧画面。保留 SR 时，摄像头叠加在右侧；关闭后以 16:9 全屏显示。关闭总开关会断开两侧预连。");
        deviceCaption(sw, "手动预览");
        LinearLayout pv = hrow(sw);
        addWide(pv, mkButton("预览左侧", false), 1f);
        pv.getChildAt(pv.getChildCount() - 1).setOnClickListener(
                v -> camera.show(CameraOverlay.SIDE_LEFT));
        addWide(pv, mkButton("预览右侧", false), 1f);
        pv.getChildAt(pv.getChildCount() - 1).setOnClickListener(
                v -> camera.show(CameraOverlay.SIDE_RIGHT));
        addWide(pv, mkButton("关闭", false), 0.7f);
        pv.getChildAt(pv.getChildCount() - 1).setOnClickListener(v -> camera.hide());

        LinearLayout mir = card("画面镜像");
        note(mir, "左右可分别设置，选择后点击「应用镜像设置」生效。");

        final String[] modes = {"h", "none", "v", "hv"};
        final String[] modeLabels = {"水平镜像（默认）", "原始画面", "垂直翻转", "旋转 180°"};
        final RadioGroup[] groups = new RadioGroup[2];
        LinearLayout leftSide = column();
        LinearLayout rightSide = column();
        String[] titles = {"左侧摄像头", "右侧摄像头"};
        final String[] mirKeys = {"mirror_left", "mirror_right"};
        for (int g = 0; g < 2; g++) {
            TextView lb = tv(titles[g], 15, cAccent, true);
            LinearLayout side = g == 0 ? leftSide : rightSide;
            side.addView(lb);
            RadioGroup rg = new RadioGroup(ctx);
            rg.setOrientation(RadioGroup.VERTICAL);
            String curMode = sp.getString(mirKeys[g], "h");
            for (int i = 0; i < modes.length; i++) {
                RadioButton rb = radio(modeLabels[i], i, modes[i].equals(curMode));
                rb.setTag(modes[i]);
                rg.addView(rb, new RadioGroup.LayoutParams(-1, -2));
            }
            side.addView(rg, new LinearLayout.LayoutParams(-1, -2));
            groups[g] = rg;
        }
        pair(mir, leftSide, rightSide);
        if (pageWidth >= dp(680)) {
            mir.addView(new android.widget.Space(ctx), new LinearLayout.LayoutParams(-1, 0, 1f));
        }
        mir.addView(primary("应用镜像设置", v -> {
            String l = "h", r = "h";
            int i0 = groups[0].getCheckedRadioButtonId();
            if (i0 >= 0 && i0 < modes.length) l = modes[i0];
            int i1 = groups[1].getCheckedRadioButtonId();
            if (i1 >= 0 && i1 < modes.length) r = modes[i1];
            camera.setMirrorModes(l, r);
            toast("镜像设置已应用");
        }));
        pair(page, sw, mir);
        if (pageWidth >= dp(680)) mir.getLayoutParams().height = LinearLayout.LayoutParams.MATCH_PARENT;

        LinearLayout cam = card("侧摄像头预连");
        deviceInfo(cam, "提前连接可缩短出画时间。未预连的一侧在打灯时需重新连接，可能短暂黑屏。"
                + "全景影像摄像头来源为单路 DVR 流，双路预连会自动预连最近使用的一侧。");
        final String[] keys = {"both", "none", "left", "right"};
        final String[] labels = {"双路预连（推荐）",
                "不预连", "只预连左侧", "只预连右侧"};
        rgPre = new RadioGroup(ctx);
        rgPre.setOrientation(RadioGroup.VERTICAL);
        for (int i = 0; i < keys.length; i++) {
            RadioButton rb = radio(labels[i], i, keys[i].equals(preconnect));
            rb.setTag(keys[i]);
            rgPre.addView(rb, new RadioGroup.LayoutParams(-1, -2));
        }
        rgPre.setOnCheckedChangeListener((g, id) -> {
            RadioButton rb = g.findViewById(id);
            if (rb == null) return;
            preconnect = String.valueOf(rb.getTag());
            sp.edit().putString("preconnect", preconnect).apply();
            camera.hide();
            camera.preconnect(preconnectMask());
        });
        cam.addView(rgPre);

        LinearLayout offd = card("灭灯后保留画面");
        deviceInfo(offd, "系统已过滤转向灯闪烁。可额外延长画面停留时间，减少连续变道时的反复开关。");
        final int[] delayVals = {0, 500, 1000, 2000, 3000};
        final String[] delayLabels = {"立即关闭（默认）", "0.5 秒", "1 秒", "2 秒", "3 秒"};
        RadioGroup og = new RadioGroup(ctx);
        og.setOrientation(RadioGroup.VERTICAL);
        for (int i = 0; i < delayVals.length; i++) {
            og.addView(radio(delayLabels[i], i, delayVals[i] == delayMs), new RadioGroup.LayoutParams(-1, -2));
        }
        og.setOnCheckedChangeListener((g, id) -> {
            if (id >= 0 && id < delayVals.length) {
                delayMs = delayVals[id];
                sp.edit().putInt("delay", delayMs).apply();
            }
        });
        offd.addView(og);
        pair(page, cam, offd);
        if (pageWidth >= dp(680)) cam.getLayoutParams().height = LinearLayout.LayoutParams.MATCH_PARENT;
    }

    // ================================================================ 副驾屏页

    private RadioGroup castGroup;
    private final List<Display> castTargets = new ArrayList<>();

    private String displayLabel(Display d) {
        if (d.getDisplayId() == Display.DEFAULT_DISPLAY) return "中控屏（主屏）";
        String n = d.getName();
        if (n == null || n.trim().isEmpty()) n = "副驾屏";
        return n + "（id " + d.getDisplayId() + "）";
    }

    private void buildDisplayPage(LinearLayout page) {
        DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
        Display[] all = dm == null ? new Display[0] : dm.getDisplays();

        castTargets.clear();
        Display def = null;
        for (Display d : all) {
            if (d.getDisplayId() == Display.DEFAULT_DISPLAY) def = d;
            else castTargets.add(d);
        }
        // 中控屏也作为一个可选目标放在第一个；有其他屏时默认仍选副驾屏
        if (def != null) castTargets.add(0, def);

        if (castTargets.isEmpty()) {
            LinearLayout card = card("副驾屏");
            note(card, "没有检测到可用的屏幕。\n下面仍会列出应用图标 —— 点图标会尝试在主屏打开。");
            page.addView(card);
        } else {
            LinearLayout top = card("目标屏幕");
            castGroup = new RadioGroup(ctx);
            boolean inline = castTargets.size() <= 3 && pageWidth >= dp(800);
            castGroup.setOrientation(inline ? RadioGroup.HORIZONTAL : RadioGroup.VERTICAL);
            castGroup.setPadding(0, dp(10), 0, 0);
            int checkedIdx = 0;
            for (int i = 0; i < castTargets.size(); i++) {
                if (castTargets.get(i).getDisplayId() != Display.DEFAULT_DISPLAY) {
                    checkedIdx = i;
                    break;
                }
            }
            for (int i = 0; i < castTargets.size(); i++) {
                RadioButton target = radio(displayLabel(castTargets.get(i)), i, i == checkedIdx);
                if (inline) target.setLayoutParams(new RadioGroup.LayoutParams(0, -2, 1f));
                castGroup.addView(target);
            }
            top.addView(castGroup);
            if (castTargets.size() <= 1) {
                note(top, "未检测到副驾屏，点击应用将在中控屏打开。");
            } else {
                note(top, "选择目标屏幕后，点击下方应用图标即可在该屏幕打开。");
            }
            page.addView(top);
        }

        LinearLayout grid = card("应用列表");
        PackageManager pm = ctx.getPackageManager();
        List<ResolveInfo> apps = pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
        Collections.sort(apps, (x, y) -> {
            boolean ux = isUserApp(x), uy = isUserApp(y);
            if (ux != uy) return ux ? -1 : 1;
            return String.valueOf(x.loadLabel(pm)).compareToIgnoreCase(String.valueOf(y.loadLabel(pm)));
        });

        final int COLS = Math.max(1, (pageWidth - dp(32)) / dp(140));
        LinearLayout row = null;
        int shown = 0;
        boolean sysHeaderAdded = false;
        for (final ResolveInfo ri : apps) {
            if (ri.activityInfo == null) continue;
            if (ctx.getPackageName().equals(ri.activityInfo.packageName)) continue;
            if (shown >= 60) break;
            if (shown == 0 && isUserApp(ri)) deviceCaption(grid, "用户应用");
            if (!isUserApp(ri) && !sysHeaderAdded) {
                sysHeaderAdded = true;
                row = null;
                deviceCaption(grid, "系统应用");
            }
            if (row == null) {
                row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(0, dp(10), 0, 0);
                row.setWeightSum(COLS);
                grid.addView(row);
            }
            row.addView(iconCell(ri, pm));
            shown++;
            if (row.getChildCount() == COLS) row = null;
        }
        if (shown == 0) note(grid, "没查到可启动的应用。");
        page.addView(grid);
    }

    private boolean isUserApp(ResolveInfo ri) {
        try {
            android.content.pm.ApplicationInfo ai = ri.activityInfo.applicationInfo;
            if (ai == null) return false;
            int sys = android.content.pm.ApplicationInfo.FLAG_SYSTEM
                    | android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP;
            return (ai.flags & sys) == 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private LinearLayout iconCell(final ResolveInfo ri, PackageManager pm) {
        LinearLayout cell = new LinearLayout(ctx);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(dp(6), dp(14), dp(6), dp(8));
        LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(0, -2, 1f);
        cellLp.setMargins(dp(4), 0, dp(4), 0);
        cell.setLayoutParams(cellLp);

        ImageView iv = new ImageView(ctx);
        int sz = dp(52);
        iv.setLayoutParams(new LinearLayout.LayoutParams(sz, sz));
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        try {
            iv.setImageDrawable(ri.loadIcon(pm));
        } catch (Throwable ignored) {
        }
        cell.addView(iv);

        TextView tv = new TextView(ctx);
        tv.setText(String.valueOf(ri.loadLabel(pm)));
        tv.setTextSize(14 * SCALE);
        tv.setPadding(0, dp(8), 0, 0);
        cell.setTooltipText(tv.getText());
        tv.setTextColor(cText);
        tv.setGravity(Gravity.CENTER);
        tv.setLines(2);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tv.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        cell.addView(tv);

        cell.setBackground(new RippleDrawable(ColorStateList.valueOf(cRipple), round(cBg, 0, 14), null));
        cell.setClickable(true);
        cell.setOnClickListener(v -> {
            int did = Display.DEFAULT_DISPLAY;
            if (!castTargets.isEmpty()) {
                int id = castGroup != null ? castGroup.getCheckedRadioButtonId() : -1;
                did = (id >= 0 && id < castTargets.size())
                        ? castTargets.get(id).getDisplayId() : castTargets.get(0).getDisplayId();
            }
            launchAppOnDisplay(ri.activityInfo, did);
        });
        return cell;
    }

    private void launchAppOnDisplay(ActivityInfo ai, int displayId) {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(new ComponentName(ai.packageName, ai.name))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            Bundle opts = ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle();
            ctx.startActivity(i, opts);
            toast(displayId == Display.DEFAULT_DISPLAY ? "已在中控屏打开" : "已投到屏幕 " + displayId);
        } catch (Throwable t) {
            Log.e(TAG, "投屏失败", t);
            toast("投屏失败：" + t.getClass().getSimpleName() + "（该屏可能是私有的）");
        }
    }

    private void launchShellOnDisplay(Display d) {
        try {
            Intent i = new Intent();
            i.setComponent(new ComponentName(ctx.getPackageName(), "com.lushu.q07shell.MainActivity"));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            Bundle opts = ActivityOptions.makeBasic().setLaunchDisplayId(d.getDisplayId()).toBundle();
            ctx.startActivity(i, opts);
            toast("已在该屏打开");
        } catch (Throwable t) {
            toast("该屏打不开：" + t.getClass().getSimpleName());
        }
    }

    // ================================================================ 设置页

    // ================================================================ HUD 测试页

    private EditText hudNumEt(String value, boolean decimal) {
        EditText et = new EditText(ctx);
        et.setText(value);
        et.setInputType(decimal
                ? (InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL)
                : InputType.TYPE_CLASS_NUMBER);
        et.setSingleLine(true);
        et.setTextSize(15 * SCALE);
        et.setTextColor(cText);
        et.setHintTextColor(cSub);
        et.setBackground(round(cTabBg, cBorder, 10));
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        return et;
    }

    private static int parseIntOr(String s, int def) {
        try {
            if (s != null) {
                s = s.trim();
                if (!s.isEmpty()) return Integer.parseInt(s);
            }
        } catch (Throwable ignored) {
        }
        return def;
    }

    private static float parseFloatOr(String s, float def) {
        try {
            if (s != null) {
                s = s.trim();
                if (!s.isEmpty()) return Float.parseFloat(s);
            }
        } catch (Throwable ignored) {
        }
        return def;
    }

    /**
     * 压制/恢复系统导航服务的 HUD 推流（不杀导航服务）：
     * 注入 qnx_0x8010 事件让 navi.service 的 BizLaneServiceImpl 调
     * CanNative.SetHUDStatusInfo(resSwitch, resMode, resTopic)，hudDisplay=0 时原生地图停止往 10002 推 SR 画面。
     * 需要带上 res_lyrics_switch / res_hud_memory_switch，否则 sdkservice 的 PersonalizedModel 会因缺 key 崩溃。
     */
    private void suppressNaviHud(boolean suppress) {
        try {
            // qnx_0x8010 注入：res_topic=2 让 native CMapService 暂停渲染并停发 10002 的 cmd=3 SR 流；
            // 我们的 cmd=3 RGB565 流保持推送，实测 HUD 图像区仍由我们的帧驱动且流畅。
            // 停止时恢复 res_topic=0，native 重新推流。必须带 res_lyrics_switch / res_hud_memory_switch。
            String data = suppress
                    ? "{\"res_switch\":1,\"res_mode\":0,\"res_topic\":2,"
                    + "\"res_lyrics_switch\":0,\"res_hud_memory_switch\":0}"
                    : "{\"res_switch\":1,\"res_mode\":0,\"res_topic\":0,"
                    + "\"res_lyrics_switch\":0,\"res_hud_memory_switch\":0}";
            Intent si = new Intent();
            si.setComponent(new ComponentName("com.incall.apps.sdkservice",
                    "com.incall.apps.sdkservice.CaSdkService2"));
            si.putExtra("cmd", "post_event");
            si.putExtra("module", "event_module");
            si.putExtra("event", "qnx_0x8010");
            si.putExtra("data", data);
            ctx.startService(si);
            Log.i(TAG, "NaviHUD " + (suppress ? "suppress" : "restore") + " posted");
        } catch (Throwable t) {
            Log.w(TAG, "NaviHUD post: " + t);
        }
    }

    private void autoStartHudTakeoverIfNeeded() {
        if (!sp.getBoolean("hud_takeover", false)) return;
        if (HudTakeover.isRunning()) {
            hudTakeoverRetryCount = 0;
            return;
        }
        if (HudProxyVpnService.isSniffRunning()) return;
        if (!screenOn) return;
        if (android.net.VpnService.prepare(ctx) != null) {
            Log.w(TAG, "HUD takeover auto-start skipped: VPN consent missing");
            return;
        }
        if (hudTakeoverRetryCount > 0) {
            Log.i(TAG, "HUD takeover auto-start retry=" + hudTakeoverRetryCount);
        } else {
            Log.i(TAG, "HUD takeover auto-start");
        }
        startHudTakeover();
    }

    private void scheduleHudTakeoverRetry() {
        if (!sp.getBoolean("hud_takeover", false)) return;
        if (!screenOn || HudTakeover.isRunning() || HudProxyVpnService.isSniffRunning()) return;
        if (hudTakeoverRetryPending) return;
        if (hudTakeoverRetryCount >= HUD_TAKEOVER_MAX_RETRY) {
            Log.w(TAG, "HUD takeover retry limit reached; wait for screen on/resume");
            if (tvHudTakeover != null) {
                tvHudTakeover.setText("状态：启动失败，亮屏或打开应用后重试");
            }
            return;
        }
        hudTakeoverRetryCount++;
        long delay = 4000L + Math.min(6000L, hudTakeoverRetryCount * 1000L);
        hudTakeoverRetryPending = true;
        Log.i(TAG, "HUD takeover retry #" + hudTakeoverRetryCount + " in " + delay + "ms");
        ui.postDelayed(hudTakeoverRetryTask, delay);
    }

    private void cancelHudTakeoverRetry() {
        ui.removeCallbacks(hudTakeoverRetryTask);
        hudTakeoverRetryPending = false;
    }

    private void startHudTakeover() {
        cancelHudTakeoverRetry();
        if (HudProxyVpnService.isSniffRunning()) {
            toast("请先关闭「原车画面」里的流劫持开关");
            sp.edit().putBoolean("hud_takeover", false).commit();
            hudTakeoverRetryCount = 0;
            syncingTakeoverSwitch = true;
            if (swHudTakeover != null) swHudTakeover.setChecked(false);
            syncingTakeoverSwitch = false;
            return;
        }
        hudDebugAuto = false;
        hudDebugManual = false;
        hudAutoPaused = false;
        hudAutoSide = 0;
        hudAutoSuppressed = false;
        hudAutoPlainFallback = false;
        hudAutoOffAt = 0;
        try { HudTestPush.stop(); } catch (Throwable ignored) {}
        try { HudCameraPush.stop(); } catch (Throwable ignored) {}
        try { LaneSrCapture.stop(); } catch (Throwable ignored) {}
        suppressNaviHud(false);
        float bright = Math.max(0.5f, Math.min(3.0f, sp.getFloat("hud_bright", 1.5f)));
        if (tvHudTakeover != null) tvHudTakeover.setText("状态：启动中...");
        HudTakeover.start(ctx, camera, bright, s -> ui.post(() -> {
            if (s != null && s.startsWith("接管中")) {
                hudTakeoverRetryCount = 0;
                cancelHudTakeoverRetry();
            }
            if (s != null && (s.startsWith("接管失败") || s.startsWith("握手失败")
                    || s.startsWith("接管中断"))) {
                if (sp.getBoolean("hud_takeover", false)) {
                    // 开机时 VPN 桥接/helper 可能还没就绪：保留开关和偏好，稍后自动重试，
                    // 不再因为一次短暂失败把用户保存的接管开关清掉。
                    Log.w(TAG, "HUD takeover failed, will retry: " + s);
                    stopHudTakeoverInternal(true);
                    if (tvHudTakeover != null) {
                        tvHudTakeover.setText("状态：" + s + "，稍后自动重试");
                    }
                    if (hudTakeoverRetryCount <= 1) toast(s + "，稍后自动重试");
                    scheduleHudTakeoverRetry();
                } else {
                    stopHudTakeoverInternal(true);
                    toast(s);
                }
                return;
            }
            if (tvHudTakeover != null) tvHudTakeover.setText("状态：" + s);
        }));
        HudProxyVpnService.startTakeover(ctx);
        handleHudTurn();
        syncSoaSubscriptions();
    }

    private void stopHudTakeover() {
        cancelHudTakeoverRetry();
        hudTakeoverRetryCount = 0;
        sp.edit().putBoolean("hud_takeover", false).commit();
        stopHudTakeoverInternal(true);
    }

    private void stopHudTakeoverInternal(boolean stopVpn) {
        HudTakeover.stop();
        if (stopVpn) {
            try { HudProxyVpnService.stop(); } catch (Throwable ignored) {}
        }
        syncSoaSubscriptions();
        hudAutoSide = 0;
        hudAutoOffAt = 0;
        // 保留用户保存的“下次自动启动”意图：失败重试时开关保持打开，只有明确关闭才取消。
        boolean savedOn = sp.getBoolean("hud_takeover", false);
        syncingTakeoverSwitch = true;
        if (swHudTakeover != null) swHudTakeover.setChecked(savedOn);
        syncingTakeoverSwitch = false;
        if (tvHudTakeover != null && !savedOn) tvHudTakeover.setText("状态：已关闭");
    }

    private void hudStatus(String s) {
        hudStatusText = s;
        if (tvHudStatus != null) tvHudStatus.setText(s);
    }

    private void hudStatusAsync(String s) {
        ui.post(() -> hudStatus(s));
    }

    private boolean hudMirrorH(int side) {
        String m = sp.getString(side == CameraOverlay.SIDE_LEFT ? "mirror_left" : "mirror_right", "h");
        return m != null && m.contains("h");
    }

    private String cameraSource() {
        String s = sp.getString(CameraOverlay.PREF_SOURCE, CameraOverlay.SOURCE_PANORAMA);
        return CameraOverlay.SOURCE_BLIND.equals(s)
                ? CameraOverlay.SOURCE_BLIND : CameraOverlay.SOURCE_PANORAMA;
    }

    private boolean cameraMasterOn() {
        return sp.getBoolean("camera", true);
    }

    private boolean cameraScreenOn() {
        return sp.getBoolean("camera_screen", true);
    }

    private boolean cameraHudOn() {
        return sp.getBoolean("camera_hud", true);
    }

    private boolean hudSrCoexist() {
        return sp.getBoolean("hud_sr_coexist", true);
    }

    private void onLaneUnavailable(LaneSrCapture self, String why) {
        if (LaneSrCapture.get() != self) return;
        if (hudAutoSide == 0 || hudAutoSuppressed) return;
        int side = hudAutoSide;
        Log.w(TAG, "Lane SR unavailable (" + why + ") -> fallback camera-only side=" + side);
        hudAutoPlainFallback = true;
        HudTestPush.stop();
        hudAutoSide = 0;
        hudAutoSuppressed = false;
        hudAutoOffAt = 0;
        startHudAutoSide(side);
    }

    private void stopHudAutoStream(boolean updateStatus) {
        if (hudAutoSide == 0) return;
        int old = hudAutoSide;
        boolean wasSuppressed = hudAutoSuppressed;
        hudAutoSide = 0;
        hudAutoSuppressed = false;
        hudAutoPlainFallback = false;
        hudAutoOffAt = 0;
        Log.i(TAG, "HUD auto turn hide side=" + old + " suppressed=" + wasSuppressed);
        boolean viaBridge = hudAutoViaBridge;
        hudAutoViaBridge = false;
        if (viaBridge && !wasSuppressed) {
            HudTestPush.stopToPassthrough();
        } else {
            HudTestPush.stop();
        }
        if (camera != null) {
            try { camera.captureRelease(old); } catch (Throwable ignored) {}
        }
        if (wasSuppressed) suppressNaviHud(false);
        if (updateStatus) {
            hudStatusAsync(wasSuppressed
                    ? "HUD 画面显示已停止（系统 SR 推流已恢复）"
                    : "HUD 画面显示已停止");
        }
    }

    private boolean startHudAutoCompositeNow(int side, int fps, float bright) {
        try { HudProxyVpnService.start(ctx); } catch (Throwable ignored) {}
        int lv = sp.getInt("lane_view", LaneSrCapture.VIEW_HUD);
        LaneSrCapture lane = LaneSrCapture.ensure(ctx, lv, 250, 220, laneListener);
        if (lane == null) {
            try { HudProxyVpnService.stop(); } catch (Throwable ignored) {}
            return false;
        }
        int w = 753, h = 254;
        Log.i(TAG, "HUD auto turn composite side=" + side + " laneView=" + lane.getViewId()
                + " " + w + "x" + h + "@" + fps + " bright=" + bright);
        final int wantedSide = side;
        HudTestPush.setMaskOnly(false);
        hudAutoViaBridge = true;
        int src = side == CameraOverlay.SIDE_LEFT ? HudTestPush.SRC_CAM_LEFT : HudTestPush.SRC_CAM_RIGHT;
        HudTestPush.start(camera, src, w, h, fps, hudMirrorH(side), bright, () -> {
            if (hudAutoSide == wantedSide) {
                Log.i(TAG, "HUD first composite frame sent side=" + wantedSide);
            }
        }, lane);
        if (!hudDebugAuto) {
                    hudStatusAsync("摄像头页 HUD画面显示：原车SR + "
                            + (side == CameraOverlay.SIDE_LEFT ? "左侧" : "右侧") + "摄像头");
        }
        return true;
    }

    private void startHudAutoSide(int side) {
        boolean first = hudAutoSide == 0;
        hudAutoSide = side;
        if (first) hudAutoSuppressed = false;
        int src = side == CameraOverlay.SIDE_LEFT ? HudTestPush.SRC_CAM_LEFT : HudTestPush.SRC_CAM_RIGHT;
        int w, h, fps;
        float bright;
        if (hudDebugAuto) {
            w = hudRunW; h = hudRunH; fps = hudRunFps; bright = hudRunBright;
        } else {
            w = CAM_HUD_W; h = CAM_HUD_H; fps = CAM_HUD_FPS;
            bright = sp.getFloat("hud_bright", 1.5f);
        }
        // 正式转向灯联动：默认启用「原车 SR 同屏 + 摄像头叠加在右侧」。
        // 调试模式（HUD_TEST source=3）和车道捕获失败回退时保留旧的全屏摄像头逻辑。
        boolean composite = !hudDebugAuto && hudSrCoexist() && !hudAutoPlainFallback;
        if (composite) {
            final int preSide = side;
            if (camera != null && !camera.hasRenderedFrame(preSide)) {
                camera.warmCapture(preSide);
                if (!camera.hasRenderedFrame(preSide)) {
                    Log.i(TAG, "HUD auto turn prewarm camera side=" + preSide);
                    new Thread(() -> {
                        long end = System.currentTimeMillis() + 6000;
                        while (hudAutoSide == preSide && !hudAutoPaused
                                && System.currentTimeMillis() < end) {
                            if (camera.hasRenderedFrame(preSide)) break;
                            try { Thread.sleep(20); } catch (InterruptedException ie) { return; }
                        }
                        if (hudAutoSide != preSide || hudAutoPaused) return;
                        final boolean ready = camera.hasRenderedFrame(preSide);
                        ui.post(() -> {
                            if (hudAutoSide != preSide || hudAutoPaused) return;
                            Log.i(TAG, "HUD auto turn prewarm done side=" + preSide + " ready=" + ready);
                            if (startHudAutoCompositeNow(preSide, fps, bright)) return;
                            Log.w(TAG, "LaneSrCapture.ensure failed -> fallback camera-only");
                            hudAutoPlainFallback = true;
                            startHudAutoSide(preSide);
                        });
                    }, "q07-hud-prewarm").start();
                    return;
                }
            }
            if (startHudAutoCompositeNow(side, fps, bright)) return;
            Log.w(TAG, "LaneSrCapture.ensure failed -> fallback camera-only");
            hudAutoViaBridge = false;
            hudAutoPlainFallback = true;
        }

        Log.i(TAG, "HUD auto turn show side=" + side + " " + w + "x" + h
                + "@" + fps + " bright=" + bright + " debugAuto=" + hudDebugAuto);
        final int wantedSide = side;
        // 左摄像头通常没预连，启动要等 RTSP/解码出首帧；等首帧真正发出后再压制原车 SR，
        // 避免打灯后 HUD 先黑屏几秒。右侧预连也统一走这个时序（首帧 ~50ms）。
        HudTestPush.start(camera, src, w, h, fps, hudMirrorH(side), bright, () -> {
            if (hudAutoSide == wantedSide && !hudAutoSuppressed) {
                hudAutoSuppressed = true;
                Log.i(TAG, "HUD first frame sent -> suppress SR side=" + wantedSide);
                suppressNaviHud(true);
            }
        });
        if (!hudDebugAuto) {
            hudStatusAsync("摄像头页 HUD画面显示：正在推送" + (side == CameraOverlay.SIDE_LEFT ? "左侧" : "右侧") + "摄像头");
        }
    }

    /** 转向灯联动 HUD：摄像头页开关或 HUD 页调试联动任一开启时生效，灯灭（含延时）后停止并恢复 SR。 */
    private void handleHudTurn() {
        if (turn == 0) hudAutoPaused = false;
        if (HudTakeover.isRunning()) {
            if (hudDebugManual || !cameraMasterOn() || !cameraHudOn()) {
                if (hudAutoSide != 0) {
                    hudAutoSide = 0;
                    hudAutoOffAt = 0;
                    HudTakeover.setCameraSide(0);
                }
                return;
            }
            int desired = turn == 1 ? CameraOverlay.SIDE_LEFT
                    : turn == 2 ? CameraOverlay.SIDE_RIGHT : 0;
            if (desired != 0) {
                hudAutoOffAt = 0;
                if (hudAutoSide != desired) {
                    hudAutoSide = desired;
                    HudTakeover.setCameraSide(desired);
                }
            } else if (hudAutoSide != 0) {
                long now = System.currentTimeMillis();
                if (hudAutoOffAt == 0) {
                    hudAutoOffAt = now + Math.max(0, delayMs);
                    Log.i(TAG, "HUD takeover camera off scheduled in " + delayMs
                            + "ms side=" + hudAutoSide);
                } else if (now >= hudAutoOffAt) {
                    hudAutoSide = 0;
                    hudAutoOffAt = 0;
                    HudTakeover.setCameraSide(0);
                }
            }
            return;
        }
        boolean armed;
        if (hudDebugManual) {
            armed = false;
        } else if (hudDebugAuto) {
            armed = true;
        } else {
            armed = cameraMasterOn() && cameraHudOn();
        }
        if (!armed) {
            if (hudAutoSide != 0) stopHudAutoStream(false);
            return;
        }
        if (hudAutoPaused) return;
        int desired = turn == 1 ? CameraOverlay.SIDE_LEFT
                : turn == 2 ? CameraOverlay.SIDE_RIGHT : 0;
        if (desired != 0) {
            hudAutoOffAt = 0;
            if (hudAutoSide != desired) {
                startHudAutoSide(desired);
            }
        } else if (hudAutoSide != 0) {
            long now = System.currentTimeMillis();
            if (hudAutoOffAt == 0) {
                hudAutoOffAt = now + Math.max(0, delayMs);
                Log.i(TAG, "HUD auto turn off scheduled in " + delayMs + "ms side=" + hudAutoSide);
            } else if (now >= hudAutoOffAt) {
                stopHudAutoStream(true);
            }
        }
    }

    private void hudApplyAndStart() {
        int w = parseIntOr(hudW == null ? "" : hudW.getText().toString(), 452);
        int h = parseIntOr(hudH == null ? "" : hudH.getText().toString(), 254);
        int fps = parseIntOr(hudFps == null ? "" : hudFps.getText().toString(), 30);
        w = Math.max(64, Math.min(1920, w));
        h = Math.max(64, Math.min(1200, h));
        fps = Math.max(1, Math.min(1000, fps));
        float bright = parseFloatOr(hudBright == null ? "" : hudBright.getText().toString(), 1.5f);
        bright = Math.max(0.5f, Math.min(3.0f, bright));
        int src = 0;
        if (rgHudSrc != null) {
            int id = rgHudSrc.getCheckedRadioButtonId();
            if (id >= 201 && id <= 204) src = id - 201;
        }
        // 摄像头/转向灯联动：16:9 原比例，H 撑满（建议 254），W 按比例算
        if (src != 0) w = Math.round(h * 16f / 9f);
        if (hudW != null) hudW.setText(String.valueOf(w));
        if (hudH != null) hudH.setText(String.valueOf(h));
        if (hudFps != null) hudFps.setText(String.valueOf(fps));
        if (hudBright != null) hudBright.setText(String.format(Locale.US, "%.2f", bright));
        sp.edit().putInt("hud_w", w).putInt("hud_h", h).putInt("hud_fps", fps)
                .putInt("hud_src", src).putFloat("hud_bright", bright).apply();
        hudRunW = w; hudRunH = h; hudRunFps = fps; hudRunBright = bright;
        if (src == 3) {
            hudDebugAuto = true;
            hudDebugManual = false;
            hudAutoPaused = false;
            hudAutoSide = 0;
            hudAutoSuppressed = false;
            hudAutoPlainFallback = false;
            hudAutoOffAt = 0;
            HudTestPush.stop();
            suppressNaviHud(false);
            handleHudTurn();
            if (turn == 0 || hudAutoSide == 0) {
                hudStatusAsync("转向灯联动（调试）已开启：等待打灯（当前不压制系统 SR）");
            }
            return;
        }
        hudDebugAuto = false;
        hudDebugManual = true;
        hudAutoPaused = false;
        hudAutoSide = 0;
        hudAutoSuppressed = false;
        hudAutoPlainFallback = false;
        hudAutoOffAt = 0;
        hudAutoViaBridge = false;
        boolean mirrorH = true;
        if (src == 1) {
            mirrorH = hudMirrorH(CameraOverlay.SIDE_LEFT);
        } else if (src == 2) {
            mirrorH = hudMirrorH(CameraOverlay.SIDE_RIGHT);
        }
        LaneSrCapture.stop();
        suppressNaviHud(true);
        HudTestPush.start(camera, src, w, h, fps, mirrorH, bright);
    }

    private static final class HudPreviewView extends View {
        private Bitmap bmp;
        private byte[] upright;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private float aspect = 250f / 220f;
        private final float maxHeightPx;

        HudPreviewView(Context c) {
            super(c);
            setBackgroundColor(Color.BLACK);
            android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
            maxHeightPx = Math.max(180f,
                    Math.min(520f * dm.density, dm.heightPixels * 0.5f));
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int w = View.MeasureSpec.getSize(widthSpec);
            if (View.MeasureSpec.getMode(widthSpec) == View.MeasureSpec.UNSPECIFIED || w <= 0) w = 753;
            int h = Math.max(1, Math.round(w / aspect));
            int maxH = Math.max(1, Math.round(maxHeightPx));
            if (h > maxH) h = maxH;
            setMeasuredDimension(w, h);
        }

        private void updateAspect(float a) {
            if (a > 0.05f && a < 20f && Math.abs(a - aspect) > 0.001f) {
                aspect = a;
                requestLayout();
            }
        }

        void setFrame(byte[] data, int w, int h) {
            if (data == null || w <= 0 || h <= 0) return;
            int row = w * 2;
            if (data.length < 6 + row * h) return;
            try {
                if (bmp == null || bmp.getWidth() != w || bmp.getHeight() != h
                        || bmp.getConfig() != Bitmap.Config.RGB_565) {
                    if (bmp != null) bmp.recycle();
                    bmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
                }
                if (upright == null || upright.length != row * h) upright = new byte[row * h];
                for (int y = 0; y < h; y++) {
                    System.arraycopy(data, 6 + (h - 1 - y) * row, upright, y * row, row);
                }
                bmp.copyPixelsFromBuffer(ByteBuffer.wrap(upright));
                updateAspect(w / (float) h);
                invalidate();
            } catch (Throwable ignored) {
            }
        }

        void setBitmap(Bitmap b) {
            if (b == null) return;
            if (bmp != null && bmp != b) {
                try { bmp.recycle(); } catch (Throwable ignored) {}
            }
            bmp = b;
            upright = null;
            updateAspect(b.getWidth() / (float) Math.max(1, b.getHeight()));
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            Bitmap b = bmp;
            if (b == null) return;
            float s = Math.min(getWidth() / (float) b.getWidth(), getHeight() / (float) b.getHeight());
            float dx = (getWidth() - b.getWidth() * s) / 2f;
            float dy = (getHeight() - b.getHeight() * s) / 2f;
            c.save();
            c.translate(dx, dy);
            c.scale(s, s);
            c.drawBitmap(b, 0, 0, paint);
            c.restore();
        }

        @Override protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (bmp != null) {
                try { bmp.recycle(); } catch (Throwable ignored) {}
                bmp = null;
            }
        }
    }

    private void updateHudNavInfo(String json) {
        if (tvHudNav == null || json == null) return;
        StringBuilder sb = new StringBuilder();
        try {
            JSONObject o = new JSONObject(json);
            boolean en = o.optInt("navigation_enable", 0) == 1;
            int icon = o.optInt("navigation_icon", 0);
            int dist = o.optInt("distance_intersection", 0);
            String road = o.optString("nextRouteName", "");
            int rm = o.optInt("remain_mileage", 0);
            int rt = o.optInt("remain_time", 0);
            sb.append("导航=").append(en ? "开启" : "关闭")
                    .append("  转向图标=").append(icon).append(icon == 3 ? "（右转）" : "")
                    .append("  距离=").append(dist).append(" m\n");
            if (!road.isEmpty()) sb.append("路名=").append(road).append("\n");
            sb.append(String.format(Locale.US, "剩余=%.1f km / %d 分\n", rm / 1000f, rt / 60));
            sb.append("front_lane=").append(o.optString("front_lane"))
                    .append("  back_lane=").append(o.optString("back_lane"))
                    .append("  formway=").append(o.optInt("formway"))
                    .append("  lane_show=").append(o.optInt("lane_show_hide")).append("\n");
            sb.append("原始 JSON: ").append(json);
        } catch (Throwable t) {
            sb.append("导航数据: ").append(json);
        }
        tvHudNav.setText(sb.toString());
    }

    private void updateHudPowerStyleLabel(int style) {
        if (tvHudPowerStyle == null) return;
        tvHudPowerStyle.setText("功率仪表样式：" + HudTakeover.powerStyleName(style)
                + " · 轻点功率仪表框选择");
    }

    private void showHudPowerStyleDialog() {
        android.app.Activity activity = host.activity();
        if (activity == null || activity.isFinishing()) return;
        final String[] labels = {
                "原条形 · 回收 80 / 输出 150（分隔线居中）",
                "新条形 · 回收 80 / 输出 160（分隔线偏左）"
        };
        int current = HudTakeover.getPowerStyle(ctx);
        int theme = darkNow ? android.R.style.Theme_Material_Dialog_Alert
                : android.R.style.Theme_Material_Light_Dialog_Alert;
        new android.app.AlertDialog.Builder(activity, theme)
                .setTitle("功率仪表样式")
                .setSingleChoiceItems(labels, current, (dialog, which) -> {
                    dialog.dismiss();
                    int style = HudTakeover.setPowerStyle(ctx, which);
                    updateHudPowerStyleLabel(style);
                    toast("HUD 功率仪表：" + HudTakeover.powerStyleName(style));
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void buildHudPage(LinearLayout page) {
        LinearLayout takeover = card("HUD 接管（原车 SR/地图 + 功率）");
        boolean takeoverSaved = sp.getBoolean("hud_takeover", false);
        swHudTakeover = new Switch(ctx);
        styleSwitch(swHudTakeover, "接管 HUD 画面：左侧保留原车 SR/地图，右侧显示实时输出功率");
        swHudTakeover.setChecked(HudTakeover.isRunning() || takeoverSaved);
        swHudTakeover.setOnCheckedChangeListener((b, checked) -> {
            if (syncingTakeoverSwitch) return;
            sp.edit().putBoolean("hud_takeover", checked).commit();
            if (checked) {
                hudTakeoverRetryCount = 0;
                startHudTakeover();
            } else {
                stopHudTakeover();
            }
        });
        takeover.addView(swHudTakeover);
        tvHudTakeover = tv(HudTakeover.isRunning() ? "状态：接管中"
                : (takeoverSaved ? "状态：等待自动启动" : "状态：未开启"), 13, cSub, false);
        tvHudTakeover.setTypeface(Typeface.MONOSPACE);
        tvHudTakeover.setPadding(0, dp(6), 0, 0);
        takeover.addView(tvHudTakeover);
        deviceInfo(takeover, "手动开关，状态会自动保存：下次上车/开机自动启动接管。开启后由本应用接管 10002 图像流：左侧直接复用原车 250×220 SR/地图帧，右侧显示 BCU 实时输出功率；打转向灯时右侧切补盲摄像头并叠加功率角标。关闭后恢复原车直连。");
        final HudLayoutEditor editor = new HudLayoutEditor(ctx);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        elp.topMargin = dp(10);
        takeover.addView(editor, elp);
        tvHudPowerStyle = tv("功率仪表样式：" + HudTakeover.powerStyleName(HudTakeover.getPowerStyle(ctx))
                + " · 轻点功率仪表框选择", 13, cSub, false);
        tvHudPowerStyle.setPadding(0, dp(6), 0, 0);
        takeover.addView(tvHudPowerStyle);
        editor.setPowerTapListener(this::showHudPowerStyleDialog);
        note(takeover, "HUD 画面 753×254：拖动橙色「功率仪表」("
                + HudTakeover.POWER_W + "×" + HudTakeover.POWER_H
                + ") 或蓝色「转向角标」(" + HudTakeover.BADGE_W + "×" + HudTakeover.BADGE_H
                + ") 调整位置，松手即保存并实时生效；轻点功率仪表框选择样式。");
        Button resetHud = mkButton("重置位置", false);
        resetHud.setOnClickListener(v -> {
            editor.reset();
            toast("已重置 HUD 元素位置");
        });
        takeover.addView(resetHud);
        page.addView(takeover);

        LinearLayout hijack = card("原车画面");
        swHudSniff = new Switch(ctx);
        styleSwitch(swHudSniff, "通过本地 VPN 拦截并转发 HUD 数据");
        swHudSniff.setChecked(HudProxyVpnService.isSniffRunning());
        swHudSniff.setOnCheckedChangeListener((b, checked) -> {
            if (syncingSniffSwitch) return;
            if (checked) {
                if (HudTakeover.isRunning()) {
                    cancelHudTakeoverRetry();
                    hudTakeoverRetryCount = 0;
                    sp.edit().putBoolean("hud_takeover", false).commit();
                    stopHudTakeoverInternal(false);
                }
                try { HudTestPush.stop(); } catch (Throwable ignored) {}
                HudProxyVpnService.startSniff(ctx);
                if (tvHudSniff != null) tvHudSniff.setText("状态：正在启动原车流劫持...");
            } else {
                HudProxyVpnService.stop();
                if (tvHudSniff != null) tvHudSniff.setText("状态：已关闭");
            }
        });
        hijack.addView(swHudSniff);
        FrameLayout pbox = new FrameLayout(ctx);
        pbox.setBackground(round(0xff101722, 0, 12));
        pbox.setClipToOutline(true);
        HudPreviewView pv = new HudPreviewView(ctx);
        pv.setBackgroundColor(Color.TRANSPARENT);
        hudPreview = pv;
        pbox.addView(pv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        TextView hint = tv("等待原车画面\n开启上方开关后显示 SR 车道图像", 13, 0xFF9AA0A6, false);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(24), 0, dp(24));
        hudPreviewHint = hint;
        pbox.addView(hint, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        hijack.addView(pbox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        tvHudSniff = tv(HudProxyVpnService.isSniffRunning() ? "状态：劫持中" : "状态：未开启", 13, cSub, false);
        tvHudSniff.setTypeface(Typeface.MONOSPACE);
        tvHudSniff.setPadding(0, dp(6), 0, 0);
        hijack.addView(tvHudSniff);
        deviceInfo(hijack, "开启后原样转发图像和导航数据，关闭后恢复原车直连。图像端口 10002 传输 SR 车道画面。");
        TextView navTitle = tv("10001   /   导航 JSON", 14, cAccent, true);
        navTitle.setPadding(0, dp(10), 0, 0);
        LinearLayout navigation = card("右侧导航提示");
        navigation.addView(navTitle);
        tvHudNav = tv("等待导航数据更新…", 14, cText, false);
        tvHudNav.setPadding(dp(12), dp(14), dp(12), dp(14));
        tvHudNav.setBackground(round(cBg, 0, 10));
        tvHudNav.setLayoutParams(new LinearLayout.LayoutParams(-1, -2, 1f));
        tvHudNav.setTypeface(Typeface.MONOSPACE);
        tvHudNav.setLineSpacing(dp(2), 1f);
        navigation.addView(tvHudNav);
        note(navigation, "转向箭头和距离由 HUD 根据导航数据绘制，不包含在原车图像流中。");

        LinearLayout test = card("测试推流");
        deviceInfo(test, "开始测试会暂停系统导航的 SR 推流。离开页面后测试仍会继续，点击「停止」恢复系统推流。");

        LinearLayout srcBox = new LinearLayout(ctx);
        srcBox.setOrientation(LinearLayout.VERTICAL);
        srcBox.setPadding(0, dp(10), 0, 0);
        srcBox.addView(tv("画面来源", 13, cSub, false));
        rgHudSrc = new RadioGroup(ctx);
        rgHudSrc.setOrientation(pageWidth >= dp(760) ? RadioGroup.HORIZONTAL : RadioGroup.VERTICAL);
        final String[] srcLabels = {"测试图", "左摄像头", "右摄像头", "转向灯联动"};
        int curSrc = Math.max(0, Math.min(3, sp.getInt("hud_src", 0)));
        for (int i = 0; i < srcLabels.length; i++) {
            RadioButton rb = radio(srcLabels[i], 201 + i, i == curSrc);
            if (pageWidth >= dp(760)) rb.setLayoutParams(new RadioGroup.LayoutParams(0, -2, 1f));
            rgHudSrc.addView(rb);
        }
        rgHudSrc.setOnCheckedChangeListener((g, id) -> {
            if (id >= 201 && id <= 204) {
                sp.edit().putInt("hud_src", id - 201).apply();
            }
        });
        srcBox.addView(rgHudSrc);
        test.addView(srcBox);
        note(test, "测试图帧号按 0 至 99 循环。左右画面复用已预连的摄像头，转向灯联动仅供调试。日常使用请在摄像头页开启 HUD 显示。");

        LinearLayout row = hrow(test);
        String[][] specs = {
                {"宽度 W · px", "hud_w", "452", "int"},
                {"高度 H · px", "hud_h", "254", "int"},
                {"帧率 FPS", "hud_fps", "30", "int"},
                {"亮度 · 1 为原图", "hud_bright", "1.5", "dec"}
        };
        EditText[] ets = new EditText[4];
        for (int i = 0; i < specs.length; i++) {
            boolean dec = "dec".equals(specs[i][3]);
            LinearLayout box = new LinearLayout(ctx);
            box.setOrientation(LinearLayout.VERTICAL);
            box.addView(tv(specs[i][0], 13, cSub, false));
            String value;
            if (dec) {
                value = String.format(Locale.US, "%.2f", sp.getFloat(specs[i][1], 1.5f));
            } else {
                int def = i == 0 ? 452 : i == 1 ? 254 : 30;
                value = String.valueOf(sp.getInt(specs[i][1], def));
            }
            EditText et = hudNumEt(value, dec);
            box.addView(et, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            addWide(row, box, 1f);
            ets[i] = et;
        }
        hudW = ets[0];
        hudH = ets[1];
        hudFps = ets[2];
        hudBright = ets[3];
        hudBright.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                float b = parseFloatOr(s == null ? "" : s.toString(), 1.5f);
                b = Math.max(0.5f, Math.min(3.0f, b));
                hudRunBright = b;
                sp.edit().putFloat("hud_bright", b).apply();
                HudTestPush.setBrightness(b);
                HudTakeover.setBrightness(b);
            }
        });

        LinearLayout btnRow = hrow(test);
        addWide(btnRow, mkButton("开始 / 应用", true), 1f);
        btnRow.getChildAt(btnRow.getChildCount() - 1).setOnClickListener(v -> hudApplyAndStart());
        addWide(btnRow, mkButton("停止", false), 0.8f);
        btnRow.getChildAt(btnRow.getChildCount() - 1).setOnClickListener(v -> {
            hudDebugAuto = false;
            hudDebugManual = false;
            hudAutoPaused = true;
            hudAutoSide = 0;
            hudAutoSuppressed = false;
            hudAutoPlainFallback = false;
            hudAutoOffAt = 0;
            HudTestPush.stop();
            suppressNaviHud(false);
            hudStatus("已停止（系统 SR 推流已恢复）");
            toast("HUD 推流已停止，系统 SR 推流已恢复");
        });

        tvHudStatus = tv(hudStatusText, 14, cText, false);
        tvHudStatus.setTypeface(Typeface.MONOSPACE);
        tvHudStatus.setLineSpacing(dp(3), 1f);
        tvHudStatus.setPadding(0, dp(8), 0, 0);
        test.addView(tvHudStatus);

        HudTestPush.setListener(s -> ui.post(() -> {
            hudStatusText = s;
            if (tvHudStatus != null) tvHudStatus.setText(s);
            if (s.startsWith("出错") || s.startsWith("握手失败")) {
                hudAutoSuppressed = false;
                suppressNaviHud(false);
            }
        }));

        HudProxyVpnService.setSniffListener(new HudProxyVpnService.SniffListener() {
            @Override public void onMessage(int cmd, int totalLen, byte[] payload, int w, int h) {
                final byte[] data = payload;
                ui.post(() -> {
                    if (cmd == 3 && w > 0 && h > 0 && data != null) {
                        if (tvHudSniff != null) {
                            tvHudSniff.setText(String.format(Locale.US,
                                    "状态：劫持中  cmd=3  %dx%d  %d B", w, h, totalLen));
                        }
                        if (curTab == 5 && hudPreview != null) {
                            hudPreview.setFrame(data, w, h);
                            if (hudPreviewHint != null) hudPreviewHint.setVisibility(View.GONE);
                        }
                    } else if (cmd == 2 && data != null && totalLen > 6) {
                        if (tvHudSniff != null) {
                            tvHudSniff.setText(String.format(Locale.US,
                                    "状态：劫持中  cmd=2 JPEG  %d B", totalLen));
                        }
                        if (curTab == 5 && hudPreview != null) {
                            try {
                                Bitmap bm = BitmapFactory.decodeByteArray(data, 6, totalLen - 6);
                                if (bm != null) {
                                    hudPreview.setBitmap(bm);
                                    if (hudPreviewHint != null) hudPreviewHint.setVisibility(View.GONE);
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                });
            }

            @Override public void onNav(String json) {
                ui.post(() -> updateHudNavInfo(json));
            }

            @Override public void onState(boolean active, String msg) {
                ui.post(() -> {
                    syncingSniffSwitch = true;
                    if (swHudSniff != null) swHudSniff.setChecked(active);
                    syncingSniffSwitch = false;
                    if (tvHudSniff != null && msg != null) tvHudSniff.setText("状态：" + msg);
                });
            }
        });

        LinearLayout pre = card("快速预设");
        deviceInfo(pre, "点击预设即开始推流，并将尺寸和帧率填入测试参数。离开页面不会自动停止。");
        final String[][] presets = {
                {"452×254 @20", "452", "254", "20"},
                {"452×254 @30", "452", "254", "30"},
                {"400×225 @20", "400", "225", "20"},
                {"400×225 @30", "400", "225", "30"},
                {"320×180 @20", "320", "180", "20"},
                {"320×180 @30", "320", "180", "30"}
        };
        LinearLayout pr = null;
        for (int i = 0; i < presets.length; i++) {
            final String[] p = presets[i];
            if (i % 2 == 0) pr = hrow(pre);
            Button b = mkButton(p[0], false);
            b.setOnClickListener(v -> {
                if (hudW != null) hudW.setText(p[1]);
                if (hudH != null) hudH.setText(p[2]);
                if (hudFps != null) hudFps.setText(p[3]);
                hudApplyAndStart();
            });
            addWide(pr, b, 1f);
        }
        LinearLayout right = column();
        right.addView(navigation, new LinearLayout.LayoutParams(-1, -2, 1f));
        right.addView(pre);
        pair(page, hijack, right);
        if (pageWidth >= dp(680)) right.getLayoutParams().height = LinearLayout.LayoutParams.MATCH_PARENT;
        page.addView(test);
        note(test, "参数自动保存。亮度仅对摄像头实时生效。摄像头和转向灯联动固定按 16:9 显示，尺寸为 452 × 254，两侧留边，建议 20 至 30 fps。测试图支持自定义尺寸，增大尺寸可能增加延迟。");
        deviceCaption(test, "传输参数");
        note(test, "ws://172.16.119.2:10002  ·  cmd=3  ·  RGB565\n帧头 0x7F 03，宽高为小端 uint16，像素按小端存储并上下翻转。原车 SR 实测 250 × 220，约 20 fps。");
    }

    private android.media.MediaPlayer soundPlayer;
    private String soundPreviewPath;
    private LinearLayout soundList;
    private static final String[] SOUND_SCENES = {"车外迎宾", "闭锁"};

    private void stopSound() {
        previewRequest.incrementAndGet();
        Process active = previewProcess.getAndSet(null);
        if (active != null) active.destroyForcibly();
        android.media.MediaPlayer p = soundPlayer;
        soundPlayer = null;
        soundPreviewPath = null;
        if (p != null) {
            p.setOnPreparedListener(null);
            p.setOnCompletionListener(null);
            p.setOnErrorListener(null);
            p.release();
        }
    }

    private final java.util.concurrent.atomic.AtomicLong previewRequest = new java.util.concurrent.atomic.AtomicLong();
    private final Object previewLock = new Object();
    private final java.util.concurrent.atomic.AtomicReference<Process> previewProcess =
            new java.util.concurrent.atomic.AtomicReference<>();

    private void playPreviewOgg(File ogg, long request) {
        try {
            if (previewRequest.get() != request) return;
            android.media.MediaPlayer p = new android.media.MediaPlayer();
            soundPlayer = p;
            p.setAudioAttributes(new android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            p.setOnCompletionListener(done -> { if (soundPlayer == done) stopSound(); });
            p.setOnErrorListener((bad, what, extra) -> {
                if (soundPlayer == bad) { stopSound(); host.toast("无法播放该音效"); }
                return true;
            });
            p.setOnPreparedListener(ready -> {
                if (soundPlayer == ready && previewRequest.get() == request) {
                    try { ready.start(); } catch (IllegalStateException e) { stopSound(); host.toast("无法开始试听"); }
                }
            });
            // MediaPlayer duplicates the descriptor. No preview files need to survive playback.
            try (java.io.FileInputStream in = new java.io.FileInputStream(ogg)) {
                p.setDataSource(in.getFD());
            }
            p.prepareAsync();
        } catch (Exception e) {
            if (previewRequest.get() == request) { stopSound(); host.toast("试听失败，请检查转换后的音效"); }
        } finally { ogg.delete(); }
    }

    private void togglePreview(CustomSound sound) {
        if (sound.id.equals(deletingSoundId)) return;
        File wem = sound.wemFile;
        if (wem == null || !wem.isFile()) {host.toast("找不到转换后的音效"); return;}
        boolean same = wem.getAbsolutePath().equals(soundPreviewPath);
        stopSound();
        if (same) {host.toast("已停止试听"); return;}
        soundPreviewPath = wem.getAbsolutePath();
        final long request = previewRequest.incrementAndGet();
        final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        new Thread(() -> {
            synchronized (previewLock) {
                if (request != previewRequest.get()) return;
                File temp = null;
                try {
                    File tool = findAndroidEncoder("wav2wem");
                    if (tool == null) throw new java.io.IOException("wav2wem missing");
                    temp = File.createTempFile("sound-preview-" + sound.id + "-", ".ogg", ctx.getCacheDir());
                    runAndroidEncoder(new String[]{tool.getAbsolutePath(), "--preview",
                            wem.getAbsolutePath(), temp.getAbsolutePath()}, temp.getParentFile(), request);
                    if (temp.length() < 64) throw new java.io.IOException("empty preview");
                    final File result = temp;
                    if (!main.post(() -> playPreviewOgg(result, request))) result.delete();
                } catch (Exception e) {
                    if (temp != null) temp.delete();
                    if (request != previewRequest.get()) return;
                    Log.w(TAG, "WEM preview failed", e);
                    main.post(() -> {
                        if (previewRequest.get() == request) {
                            stopSound();
                            host.toast("无法读取转换后的音效，请检查文件和试听组件");
                        }
                    });
                }
            }
        }, "Q07-WemPreview").start();
    }

    private volatile String soundAppliedGuest = "读取中…";
    private volatile String soundAppliedLock = "读取中…";
    private volatile boolean soundBusy;
    private volatile String soundNotice = "";
    private volatile Runnable soundUiRefresh;
    private volatile int soundBusyScene = -1;
    private volatile String soundStatus0 = "";
    private volatile String soundStatus1 = "";
    private static final String SOUND_FALLBACK_GUEST = "210001-kongling";
    private static final String SOUND_FALLBACK_LOCK = "210002-yuanmu";
    private static final String SP_ORIGINAL_GUEST = "sound_original_guest_code";
    private static final String SP_ORIGINAL_LOCK = "sound_original_lock_code";
    private static final String[] SOUND_BUILTIN_SUFFIX = {"kongling", "jixie", "youya", "lingli", "yuanmu"};
    private static final String[] SOUND_BUILTIN_LABEL = {"空灵", "机械", "优雅", "灵力", "原木"};
    private volatile boolean soundRestoring;

    // 上传和转换使用缓存，音效库仅保存 custom/wem/<id>.wem 和偏好记录。
    private static final File VEHICLE_SOUND_RES_DIR =
            new File("/resources/custormer/ivi/sounds/alarm_sounds/laotietiaoyin");
    private static final class CustomSound {
        final String id;
        final String name;
        final File wemFile;
        CustomSound(String id, String name, File wemFile) {
            this.id = id; this.name = name; this.wemFile = wemFile;
        }
    }
    private final List<CustomSound> customSounds = new ArrayList<>();
    private final Object soundConvertLock = new Object();
    private volatile boolean showUploadPanel;
    private volatile String uploadNotice = "";
    private volatile String uploadAddress = "";
    private volatile java.net.ServerSocket uploadServer;
    private volatile boolean uploadServerRunning;
    private final Object soundBatchLock = new Object();
    private String soundUploadBatch = "";
    private int soundBatchTotal = 0;
    private int soundBatchDone = 0;
    private int soundBatchOk = 0;
    private int soundBatchFailed = 0;
    private int soundBatchRequests = 0;

    private String caReadLocalSp(String key) {
        String req = "{\"STR_KEY\":\"" + key + "\"}";
        String err = caControl("net_setting", "local_sp_service", "get_local_sp_string", req);
        if (err != null) return "读取失败（" + err + "）";
        String v = caLastRaw;
        return v == null || v.trim().isEmpty() ? "未设置" : v.trim();
    }

    private static String soundScenePrefix(int scene) {
        return scene == 0 ? "210001-" : "210002-";
    }

    private static boolean isBuiltinSoundCode(int scene, String code) {
        if (code == null) return false;
        String prefix = soundScenePrefix(scene);
        if (!code.startsWith(prefix)) return false;
        String suffix = code.substring(prefix.length());
        for (String s : SOUND_BUILTIN_SUFFIX) if (s.equals(suffix)) return true;
        return false;
    }

    private static String builtinSoundLabel(int scene, String code) {
        String prefix = soundScenePrefix(scene);
        if (code != null && code.startsWith(prefix)) {
            String suffix = code.substring(prefix.length());
            for (int i = 0; i < SOUND_BUILTIN_SUFFIX.length; i++) {
                if (SOUND_BUILTIN_SUFFIX[i].equals(suffix)) return SOUND_BUILTIN_LABEL[i];
            }
        }
        return code == null || code.isEmpty() ? "原车音效" : code;
    }

    private String originalSoundKey(int scene) {
        return scene == 0 ? SP_ORIGINAL_GUEST : SP_ORIGINAL_LOCK;
    }

    /** 每辆车、每个场景第一次看到非自定义的原车内置音效时保存下来；以后恢复就用它，而不是写死出厂值。 */
    private void rememberOriginalIfBuiltin(int scene, String code) {
        if (!isBuiltinSoundCode(scene, code)) return;
        String key = originalSoundKey(scene);
        String old = sp.getString(key, "");
        if (!code.equals(old)) {
            sp.edit().putString(key, code).apply();
            Log.i(TAG, "sound original snapshot scene=" + scene + " code=" + code + " (" + builtinSoundLabel(scene, code) + ")");
        }
    }

    private String getOriginalSoundCode(int scene) {
        String key = originalSoundKey(scene);
        String saved = sp.getString(key, "");
        if (isBuiltinSoundCode(scene, saved)) return saved;
        return scene == 0 ? SOUND_FALLBACK_GUEST : SOUND_FALLBACK_LOCK;
    }

    private void refreshVehicleSoundState() {
        new Thread(() -> {
            String guests = caReadLocalSp("KEY_SP_APPLIED_GUESTS_CODE");
            String lock = caReadLocalSp("KEY_SP_APPLIED_LOCK_CODE");
            soundAppliedGuest = guests;
            soundAppliedLock = lock;
            boolean failed = guests.contains("失败") || lock.contains("失败");
            if (!failed) {
                rememberOriginalIfBuiltin(0, guests);
                rememberOriginalIfBuiltin(1, lock);
            }
            soundNotice = failed ? "车辆回读失败，请点击刷新重试。" : "车辆回读完成。";
            if (failed && deletingSoundId == null) {
                soundBusy = false;
                soundBusyScene = -1;
                soundRestoring = false;
            } else if (soundBusyScene == 0) {
                soundBusy = false;
                soundBusyScene = -1;
                if (soundRestoring) {
                    soundRestoring = false;
                    soundStatus0 = "已恢复原车设置（" + builtinSoundLabel(0, getOriginalSoundCode(0)) + "），自定义音效选择已清空。";
                    uploadNotice = "迎宾已恢复车机设置；未被其他场景使用的音效都可以删除。";
                } else {
                    soundStatus0 = "应用成功，车辆回读：" + guests;
                }
            } else if (soundBusyScene == 1) {
                soundBusy = false;
                soundBusyScene = -1;
                if (soundRestoring) {
                    soundRestoring = false;
                    soundStatus1 = "已恢复原车设置（" + builtinSoundLabel(1, getOriginalSoundCode(1)) + "），自定义音效选择已清空。";
                    uploadNotice = "闭锁已恢复车机设置；未被其他场景使用的音效都可以删除。";
                } else {
                    soundStatus1 = "应用成功，车辆回读：" + lock;
                }
            } else if (!soundBusy) {
                soundStatus0 = "已回读车辆当前值。";
                soundStatus1 = "已回读车辆当前值。";
            }
            Runnable r = soundUiRefresh;
            if (r != null) ui.post(r);
        }, "q07-sound-read").start();
    }

    private void setSoundStatus(int scene, String text) {
        if (scene == 0) soundStatus0 = text; else soundStatus1 = text;
    }

    private void refreshSoundUiSoon() {
        Runnable r = soundUiRefresh;
        if (r != null) ui.post(r);
    }

    private void applyVehicleSound(int scene, String code) {
        if (soundBusy) return;
        soundBusy = true;
        soundBusyScene = scene;
        soundNotice = soundRestoring
                ? "正在恢复" + SOUND_SCENES[scene] + "车机设置…"
                : "正在应用到" + SOUND_SCENES[scene] + "：" + code + " …";
        setSoundStatus(scene, soundNotice);
        refreshSoundUiSoon();
        String err = caCallAsync("cloud_service", "single_alarm_service", "apply_single_alarm",
                "{\"spu_code\":\"" + code + "\"}");
        if (err != null) {
            soundBusy = false;
            soundBusyScene = -1;
            soundRestoring = false;
            soundNotice = "发送失败：" + err;
            setSoundStatus(scene, soundNotice);
            refreshSoundUiSoon();
        }
    }

    /** 真正把该场景恢复为本车之前记录的原车内置音效；没有历史快照时才回退到已知出厂值。成功后清空自定义选择。 */
    private void restoreVehicleSound(int scene) {
        if (soundBusy) return;
        String original = getOriginalSoundCode(scene);
        soundRestoring = true;
        applyVehicleSound(scene, original);
    }

    // ================================================================ 自定义上传音效库

    private File soundWemDir() {
        File d = new File(host.pluginDir(), "custom/wem");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    private static void copyLocalFile(File src, File dst) throws java.io.IOException {
        File parent = dst.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        java.io.FileInputStream in = new java.io.FileInputStream(src);
        java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
        try {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
            try { out.close(); } catch (Throwable ignored) {}
        }
    }

    private static void deleteLocalTree(File f) {
        if (f == null || !f.exists()) return;
        File[] fs = f.listFiles();
        if (fs != null) for (File c : fs) deleteLocalTree(c);
        f.delete();
    }

    private void loadCustomLibrary() {
        synchronized (customSounds) {
            customSounds.clear();
            File wemDir = soundWemDir();
            File[] fs = wemDir.listFiles();
            if (fs != null) {
                for (File f : fs) {
                    String fn = f.getName();
                    if (!f.isFile() || !fn.endsWith(".wem")) continue;
                    String id = fn.substring(0, fn.length() - 4);
                    String name = sp.getString("custom_sound_name_" + id, id);
                    customSounds.add(new CustomSound(id, name, f));
                }
                Collections.sort(customSounds, (a, b) -> {
                    long ta = sp.getLong("custom_sound_time_" + a.id, 0);
                    long tb = sp.getLong("custom_sound_time_" + b.id, 0);
                    if (ta != tb) return Long.compare(tb, ta);
                    return a.name.compareToIgnoreCase(b.name);
                });
            }
        }
    }

    // 仅清理没有对应 WEM 的名称和时间记录。
    private void cleanupOrphanSoundAssets() {
        File wemDir = soundWemDir();
        java.util.HashSet<String> keep = new java.util.HashSet<>();
        File[] wems = wemDir.listFiles();
        if (wems == null) return;
        for (File f : wems) {
            String fn = f.getName();
            if (f.isFile() && fn.endsWith(".wem") && fn.length() > 4) keep.add(fn.substring(0, fn.length() - 4));
        }
        SharedPreferences.Editor editor = sp.edit();
        int removed = 0;
        for (String key : sp.getAll().keySet()) {
            String prefix = key.startsWith("custom_sound_name_") ? "custom_sound_name_" : "custom_sound_time_";
            if (!key.startsWith(prefix)) continue;
            if (!keep.contains(key.substring(prefix.length()))) {
                editor.remove(key);
                removed++;
            }
        }
        if (removed > 0) editor.apply();
    }

    private String runAndroidEncoder(String[] cmd, File workDir) throws Exception {
        return runAndroidEncoder(cmd, workDir, null);
    }

    private String runAndroidEncoder(String[] cmd, File workDir, Long request) throws Exception {
        if (request != null && request != previewRequest.get()) throw new java.util.concurrent.CancellationException();
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(workDir);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        // 持续排空输出管道，只保留前 6000 字节供错误诊断。
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        try (java.io.InputStream stream = p.getInputStream()) {
            if (request != null) {
                previewProcess.set(p);
                if (request != previewRequest.get()) throw new java.util.concurrent.CancellationException();
            }
            Thread reader = new Thread(() -> {
                byte[] buf = new byte[4096];
                try {
                    int n;
                    while ((n = stream.read(buf)) != -1) {
                        output.write(buf, 0, Math.min(n, 6000 - output.size()));
                    }
                } catch (java.io.IOException ignored) {
                    // 超时终止时管道会关闭。
                }
            }, "q07-encoder-output");
            reader.setDaemon(true);
            reader.start();
            try {
                if (!p.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) throw new Exception("编码超时");
                reader.join(1000);
                String out = output.toString("UTF-8").trim();
                if (p.exitValue() != 0) throw new Exception("编码器退出码 " + p.exitValue() + " " + out);
                return out;
            } finally {
                if (p.isAlive()) p.destroyForcibly();
            }
        } finally {
            if (request != null) previewProcess.compareAndSet(p, null);
            if (p.isAlive()) p.destroyForcibly();
        }
    }

    private static byte[] pcm16WavHeader(int rate, int channels, long dataLength) {
        int blockAlign = channels * 2;
        int byteRate = rate * blockAlign;
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put((byte)'R').put((byte)'I').put((byte)'F').put((byte)'F');
        b.putInt((int)Math.min(0xFFFFFFFFL, dataLength + 36));
        b.put((byte)'W').put((byte)'A').put((byte)'V').put((byte)'E');
        b.put((byte)'f').put((byte)'m').put((byte)'t').put((byte)' ');
        b.putInt(16);
        b.putShort((short)1);
        b.putShort((short)channels);
        b.putInt(rate);
        b.putInt(byteRate);
        b.putShort((short)blockAlign);
        b.putShort((short)16);
        b.put((byte)'d').put((byte)'a').put((byte)'t').put((byte)'a');
        b.putInt((int)Math.min(0xFFFFFFFFL, dataLength));
        return b.array();
    }

    private String probeMp3(File file) throws Exception {
        android.media.MediaExtractor ex = new android.media.MediaExtractor();
        try {
            ex.setDataSource(file.getAbsolutePath());
            for (int i = 0; i < ex.getTrackCount(); i++) {
                android.media.MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(android.media.MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    long durUs = f.containsKey(android.media.MediaFormat.KEY_DURATION)
                            ? f.getLong(android.media.MediaFormat.KEY_DURATION) : 0;
                    return String.format(Locale.ROOT, "%.2f 秒 · MP3", durUs / 1000000.0);
                }
            }
            throw new Exception("MP3 中没有音频轨");
        } finally {
            try { ex.release(); } catch (Throwable ignored) {}
        }
    }

    /** 用 Android MediaExtractor + MediaCodec 将 MP3 解码为临时 PCM16 WAV，供车机本地 aoTuV 编码。 */
    private void decodeMp3ToWav(File mp3, File wav) throws Exception {
        android.media.MediaExtractor extractor = new android.media.MediaExtractor();
        android.media.MediaCodec codec = null;
        java.io.FileOutputStream out = null;
        boolean started = false;
        try {
            extractor.setDataSource(mp3.getAbsolutePath());
            int track = -1;
            android.media.MediaFormat fmt = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                android.media.MediaFormat f = extractor.getTrackFormat(i);
                String mime = f.getString(android.media.MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { track = i; fmt = f; break; }
            }
            if (track < 0) throw new Exception("MP3 中没有音频轨");
            extractor.selectTrack(track);
            String mime = fmt.getString(android.media.MediaFormat.KEY_MIME);
            codec = android.media.MediaCodec.createDecoderByType(mime);
            codec.configure(fmt, null, null, 0);
            codec.start();
            started = true;
            out = new java.io.FileOutputStream(wav);
            out.write(new byte[44]);
            int rate = fmt.containsKey(android.media.MediaFormat.KEY_SAMPLE_RATE)
                    ? fmt.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = fmt.containsKey(android.media.MediaFormat.KEY_CHANNEL_COUNT)
                    ? fmt.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT) : 2;
            int pcmEncoding = android.media.AudioFormat.ENCODING_PCM_16BIT;
            long total = 0;
            boolean inputDone = false, outputDone = false;
            android.media.MediaCodec.BufferInfo info = new android.media.MediaCodec.BufferInfo();
            while (!outputDone) {
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(10000);
                    if (inIdx >= 0) {
                        java.nio.ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                        int size = extractor.readSampleData(inBuf, 0);
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 10000);
                if (outIdx == android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    android.media.MediaFormat of = codec.getOutputFormat();
                    if (of.containsKey(android.media.MediaFormat.KEY_SAMPLE_RATE))
                        rate = of.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE);
                    if (of.containsKey(android.media.MediaFormat.KEY_CHANNEL_COUNT))
                        channels = of.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT);
                    if (of.containsKey(android.media.MediaFormat.KEY_PCM_ENCODING))
                        pcmEncoding = of.getInteger(android.media.MediaFormat.KEY_PCM_ENCODING);
                } else if (outIdx >= 0) {
                    java.nio.ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                    if (outBuf != null && (info.flags & android.media.MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                        outBuf.position(info.offset);
                        outBuf.limit(info.offset + info.size);
                        if (pcmEncoding == android.media.AudioFormat.ENCODING_PCM_FLOAT) {
                            java.nio.FloatBuffer fb = outBuf.order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
                            byte[] pcm = new byte[fb.remaining() * 2];
                            for (int i = 0; fb.hasRemaining(); i++) {
                                float v = Math.max(-1f, Math.min(1f, fb.get()));
                                int s = (int)(v * 32767f);
                                pcm[i * 2] = (byte)(s & 0xFF);
                                pcm[i * 2 + 1] = (byte)((s >> 8) & 0xFF);
                            }
                            out.write(pcm);
                            total += pcm.length;
                        } else if (pcmEncoding == android.media.AudioFormat.ENCODING_PCM_16BIT) {
                            byte[] pcm = new byte[info.size];
                            outBuf.get(pcm);
                            out.write(pcm);
                            total += pcm.length;
                        } else {
                            throw new Exception("不支持的 MP3 解码输出编码: " + pcmEncoding);
                        }
                        if (total > 16L * 1024 * 1024) throw new Exception("MP3 解码后音频过长（PCM 上限 16 MiB）");
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
                }
            }
            out.close();
            out = null;
            if (total <= 0) throw new Exception("MP3 解码没有产生音频数据");
            java.io.RandomAccessFile raf = new java.io.RandomAccessFile(wav, "rw");
            try {
                raf.seek(0);
                raf.write(pcm16WavHeader(rate, channels, total));
            } finally { raf.close(); }
            Log.i(TAG, "MP3 decoded on device: rate=" + rate + " ch=" + channels + " pcmBytes=" + total);
        } finally {
            try { if (out != null) out.close(); } catch (Throwable ignored) {}
            if (codec != null) {
                try { if (started) codec.stop(); } catch (Throwable ignored) {}
                try { codec.release(); } catch (Throwable ignored) {}
            }
            try { extractor.release(); } catch (Throwable ignored) {}
        }
    }

    private boolean beginSoundBatchItem(String batch, int count) {
        if (batch == null || batch.isEmpty()) return true;
        synchronized (soundBatchLock) {
            if (!batch.equals(soundUploadBatch)) {
                soundUploadBatch = batch;
                soundBatchTotal = Math.max(0, Math.min(5, count));
                soundBatchDone = 0;
                soundBatchOk = 0;
                soundBatchFailed = 0;
                soundBatchRequests = 0;
            }
            if (soundBatchRequests >= 5) return false;
            soundBatchRequests++;
            if (count > 0) soundBatchTotal = Math.min(5, count);
            return true;
        }
    }

    /** 多选上传时汇总整批转换结果；单文件上传保持原有简洁提示。 */
    private void finishSoundBatchItem(String batch, String name, boolean ok, String error) {
        boolean batchMode = batch != null && !batch.isEmpty();
        synchronized (soundBatchLock) {
            if (batchMode && batch.equals(soundUploadBatch)) {
                soundBatchDone++;
                if (ok) soundBatchOk++; else soundBatchFailed++;
                int total = Math.max(soundBatchTotal, soundBatchDone);
                StringBuilder sb = new StringBuilder();
                sb.append("批量处理 ").append(soundBatchDone).append("/").append(total)
                        .append("：成功 ").append(soundBatchOk);
                if (soundBatchFailed > 0) sb.append("，失败 ").append(soundBatchFailed);
                sb.append("。");
                if (soundBatchDone >= total) {
                    sb.append("批量转换完成，可在音效库中选择。");
                } else if (ok) {
                    sb.append("刚完成：“").append(name).append("”。");
                } else {
                    sb.append("“").append(name).append("”失败：").append(error == null ? "未知错误" : error);
                }
                uploadNotice = sb.toString();
            } else {
                uploadNotice = ok
                        ? "已添加“" + name + "”（WEM 转换完成）。在下方迎宾或闭锁的下拉列表选择即可应用。"
                        : "转换失败：" + (error == null ? "未知错误" : error);
            }
        }
        refreshSoundUiSoon();
    }

    // 仅使用随 APK 安装的本地编码器。
    private File findAndroidEncoder(String name) {
        try {
            String nativeDir = ctx.getApplicationInfo().nativeLibraryDir;
            if (nativeDir != null && !nativeDir.isEmpty()) {
                File bundled = new File(nativeDir, "lib" + name + ".so");
                if (bundled.isFile()) {
                    if (!bundled.canExecute()) bundled.setExecutable(true, false);
                    if (bundled.canExecute()) return bundled;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "find bundled encoder " + name + ": " + t);
        }
        return null;
    }

    private void registerSound(File staged, File dst, String id, String name) throws Exception {
        String nameKey = "custom_sound_name_" + id;
        String timeKey = "custom_sound_time_" + id;
        synchronized (customSounds) {
            if (sp.contains(nameKey) || sp.contains(timeKey)) throw new java.io.IOException("音效编号冲突");
            // 移动失败时不能删除同名的已有文件。
            java.nio.file.Files.move(staged.toPath(), dst.toPath());
            boolean saved = false;
            try {
                saved = sp.edit().putString(nameKey, name)
                        .putLong(timeKey, System.currentTimeMillis()).commit();
                if (!saved) throw new java.io.IOException("无法保存音效记录");
            } finally {
                if (!saved) {
                    if (!dst.delete() && dst.exists()) Log.e(TAG, "Cannot roll back WEM " + id);
                    if (!sp.edit().remove(nameKey).remove(timeKey).commit()) Log.e(TAG, "Cannot roll back sound records " + id);
                }
            }
        }
    }

    private void convertAndRegister(final String id, final String name, final File sourceFile, final String batch) {
        new Thread(() -> {
            synchronized (soundConvertLock) {
                File tmpDir = new File(ctx.getCacheDir(), "sound-enc-" + id + "-" + System.nanoTime());
                File staged = null;
                Throwable failure = null;
                try {
                    uploadNotice = "正在车机本地转换（aoTuV-6.03）：“" + name + "” …";
                    refreshSoundUiSoon();
                    if (!tmpDir.mkdirs()) throw new Exception("无法创建临时目录");
                    File aotuv = findAndroidEncoder("aotuv_enc");
                    File wav2wem = findAndroidEncoder("wav2wem");
                    if (aotuv == null || wav2wem == null) {
                        throw new Exception("安装包缺少本地音效转换器");
                    }
                    Log.i(TAG, "sound encoder paths: aotuv=" + aotuv.getAbsolutePath() + " wav2wem=" + wav2wem.getAbsolutePath());
                    File inputWav = sourceFile;
                    if (sourceFile.getName().toLowerCase(Locale.ROOT).endsWith(".mp3")) {
                        uploadNotice = "正在车机本地解码 MP3：“" + name + "” …";
                        refreshSoundUiSoon();
                        File decoded = new File(tmpDir, "decoded.wav");
                        decodeMp3ToWav(sourceFile, decoded);
                        inputWav = decoded;
                        uploadNotice = "MP3 已解码，正在车机本地转换（aoTuV-6.03）：“" + name + "” …";
                        refreshSoundUiSoon();
                    }
                    File ogg = new File(tmpDir, "voice.ogg");
                    File wem = new File(tmpDir, "voice.wem");
                    String out1 = runAndroidEncoder(new String[]{
                            aotuv.getAbsolutePath(), inputWav.getAbsolutePath(),
                            "-o", ogg.getAbsolutePath(), "-q", "0.5"}, tmpDir);
                    if (!ogg.isFile() || ogg.length() < 200) throw new Exception("aoTuV 编码失败 " + out1);
                    String out2 = runAndroidEncoder(new String[]{
                            wav2wem.getAbsolutePath(), ogg.getAbsolutePath(),
                            "-o", wem.getAbsolutePath()}, tmpDir);
                    if (!wem.isFile() || wem.length() < 200) throw new Exception("WEM 封装失败 " + out2);
                    File dst = new File(soundWemDir(), id + ".wem");
                    try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(wem))) {
                        int riff = in.readInt();
                        in.readInt(); // RIFF size
                        if (riff != 0x52494646 || in.readInt() != 0x57415645)
                            throw new java.io.IOException("WEM 文件头无效");
                    }
                    staged = File.createTempFile("q07-wem-" + id + "-", ".part", dst.getParentFile());
                    java.nio.file.Files.copy(wem.toPath(), staged.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    registerSound(staged, dst, id, name);
                } catch (Throwable t) {
                    failure = t;
                    Log.w(TAG, "sound convert failed", t);
                } finally {
                    if (staged != null) staged.delete();
                    sourceFile.delete();
                    deleteLocalTree(tmpDir);
                }
                finishSoundBatchItem(batch, name, failure == null, failure == null ? null : failure.getMessage());
            }
        }, "q07-sound-convert-" + id).start();
    }

    private void deployAndApplyCustom(final int scene, final CustomSound cs) {
        if (soundBusy) return;
        if (cs == null || cs.wemFile == null || !cs.wemFile.isFile()) {
            setSoundStatus(scene, "找不到 WEM 文件，请重新上传。");
            refreshSoundUiSoon();
            return;
        }
        soundBusy = true;
        soundBusyScene = scene;
        setSoundStatus(scene, "已选择“" + cs.name + "”，正在部署到车辆…");
        refreshSoundUiSoon();
        new Thread(() -> {
            try {
                // 应用自定义前再确认一次车辆当前值：若当前仍是原车内置音效，刷新本车“原车快照”。
                try {
                    String current = caReadLocalSp(scene == 0 ? "KEY_SP_APPLIED_GUESTS_CODE" : "KEY_SP_APPLIED_LOCK_CODE");
                    rememberOriginalIfBuiltin(scene, current);
                } catch (Throwable ignored) {}
                if (!VEHICLE_SOUND_RES_DIR.isDirectory()) throw new Exception("厂商音效目录不可访问");
                String code = (scene == 0 ? "210001-" : "210002-") + cs.id;
                File dst = new File(VEHICLE_SOUND_RES_DIR, code + ".wem");
                copyLocalFile(cs.wemFile, dst);
                dst.setReadable(true, false);
                dst.setWritable(true, false);
                soundNotice = "正在应用到" + SOUND_SCENES[scene] + "：" + cs.name + " …";
                setSoundStatus(scene, soundNotice);
                refreshSoundUiSoon();
                String err = caCallAsync("cloud_service", "single_alarm_service", "apply_single_alarm",
                        "{\"spu_code\":\"" + code + "\"}");
                if (err != null) {
                    soundBusy = false;
                    soundBusyScene = -1;
                    setSoundStatus(scene, "发送失败：" + err);
                    refreshSoundUiSoon();
                }
            } catch (Throwable t) {
                soundBusy = false;
                soundBusyScene = -1;
                setSoundStatus(scene, "应用失败：" + t.getMessage());
                refreshSoundUiSoon();
            }
        }, "q07-sound-deploy-" + cs.id).start();
    }

    private volatile String deletingSoundId;

    private static boolean knownSoundState(int scene, String value) {
        String prefix = soundScenePrefix(scene);
        return "未设置".equals(value) || (value != null && value.startsWith(prefix) && value.length() > prefix.length());
    }

    private static boolean canRemoveSound(String id, String guest, String lock) {
        return id.matches("u[a-z0-9]+") && knownSoundState(0, guest) && knownSoundState(1, lock)
                && !(soundScenePrefix(0) + id).equals(guest) && !(soundScenePrefix(1) + id).equals(lock);
    }

    private boolean deleteEnabledFor(CustomSound cs) {
        return !soundBusy && deletingSoundId == null && cs != null
                && canRemoveSound(cs.id, soundAppliedGuest, soundAppliedLock);
    }

    private static void clearSoundFiles(File folder, String id, boolean staging) throws java.io.IOException {
        File[] files = folder.listFiles();
        if (files == null) throw new java.io.IOException("无法检查音效文件");
        for (File file : files) {
            String n = file.getName();
            if (staging) {
                if (n.startsWith("q07-wem-" + id + "-") && n.endsWith(".part"))
                    java.nio.file.Files.deleteIfExists(file.toPath());
            } else if (n.startsWith("sound-enc-" + id + "-")) {
                try (java.util.stream.Stream<java.nio.file.Path> paths = java.nio.file.Files.walk(file.toPath())) {
                    java.nio.file.Path[] tree = paths.sorted(java.util.Comparator.reverseOrder()).toArray(java.nio.file.Path[]::new);
                    for (java.nio.file.Path path : tree) java.nio.file.Files.deleteIfExists(path);
                }
            } else if (n.startsWith("q07-upload-" + id + "-") || n.startsWith("sound-preview-" + id + "-")) {
                java.nio.file.Files.deleteIfExists(file.toPath());
            }
        }
    }

    private void removeSoundEntry(CustomSound cs) throws java.io.IOException {
        for (int scene = 0; scene < 2; scene++) {
            File copy = new File(VEHICLE_SOUND_RES_DIR, soundScenePrefix(scene) + cs.id + ".wem");
            java.nio.file.Files.deleteIfExists(copy.toPath());
        }
        clearSoundFiles(ctx.getCacheDir(), cs.id, false);
        clearSoundFiles(cs.wemFile.getParentFile(), cs.id, true);
        String nameKey = "custom_sound_name_" + cs.id;
        String timeKey = "custom_sound_time_" + cs.id;
        synchronized (customSounds) {
            long time = sp.getLong(timeKey, 0);
            boolean removed = false;
            try {
                if (!sp.edit().remove(nameKey).remove(timeKey).commit())
                    throw new java.io.IOException("无法清除音效记录");
                java.nio.file.Files.deleteIfExists(cs.wemFile.toPath());
                removed = true;
            } finally {
                if (!removed && !sp.edit().putString(nameKey, cs.name).putLong(timeKey, time).commit())
                    Log.w(TAG, "Cannot restore sound metadata");
            }
            customSounds.removeIf(item -> item.id.equals(cs.id));
        }
    }

    private void confirmDeleteCustom(final CustomSound cs) {
        if (!deleteEnabledFor(cs)) return;
        android.app.Activity activity = host.activity();
        if (activity == null || activity.isFinishing()) {
            host.toast("界面不在前台，请重新打开后再删除");
            return;
        }
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(activity,
                darkNow ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert)
                .setTitle("删除自定义音效")
                .setMessage("确定删除“" + cs.name + "”吗？\n\n删除后无法恢复。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (d, w) -> deleteCustomSound(cs))
                .show();
        if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawable(round(cCard, 0, 20));
        dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).setTextColor(cAccent);
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setTextColor(
                darkNow ? 0xFFFF8585 : 0xFFBF3038);
    }

    private void deleteCustomSound(final CustomSound cs) {
        if (!deleteEnabledFor(cs)) return;
        deletingSoundId = cs.id;
        if (cs.wemFile.getAbsolutePath().equals(soundPreviewPath)) stopSound();
        soundBusy = true;
        soundBusyScene = -1;
        uploadNotice = "正在删除音效…";
        refreshSoundUiSoon();
        new Thread(() -> {
            synchronized (soundConvertLock) {
                try {
                    // 删除前重新向车辆回读，杜绝刚切换为在用但界面尚未刷新时的误删。
                    String guests = caReadLocalSp("KEY_SP_APPLIED_GUESTS_CODE");
                    String lock = caReadLocalSp("KEY_SP_APPLIED_LOCK_CODE");
                    soundAppliedGuest = guests;
                    soundAppliedLock = lock;
                    if (!knownSoundState(0, guests) || !knownSoundState(1, lock)) {
                        uploadNotice = "无法确认车辆音效，请刷新后重试。";
                        return;
                    }
                    if (!canRemoveSound(cs.id, guests, lock)) {
                        uploadNotice = "该音效正在使用，无法删除。";
                        return;
                    }
                    removeSoundEntry(cs);
                    uploadNotice = "音效已删除。";
                } catch (Throwable t) {
                    uploadNotice = "删除失败：" + t.getMessage();
                    Log.w(TAG, "Sound deletion failed", t);
                } finally {
                    deletingSoundId = null;
                    soundBusy = false;
                    soundBusyScene = -1;
                    refreshSoundUiSoon();
                }
            }
        }, "q07-sound-delete-" + cs.id).start();
    }

    private String pickCarIp() {
        String best = null;
        int bestScore = 99;
        try {
            java.util.Enumeration<java.net.NetworkInterface> nis = java.net.NetworkInterface.getNetworkInterfaces();
            while (nis.hasMoreElements()) {
                java.net.NetworkInterface ni = nis.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                java.util.Enumeration<java.net.InetAddress> as = ni.getInetAddresses();
                while (as.hasMoreElements()) {
                    java.net.InetAddress a = as.nextElement();
                    if (!(a instanceof java.net.Inet4Address) || a.isLoopbackAddress() || a.isLinkLocalAddress()) continue;
                    String ip = a.getHostAddress();
                    int score = 9;
                    if (ip.startsWith("10.")) score = 0;
                    else if (ip.startsWith("192.168.")) score = 1;
                    else if (ip.startsWith("172.16.") || ip.startsWith("172.17.") || ip.startsWith("172.18.")
                            || ip.startsWith("172.19.") || ip.startsWith("172.2") || ip.startsWith("172.30.") || ip.startsWith("172.31.")) score = 5;
                    if (score < bestScore) { bestScore = score; best = ip; }
                }
            }
        } catch (Throwable ignored) {}
        return best == null ? "127.0.0.1" : best;
    }

    private String uploadPageHtml() {
        return UploadPage.html();
    }

    private static String readHttpLine(java.io.InputStream in) throws java.io.IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r' && b.size() < 16384) b.write(c);
            if (b.size() >= 16384) break;
        }
        if (c < 0 && b.size() == 0) return null;
        return new String(b.toByteArray(), "UTF-8");
    }

    /** 出错提前响应前把已声明的小请求体读掉，避免客户端看到 connection reset 而读不到错误文案。 */
    private static void drainHttpBody(java.io.InputStream in, long length) {
        if (length <= 0) return;
        byte[] skip = new byte[8192];
        long left = Math.min(length, SoundLibrary.LIMIT);
        try {
            while (left > 0) {
                int n = in.read(skip, 0, (int)Math.min(skip.length, left));
                if (n < 0) break;
                left -= n;
            }
        } catch (Throwable ignored) {}
    }

    private static void writeHttpResponse(java.io.OutputStream out, int code, String type, String body)
            throws java.io.IOException {
        byte[] bytes = body.getBytes("UTF-8");
        String reason = code == 200 ? "OK" : code == 400 ? "Bad Request" : code == 404 ? "Not Found"
                : code == 405 ? "Method Not Allowed" : code == 413 ? "Payload Too Large"
                : code == 415 ? "Unsupported Media Type" : code == 500 ? "Internal Server Error" : "Error";
        String head = "HTTP/1.1 " + code + " " + reason + "\r\n"
                + "Content-Type: " + type + "; charset=utf-8\r\n"
                + "Content-Length: " + bytes.length + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes("UTF-8"));
        out.write(bytes);
        out.flush();
    }

    private void handleUploadClient(java.net.Socket sock) {
        try (java.net.Socket s = sock) {
            s.setSoTimeout(15000);
            java.io.InputStream in = s.getInputStream();
            java.io.OutputStream out = s.getOutputStream();
            String first = readHttpLine(in);
            if (first == null) return;
            String[] req = first.split(" ");
            if (req.length < 2) return;
            String method = req[0], target = req[1];
            java.util.Map<String, String> headers = new java.util.HashMap<>();
            String h;
            while ((h = readHttpLine(in)) != null && !h.isEmpty()) {
                int colon = h.indexOf(':');
                if (colon > 0) headers.put(h.substring(0, colon).trim().toLowerCase(Locale.ROOT), h.substring(colon + 1).trim());
            }
            if ("GET".equals(method)) {
                if ("/".equals(target) || target.startsWith("/?")) writeHttpResponse(out, 200, "text/html", uploadPageHtml());
                else writeHttpResponse(out, 404, "text/plain", "Not found");
                return;
            }
            if (!"POST".equals(method) || !target.startsWith("/upload")) {
                writeHttpResponse(out, 405, "text/plain", "Method Not Allowed");
                return;
            }
            long length;
            try { length = Long.parseLong(headers.getOrDefault("content-length", "0")); }
            catch (Throwable t) { length = 0; }
            if (length <= 0) {
                writeHttpResponse(out, 400, "text/plain", "失败：缺少 Content-Length 或请求体为空");
                return;
            }
            if (length > SoundLibrary.LIMIT) {
                writeHttpResponse(out, 413, "text/plain", "失败：音频文件应小于 8 MiB");
                return;
            }
            if (length < 16) {
                drainHttpBody(in, length);
                writeHttpResponse(out, 400, "text/plain", "失败：文件过小，不是有效的 MP3 / WAV");
                return;
            }
            String rawName = "自定义音效.wav";
            String batch = "";
            int batchCount = 0;
            int queryAt = target.indexOf('?');
            if (queryAt >= 0) {
                for (String part : target.substring(queryAt + 1).split("&")) {
                    int eq = part.indexOf('=');
                    if (eq <= 0) continue;
                    String key = part.substring(0, eq);
                    String value;
                    try { value = java.net.URLDecoder.decode(part.substring(eq + 1), "UTF-8"); }
                    catch (Throwable ignored) { continue; }
                    if ("name".equals(key)) rawName = value;
                    else if ("batch".equals(key)) batch = value;
                    else if ("count".equals(key)) {
                        try { batchCount = Integer.parseInt(value); } catch (Throwable ignored) { batchCount = 0; }
                    }
                }
            }
            if (batchCount > 5 || (!batch.isEmpty() && batchCount < 1)) {
                drainHttpBody(in, length);
                writeHttpResponse(out, 400, "text/plain", "失败：一次最多上传 5 个文件");
                return;
            }
            if (batchCount < 2) batch = "";
            if (!batch.isEmpty() && !beginSoundBatchItem(batch, batchCount)) {
                drainHttpBody(in, length);
                writeHttpResponse(out, 400, "text/plain", "失败：该批次超过 5 个文件");
                return;
            }
            rawName = rawName.replace('\\', '/');
            int slash = rawName.lastIndexOf('/');
            if (slash >= 0) rawName = rawName.substring(slash + 1);
            String display = rawName.trim();
            String lowerName = display.toLowerCase(Locale.ROOT);
            boolean isMp3 = lowerName.endsWith(".mp3");
            boolean isWav = lowerName.endsWith(".wav");
            if (!isMp3 && !isWav) {
                drainHttpBody(in, length);
                writeHttpResponse(out, 415, "text/plain", "失败：仅支持 MP3 和 WAV 两种格式");
                finishSoundBatchItem(batch, display, false, "仅支持 MP3 和 WAV 两种格式");
                return;
            }
            int extDot = display.lastIndexOf('.');
            if (extDot > 0) display = display.substring(0, extDot);
            if (display.isEmpty()) display = "自定义音效";
            if (display.length() > 48) display = display.substring(0, 48);
            String id = "u" + Long.toString(System.currentTimeMillis(), 36)
                    + Integer.toHexString((display + System.nanoTime()).hashCode());
            id = id.replaceAll("[^a-z0-9]", "");
            File source = null;
            String desc;
            try {
                source = File.createTempFile("q07-upload-" + id + "-", isMp3 ? ".mp3" : ".wav", ctx.getCacheDir());
                byte[] buf = new byte[1 << 16];
                long left = length;
                try (java.io.FileOutputStream fo = new java.io.FileOutputStream(source)) {
                    while (left > 0) {
                        int n = in.read(buf, 0, (int)Math.min(buf.length, left));
                        if (n < 0) throw new java.io.IOException("上传中断");
                        fo.write(buf, 0, n);
                        left -= n;
                    }
                }
                desc = isMp3 ? probeMp3(source) : SoundLibrary.describe(source);
                convertAndRegister(id, display, source, batch);
                source = null; // 转换线程接管缓存
            } catch (Exception e) {
                finishSoundBatchItem(batch, display, false, e.getMessage());
                writeHttpResponse(out, 400, "text/plain", "上传失败：" + e.getMessage());
                return;
            } finally {
                if (source != null) source.delete();
            }
            writeHttpResponse(out, 200, "text/plain", "上传成功：" + display + "（" + desc + "）\n车机正在转换为 WEM，稍候在页面下方下拉选择。");
        } catch (Throwable t) {
            Log.w(TAG, "sound upload client: " + t);
        }
    }

    private void startUploadServer() {
        if (uploadServerRunning) return;
        uploadServerRunning = true;
        uploadAddress = "http://" + pickCarIp() + ":8787/";
        uploadNotice = "上传服务已启动（仅展开上传面板时运行），等待上传 MP3/WAV，最多 5 个…";
        new Thread(() -> {
            try {
                java.net.ServerSocket ss = new java.net.ServerSocket(8787);
                uploadServer = ss;
                while (uploadServerRunning) {
                    java.net.Socket s = ss.accept();
                    new Thread(() -> handleUploadClient(s), "q07-sound-upload").start();
                }
            } catch (Throwable t) {
                if (uploadServerRunning) {
                    uploadNotice = "上传服务启动失败：" + t.getMessage();
                    refreshSoundUiSoon();
                }
            } finally {
                uploadServerRunning = false;
                uploadServer = null;
            }
        }, "q07-sound-upload-accept").start();
    }

    private void stopUploadServer() {
        uploadServerRunning = false;
        java.net.ServerSocket ss = uploadServer;
        uploadServer = null;
        if (ss != null) try { ss.close(); } catch (Throwable ignored) {}
    }

    private void renderSceneSoundCard(LinearLayout parent, final int scene) {
        final String prefix = scene == 0 ? "210001-" : "210002-";
        String applied = scene == 0 ? soundAppliedGuest : soundAppliedLock;
        final java.util.List<CustomSound> snapshot;
        synchronized (customSounds) { snapshot = new ArrayList<>(customSounds); }
        LinearLayout card = card(SOUND_SCENES[scene]);
        TextView heading = (TextView) card.getChildAt(0);
        card.removeView(heading);
        card.setPadding(dp(16), dp(6), dp(16), dp(14));
        LinearLayout header = hrow(card);
        header.setPadding(0, 0, 0, 0);
        addWide(header, heading, 1f);
        Button restore = ghost("恢复车机设置",
                v -> restoreVehicleSound(scene));
        restore.setTextSize(13 * SCALE);
        restore.setPadding(dp(8), 0, dp(8), 0);
        restore.setBackground(new RippleDrawable(ColorStateList.valueOf(cRipple),
                round(Color.TRANSPARENT, 0, 10), null));
        restore.setContentDescription(SOUND_SCENES[scene] + "，恢复车机设置");
        LinearLayout.LayoutParams restoreLp = new LinearLayout.LayoutParams(-2, -2);
        restoreLp.gravity = Gravity.END;
        final java.util.List<String> labels = new ArrayList<>();
        labels.add("选择音效");
        for (CustomSound cs : snapshot) labels.add(cs.name);
        final android.widget.ArrayAdapter<String> adapter =
                new android.widget.ArrayAdapter<String>(ctx, android.R.layout.simple_spinner_item, labels) {
                    @Override public View getView(int position, View convertView, ViewGroup parentView) {
                        View v = super.getView(position, convertView, parentView);
                        if (v instanceof TextView) {
                            TextView t = (TextView) v;
                            t.setText(labels.get(position));
                            t.setTextColor(cText);
                            t.setTextSize(16 * SCALE);
                            t.setTypeface(Typeface.DEFAULT_BOLD);
                            t.setSingleLine(true);
                            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
                            t.setPadding(dp(10), dp(10), dp(6), dp(10));
                        }
                        return v;
                    }
                    @Override public View getDropDownView(int position, View convertView, ViewGroup parentView) {
                        View v = super.getDropDownView(position, convertView, parentView);
                        if (v instanceof TextView) {
                            TextView t = (TextView) v;
                            t.setText(labels.get(position));
                            t.setTextColor(cText);
                            t.setTextSize(16 * SCALE);
                            t.setTypeface(Typeface.DEFAULT_BOLD);
                            t.setBackgroundColor(cCard);
                            t.setPadding(dp(16), dp(14), dp(16), dp(14));
                        }
                        return v;
                    }
                };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        final android.widget.Spinner spinner = new android.widget.Spinner(ctx);
        spinner.setAdapter(adapter);
        spinner.setMinimumHeight(dp(52));
        spinner.setBackgroundTintList(ColorStateList.valueOf(cSub));
        spinner.setPopupBackgroundDrawable(round(cCard, cBorder, 16));
        int selected = 0;
        if (applied != null && applied.startsWith(prefix)) {
            String id = applied.substring(prefix.length());
            for (int i = 0; i < snapshot.size(); i++) {
                if (snapshot.get(i).id.equals(id)) { selected = i + 1; break; }
            }
        }
        spinner.setSelection(selected, false);
        spinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> p, View view, int position, long rowId) {
                if (position <= 0 || position - 1 >= snapshot.size()) return;
                CustomSound cs = snapshot.get(position - 1);
                String targetCode = prefix + cs.id;
                String current = scene == 0 ? soundAppliedGuest : soundAppliedLock;
                if (targetCode.equals(current)) return;
                deployAndApplyCustom(scene, cs);
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> p) {}
        });
        LinearLayout selector = new LinearLayout(ctx);
        selector.setBackground(round(cBg, 0, 14));
        selector.setPadding(dp(6), 0, dp(6), 0);
        selector.addView(spinner, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout controls = hrow(card);
        controls.setPadding(0, dp(4), 0, 0);
        addWide(controls, selector, 1f);
        Button refresh = ghost("刷新", v -> refreshVehicleSoundState());
        refresh.setContentDescription("刷新" + SOUND_SCENES[scene]);
        refresh.setBackground(new RippleDrawable(ColorStateList.valueOf(cRipple),
                round(darkNow ? 0x244C8DFF : 0x112563EB, 0, 12), null));
        controls.addView(refresh, new LinearLayout.LayoutParams(dp(82), dp(52)));
        card.addView(restore, restoreLp);
        String status = scene == 0 ? soundStatus0 : soundStatus1;
        if (status != null && (status.contains("失败") || status.contains("找不到"))) {
            note(card, status.contains("找不到") ? "音效文件缺失，请重新上传" : "操作失败，请刷新后重试");
        } else if (soundBusy && soundBusyScene == scene) {
            note(card, "正在应用…");
        }
        parent.addView(card);
    }

    private void renderSoundHub() {
        final LinearLayout list = soundList;
        if (list == null) return;
        soundUiRefresh = () -> renderSoundHub();
        loadCustomLibrary();
        final java.util.List<CustomSound> snapshot;
        synchronized (customSounds) { snapshot = new ArrayList<>(customSounds); }
        list.removeAllViews();

        boolean wide = pageWidth >= dp(660);
        LinearLayout scenes = new LinearLayout(ctx);
        scenes.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        list.addView(scenes, new LinearLayout.LayoutParams(-1, -2));
        renderSceneSoundCard(scenes, 0);
        renderSceneSoundCard(scenes, 1);
        if (wide) {
            for (int i = 0; i < 2; i++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
                lp.topMargin = dp(12);
                if (i == 0) lp.rightMargin = dp(12);
                scenes.getChildAt(i).setLayoutParams(lp);
            }
        }

        LinearLayout upload = card("自定义音效库");
        TextView title = (TextView) upload.getChildAt(0);
        upload.removeView(title);
        LinearLayout upHead = hrow(upload);
        upHead.setPadding(0, 0, 0, 0);
        title.setText("音效库  ·  " + snapshot.size() + " 首");
        title.setTextSize(18 * SCALE);
        addWide(upHead, title, 1f);
        Button uploadButton = mkButton(showUploadPanel ? "收起上传" : "上传音效", !showUploadPanel);
        uploadButton.setOnClickListener(v -> {
            showUploadPanel = !showUploadPanel;
            if (showUploadPanel) startUploadServer(); else stopUploadServer();
            renderSoundHub();
        });
        upHead.addView(uploadButton, new LinearLayout.LayoutParams(-2, -2));
        if (showUploadPanel) {
            note(upload, "连接同一热点后，在浏览器打开");
            upload.addView(tv(uploadAddress.isEmpty() ? "正在启动…" : uploadAddress, 16, cAccent, true));
            note(upload, "支持 MP3、WAV · 可多选，最多 5 个 · 单个文件小于 8 MiB");
        }
        if (uploadNotice != null && !uploadNotice.isEmpty()) note(upload, uploadNotice);
        LinearLayout lib = upload;
        if (snapshot.isEmpty()) {
            note(lib, "暂无音效，请先上传");
        } else {
            for (final CustomSound cs : snapshot) {
                View divider = new View(ctx);
                divider.setBackgroundColor(cBorder);
                LinearLayout.LayoutParams sep = new LinearLayout.LayoutParams(-1, dp(1));
                sep.topMargin = dp(10);
                lib.addView(divider, sep);
                TextView soundName = tv(cs.name, 16, cText, true);
                boolean compact = pageWidth < dp(380);
                if (compact) lib.addView(soundName);
                LinearLayout row = hrow(lib);
                if (compact) row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                else addWide(row, soundName, 1f);
                row.addView(ghost("试听", v -> togglePreview(cs)), new LinearLayout.LayoutParams(dp(104), -2));
                final boolean deleteEnabled = deleteEnabledFor(cs);
                Button deleteButton = ghost("删除", v -> confirmDeleteCustom(cs));
                deleteButton.setEnabled(deleteEnabled);
                deleteButton.setAlpha(deleteEnabled ? 1f : 0.85f);
                deleteButton.setTextColor(deleteEnabled ? (darkNow ? 0xFFFF8585 : 0xFFBF3038) : cSub);
                LinearLayout.LayoutParams removeLp = new LinearLayout.LayoutParams(dp(86), -2);
                removeLp.leftMargin = dp(8);
                row.addView(deleteButton, removeLp);
            }
        }
        list.addView(lib);
    }

    private void buildSoundSettings(LinearLayout page) {
        stopSound();
        soundList = new LinearLayout(ctx);
        soundList.setOrientation(LinearLayout.VERTICAL);
        page.addView(soundList, new LinearLayout.LayoutParams(-1, -2));
        renderSoundHub();
        refreshVehicleSoundState();
    }

    private void buildSettingsPage(LinearLayout page) {
        // 外观
        LinearLayout theme = card("外观");
        final String[] tKeys = {THEME_SYSTEM, THEME_DARK, THEME_LIGHT};
        final String[] tLabels = {"跟随系统", "深色", "浅色"};
        final RadioGroup tg = new RadioGroup(ctx);
        tg.setOrientation(RadioGroup.HORIZONTAL);
        for (int i = 0; i < tKeys.length; i++) {
            tg.addView(radio(tLabels[i], i, tKeys[i].equals(themeMode)));
        }
        theme.addView(tg);
        theme.addView(ghost("应用主题", v -> {
            int id = tg.getCheckedRadioButtonId();
            String key = (id >= 0 && id < tKeys.length) ? tKeys[id] : THEME_SYSTEM;
            sp.edit().putString("theme", key).apply();
            themeMode = key;
            resolveTheme();
            applyPalette();
            panel.setDark(darkNow);
            rebuildUi();
        }));

        // 屏幕
        LinearLayout scr = card("屏幕");
        note(scr, "点「在此屏打开」把这个界面投到那块屏上；「悬浮窗」= 数据面板也投一份过去。");
        DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
        Display[] displays = dm == null ? new Display[0] : dm.getDisplays();
        for (final Display d : displays) {
            boolean isDefault = d.getDisplayId() == Display.DEFAULT_DISPLAY;
            LinearLayout row = hrow(scr);
            TextView name = tv(d.getName() + "  （id " + d.getDisplayId() + "）"
                    + (isDefault ? "  [主屏]" : ""), 14, cText, false);
            addWide(row, name, 1.4f);
            Button open = mkButton("在此屏打开", false);
            open.setOnClickListener(v -> launchShellOnDisplay(d));
            addWide(row, open, 1f);
            if (!isDefault) {
                boolean auxOn = sp.getInt("aux_display", -1) == d.getDisplayId();
                Button bAux = mkButton(auxOn ? "悬浮窗 ✓" : "悬浮窗", auxOn);
                bAux.setOnClickListener(v -> {
                    boolean on = sp.getInt("aux_display", -1) != d.getDisplayId();
                    setAuxOverlay(d, on);
                    bAux.setText(on ? "悬浮窗 ✓" : "悬浮窗");
                });
                addWide(row, bAux, 1f);
            }
        }
        if (displays.length <= 1) note(scr, "当前只检测到 1 块屏。");
        pair(page, theme, scr);

        // 开机自启
        LinearLayout boot = card("开机自启");
        swBoot = new Switch(ctx);
        styleSwitch(swBoot, "开机后自动预连摄像头 / 显示面板");
        swBoot.setChecked(sp.getBoolean("boot", true));
        swBoot.setOnCheckedChangeListener((b, checked) -> sp.edit().putBoolean("boot", checked).apply());
        boot.addView(swBoot);
        note(boot, "应用已注册开机广播并会拉起常驻服务；这里控制开机后是否自动预连摄像头。");

        // 系统减负（诊断类服务开关）
        LinearLayout perf = card("系统减负");
        Switch swDiag = new Switch(ctx);
        styleSwitch(swDiag, "停用诊断类服务（edcdiagnoseserver / logcollector / data-collect-center）");
        swDiag.setChecked(sp.getBoolean("perf_stop_diag", true));
        swDiag.setOnCheckedChangeListener((b, checked) -> {
            sp.edit().putBoolean("perf_stop_diag", checked).apply();
            applyDiagServiceSetting(checked);
            toast(checked ? "已停用诊断类服务" : "已恢复诊断类服务");
        });
        perf.addView(swDiag);
        note(perf, "只停纯日志/诊断采集服务，不影响导航、语音、摄像头、HUD 等任何功能；"
                + "关闭开关即恢复原厂状态，开机后自动按开关状态应用。\n"
                + "读取电池健康度 SOH 时，若 CAN 订阅尚未配置，会短暂启动 data-collect-center 下发订阅，"
                + "拿到数据后自动停回（该开关保持开启时）。");

        // 调试（无线 ADB）
        LinearLayout dbg = card("调试（无线 ADB）");
        note(dbg, "临时开启/关闭车机的无线 ADB（连不上电脑时很实用）。\n"
                + "需要 WRITE_SECURE_SETTINGS；若显示未授予，用电脑 ADB 执行一次：\n"
                + "adb shell pm grant " + ctx.getPackageName() + " android.permission.WRITE_SECURE_SETTINGS\n"
                + "然后点「刷新状态」即可。升级/重装后可能需要重新授权。");
        tvAdbState = tv("读取中…", 13, cSub, false);
        tvAdbState.setLineSpacing(dp(3), 1f);
        tvAdbState.setPadding(0, dp(6), 0, 0);
        tvAdbState.setTypeface(Typeface.MONOSPACE);
        dbg.addView(tvAdbState);

        LinearLayout adbRow = hrow(dbg);
        addWide(adbRow, mkButton("开启无线 ADB", true), 1f);
        adbRow.getChildAt(adbRow.getChildCount() - 1).setOnClickListener(v -> wirelessAdb(true));
        addWide(adbRow, mkButton("关闭", false), 0.7f);
        adbRow.getChildAt(adbRow.getChildCount() - 1).setOnClickListener(v -> wirelessAdb(false));
        dbg.addView(ghost("刷新状态", v -> adbProbe()));

        // 保活
        LinearLayout keep = card("保活");
        note(keep, "车机会休眠、也会回收后台进程。加入电池优化白名单能显著降低被杀的几率。");
        tvKeepState = tv("读取中…", 13, cSub, false);
        tvKeepState.setPadding(0, dp(6), 0, 0);
        keep.addView(tvKeepState);
        keep.addView(ghost("加入电池优化白名单", v -> requestIgnoreBattery()));
        pair(page, boot, keep);

        // 权限入口（干净安装后方便直接跳系统授权页）
        LinearLayout perm = card("权限");
        note(perm, "首次安装建议依次授权：悬浮窗（必需）、通知监听（保活/媒体）、无障碍（保活）。");
        perm.addView(ghost("悬浮窗权限（必需）", v -> {
            try {
                ctx.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + ctx.getPackageName()))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable t) {
                toast("打不开悬浮窗设置");
            }
        }));
        perm.addView(ghost("通知监听权限", v -> {
            try {
                ctx.startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable t) {
                toast("打不开通知监听设置");
            }
        }));
        perm.addView(ghost("无障碍服务", v -> {
            try {
                ctx.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable t) {
                toast("打不开无障碍设置");
            }
        }));
        page.addView(perm);
        page.addView(tv("高级工具", 19, cText, true));
        pair(page, perf, dbg);

        // 关于
        LinearLayout about = card("关于");
        note(about, "包名  " + ctx.getPackageName()
                + "\n版本  v" + appVersionName()
                + "\n说明  数据来自厂商 SOA；侧摄像头为 H.265 RTSP，自研播放器解码。");
        page.addView(about);

        ui.post(() -> {
            adbProbe();
            updateKeepState();
        });
    }

    private void setAuxOverlay(Display d, boolean on) {
        sp.edit().putInt("aux_display", on ? d.getDisplayId() : -1).apply();
        if (on) {
            panel.showAux(d);
            toast("悬浮窗已设到 display " + d.getDisplayId());
        } else {
            panel.hideAux();
            toast("副驾屏悬浮窗已关闭");
        }
    }

    private void restoreAux() {
        int id = sp.getInt("aux_display", -1);
        if (id < 0) return;
        try {
            DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
            Display d = dm == null ? null : dm.getDisplay(id);
            if (d != null) panel.showAux(d);
        } catch (Throwable ignored) {
        }
    }

    private void toast(final String s) {
        ui.post(() -> {
            try { host.toast(s); } catch (Throwable ignored) {}
        });
    }

    // ================================================================ 无线 ADB / 保活

    private static final String P_WRITE_SECURE = "android.permission.WRITE_SECURE_SETTINGS";

    private boolean hasSecureWrite() {
        try {
            return ctx.checkSelfPermission(P_WRITE_SECURE)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private void adbProbe() {
        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            boolean perm = hasSecureWrite();
            sb.append("WRITE_SECURE_SETTINGS : ").append(perm ? "已授予 ✅" : "未授予 ❌").append('\n');
            try {
                android.content.ContentResolver cr = ctx.getContentResolver();
                sb.append("adb_enabled          : ")
                        .append(Settings.Global.getInt(cr, "adb_enabled", -1)).append('\n');
                sb.append("adb_wifi_enabled     : ")
                        .append(Settings.Global.getInt(cr, "adb_wifi_enabled", -1)).append('\n');
            } catch (Throwable t) {
                sb.append("读取设置失败: ").append(t.getClass().getSimpleName()).append('\n');
            }
            sb.append("service.adb.tcp.port : ").append(prop("service.adb.tcp.port")).append('\n');
            sb.append("本机 IP              : ").append(localIp()).append('\n');
            sb.append("连接命令             : adb connect ").append(localIp()).append(":5555");
            if (!perm) sb.append("\n\n（未授予权限 → 目前只能看状态；\n电脑 ADB 执行：pm grant " + ctx.getPackageName() + " android.permission.WRITE_SECURE_SETTINGS）");
            final String s = sb.toString();
            ui.post(() -> { if (tvAdbState != null) tvAdbState.setText(s); });
        }, "adb-status").start();
    }

    private void wirelessAdb(final boolean on) {
        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            if (!hasSecureWrite()) {
                sb.append("❌ 没有 WRITE_SECURE_SETTINGS 权限，无法开启。\n")
                        .append("用电脑 ADB 执行一次：\n")
                        .append("adb shell pm grant " + ctx.getPackageName() + " android.permission.WRITE_SECURE_SETTINGS\n")
                        .append("然后点「刷新状态」。");
                final String s = sb.toString();
                ui.post(() -> { if (tvAdbState != null) tvAdbState.setText(s); });
                return;
            }
            try {
                sysPropSet("service.adb.tcp.port", on ? "5555" : "-1");
                sb.append("service.adb.tcp.port = ").append(on ? "5555" : "-1").append("  ✅\n");
                android.content.ContentResolver cr = ctx.getContentResolver();
                Settings.Global.putInt(cr, "adb_enabled", 0);
                Thread.sleep(300);
                Settings.Global.putInt(cr, "adb_enabled", on ? 1 : 0);
                sb.append("adb_enabled = ").append(on ? 1 : 0).append("  ✅\n");
                Settings.Global.putInt(cr, "adb_wifi_enabled", on ? 1 : 0);
                sb.append("adb_wifi_enabled = ").append(on ? 1 : 0).append("  ✅\n");
                sb.append("\n").append(on ? "无线 ADB 已开启" : "无线 ADB 已关闭");
                if (on) sb.append("\nadb connect ").append(localIp()).append(":5555");
            } catch (Throwable t) {
                sb.append("失败: ").append(t).append('\n');
            }
            final String s = sb.toString();
            ui.post(() -> { if (tvAdbState != null) tvAdbState.setText(s); });
        }, "adb-set").start();
    }

    private String prop(String k) {
        try {
            Class<?> spc = Class.forName("android.os.SystemProperties");
            Object v = spc.getMethod("get", String.class, String.class).invoke(null, k, "");
            return String.valueOf(v);
        } catch (Throwable t) {
            return "?";
        }
    }

    private void sysPropSet(String k, String v) throws Exception {
        Class<?> spc = Class.forName("android.os.SystemProperties");
        spc.getMethod("set", String.class, String.class).invoke(null, k, v);
    }

    /**
     * 开机/进程重建后自动重放零功能损失的日志减负项（log.tag 不持久）：
     * 压掉厂商 Info/Debug 级刷屏日志，不改任何功能，只影响 logcat 输出。
     * 直接写系统属性（本机 SELinux=Permissive）；失败不影响任何功能。
     */
    private static volatile boolean perfTuneStarted;

    private void applyPerfTuningOnce() {
        if (perfTuneStarted) return;
        perfTuneStarted = true;
        Thread t = new Thread(() -> {
            try {
                String[][] kv = {
                        {"log.tag.SoaBridgeAPI", "S"},
                        {"log.tag.Navigation", "S"},
                        {"log.tag.BC", "S"},
                        {"log.tag.SYS", "S"},
                        {"log.tag.MXNavi", "S"},
                        {"log.tag.automotive.soa@1.0-utils-impl", "W"},
                        {"log.tag.android.hardware.automotive.soabridge@1.0-service", "W"},
                        {"log.tag.newImssdklibrary", "W"},
                        {"log.tag.CaEvs", "W"},
                        {"log.tag.DataCollectProxy", "S"},
                        {"log.tag.AdasServiceEHR-D20251121", "S"},
                        {"log.tag.SoaBridge_Basc_APAAddlObj_Client", "S"},
                        {"log.tag.SoaBridge_Basc_HZPParkInteract_Client", "S"},
                        {"log.tag.SoaBridge_Basc_HZPMpgInteract_Client", "S"},
                        {"log.tag.SoaBridge_Basc_HZPMapMng_Client", "S"},
                        {"log.tag.SoaBridge_Basc_HZPRenderRS_Client", "S"},
                        {"log.tag.SoaBridge_Basc_VehSpd_Client", "S"},
                };
                int ok = 0;
                for (String[] p : kv) {
                    try {
                        sysPropSet(p[0], p[1]);
                        ok++;
                    } catch (Throwable ignored) {
                    }
                }
                Log.i(TAG, "perf tuning reapplied " + ok + "/" + kv.length);
            } catch (Throwable e) {
                Log.w(TAG, "perf tuning failed: " + e);
            }
        }, "q07-perf-tune");
        t.setDaemon(true);
        t.start();
    }

    private static final String[] DIAG_SERVICES = {
            "edcdiagnoseserver", "logcollector", "data-collect-center"
    };

    /** 按设置里的开关停用/恢复诊断类服务。任何线程可调用。 */
    private void applyDiagServiceSetting(final boolean stop) {
        Thread t = new Thread(() -> {
            String key = stop ? "ctl.stop" : "ctl.start";
            for (String svc : DIAG_SERVICES) {
                try {
                    sysPropSet(key, svc);
                } catch (Throwable ignored) {
                }
            }
            Log.i(TAG, "diag services " + (stop ? "stop" : "start"));
        }, "q07-diag-toggle");
        t.setDaemon(true);
        t.start();
    }

    private String localIp() {
        try {
            java.util.Enumeration<java.net.NetworkInterface> nis =
                    java.net.NetworkInterface.getNetworkInterfaces();
            String fallback = "?";
            while (nis != null && nis.hasMoreElements()) {
                java.net.NetworkInterface ni = nis.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                java.util.Enumeration<java.net.InetAddress> as = ni.getInetAddresses();
                while (as.hasMoreElements()) {
                    java.net.InetAddress a = as.nextElement();
                    if (a.isLoopbackAddress() || a instanceof java.net.Inet6Address) continue;
                    String ip = a.getHostAddress();
                    if (ip == null) continue;
                    if (ip.startsWith("192.168.") || ip.startsWith("10.")) return ip;
                    fallback = ip;
                }
            }
            return fallback;
        } catch (Throwable t) {
            return "?";
        }
    }

    private void requestIgnoreBattery() {
        try {
            ctx.startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + ctx.getPackageName()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            toast("打开失败，请手动在 系统设置→电池 里设置");
        }
    }

    private void updateKeepState() {
        if (tvKeepState == null) return;
        try {
            android.os.PowerManager pm =
                    (android.os.PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            boolean ok = pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
            tvKeepState.setText("当前状态：" + (ok ? "● 已在白名单（不易被杀）" : "○ 未加入（可能被系统回收）"));
        } catch (Throwable t) {
            tvKeepState.setText("当前状态：读取失败 " + t.getClass().getSimpleName());
        }
    }

    // ================================================================ 数据循环

    private void loop() {
        while (running) {
            try {
                // 这台车闭锁是关背光，不走 Android 的 SCREEN_OFF 广播，
                // 所以直接用 sysfs 判断；闭锁释放摄像头，亮屏自动重连。
                boolean off = backlightOff();
                if (off) {
                    if (screenOn) {
                        screenOn = false;
                        onLocked();
                    }
                    Thread.sleep(500);
                    continue;
                } else if (!screenOn) {
                    screenOn = true;
                    onUnlocked();
                }
                // 只有帮我方页面/悬浮面板/副驾投屏真正显示时才轮询数据和刷新 UI；
                // 后台 HUD 只读取功率和区分外接充电所需的信号。
                boolean uiActive = dataUiActive();
                if (soa == null && (uiActive || HudTakeover.isRunning())) initSoa();
                syncSoaSubscriptions();
                boolean hudActive = HudTakeover.isRunning();
                if (uiActive || hudActive) {
                    if (soaReady) {
                        long mono = android.os.SystemClock.elapsedRealtime();
                        // 回调正常时把 SOA 轮询降为 2 秒兜底；未收到回调前保持 500ms 轮询。
                        if (!soaEventSeen || mono - soaLastPollAt >= 2000L) {
                            soaLastPollAt = mono;
                            poll(!uiActive);
                        }
                    }
                    caMaybeBind();
                    caRead();
                    if (hudActive) publishHudPower();
                    if (uiActive) {
                        camFrames = camera == null ? -1 : camera.frames();
                        ui.post(this::render);
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "loop: " + t);
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private boolean backlightOff() {
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(BL_PATH));
            String l = r.readLine();
            r.close();
            if (l == null) return false;
            l = l.trim();
            // 读不到/解析失败一律当“亮着”，避免误释放
            return !l.isEmpty() && Integer.parseInt(l) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private void onLocked() {
        Log.i(TAG, "lock (backlight off): release cameras");
        syncSoaSubscriptions();
        try { camera.hide(); } catch (Throwable ignored) {}
        try { camera.release(); } catch (Throwable ignored) {}
        finishHostUi();
    }

    private void onUnlocked() {
        Log.i(TAG, "unlock (backlight on): preconnect cameras");
        syncSoaSubscriptions();
        try {
            camera.reloadLayout();
            camera.preconnect(preconnectMask());
        } catch (Throwable ignored) {}
        if (!uiVisible && sp.getBoolean("panel", true) && panel != null) panel.show();
    }

    /** 1.1 壳才有 Host.invoke("finishUi")；1.0 壳上没有，反射失败就忽略。 */
    private void finishHostUi() {
        try {
            Class<?> api = Class.forName("com.lushu.q07shell.api.Host");
            Object v = api.getMethod("hostApi").invoke(host);
            int ver = v instanceof Number ? ((Number) v).intValue() : 0;
            if (ver >= 1) {
                api.getMethod("invoke", String.class, Object.class)
                        .invoke(host, "finishUi", null);
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------- 转向灯高频线程

    private final Object turnLock = new Object();
    private long lastOnAt, lastTurnOnAt;
    private int lastOnTurn;
    private long flashInterval = 800L;
    private int lastRawTurn = -1;
    private volatile boolean turnEventSeen;
    private volatile long turnEventAt;
    private volatile IBinder turnEventBinderRef;
    private long turnSanityAt;

    private void startTurnWorker() {
        if (turnWorker != null && turnWorker.isAlive()) return;
        turnWorker = new Thread(this::turnLoop, "q07-turn");
        turnWorker.start();
    }

    /**
     * 转向灯：优先用虚拟车车灯服务的 NTF 回调（vehicle.light.turnLiInfo，事件名即 key），
     * 回调收到过事件后把 SOA 高频轮询降为 1 秒兜底；未收到回调前保持原 40ms 轮询。
     * 数据轮询继续 500ms 跑其他属性。
     */
    private void turnLoop() {
        while (running) {
            long sleepMs = 40L;
            try {
                if (!screenOn) {
                    Thread.sleep(500);
                    continue;
                }
                boolean callbackActive = turnEventSeen;
                if (callbackActive) sleepMs = 200L;   // 回调可用时只需低频做过期/兜底检查
                long now = System.currentTimeMillis();
                boolean callbackFresh = callbackActive && now - turnEventAt < 3000L;
                boolean shouldRead = !callbackActive
                        || (!callbackFresh && now - turnSanityAt >= 1000L);
                if (soa != null && soaReady && shouldRead) {
                    turnSanityAt = now;
                    int[] a = read(ID_TURN_LI);
                    if (a != null) {
                        int raw = rawTurn(a.length > 0 && a[0] == 1,
                                a.length > 1 && a[1] == 1);
                        applyTurnRaw(raw, false);
                    }
                } else if (callbackActive) {
                    applyTurnExpiry();
                }
            } catch (Throwable ignored) {
            }
            try {
                Thread.sleep(sleepMs);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void applyTurnRaw(int raw, boolean fromEvent) {
        synchronized (turnLock) {
            long now = System.currentTimeMillis();
            if (raw != 0) {
                long gap = lastTurnOnAt > 0 ? now - lastTurnOnAt : -1;
                if (gap > 1200) {
                    // 上一次打灯已经过去一段时间：算新的一次，解除 ✕ 的"本周期不弹"
                    camera.clearDismiss();
                    lastTurn = -1;
                }
                if (gap > 200 && gap < 1200) flashInterval = gap;
                lastTurnOnAt = now;
                lastOnAt = now;
                lastOnTurn = raw;
            }
            // 闪烁去抖：灭灯后保持 0.9~2.5 秒，避免跟着双闪一开一关
            long hold = Math.max(900L, Math.min(2500L, (long) (flashInterval * 1.7)));
            turn = (now - lastOnAt < hold) ? lastOnTurn : 0;
            if (raw != lastRawTurn) {
                lastRawTurn = raw;
                Log.i(TAG, "turn raw=" + raw + " eff=" + turn
                        + " flash=" + flashInterval + (fromEvent ? " [event]" : ""));
            }
            handleTurn();
        }
    }

    private void applyTurnExpiry() {
        synchronized (turnLock) {
            long now = System.currentTimeMillis();
            long hold = Math.max(900L, Math.min(2500L, (long) (flashInterval * 1.7)));
            turn = (now - lastOnAt < hold) ? lastOnTurn : 0;
            handleTurn();
        }
    }

    private void onCaTurnEvent(String event, String msg) {
        if (!running || event == null || !CA_TURN_EVENT_KEY.equals(event)) return;
        int raw = parseTurnEvent(msg);
        if (raw < 0) return;
        turnEventAt = System.currentTimeMillis();
        if (!turnEventSeen) {
            turnEventSeen = true;
            Log.i(TAG, "CA_TURN_EVENT onEvent key=" + event + " data=" + msg);
        }
        if (!screenOn) return;
        applyTurnRaw(raw, true);
    }

    /** 左右同时点亮（双闪）不算单侧转向，避免双闪误弹左转画面。 */
    private static int rawTurn(boolean left, boolean right) {
        if (left && right) return 0;
        return left ? 1 : (right ? 2 : 0);
    }

    private static int parseTurnEvent(String msg) {
        if (msg == null) return -1;
        String s = msg.trim();
        if (s.isEmpty()) return -1;
        try {
            JSONObject o = new JSONObject(s);
            if (o.has("value")) s = o.optString("value", "").trim();
        } catch (Throwable ignored) {
        }
        if (s.startsWith("[")) {
            try {
                JSONArray a = new JSONArray(s);
                boolean left = a.length() > 0 && a.optInt(0, 0) == 1;
                boolean right = a.length() > 1 && a.optInt(1, 0) == 1;
                return rawTurn(left, right);
            } catch (Throwable ignored) {
            }
            return -1;
        }
        if ("0".equals(s) || "1".equals(s) || "2".equals(s)) {
            return Integer.parseInt(s);
        }
        return -1;
    }

    /** 向 ICaSdkService 注册虚拟车 key 事件（transaction=3，同步）。 */
    private void caRegisterTurnEvent(IBinder b) {
        if (b == null || !b.isBinderAlive()) return;
        if (turnEventBinderRef == b) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(CA_IFACE);
            data.writeString(CA_CALLER);
            data.writeString("virtual_vehicle");
            data.writeString(CA_TURN_EVENT_KEY);
            data.writeStrongBinder(caTurnEventBinder);
            if (!b.transact(3, data, reply, 0)) {
                Log.w(TAG, "CA_TURN_EVENT add transact=false");
                return;
            }
            reply.readException();
            turnEventBinderRef = b;
            turnEventSeen = false;
            Log.i(TAG, "CA_TURN_EVENT add ok key=" + CA_TURN_EVENT_KEY);
        } catch (Throwable t) {
            Log.w(TAG, "CA_TURN_EVENT add failed: " + t);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** 取消注册虚拟车 key 事件（transaction=4，同步）。 */
    private void caUnregisterTurnEvent() {
        IBinder b = turnEventBinderRef;
        turnEventBinderRef = null;
        turnEventSeen = false;
        if (b == null || !b.isBinderAlive()) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(CA_IFACE);
            data.writeString(CA_CALLER);
            data.writeString("virtual_vehicle");
            data.writeString(CA_TURN_EVENT_KEY);
            data.writeStrongBinder(caTurnEventBinder);
            b.transact(4, data, reply, 0);
            reply.readException();
            Log.i(TAG, "CA_TURN_EVENT removed key=" + CA_TURN_EVENT_KEY);
        } catch (Throwable t) {
            Log.w(TAG, "CA_TURN_EVENT remove failed: " + t);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static boolean hudSignal(int id) {
        return id == ID_BCU_OPER || id == ID_PT_LAMP || id == ID_GEAR_POSN || id == ID_ENG_THML;
    }

    private void poll(boolean hudOnly) {
        for (int id : SOA_POLL_IDS) {
            if (hudOnly && !hudSignal(id)) continue;
            int[] a = read(id);
            if (a != null) applySoaValue(id, a);
        }
    }

    private void applySoaValue(int id, int[] a) {
        long mono = android.os.SystemClock.elapsedRealtime();
        if (id == ID_GEAR_POSN && a.length >= 1) {
            gear = a[0];
            gearInvalid = a.length > 1 ? a[1] : 0;
            panelGearAt = mono;
        } else if (id == ID_VEH_SPD && a.length >= 1) {
            // 车速信号本身就是 km/h 整数（接口范围 0–460），不要再乘 0.1。
            speed = a[0];
        } else if (id == ID_POWER_SHIFT && a.length >= 1) {
            powerShift = a[0];
        } else if (id == ID_RESI_MILG && a.length >= 1) {
            range = a[0];
        } else if (id == ID_TOTAL_MILG && a.length >= 1) {
            odo = a[0];
        } else if (id == ID_BCU_OPER && a.length > 9) {
            // BCU_OPER_PRM 字段含义来自 sdkservice DriveModel/EnergyRecycleModel：
            // [0]=总压(0.1V) [1]=总电流(0.1A，偏置 10000，原始值 <10000=充电、>10000=放电)
            // [3]/[4]=剩余可用能量(0.1kWh) [9]=预计放电时间(min) [12]/[13]=最大放电功率
            packVolt = a[0] / 10f;
            // 原始 BCU[1] 偏置 10000：<10000 为充电、>10000 为放电；显示上翻转成 正=充电 / 负=放电
            bcuCurrent = (10000 - a[1]) / 10f;
            bcuPowerW = packVolt * bcuCurrent;
            panelPowerAt = mono;
            bcuRemainMin = a[9];
            if (a.length > 4) bcuEnergyX10 = a[4];
        } else if (id == ID_PT_LAMP && a.length > 25) {
            soc = a[25];
            panelSocAt = mono;
        } else if (id == ID_VCU_STS && a.length > 21) {
            vcuSts0 = a[0];
            vcuSts21 = a[21];
            charging = (vcuSts0 == 2) || (vcuSts21 == 9);
        } else if (id == ID_PDU_OPER && a.length > 15) {
            busX10 = a[8];   // [8]/[13] = 母线电压 ×0.1V（与 BCU[0] 一致）
        } else if (id == ID_ENG_THML && a.length > 8) {
            // ENG_THML[8] 为实际发动机转速；[4] 只用于目标转速。
            engineSample = new EngineSample(a[8], a[4], mono);
        } else if (id == ID_REEV_OPER) {
            for (int i = 0; i < reev.length && i < a.length; i++) reev[i] = a[i];
        }
    }

    private int lastTurn;
    private long turnOffAt;

    private void handleTurn() {
        handleHudTurn();
        if (!cameraMasterOn() || !cameraScreenOn()) {
            if (lastTurn != 0 || turnOffAt != 0) {
                lastTurn = 0;
                turnOffAt = 0;
                camera.hide();
            }
            return;
        }
        if (turn == lastTurn) {
            if (turn == 0) {
                camera.clearDismiss();
                if (turnOffAt > 0 && System.currentTimeMillis() >= turnOffAt) {
                    turnOffAt = 0;
                    camera.hide();
                }
            }
            return;
        }
        lastTurn = turn;
        if (turn == 0) {
            camera.clearDismiss();
            turnOffAt = System.currentTimeMillis() + delayMs;
        } else {
            turnOffAt = 0;
            boolean dis = camera.isDismissed();
            Log.i(TAG, "handleTurn show side=" + turn + " dismissed=" + dis);
            if (!dis) {
                camera.show(turn == 1 ? CameraOverlay.SIDE_LEFT : CameraOverlay.SIDE_RIGHT);
            }
        }
    }

    private int preconnectMask() {
        if (!cameraMasterOn()) return 0;
        if (!cameraScreenOn() && !cameraHudOn() && !hudDebugAuto && !hudDebugManual) return 0;
        if ("both".equals(preconnect)) return CameraOverlay.SIDE_LEFT | CameraOverlay.SIDE_RIGHT;
        if ("left".equals(preconnect)) return CameraOverlay.SIDE_LEFT;
        if ("right".equals(preconnect)) return CameraOverlay.SIDE_RIGHT;
        return 0;
    }

    private int[] read(int id) {
        if (soa == null) return null;
        try {
            Object p = mGet.invoke(soa, id);
            if (p == null) return null;
            return toIntArray(mVal.invoke(p));
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static int[] toIntArray(Object v) {
        if (v instanceof int[]) return (int[]) v;
        if (v instanceof Object[]) {
            Object[] a = (Object[]) v;
            int[] r = new int[a.length];
            for (int i = 0; i < a.length; i++)
                r[i] = a[i] instanceof Number ? ((Number) a[i]).intValue() : 0;
            return r;
        }
        if (v instanceof Number) return new int[]{((Number) v).intValue()};
        return null;
    }

    /**
     * 测试：用壳的 UID 直连 sdkservice 的 ICaSdkService.callServiceSync（transaction=2），
     * 读 CA SDK 的虚拟车 key。caller 参数由广播 extra 决定，用来验证服务端按 UID 还是按包名鉴权。
     */
    private void testCa(final String callerPkg, final String keysCsv) {
        new Thread(new Runnable() {
            @Override public void run() {
                final CountDownLatch latch = new CountDownLatch(1);
                final IBinder[] holder = new IBinder[1];
                ServiceConnection conn = new ServiceConnection() {
                    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                        holder[0] = binder;
                        latch.countDown();
                    }
                    @Override public void onServiceDisconnected(ComponentName name) {
                        holder[0] = null;
                    }
                };
                Intent it = new Intent("com.incall.app.start.CaSdkService");
                it.setPackage("com.incall.apps.sdkservice");
                boolean bound = ctx.bindService(it, conn, Context.BIND_AUTO_CREATE);
                boolean ok = false;
                try { ok = latch.await(6, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
                Log.i(TAG, "TEST_CA bind=" + bound + " connected=" + ok
                        + " vuid=" + android.os.Process.myUid() + " caller=" + callerPkg);
                if (holder[0] == null) return;
                String params;
                if (keysCsv != null) {
                    StringBuilder sb = new StringBuilder("{\"pkeys\":[");
                    String[] ks = keysCsv.split(",");
                    for (int i = 0; i < ks.length; i++) {
                        String k = ks[i].trim();
                        if (k.isEmpty()) continue;
                        if (sb.charAt(sb.length() - 1) != '[') sb.append(',');
                        sb.append('"').append(k).append('"');
                    }
                    sb.append("]}");
                    params = sb.toString();
                } else {
                    params = "{\"pkeys\":[]}";
                }
                Log.i(TAG, "TEST_CA params=" + params);
                Parcel data = Parcel.obtain();
                Parcel reply = Parcel.obtain();
                try {
                    data.writeInterfaceToken("com.incall.apps.sdkservice.ICaSdkService");
                    data.writeString(callerPkg);
                    data.writeString("virtual_vehicle");
                    data.writeString("vehicle_service");
                    data.writeString("getVirtualVehicle");
                    data.writeString(params);
                    boolean t = holder[0].transact(2, data, reply, 0);
                    reply.readException();
                    int present = reply.readInt();
                    if (present != 0) {
                        String type = reply.readString();
                        String json = reply.readString();
                        Log.i(TAG, "TEST_CA transact=" + t + " type=" + type + " data=" + json);
                    } else {
                        Log.w(TAG, "TEST_CA transact=" + t + " null result");
                    }
                } catch (Throwable e) {
                    Log.e(TAG, "TEST_CA failed", e);
                } finally {
                    data.recycle();
                    reply.recycle();
                    try { ctx.unbindService(conn); } catch (Throwable ignored) {}
                }
            }
        }, "q07-testca").start();
    }

    /** 连接 CA SDK 的 sdkservice：主服务（virtual_vehicle/vehicle_control）+ 2 号服务（event_module/net_setting/business_forward 等）。 */
    private void caMaybeBind() {
        long now = System.currentTimeMillis();
        if (caBinder == null && now - caLastTry >= 5000) {
            caLastTry = now;
            if (caConn == null) {
                caConn = new ServiceConnection() {
                    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                        caBinder = binder;
                        caBinding = false;
                        try {
                            binder.linkToDeath(new IBinder.DeathRecipient() {
                                @Override public void binderDied() {
                                    caBinder = null;
                                    caOk = false;
                                    if (turnEventBinderRef == binder) {
                                        turnEventBinderRef = null;
                                        turnEventSeen = false;
                                    }
                                }
                            }, 0);
                        } catch (Throwable ignored) {}
                        Log.i(TAG, "CA connected");
                        new Thread(() -> caRegisterTurnEvent(binder), "q07-ca-turn").start();
                    }
                    @Override public void onServiceDisconnected(ComponentName name) {
                        caBinder = null;
                        caOk = false;
                        caBinding = false;
                        turnEventBinderRef = null;
                        turnEventSeen = false;
                        Log.w(TAG, "CA disconnected");
                    }
                };
            }
            try {
                caBinding = ctx.bindService(new Intent(CA_ACTION).setPackage(CA_PKG),
                        caConn, Context.BIND_AUTO_CREATE);
                if (!caBinding) Log.w(TAG, "CA bind returned false");
            } catch (Throwable t) {
                caBinding = false;
                Log.w(TAG, "CA bind: " + t);
            }
        }
        if (caBinder2 == null && now - caLastTry2 >= 5000) {
            caLastTry2 = now;
            if (caConn2 == null) {
                caConn2 = new ServiceConnection() {
                    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                        caBinder2 = binder;
                        caBinding2 = false;
                        try {
                            binder.linkToDeath(new IBinder.DeathRecipient() {
                                @Override public void binderDied() {
                                    caBinder2 = null;
                                    caOk2 = false;
                                }
                            }, 0);
                        } catch (Throwable ignored) {}
                        Log.i(TAG, "CA2 connected");
                        // 首个页面构建时服务可能尚未绑定完成，连接后自动补一次音效回读。
                        ui.post(() -> refreshVehicleSoundState());
                    }
                    @Override public void onServiceDisconnected(ComponentName name) {
                        caBinder2 = null;
                        caOk2 = false;
                        caBinding2 = false;
                        Log.w(TAG, "CA2 disconnected");
                    }
                };
            }
            try {
                caBinding2 = ctx.bindService(new Intent(CA_ACTION2).setPackage(CA_PKG),
                        caConn2, Context.BIND_AUTO_CREATE);
                if (!caBinding2) Log.w(TAG, "CA2 bind returned false");
            } catch (Throwable t) {
                caBinding2 = false;
                Log.w(TAG, "CA2 bind: " + t);
            }
        }
        if (caBinder3 == null && now - caLastTry3 >= 5000) {
            caLastTry3 = now;
            if (caConn3 == null) {
                caConn3 = new ServiceConnection() {
                    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                        caBinder3 = binder;
                        caBinding3 = false;
                        try {
                            binder.linkToDeath(new IBinder.DeathRecipient() {
                                @Override public void binderDied() {
                                    caBinder3 = null;
                                    caOk3 = false;
                                }
                            }, 0);
                        } catch (Throwable ignored) {}
                        Log.i(TAG, "CA3 connected");
                    }
                    @Override public void onServiceDisconnected(ComponentName name) {
                        caBinder3 = null;
                        caOk3 = false;
                        caBinding3 = false;
                        Log.w(TAG, "CA3 disconnected");
                    }
                };
            }
            try {
                caBinding3 = ctx.bindService(new Intent(CA_ACTION3).setPackage(CA_PKG),
                        caConn3, Context.BIND_AUTO_CREATE);
                if (!caBinding3) Log.w(TAG, "CA3 bind returned false");
            } catch (Throwable t) {
                caBinding3 = false;
                Log.w(TAG, "CA3 bind: " + t);
            }
        }
    }

    /** 每 2 秒读一次电池总电流/总压。binder 同步调用很轻（本地 ~20ms）。 */
    private static float panelNumber(String value, float low, float high) {
        try {
            float n = Float.parseFloat(value);
            return n >= low && n <= high ? n : Float.NaN;
        } catch (NumberFormatException ignored) {
            return Float.NaN;
        }
    }

    private void caRead() {
        IBinder b = caBinder;
        if (b == null || !b.isBinderAlive()) return;
        long now = System.currentTimeMillis();
        if (now - caLastRead < 2000) return;
        caLastRead = now;

        // 仅为可见页面和悬浮窗已选指标取数；接口详细页只取该服务的 key。
        java.util.LinkedHashSet<String> keys = new java.util.LinkedHashSet<>();
        boolean stripActive = panel != null && (panel.isShown() || panel.isAuxShown());
        boolean base = uiVisible || stripActive || HudTakeover.isRunning();
        if (stripActive || (uiVisible && curTab == 2)) keys.add(PANEL_TEMP_KEY);
        if (base) {
            keys.add("vehicle.drive.totalCurrent");
            keys.add("vehicle.drive.totalVoltage");
        }
        List<String> detail = apiPoll;
        Set<String> detailSet = detail == null ? null : new HashSet<>(detail);
        if (detail != null) keys.addAll(detail);
        if (keys.isEmpty()) return;

        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(CA_IFACE);
            data.writeString(CA_CALLER);
            data.writeString("virtual_vehicle");
            data.writeString("vehicle_service");
            data.writeString("getVirtualVehicle");
            data.writeString(caParams(keys));
            if (!b.transact(2, data, reply, 0)) return;
            reply.readException();
            if (reply.readInt() == 0) return;   // 服务端返回 null
            reply.readString();                 // dataType
            String json = reply.readString();   // data（JSON 字符串）

            JSONObject root = new JSONObject(json);
            int code = root.optInt("code", -1);
            if (code != 0) {
                caOk = false;
                if (now - caLastLog > 10000) {
                    caLastLog = now;
                    Log.w(TAG, "CA code=" + code + " msg=" + root.optString("msg")
                            + " codeMsg=" + root.optString("codeMsg"));
                }
                return;
            }
            JSONObject d = root.optJSONObject("data");
            JSONArray arr = d == null ? null : d.optJSONArray("propertys");
            if (arr == null) return;

            float temp = Float.NaN;
            String currentValue = null, voltageValue = null;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String k = o.optString("key");
                String v = o.optString("value");
                boolean ok = o.optInt("status", 1) == 0;
                if (ok && k != null && !k.isEmpty()) {
                    if ("vehicle.drive.totalCurrent".equals(k)) currentValue = v;
                    if ("vehicle.drive.totalVoltage".equals(k)) voltageValue = v;
                    if (PANEL_TEMP_KEY.equals(k)) temp = panelNumber(v, -50, 100);
                }
                if (detailSet != null && k != null && detailSet.contains(k)) {
                    apiVals.put(k, ok ? v : "—");
                }
            }
            panelTemp = temp;
            panelCaAt = android.os.SystemClock.elapsedRealtime();
            if (!base) return;
            // 不拼接不同批次的电压、电流，也不为旧读数刷新时间戳。
            if (currentValue == null || voltageValue == null) return;
            float cur = Float.parseFloat(currentValue);
            float volt = Float.parseFloat(voltageValue);
            if (!Float.isFinite(cur) || !Float.isFinite(volt)) return;
            if (Math.abs(cur) < 0.05f) cur = 0f;
            caCurrent = cur;
            caVoltage = volt;
            panelChargeAt = android.os.SystemClock.elapsedRealtime();
            caOk = true;
            if (now - caLastLog > 10000) {
                caLastLog = now;
                Log.i(TAG, "CA totalCurrent=" + caCurrent + "A totalVoltage=" + caVoltage + "V"
                        + " keys=" + keys.size());
            }
        } catch (Throwable t) {
            caOk = false;
            if (now - caLastLog > 10000) {
                caLastLog = now;
                Log.w(TAG, "CA read: " + t);
            }
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private void initSoa() {
        try {
            File dir = new File(host.pluginDir());
            StringBuilder sb = new StringBuilder();
            File[] fs = dir.listFiles();
            if (fs != null) {
                for (File f : fs) {
                    String n = f.getName();
                    if (!n.endsWith(".dex") || n.equals("plugin.dex")) continue;
                    if (sb.length() > 0) sb.append(File.pathSeparator);
                    sb.append(f.getAbsolutePath());
                }
            }
            if (sb.length() == 0) {
                ui.post(() -> { if (tvStatus != null) tvStatus.setText("  ·  v" + appVersionName() + " · SOA 未加载"); });
                return;
            }
            dalvik.system.DexClassLoader l = new dalvik.system.DexClassLoader(
                    sb.toString(), ctx.getCodeCacheDir().getAbsolutePath(), null,
                    Q07Plugin.class.getClassLoader());
            Class<?> iface = Class.forName("android.hardware.automotive.soabridge.V1_0.ISoaBridgeNative", false, l);
            Object svc = iface.getMethod("getService").invoke(null);
            if (svc == null) return;
            Class<?> c = Class.forName("com.incall.soabridge.impl.SoaBridgeServiceManagement.SoaBridgeNativeClient", false, l);
            soa = c.getConstructor(iface).newInstance(svc);
            mGet = c.getMethod("getProperty", int.class);
            Class<?> pc = Class.forName("com.incall.soabridge.bean.SoaClientProperty", false, l);
            mVal = pc.getMethod("getPropertyValue");
            mPropId = pc.getMethod("getPropertyId");
            soaReady = mVal != null;
            if (soaReady) setupSoaListener(l);
            ui.post(() -> {
                if (tvStatus != null) {
                    tvStatus.setText("  ·  v" + appVersionName() + (soaReady ? " · SOA 就绪" : ""));
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "SOA init: " + t);
        }
    }

    /** 注册 SOA 属性变化回调（NativeClient.setListener + subscribeProperty），BTW 和现有轮询共用同一套解析。 */
    private void setupSoaListener(ClassLoader l) {
        try {
            final Class<?> listenerCls = Class.forName(
                    "com.incall.soabridge.impl.SoaBridgeServiceManagement.SoaBridgeNativeClient$PropertyHalListener",
                    false, l);
            soaHalListener = java.lang.reflect.Proxy.newProxyInstance(l, new Class<?>[]{listenerCls},
                    (proxy, method, args) -> {
                        String name = method.getName();
                        if ("onSoaBridgePropertyChange".equals(name)
                                && args != null && args.length == 1 && args[0] != null) {
                            Object arg = args[0];
                            if (arg instanceof java.util.List) {
                                for (Object o : (java.util.List<?>) arg) onSoaPropertyEvent(o);
                            } else {
                                onSoaPropertyEvent(arg);
                            }
                            return null;
                        }
                        if ("toString".equals(name)) return "q07SoaListener";
                        if ("hashCode".equals(name)) return System.identityHashCode(proxy);
                        if ("equals".equals(name)) return args != null && args.length == 1 && proxy == args[0];
                        return null;
                    });
            mSoaSetListener = soa.getClass().getMethod("setListener", listenerCls);
            mSoaSubscribe = soa.getClass().getMethod("subscribeProperty", int.class);
            mSoaUnsubscribe = soa.getClass().getMethod("unSubscribeProperty", int.class);
            mSoaSetListener.invoke(soa, soaHalListener);
            Log.i(TAG, "SOA listener installed");
        } catch (Throwable t) {
            Log.w(TAG, "SOA listener setup: " + t);
        }
    }

    private void scheduleSoaRender() {
        synchronized (soaRenderLock) {
            if (!soaRenderPending) {
                soaRenderPending = true;
                ui.postDelayed(soaRender, 40L);
            }
        }
    }

    private void onSoaPropertyEvent(Object prop) {
        if (prop == null || !screenOn) return;
        if (!dataUiActive() && !HudTakeover.isRunning()) return;
        try {
            int eventId = ((Number) mPropId.invoke(prop)).intValue();
            int id = soaReadIdForEvent(eventId);
            if (id < 0) return;
            int[] a = toIntArray(mVal.invoke(prop));
            if (a == null) return;
            boolean first = !soaEventSeen;
            soaEventSeen = true;
            applySoaValue(id, a);
            if (first) {
                Log.i(TAG, "SOA callback active id=0x" + Integer.toHexString(id));
            }
            if (HudTakeover.isRunning() && hudSignal(id)) publishHudPower();
            // 后台没有数据页/悬浮面板时不刷新 UI；HUD 功率在上面已单独更新。
            if (dataUiActive()) {
                // 节流合并：最多约每 40ms 刷新一次界面，连续高频事件不会互相推迟。
                scheduleSoaRender();
            }
        } catch (Throwable ignored) {
        }
    }

    private void teardownSoaListener() {
        ui.removeCallbacks(soaRender);
        synchronized (soaRenderLock) { soaRenderPending = false; }
        try {
            if (soa != null && mSoaSetListener != null) {
                mSoaSetListener.invoke(soa, new Object[]{null});
            }
        } catch (Throwable ignored) {
        }
        synchronized (soaSubLock) {
            java.util.Arrays.fill(soaEventSubscribed, false);
        }
        mSoaSubscribe = null;
        mSoaUnsubscribe = null;
        soaHalListener = null;
        soaEventSeen = false;
    }

    private boolean dataUiActive() {
        return uiVisible
                || (panel != null && (panel.isShown() || panel.isAuxShown()))
                || (presentation != null && presentation.isShowing());
    }

    /**
     * 按当前可见状态动态订阅 SOA 事件：
     * - 数据页/悬浮面板/副驾屏可见：订阅全部数据项；
     * - 仅 HUD 接管常驻：电池功率、电量、挡位和发动机转速；
     * - 屏幕关闭或全部关闭：全部取消订阅（转向灯走独立 CA 事件，不受影响）。
     */
    private void syncSoaSubscriptions() {
        if (!soaReady || soa == null || mSoaSubscribe == null || mSoaUnsubscribe == null) return;
        boolean full = screenOn && dataUiActive();
        boolean hud = screenOn && HudTakeover.isRunning();
        synchronized (soaSubLock) {
            boolean changedAny = false;
            int active = 0;
            for (int i = 0; i < SOA_EVENT_IDS.length; i++) {
                int id = SOA_EVENT_IDS[i];
                boolean want = full || (hud && hudSignal(soaReadIdForEvent(id)));
                if (want == soaEventSubscribed[i]) {
                    if (want) active++;
                    continue;
                }
                try {
                    if (want) mSoaSubscribe.invoke(soa, id);
                    else mSoaUnsubscribe.invoke(soa, id);
                    soaEventSubscribed[i] = want;
                    changedAny = true;
                    if (want) active++;
                } catch (Throwable t) {
                    Log.w(TAG, "SOA sub " + (want ? "add " : "del ") + "0x"
                            + Integer.toHexString(id) + ": " + t);
                }
            }
            if (changedAny) {
                Log.i(TAG, "SOA subscriptions active=" + active
                        + " full=" + full + " hud=" + hud);
            }
        }
    }

    // ================================================================ 渲染

    /** BCU 电流为正只说明能量流入电池：车辆仍在行驶时判为能量回收，驻车时才判为充电。 */
    private boolean externalCharging(long tick, int engineRpm) {
        return gearInvalid == 0 && fresh(tick, panelGearAt) && gear == 1 && engineRpm == 0
                && caOk && fresh(tick, panelChargeAt) && caCurrent > .5f && caVoltage > 0;
    }

    private float displayKw(long tick, boolean plugged) {
        if (plugged) return caVoltage * caCurrent / 1000f;
        return fresh(tick, panelPowerAt) && packVolt > 0 ? bcuPowerW / 1000f : Float.NaN;
    }

    private int displaySoc(long tick) {
        return fresh(tick, panelSocAt) && soc >= 0 && soc <= 100 ? soc : -1;
    }

    private void publishHudPower() {
        long tick = android.os.SystemClock.elapsedRealtime();
        EngineSample engine = engineSample;
        int rpm = soaReady && fresh(tick, engine.at) ? engine.actual : -1;
        boolean plugged = externalCharging(tick, rpm);
        HudTakeover.updatePower(displayKw(tick, plugged), plugged, rpm > 0, displaySoc(tick));
    }

    private String currentBcuDir() {
        if (packVolt <= 0) return "—";
        boolean isCharging = charging || (caOk && caCurrent > 0.5f);
        boolean regenMove = !isCharging && speed >= 2 && bcuCurrent > 0.2f;
        if (bcuCurrent > 0.2f) return regenMove ? "回收" : "充电";
        if (bcuCurrent < -0.2f) return "放电";
        return "静置";
    }

    private void ensureCanSohStarted() {
        if (canSohStartTried) return;
        canSohStartTried = true;
        Thread t = new Thread(() -> {
            boolean ok = CanSoh.start();
            canSohStartedAt = android.os.SystemClock.elapsedRealtime();
            Log.i(TAG, "CAN SOH start=" + ok + " err=" + CanSoh.lastError());
        }, "q07-can-soh");
        t.setDaemon(true);
        t.start();
    }

    private void updateSohDisplay(long tick) {
        if (CanSoh.isStarted() && tick - sohPollAt >= 1000) {
            sohPollAt = tick;
            sohTenths = CanSoh.sohTenths();
            if (sohTenths > 0) sohConfigAttempts = 0;
            if (sohTenths > 0 && sohTenths != lastLoggedSoh) {
                lastLoggedSoh = sohTenths;
                Log.i(TAG, "SOH=" + String.format(Locale.US, "%.1f%%", sohTenths / 10f));
            }
        }
        int v = sohTenths;
        setVal("电池健康度", v > 0 ? String.format(Locale.US, "%.1f %%", v / 10f) : "—");
    }

    /**
     * 数据页首次显示时若还没 SOH，短暂拉起 data-collect-center 让它按原厂
     * tempConfig 下发 CAN2DDS 订阅；拿到 SOH 后按“停用诊断服务”开关恢复。
     * CAN2DDS 的订阅列表会保留在 VIU 侧，所以正常情况下不会反复启动。
     */
    private void maybeEnsureSohCanConfig(long tick) {
        if (sohTenths > 0 || !CanSoh.isStarted()) return;
        if (sohConfigRunning) return;
        if (canSohStartedAt <= 0 || tick - canSohStartedAt < 4000) return;
        if (sohConfigAttempts >= 3) return;
        if (sohConfigLastAt > 0 && tick - sohConfigLastAt < 60000) return;
        sohConfigAttempts++;
        sohConfigRunning = true;
        sohConfigLastAt = tick;
        Thread t = new Thread(() -> {
            try {
                boolean wasRunning = "running".equals(prop("init.svc.data-collect-center"));
                Log.i(TAG, "SOH config start: data-collect-center wasRunning=" + wasRunning);
                if (!wasRunning) sysPropSet("ctl.start", "data-collect-center");
                boolean got = false;
                for (int i = 0; i < 75; i++) {
                    if (CanSoh.sohTenths() > 0) { got = true; break; }
                    Thread.sleep(200L);
                }
                boolean stopDiag = sp.getBoolean("perf_stop_diag", true);
                Log.i(TAG, "SOH config done: got=" + got + " stopDiag=" + stopDiag);
                if (!wasRunning && stopDiag) sysPropSet("ctl.stop", "data-collect-center");
            } catch (Throwable e) {
                Log.w(TAG, "SOH config failed: " + e);
            } finally {
                sohConfigRunning = false;
            }
        }, "q07-soh-config");
        t.setDaemon(true);
        t.start();
    }

    private void render() {
        if (tvStatus == null) return;
        tvMusic = liveVals.get("媒体");
        long sohNow = android.os.SystemClock.elapsedRealtime();
        long tick = sohNow;
        EngineSample engine = engineSample;
        boolean engineFresh = soaReady && fresh(tick, engine.at);
        int engineRpm = engineFresh ? engine.actual : -1;
        // 应用页面/副驾投屏不可见时（只留悬浮面板），跳过整页的字符串格式化和 TextView 更新，
        // 25fps 的 SOA 事件刷新只驱动 panel.update。
        boolean pageActive = screenOn && (uiVisible
                || (presentation != null && presentation.isShowing()));
        if (pageActive) {
            boolean sohPageVisible = (uiVisible && curTab == 0)
                    || (presentation != null && presentation.isShowing());
            if (sohPageVisible) ensureCanSohStarted();
            updateSohDisplay(sohNow);
            if (sohPageVisible) maybeEnsureSohCanConfig(sohNow);

            // Vehicle.drive.totalCurrent 车端实际只反映充电侧电流（DriveModel: f<0 ? |f| : 0），
            // 行驶/放电时为 0；所以这里只显示“充电功率”，不再把它当电池包功率/放电功率。
            boolean isCharging = charging || (caOk && caCurrent > 0.5f);
            String dir = isCharging ? "充电中（发电/接桩）" : "未充电";
            if (caOk && caCurrent > 0.5f) {
                float kw = caVoltage * caCurrent / 1000f;
                setVal("充电功率", String.format(Locale.US, "%.2f kW", kw));
                setVal("充电电流", String.format(Locale.US, "%.1f A", caCurrent));
            } else if (isCharging) {
                setVal("充电功率", "充电中");
                setVal("充电电流", caOk ? String.format(Locale.US, "%.1f A", caCurrent) : "—");
            } else {
                setVal("充电功率", caOk ? "未充电" : "—");
                setVal("充电电流", caOk ? "未充电" : "—");
            }

            setVal("充电状态", dir);
            setVal("电池电压", packVolt > 0 ? String.format(Locale.US, "%.1f V", packVolt) : "—");
            setVal("电池电流", packVolt > 0 ? String.format(Locale.US, "%+.1f A", bcuCurrent) : "—");
            String bcuDir = currentBcuDir();
            String bcuPowerText;
            if (packVolt <= 0) {
                bcuPowerText = "—";
            } else if (Math.abs(bcuPowerW) < 1f) {
                bcuPowerText = "0 W";
            } else if (Math.abs(bcuPowerW) >= 1000f) {
                // 带正负号：+ 充电，- 放电（与 BCU[1] 电流符号一致）
                bcuPowerText = String.format(Locale.US, "%+.2f kW", bcuPowerW / 1000f);
            } else {
                bcuPowerText = String.format(Locale.US, "%+d W", Math.round(bcuPowerW));
            }
            setVal("电池功率", bcuPowerText);
            if (flow != null) {
                flow.display(bcuDir);
            }
            setVal("充放电方向", "—".equals(bcuDir) ? "暂无数据"
                    : "回收".equals(bcuDir) ? "能量回收"
                    : "静置".equals(bcuDir) ? bcuDir : "正在" + bcuDir);
            if (bcuRemainMin < 0 || bcuRemainMin >= 8190) {
                setVal("预计放电时间", "—");
            } else {
                setVal("预计放电时间", String.format(Locale.US, "%d小时%02d分",
                        bcuRemainMin / 60, bcuRemainMin % 60));
            }
            setVal("剩余可用能量", bcuEnergyX10 >= 0
                    ? String.format(Locale.US, "%.1f kWh", bcuEnergyX10 / 10f) : "—");
            setVal("母线电压", busX10 > 0 ? String.format(Locale.US, "%.1f V", busX10 / 10f) : "—");
            setVal("电量", String.format(Locale.US, "%d %%", soc));
            setVal("剩余里程", String.format(Locale.US, "%d km", range));
            setVal("总里程", String.format(Locale.US, "%.1f km", odo * 0.1f));
            setVal("挡位", gearName(gear, gearInvalid));
            setVal("车速", String.format(Locale.US, "%.1f km/h", speed));
            setVal("电源", powerShiftName(powerShift));
            setVal("转向灯", turnName(turn));
            setVal("发动机转速", engineRpm >= 0 ? engineRpm + " rpm" : "—");
            setVal("目标转速", engineFresh ? engine.target + " rpm" : "—");
            setVal("增程器", reev[0] + " / " + reev[1] + " / " + reev[2] + " / " + reev[6]);
            setVal("媒体", musicText);
            if (apiLevel == 2 && curTab == TAB_API && uiVisible) refreshApiValues();

            if (tvCamStatus != null) {
                String s = "摄像头 " + (camFrames >= 0 ? (camFrames + " 帧") : "未启动")
                        + "  ·  预连 " + preconnect
                        + "  ·  " + (camera.activeSide() == CameraOverlay.SIDE_LEFT ? "左侧显示中"
                        : camera.activeSide() == CameraOverlay.SIDE_RIGHT ? "右侧显示中" : "隐藏");
                if (!s.contentEquals(tvCamStatus.getText())) tvCamStatus.setText(s);
            }
            if (tvPanelStatus != null) {
                boolean p = sp.getBoolean("panel", true);
                boolean e = sp.getBoolean("edit", false);
                boolean ov;
                try { ov = Settings.canDrawOverlays(ctx); } catch (Throwable t) { ov = false; }
                String s = !ov ? "未授权 · 仅显示页内预览" : !p ? "悬浮窗已关闭"
                        : e ? "可拖动悬浮窗，关闭编辑后锁定位置" : "位置已锁定 · 离开助手后显示";
                if (!s.contentEquals(tvPanelStatus.getText())) tvPanelStatus.setText(s);
            }
            if (tvStatus != null) {
                String st = "  ·  v" + appVersionName() + (soaReady ? " · SOA 就绪" : "");
                if (!st.contentEquals(tvStatus.getText())) tvStatus.setText(st);
            }
        }
        long now = System.currentTimeMillis();
        if (now - lastKeepAt > 10000L) {
            lastKeepAt = now;
            updateKeepState();
        }

        if (panel.isShown() || panel.isAuxShown() || panel.previewVisible()) {
            if (simulatePanel && !soaReady) {
                renderPanelSample();
                return;
            }
            boolean gearOk = gearInvalid == 0 && fresh(tick, panelGearAt);
            boolean plugged = externalCharging(tick, engineRpm);
            float kw = displayKw(tick, plugged);
            boolean packOk = fresh(tick, panelPowerAt) && packVolt > 0;
            boolean caFresh = fresh(tick, panelCaAt);
            panel.update(kw, packOk && bcuEnergyX10 >= 0 && bcuEnergyX10 < 1000 ? bcuEnergyX10 / 10f : Float.NaN,
                    caFresh ? panelTemp : Float.NaN, displaySoc(tick),
                    engineRpm, plugged,
                    (gearOk && gear == 2) || (camera != null && camera.activeSide() != 0));
        }
    }

    private static boolean fresh(long now, long timestamp) {
        return timestamp > 0 && now - timestamp < 5000;

    }

    private static String gearName(int g, int invalid) {
        if (invalid != 0) return "?";
        switch (g) {
            case 1: return "P";
            case 2: return "R";
            case 3: return "N";
            case 4: return "D";
            default: return String.valueOf(g);
        }
    }

    private static String powerShiftName(int p) {
        switch (p) {
            case 0: return "OFF";
            case 1: return "ACC";
            case 2: return "ON";
            case 3: return "START";
            default: return "--";
        }
    }

    private static String turnName(int t) {
        switch (t) {
            case 1: return "◀ 左";
            case 2: return "右 ▶";
            case 3: return "双闪";
            default: return "关";
        }
    }

    // ================================================================ 副驾屏 Presentation（保留）

    private void showPresentation(int displayId) {
        try {
            DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
            Display d = dm == null ? null : dm.getDisplay(displayId);
            if (d == null) {
                toast("找不到屏幕 " + displayId);
                return;
            }
            dismissPresentation();
            presentation = new android.app.Presentation(ctx, d);
            presentation.setContentView(buildBigDataView());
            presentation.show();
            presentationDisplayId = displayId;
            toast("已投到屏幕 " + displayId);
        } catch (Throwable t) {
            Log.e(TAG, "presentation", t);
            toast("投屏失败: " + t.getClass().getSimpleName());
        }
    }

    private void dismissPresentation() {
        try {
            if (presentation != null) presentation.dismiss();
        } catch (Throwable ignored) {
        }
        presentation = null;
        presentationDisplayId = -1;
    }

    private View buildBigDataView() {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.BLACK);
        box.setPadding(dp(24), dp(16), dp(24), dp(16));
        TextView a = tv("Q07", 30, Color.WHITE, true);
        TextView b = tv("0 km/h", 64, Color.WHITE, true);
        TextView c = tv("电量 --", 28, 0xFF4DA3FF, false);
        box.addView(a);
        box.addView(b);
        box.addView(c);
        final Runnable[] r = new Runnable[1];
        r[0] = () -> {
            if (b.getParent() == null) return;
            b.setText(String.format(Locale.US, "%.1f km/h", speed));
            c.setText(String.format(Locale.US, "电量 %d%%  %s", soc, gearName(gear, gearInvalid)));
            ui.postDelayed(r[0], 500);
        };
        ui.post(r[0]);
        return box;
    }
}
