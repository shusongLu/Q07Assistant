package com.lushu.q07installer;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.SharedPreferences;
import android.content.res.AssetFileDescriptor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Vector;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class MainActivity extends Activity {
    private static final String TAG = "Q07Installer";
    private static final String CARAPP_PKG = "com.changan.acscenter";
    private static final String CARAPP_ACTIVITY =
            "com.changan.acscenter/com.lushu.q07shell.MainActivity";
    private static final int ADB_PORT = 5555;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private EditText ipInput;
    private Button installBtn;
    private ProgressBar progressBar;
    private TextView statusView;
    private TextView logView;
    private boolean busy;
    private int lastProgress = -1;
    private long lastProgressUiAt;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        appendLog("本机地址: " + localAddressText());
        SharedPreferences sp = getSharedPreferences("q07installer", MODE_PRIVATE);
        String lastIp = sp.getString("last_ip", "");
        if (!lastIp.isEmpty() && lastIp.length() <= 64) {
            ipInput.setHint("车机 IP（留空自动扫描，上次 " + lastIp + "）");
        }
    }

    private static final int INK = 0xff102f34, SUB = 0xff526c71, TEAL = 0xff007769;
    private static final int PAGE = 0xfff1f6f6, LINE = 0xffdbe8e7;

    private TextView label(String value, int size, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(size);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setLineSpacing(dp(2), 1);
        return v;
    }

    private LinearLayout group(boolean horizontal) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(horizontal ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        if (horizontal) box.setGravity(Gravity.CENTER_VERTICAL);
        return box;
    }

    private void add(LinearLayout parent, View child, int gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(gap);
        parent.addView(child, lp);
    }

    private LinearLayout card(LinearLayout root) {
        LinearLayout box = group(false);
        box.setPadding(dp(18), dp(16), dp(18), dp(16));
        box.setBackground(rounded(Color.WHITE, LINE, 1, 20));
        add(root, box, 14);
        return box;
    }

    private void step(LinearLayout parent, String number, String instruction) {
        LinearLayout row = group(true);
        TextView index = label(number, 12, TEAL, true);
        index.setBackground(rounded(0xffdef6ee, 0, 0, 12));
        index.setGravity(Gravity.CENTER);
        row.addView(index, dp(24), dp(24));
        TextView text = label(instruction, 14, INK, false);
        text.setPadding(dp(11), 0, 0, 0);
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        add(parent, row, 12);
    }

    private View buildUi() {
        getWindow().setStatusBarColor(PAGE);
        getWindow().setNavigationBarColor(0xff103938);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(PAGE);
        LinearLayout root = group(false);
        root.setFocusableInTouchMode(true);
        root.setPadding(dp(16), dp(18), dp(16), dp(28));
        android.widget.FrameLayout.LayoutParams frame = new android.widget.FrameLayout.LayoutParams(
                Math.min(dp(540), getResources().getDisplayMetrics().widthPixels), -2, Gravity.CENTER_HORIZONTAL);
        scroll.addView(root, frame);

        LinearLayout header = group(true);
        android.widget.ImageView icon = new android.widget.ImageView(this);
        icon.setImageDrawable(getApplicationInfo().loadIcon(getPackageManager()));
        header.addView(icon, dp(36), dp(36));
        TextView title = label(getString(R.string.app_name), 20, INK, true);
        title.setPadding(dp(10), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(label("v1.3", 13, SUB, false));
        add(root, header, 0);

        LinearLayout hero = group(false);
        GradientDrawable surface = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff092d39, 0xff07544f, 0xff087267});
        surface.setCornerRadius(dp(22));
        hero.setBackground(surface);
        hero.setPadding(dp(20), dp(18), dp(20), dp(17));
        hero.addView(label("Q07 车机助手", 22, Color.WHITE, true));
        hero.addView(label("内置版本 v3.14   ·   通过手机热点安装", 13, 0xffbcf3e6, false));
        android.widget.ImageView link = new android.widget.ImageView(this);
        link.setImageResource(R.drawable.install_link);
        hero.addView(link, -1, dp(84));
        statusView = label("等待开始", 14, Color.WHITE, true);
        statusView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(hero, statusView, 0);
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgress(0);
        progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xff63f8c4));
        progressBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x48ffffff));
        add(hero, progressBar, 4);
        add(root, hero, 16);

        LinearLayout setup = card(root);
        setup.addView(label("连接准备", 17, INK, true));
        step(setup, "1", "开启手机热点，让车机连接该热点。");
        step(setup, "2", "在车机上开启 ADB 网络调试，端口 5555。");
        step(setup, "3", "首次连接时，在车机屏幕上确认允许调试。");
        View line = new View(this);
        line.setBackgroundColor(LINE);
        LinearLayout.LayoutParams rule = new LinearLayout.LayoutParams(-1, dp(1));
        rule.setMargins(0, dp(16), 0, dp(14));
        setup.addView(line, rule);
        setup.addView(label("车机 IP 地址（选填）", 14, INK, true));
        ipInput = new EditText(this);
        ipInput.setSingleLine(true);
        ipInput.setHint("留空自动搜索，或输入车机 IP");
        ipInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        ipInput.setTextSize(14);
        ipInput.setTextColor(INK);
        ipInput.setHintTextColor(0xff61797d);
        ipInput.setPadding(dp(13), dp(12), dp(13), dp(12));
        ipInput.setMinHeight(dp(48));
        android.graphics.drawable.StateListDrawable field = new android.graphics.drawable.StateListDrawable();
        field.addState(new int[]{android.R.attr.state_focused}, rounded(Color.WHITE, TEAL, 2, 12));
        field.addState(new int[]{}, rounded(PAGE, LINE, 1, 12));
        ipInput.setBackground(field);
        add(setup, ipInput, 8);

        installBtn = new Button(this);
        installBtn.setText("搜索并安装车机助手");
        installBtn.setTextSize(16);
        installBtn.setTypeface(Typeface.DEFAULT_BOLD);
        installBtn.setAllCaps(false);
        installBtn.setMinHeight(dp(52));
        installBtn.setTextColor(Color.WHITE);
        installBtn.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x35ffffff), rounded(TEAL, 0, 0, 14), null));
        installBtn.setOnClickListener(v -> startInstall());
        add(setup, installBtn, 12);
        add(setup, label("安装后将自动授予所需权限并打开车机助手。", 12, SUB, false), 10);

        LinearLayout logs = card(root);
        TextView toggle = label("运行日志    ＋", 15, INK, true);
        toggle.setMinHeight(dp(44));
        toggle.setGravity(Gravity.CENTER_VERTICAL);
        logs.setPadding(dp(18), dp(4), dp(18), dp(4));
        add(logs, toggle, 0);
        LinearLayout details = group(false);
        logView = label("", 12, SUB, false);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        add(details, logView, 4);
        add(details, label("若授权提示未出现或一闪而过，请确认车机已开启网络 ADB。", 12, SUB, false), 12);
        details.setPadding(0, 0, 0, dp(12));
        add(logs, details, 0);
        details.setVisibility(View.GONE);
        toggle.setOnClickListener(v -> {
            boolean expand = details.getVisibility() != View.VISIBLE;
            details.setVisibility(expand ? View.VISIBLE : View.GONE);
            toggle.setText(expand ? "运行日志    −" : "运行日志    ＋");
        });
        return scroll;
    }

    private GradientDrawable rounded(int fill, int stroke, int strokeDp, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) g.setStroke(dp(strokeDp), stroke);
        return g;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void startInstall() {
        if (busy) return;
        busy = true;
        installBtn.setEnabled(false);
        installBtn.setAlpha(0.55f);
        progressBar.setProgress(0);
        lastProgress = -1;
        logView.setText("");
        setStatus("准备中…");
        String manual = ipInput.getText().toString().trim();
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(ipInput.getWindowToken(), 0);
        } catch (Throwable ignored) {
        }
        new Thread(() -> runInstall(manual), "q07-installer").start();
    }

    private void runInstall(String manual) {
        AdbClient client = null;
        try {
            KeyPair kp = loadKeyPair();
            client = new AdbClient(kp);
            final AtomicInteger authPrompted = new AtomicInteger(0);
            AdbClient.Listener listener = new AdbClient.Listener() {
                @Override public void onAuthRequired() {
                    authPrompted.set(1);
                    setStatus("车机要求调试授权：请在车机上点“允许”/“始终允许”…");
                    appendLog("车机弹出 ADB 授权窗口，等待车机上确认…");
                }
                @Override public void onStatus(String msg) {
                    setStatus(msg);
                }
            };

            List<String> targets;
            String directHost = null;
            int directPort = ADB_PORT;
            if (!manual.isEmpty()) {
                int colon = manual.lastIndexOf(':');
                if (colon > 0 && colon < manual.length() - 1) {
                    directHost = manual.substring(0, colon).trim();
                    try {
                        directPort = Integer.parseInt(manual.substring(colon + 1).trim());
                    } catch (Throwable e) {
                        throw new Exception("端口格式不对: " + manual);
                    }
                } else {
                    directHost = manual;
                }
                if (directHost.isEmpty() || directHost.contains(" ")) {
                    throw new Exception("IP 格式不对: " + manual);
                }
                targets = Collections.singletonList(directHost + ":" + directPort);
                appendLog("使用手动地址: " + directHost + ":" + directPort);
            } else {
                targets = findTargets(client, listener);
            }
            if (targets.isEmpty()) {
                throw new Exception("没找到开启 5555 端口的车机，请确认车机已连上手机热点并开启 ADB 网络调试");
            }
            appendLog("发现候选 ADB 地址: " + targets);

            boolean connected = false;
            String connectedHost = null;
            int connectedPort = ADB_PORT;
            for (String t : targets) {
                String host = t;
                int port = ADB_PORT;
                int colon = t.lastIndexOf(':');
                if (colon > 0) {
                    host = t.substring(0, colon);
                    try { port = Integer.parseInt(t.substring(colon + 1)); } catch (Throwable ignored) {}
                }
                setStatus("正在连接 " + host + ":" + port + " …");
                if (client.connect(host, port, 2500, 45000, listener)) {
                    connected = true;
                    connectedHost = host;
                    connectedPort = port;
                    break;
                }
                appendLog("连接 " + host + ":" + port + " 失败: " + client.lastError());
                if (authPrompted.get() == 1) {
                    throw new Exception(client.lastError().isEmpty()
                            ? "等待车机授权超时，请在车机上点“允许”后重试" : client.lastError());
                }
            }
            if (!connected) {
                throw new Exception("没有连上车机 ADB：" + client.lastError());
            }
            String banner = client.deviceInfo();
            String model = "";
            int mi = banner.indexOf("ro.product.model=");
            if (mi >= 0) {
                int end = banner.indexOf(';', mi);
                model = end > mi ? banner.substring(mi + 17, end) : banner.substring(mi + 17);
            }
            appendLog("ADB 已连接 " + connectedHost + ":" + connectedPort
                    + (model.isEmpty() ? "" : " (" + model + ")"));
            getSharedPreferences("q07installer", MODE_PRIVATE).edit()
                    .putString("last_ip", connectedHost).apply();

            long total = -1;
            try (AssetFileDescriptor afd = getAssets().openFd("carapp.apk")) {
                total = afd.getLength();
            } catch (Throwable ignored) {
            }
            if (total > 0) {
                appendLog(String.format("开始推送 carapp.apk (%.1f MB)…", total / 1048576f));
            } else {
                appendLog("开始推送 carapp.apk…");
            }
            final long totalBytes = total;
            try (InputStream is = getAssets().open("carapp.apk")) {
                client.syncSend("/data/local/tmp/q07_carapp.apk", is, totalBytes, (sent, all) -> {
                    if (all <= 0) return;
                    int pct = 5 + (int) Math.min(68, sent * 68 / all);
                    reportPushProgress(pct, sent, all);
                });
            }
            setStatus("推送完成，正在安装 carapp…");
            appendLog("推送完成，执行 pm install -r …");
            String out = client.exec("pm install -r /data/local/tmp/q07_carapp.apk", 120000).trim();
            appendLog("pm install: " + (out.isEmpty() ? "(无输出)" : out));
            if (!out.contains("Success")) {
                throw new Exception("安装失败: " + out);
            }
            String ver = client.exec("dumpsys package " + CARAPP_PKG
                    + " | grep -E 'versionName|versionCode|lastUpdateTime' | head -3", 15000).trim();
            if (!ver.isEmpty()) appendLog("车机已装版本: " + ver.replace('\n', ' '));
            setProgress(82, "正在授予权限（悬浮窗 / WRITE_SECURE_SETTINGS）…");
            try {
                long nhTotal = -1;
                try (AssetFileDescriptor afd = getAssets().openFd("nethelper.apk")) {
                    nhTotal = afd.getLength();
                } catch (Throwable ignored) {
                }
                try (InputStream nh = getAssets().open("nethelper.apk")) {
                    client.syncSend("/data/local/tmp/q07_nethelper.apk", nh, nhTotal, (sent, all) -> {});
                }
                appendLog("Installing HUD bridge helper nethelper.apk ...");
                String nhOut = client.exec("pm install -r /data/local/tmp/q07_nethelper.apk", 60000).trim();
                appendLog("pm install nethelper: " + (nhOut.isEmpty() ? "(no output)" : nhOut));
                safeExec(client, "rm -f /data/local/tmp/q07_nethelper.apk");
                if (!nhOut.contains("Success")) {
                    appendLog("WARN: nethelper install failed; HUD composite display will not work");
                }
            } catch (Throwable t) {
                appendLog("WARN: nethelper install error: " + t.getMessage());
            }
            safeExec(client, "pm grant " + CARAPP_PKG + " android.permission.WRITE_SECURE_SETTINGS");
            safeExec(client, "appops set " + CARAPP_PKG + " SYSTEM_ALERT_WINDOW allow");
            // 通知监听最好也顺手打开；老系统不支持该命令就忽略
            safeExec(client, "cmd notification allow_listener "
                    + CARAPP_PKG + "/com.lushu.q07shell.NotificationRelay", true);
            safeExec(client, "rm -f /data/local/tmp/q07_carapp.apk");
            setProgress(93, "正在启动 carapp…");
            String start = client.exec("am start -n " + CARAPP_ACTIVITY, 30000).trim();
            if (!start.isEmpty()) appendLog("am start: " + start.replace('\n', ' '));
            setProgress(100, "安装完成！已自动打开 carapp");
            appendLog("全部完成。若悬浮窗/通知监听未生效，可在 carapp 的“设置/悬浮窗”页按提示授权。");
            finishUi(true, null);
        } catch (Throwable t) {
            String msg = t.getMessage();
            if (msg == null || msg.isEmpty()) msg = t.toString();
            appendLog("失败: " + msg);
            setStatus("失败：" + msg);
            finishUi(false, msg);
        } finally {
            if (client != null) client.close();
            busy = false;
            ui.post(() -> {
                installBtn.setEnabled(true);
                installBtn.setAlpha(1f);
            });
        }
    }

    private void safeExec(AdbClient client, String command) {
        safeExec(client, command, false);
    }

    private void safeExec(AdbClient client, String command, boolean quietFailure) {
        try {
            String out = client.exec(command, 30000).trim();
            if (!out.isEmpty()) appendLog("$ " + command + "\n  " + out.replace('\n', ' '));
        } catch (Throwable t) {
            if (!quietFailure) appendLog("$ " + command + " 失败: " + t.getMessage());
        }
    }

    private KeyPair loadKeyPair() throws Exception {
        SharedPreferences sp = getSharedPreferences("q07installer", MODE_PRIVATE);
        String priv = sp.getString("adb_priv", null);
        String pub = sp.getString("adb_pub", null);
        if (priv != null && pub != null) {
            try {
                return AdbClient.decodeKeyPair(priv, pub);
            } catch (Throwable ignored) {
            }
        }
        KeyPair kp = AdbClient.generateKeyPair();
        sp.edit()
                .putString("adb_priv", AdbClient.encodePrivate(kp.getPrivate()))
                .putString("adb_pub", AdbClient.encodePublic(kp.getPublic()))
                .apply();
        return kp;
    }

    private List<String> findTargets(AdbClient client, AdbClient.Listener listener) {
        Set<String> localIps = new LinkedHashSet<>();
        Set<String> subnets = new LinkedHashSet<>();
        List<String> priority = new ArrayList<>();
        SharedPreferences sp = getSharedPreferences("q07installer", MODE_PRIVATE);
        String lastIp = sp.getString("last_ip", "");
        if (!lastIp.isEmpty()) priority.add(lastIp);
        priority.addAll(readArpIps());

        try {
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            while (nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                if (ni == null || !ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName() == null ? "" : ni.getName().toLowerCase();
                boolean cellular = name.startsWith("rmnet") || name.startsWith("ccmni")
                        || name.startsWith("pdp") || name.startsWith("wwan")
                        || name.startsWith("ppp") || name.startsWith("tun");
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (!(a instanceof Inet4Address)) continue;
                    if (a.isLoopbackAddress() || !a.isSiteLocalAddress()) continue;
                    String ip = a.getHostAddress();
                    localIps.add(ip);
                    if (!cellular) {
                        int dot = ip.lastIndexOf('.');
                        if (dot > 0) subnets.add(ip.substring(0, dot));
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        // 常见安卓热点网段兜底（即使系统不暴露热点网卡也可以扫到）
        subnets.add("192.168.43");
        subnets.add("192.168.137");
        subnets.add("192.168.0");
        subnets.add("192.168.1");

        // 先快速探测 ARP/上次 IP
        List<String> open = new ArrayList<>();
        for (String ip : priority) {
            if (localIps.contains(ip)) continue;
            if (!isPrivateIpv4(ip)) continue;
            if (portOpen(ip, ADB_PORT, 400)) {
                appendLog("发现开放 5555 的地址: " + ip);
                open.add(ip);
            }
        }
        if (!open.isEmpty()) return open;

        appendLog("扫描网段: " + subnets);
        setStatus("正在扫描局域网，请稍候…");
        List<String> ips = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String prefix : subnets) {
            for (int i = 1; i <= 254; i++) {
                String ip = prefix + "." + i;
                if (localIps.contains(ip) || !seen.add(ip)) continue;
                ips.add(ip);
            }
        }
        ExecutorService pool = Executors.newFixedThreadPool(64);
        Vector<String> found = new Vector<>();
        AtomicInteger done = new AtomicInteger();
        AtomicInteger lastShown = new AtomicInteger(-1);
        for (String ip : ips) {
            pool.execute(() -> {
                if (!found.isEmpty()) return;
                if (portOpen(ip, ADB_PORT, 260)) {
                    found.add(ip);
                    appendLog("发现开放 5555 的地址: " + ip);
                }
                int d = done.incrementAndGet();
                int pct = d * 100 / Math.max(1, ips.size());
                if (pct / 5 != lastShown.get()) {
                    lastShown.set(pct / 5);
                    setStatus("正在扫描局域网 " + pct + "% …");
                }
            });
        }
        pool.shutdown();
        try {
            pool.awaitTermination(30, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
        pool.shutdownNow();
        return found;
    }

    private List<String> readArpIps() {
        List<String> list = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new FileReader("/proc/net/arp"))) {
            String line;
            br.readLine(); // header
            while ((line = br.readLine()) != null) {
                String[] p = line.trim().split("\\s+");
                if (p.length >= 4 && !"0x0".equalsIgnoreCase(p[3])) {
                    if (isPrivateIpv4(p[0])) list.add(p[0]);
                }
            }
        } catch (Throwable ignored) {
        }
        return list;
    }

    private static boolean isPrivateIpv4(String ip) {
        if (ip == null) return false;
        String[] p = ip.split("\\.");
        if (p.length != 4) return false;
        try {
            int a = Integer.parseInt(p[0]);
            int b = Integer.parseInt(p[1]);
            return a == 10 || (a == 192 && b == 168) || (a == 172 && b >= 16 && b <= 31);
        } catch (Throwable e) {
            return false;
        }
    }

    private static boolean portOpen(String ip, int port, int timeoutMs) {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(ip, port), timeoutMs);
            return true;
        } catch (Throwable ignored) {
            return false;
        } finally {
            try { s.close(); } catch (Throwable ignored) {}
        }
    }

    private String localAddressText() {
        StringBuilder sb = new StringBuilder();
        try {
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            while (nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                if (ni == null || !ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        if (sb.length() > 0) sb.append("  ");
                        sb.append(ni.getName()).append("=").append(a.getHostAddress());
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return sb.length() == 0 ? "(未检测到局域网地址)" : sb.toString();
    }

    private void reportPushProgress(int pct, long sent, long total) {
        long now = System.currentTimeMillis();
        if (pct == lastProgress && now - lastProgressUiAt < 150) return;
        lastProgress = pct;
        lastProgressUiAt = now;
        int pushPct = total > 0 ? (int) Math.min(100, sent * 100 / total) : 0;
        final String msg = String.format("正在推送 carapp.apk  %.1f / %.1f MB（%d%%）",
                sent / 1048576f, total / 1048576f, pushPct);
        setStatus(msg);
        ui.post(() -> progressBar.setProgress(pct));
    }

    private void setStatus(String s) {
        ui.post(() -> statusView.setText(s));
    }

    private void setProgress(int pct, String status) {
        lastProgress = pct;
        ui.post(() -> {
            progressBar.setProgress(pct);
            statusView.setText(status);
        });
    }

    private void finishUi(boolean ok, String msg) {
        // 已在各自线程里更新完成状态，这里只保留按钮恢复
    }

    private void appendLog(String line) {
        ui.post(() -> {
            if (logView == null) return;
            String old = logView.getText() == null ? "" : logView.getText().toString();
            if (old.length() > 12000) old = old.substring(old.length() - 8000);
            logView.setText(old + (old.isEmpty() ? "" : "\n") + line);
        });
    }
}
