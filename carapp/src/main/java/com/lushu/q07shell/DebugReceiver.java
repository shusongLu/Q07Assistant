package com.lushu.q07shell;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 开发调试入口：adb 发一条广播即可直接开页面 / 触发按钮，不用模拟点击。
 *
 * 示例：
 *   adb shell am broadcast -a com.lushu.q07shell.DEBUG --es cmd raw --ei index 0
 *   adb shell am broadcast -a com.lushu.q07shell.DEBUG --es cmd camera --es arg 3
 *   adb shell am broadcast -a com.lushu.q07shell.DEBUG --es cmd v4l2 --es arg /dev/video1cif
 *   adb shell am broadcast -a com.lushu.q07shell.DEBUG --es cmd rtsp --es arg left
 *   adb shell am broadcast -a com.lushu.q07shell.DEBUG --es cmd tab --es arg camera
 *   adb shell am broadcast -a com.lushu.q07shell.DEBUG --es cmd click --es arg dbg:open-camera-list
 *   adb shell am broadcast -a com.lushu.q07shell.DEBUG --es cmd dump
 *   adb shell am broadcast -a com.lushu.q07shell.DEBUG --es cmd back
 *
 * 所有车机页面的关键按钮都带 contentDescription="dbg:xxx" 调试点；
 * click 也可以直接按按钮文字匹配。
 */
public class DebugReceiver extends BroadcastReceiver {

