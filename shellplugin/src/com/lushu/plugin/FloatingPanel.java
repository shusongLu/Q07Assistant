package com.lushu.plugin;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

public class FloatingPanel {

    private static final String TAG = "Q07Plugin";

    /** carapp 的默认布局（2560×1600 屏）。 */
    public static final int DEF_X = 470, DEF_Y = 170;
    static final int DEFAULT_ALPHA = 97;

    private final Context ctx;
    private final SharedPreferences sp;
    private WindowManager wm;

    private EnergyStrip root;
    private WindowManager.LayoutParams lp;
    private boolean added;
    private boolean editMode;
    private float alpha;

    private EnergyStrip auxRoot;
    private WindowManager auxWm;

    private int panelX, panelY;
    private volatile StripOptions options;
    private final float[] data = new float[StripOptions.Item.values().length];


    boolean needs(StripOptions.Item item) {
        return options.enabled(item);
    }

    public FloatingPanel(Context ctx, SharedPreferences sp) {
        this.ctx = ctx;
        this.sp = sp;
        this.wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        reloadLayout();
    }

    public void reloadLayout() {
        options = new StripOptions(sp);
        panelX = sp.getInt("panelX", DEF_X);
        panelY = sp.getInt("panelY", DEF_Y);
        alpha = sp.getInt("alpha", DEFAULT_ALPHA) / 100f;
    }

    public void refreshStyle() {
        options = new StripOptions(sp);
        if (root != null) root.style(options, alpha, editMode);
        if (auxRoot != null) auxRoot.style(options, alpha, false);
    }

    public void setEditMode(boolean on) {
        editMode = on;
        if (!added) return;
        try {
            wm.removeView(root);
        } catch (Throwable ignored) {
        }
        added = false;
        root = null;
        show();
    }

    public void setAlpha(float a) {
        alpha = a;
        refreshStyle();
    }

    public void show() {
        if (added) return;
        try {
            root = new EnergyStrip(ctx);
            refreshStyle();
            lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | (editMode ? 0 : WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.LEFT;
            lp.x = panelX;
            lp.y = panelY;
            if (editMode) {
                root.setOnTouchListener(new View.OnTouchListener() {
                    float lastX, lastY;

                    @Override
                    public boolean onTouch(View v, MotionEvent e) {
                        switch (e.getActionMasked()) {
                            case MotionEvent.ACTION_DOWN:
                                lastX = e.getRawX();
                                lastY = e.getRawY();
                                return true;
                            case MotionEvent.ACTION_MOVE:
                                if (lp == null) return true;
                                lp.x += (int) (e.getRawX() - lastX);
                                lp.y += (int) (e.getRawY() - lastY);
                                lastX = e.getRawX();
                                lastY = e.getRawY();
                                if (lp.x < 0) lp.x = 0;
                                if (lp.y < 0) lp.y = 0;
                                try { wm.updateViewLayout(root, lp); } catch (Throwable ignored) {}
                                return true;
                            case MotionEvent.ACTION_UP:
                                if (lp != null) {
                                    android.graphics.Rect bounds = wm.getCurrentWindowMetrics().getBounds();
                                    int maxX = Math.max(0, bounds.width() - root.getWidth());
                                    int maxY = Math.max(0, bounds.height() - root.getHeight());
                                    if (lp.x < 24) lp.x = 0;
                                    if (lp.y < 24) lp.y = 0;
                                    if (lp.x > maxX - 24) lp.x = maxX;
                                    if (lp.y > maxY - 24) lp.y = maxY;
                                    wm.updateViewLayout(root, lp);
                                    panelX = lp.x;
                                    panelY = lp.y;
                                    sp.edit().putInt("panelX", panelX).putInt("panelY", panelY).apply();
                                }
                                return true;
                        }
                        return false;
                    }
                });
            }
            wm.addView(root, lp);
            added = true;
            Log.i(TAG, "panel shown at " + panelX + "," + panelY
                    + (editMode ? " (edit)" : ""));
        } catch (Throwable t) {
            Log.e(TAG, "panel show", t);
        }
    }

    public void hide() {
        try {
            if (added && root != null) wm.removeView(root);
        } catch (Throwable ignored) {
        }
        added = false;
        root = null;
    }

    /** 副驾屏再投一份（carapp 同款）。 */
    public void showAux(Display d) {
        hideAux();
        try {
            Context dc = ctx.createDisplayContext(d);
            auxWm = (WindowManager) dc.getSystemService(Context.WINDOW_SERVICE);
            auxRoot = new EnergyStrip(dc);
            refreshStyle();
            WindowManager.LayoutParams alp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            alp.gravity = Gravity.TOP | Gravity.LEFT;
            alp.x = panelX;
            alp.y = panelY;
            auxWm.addView(auxRoot, alp);
            Log.i(TAG, "aux panel shown on display " + d.getDisplayId());
        } catch (Throwable t) {
            Log.e(TAG, "aux panel 失败（该屏可能是私有的）: " + t);
            auxRoot = null;
        }
    }

    public void hideAux() {
        try {
            if (auxWm != null && auxRoot != null) auxWm.removeView(auxRoot);
        } catch (Throwable ignored) {
        }
        auxRoot = null;
        auxWm = null;
    }

    void extras(float energy, float temperature, float voltage, float current, float use) {
        data[StripOptions.Item.ENERGY.ordinal()] = energy;
        data[StripOptions.Item.TEMP.ordinal()] = temperature;
        data[StripOptions.Item.VOLT.ordinal()] = voltage;
        data[StripOptions.Item.CURRENT.ordinal()] = current;
        data[StripOptions.Item.USE.ordinal()] = use;
    }

    public void update(float kw, int soc, int range, int rpm, boolean charging, boolean parked, boolean blocked) {
        data[StripOptions.Item.POWER.ordinal()] = kw;
        data[StripOptions.Item.SOC.ordinal()] = soc >= 0 && soc <= 100 ? soc : Float.NaN;
        data[StripOptions.Item.RANGE.ordinal()] = range >= 0 && range <= 9999 ? range : Float.NaN;
        data[StripOptions.Item.ENGINE.ordinal()] = rpm >= 0 && rpm <= 9999 ? rpm : Float.NaN;
        if (root != null) {
            root.setVisibility(blocked && !editMode ? View.INVISIBLE : View.VISIBLE);
            root.update(data, charging, parked);
        }
        if (auxRoot != null) auxRoot.update(data, charging, parked);
    }

    public boolean isShown() { return added; }

    public boolean isAuxShown() { return auxRoot != null; }

    public void release() {
        hide();
        hideAux();
    }
}