    public static final String ACTION = "com.lushu.q07shell.DEBUG";
    private static final String TAG = "Q07Debug";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String cmd = str(intent, "cmd");
        if (cmd == null) cmd = str(intent, "op");
        if (cmd == null) cmd = "";
        cmd = cmd.trim().toLowerCase();
        Log.i(TAG, "cmd=" + cmd + " arg=" + str(intent, "arg")
                + " index=" + str(intent, "index") + " id=" + str(intent, "id"));
        try {
            handle(context, intent, cmd);
        } catch (Throwable t) {
            Log.e(TAG, "handle " + cmd + " failed", t);
        }
    }

    private void handle(Context ctx, Intent in, String cmd) {
        switch (cmd) {
            case "":
            case "help":
                Log.i(TAG, "commands: raw|camera|v4l2|rtsp|camera-list|open-camera-list|face-poc|tab|click|dump|back|open-main|reload");
                return;
            case "face-poc":
            case "facepoc": {
                try {
                    Intent it = new Intent();
                    it.setClassName(ctx, "com.lushu.q07shell.FacePocActivity");
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP
                            | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    it.putExtra("autostart", true);
                    String cam = str(in, "cam");
                    if (cam != null) it.putExtra("cam", cam);
                    ctx.startActivity(it);
                } catch (Throwable t) {
                    Log.w(TAG, "start face-poc: " + t);
                }
                return;
            }
            case "open-main":
                try {
                    Intent m = new Intent();
                    m.setClassName(ctx, "com.lushu.q07shell.MainActivity");
                    m.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    ctx.startActivity(m);
                } catch (Throwable t) {
                    Log.w(TAG, "open-main: " + t);
                }
                return;
            case "open-camera-list":
            case "camera-list":
                startCameraList(ctx, buildCameraExtras(ctx, in, str(in, "arg")));
                return;
            case "raw":
            case "avm-raw":
            case "camera-raw": {
                int idx = intArg(in, "index", "id", 0);
                if (idx < 0 || idx > 3) idx = 0;
                Intent i = new Intent();
                i.putExtra("raw", idx);
                startCameraList(ctx, i);
                return;
            }
            case "camera": {
                String id = str(in, "arg");
                if (id == null) id = str(in, "id");
                if (id == null) id = String.valueOf(intArg(in, "index", "id", 0));
                Intent i = new Intent();
                i.putExtra("camera", id);
                startCameraList(ctx, i);
                return;
            }
            case "v4l2": {
                String path = str(in, "arg");
                if (path == null) path = str(in, "path");
                if (path == null) return;
                Intent i = new Intent();
                i.putExtra("v4l2", path);
                startCameraList(ctx, i);
                return;
            }
            case "rtsp": {
                String side = str(in, "arg");
                if (side == null) side = str(in, "side");
                if (side == null) side = "left";
                Intent i = new Intent();
                i.putExtra("rtsp", side);
                startCameraList(ctx, i);
                return;
            }
            case "tab": {
                String arg = str(in, "arg");
                if (arg == null) arg = str(in, "name");
                String q = "dbg:tab:" + arg;
                if (MainActivity.current() == null && CameraListActivity.current() == null) {
                    try {
                        Intent m = new Intent();
                        m.setClassName(ctx, "com.lushu.q07shell.MainActivity");
                        m.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                        ctx.startActivity(m);
                        new android.os.Handler(android.os.Looper.getMainLooper())
                                .postDelayed(() -> clickQuery(q), 1200L);
                    } catch (Throwable t) {
                        Log.w(TAG, "tab launch: " + t);
                    }
                } else {
                    clickQuery(q);
                }
                return;
            }
            case "click": {
                String q = str(in, "arg");
                if (q == null) q = str(in, "text");
                if (q == null) q = str(in, "desc");
                if (q == null) return;
                clickQuery(q);
                return;
            }
            case "dump":
                dumpViews();
                return;
            case "back": {
                final Activity a = topActivity();
                if (a == null) {
                    Log.i(TAG, "back: no activity");
                    return;
                }
                a.runOnUiThread(() -> a.onBackPressed());
                return;
            }
            case "reload": {
                Activity m = MainActivity.current();
                if (m != null) {
                    m.runOnUiThread(MainActivity::reloadNow);
                } else {
                    PluginManager.get(ctx).reload();
                }
                return;
            }
            default:
                Log.w(TAG, "unknown cmd: " + cmd);
        }
    }

    /** 支持 camera-list --es arg raw0 / evs2 / dvr5 / cam3 / v4l2:/dev/video1cif / rtsp-left */
    private static Intent buildCameraExtras(Context ctx, Intent in, String arg) {
        Intent out = new Intent();
        if (in.hasExtra("raw")) out.putExtra("raw", in.getIntExtra("raw", 0));
        if (in.hasExtra("camera")) out.putExtra("camera", in.getStringExtra("camera"));
        if (in.hasExtra("v4l2")) out.putExtra("v4l2", in.getStringExtra("v4l2"));
        if (in.hasExtra("rtsp")) out.putExtra("rtsp", in.getStringExtra("rtsp"));
        if (arg != null && !arg.isEmpty()) {
            String s = arg.trim();
            String low = s.toLowerCase();
            try {
                if (low.startsWith("raw")) {
                    out.putExtra("raw", Integer.parseInt(low.substring(3)));
                } else if (low.startsWith("cam")) {
                    out.putExtra("camera", s.substring(3));
                } else if (low.startsWith("v4l2:")) {
                    out.putExtra("v4l2", s.substring(5));
                } else if (low.startsWith("rtsp")) {
                    String side = low.substring(4);
                    if (side.startsWith("-") || side.startsWith(":")) side = side.substring(1);
                    out.putExtra("rtsp", side.contains("right") ? "right" : "left");
                } else if ("left".equals(low) || "right".equals(low)) {
                    out.putExtra("rtsp", low);
                }
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private static void startCameraList(Context ctx, Intent extras) {
        try {
            Intent it = new Intent();
            it.setClassName(ctx, "com.lushu.q07shell.CameraListActivity");
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            if (extras != null) it.putExtras(extras);
            ctx.startActivity(it);
        } catch (Throwable t) {
            Log.w(TAG, "start camera list: " + t);
        }
    }

    private static Activity topActivity() {
        Activity c = CameraListActivity.current();
        if (c != null && !c.isFinishing()) return c;
        Activity m = MainActivity.current();
        if (m != null && !m.isFinishing()) return m;
        return null;
    }

    private static void clickQuery(String query) {
        final Activity a = topActivity();
        if (a == null) {
            Log.i(TAG, "click " + query + ": no activity");
            return;
        }
        a.runOnUiThread(() -> {
            View root = a.getWindow() == null ? null : a.getWindow().getDecorView();
            if (root == null) {
                Log.i(TAG, "click " + query + ": no decor view");
                return;
            }
            List<View> views = new ArrayList<>();
            collect(root, views);
            View hit = find(views, query, 0);
            if (hit == null) hit = find(views, query, 1);
            if (hit == null) hit = find(views, query, 2);
            if (hit == null) {
                Log.i(TAG, "click " + query + ": not found in " + a.getClass().getSimpleName());
                return;
            }
            boolean ok = hit.performClick();
            Log.i(TAG, "click " + query + " -> " + hit.getClass().getSimpleName()
                    + " cd=" + hit.getContentDescription() + " ok=" + ok);
        });
    }

    private static void dumpViews() {
        final Activity a = topActivity();
        if (a == null) {
            Log.i(TAG, "dump: no activity");
            return;
        }
        a.runOnUiThread(() -> {
            View root = a.getWindow() == null ? null : a.getWindow().getDecorView();
            if (root == null) return;
            List<View> views = new ArrayList<>();
            collect(root, views);
            Log.i(TAG, "---- dump " + a.getClass().getSimpleName() + " ----");
            for (View v : views) {
                if (!v.isClickable() && v.getContentDescription() == null) continue;
                CharSequence cd = v.getContentDescription();
                CharSequence tx = v instanceof TextView ? ((TextView) v).getText() : null;
                if (cd == null && (tx == null || tx.length() == 0)) continue;
                Rect r = new Rect();
                v.getGlobalVisibleRect(r);
                Log.i(TAG, "view " + v.getClass().getSimpleName()
                        + " cd=" + cd + " text=" + tx + " clickable=" + v.isClickable()
                        + " shown=" + v.isShown() + " bounds=" + r);
            }
            Log.i(TAG, "---- dump end ----");
        });
    }

    private static void collect(View v, List<View> out) {
        if (v == null) return;
        if (v.getVisibility() != View.VISIBLE && v != v.getRootView()) {
            // 跳过整个不可见子树
            if (!v.isShown()) return;
        }
        out.add(v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), out);
        }
    }

    /** mode 0=contentDescription 精确, 1=文本精确, 2=包含匹配 */
    private static View find(List<View> views, String q, int mode) {
        String dbg = q.startsWith("dbg:") ? q : "dbg:" + q;
        String dbgBtn = q.startsWith("dbg:btn:") ? q : "dbg:btn:" + q;
        for (View v : views) {
            if (!v.isShown()) continue;
            boolean clickable = v.isClickable()
                    || v instanceof Button || v instanceof CompoundButton;
            if (!clickable) continue;
            CharSequence cd = v.getContentDescription();
            String cds = cd == null ? null : cd.toString();
            String tx = v instanceof TextView && ((TextView) v).getText() != null
                    ? ((TextView) v).getText().toString() : null;
            if (mode == 0) {
                if (cds != null && (cds.equals(q) || cds.equals(dbg) || cds.equals(dbgBtn))) {
                    return v;
                }
            } else if (mode == 1) {
                if (tx != null && tx.equals(q)) return v;
            } else {
                if (cds != null && (cds.contains(q) || cds.contains(dbg))) return v;
                if (tx != null && tx.contains(q)) return v;
            }
        }
        return null;
    }

    private static int intArg(Intent in, String k1, String k2, int def) {
        if (in.hasExtra(k1)) {
            try {
                return in.getIntExtra(k1, def);
            } catch (Throwable ignored) {
                String s = str(in, k1);
                int v = trailingInt(s);
                if (v >= 0) return v;
            }
        }
        if (k2 != null && in.hasExtra(k2)) {
            try {
                return in.getIntExtra(k2, def);
            } catch (Throwable ignored) {
                String s = str(in, k2);
                int v = trailingInt(s);
                if (v >= 0) return v;
            }
        }
        String arg = str(in, "arg");
        int v = trailingInt(arg);
        return v >= 0 ? v : def;
    }

    private static int trailingInt(String s) {
        if (s == null) return -1;
        int end = s.length();
        int start = end;
        while (start > 0 && Character.isDigit(s.charAt(start - 1))) start--;
        if (start == end) return -1;
        try {
            return Integer.parseInt(s.substring(start, end));
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static String str(Intent in, String key) {
        try {
            return in.getStringExtra(key);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
