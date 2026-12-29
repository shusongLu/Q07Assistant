package com.lushu.plugin;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/** HUD 753×254 画面元素位置编辑器：拖动仪表与角标，轻点功率仪表切换样式。 */
final class HudLayoutEditor extends View {
    private static final int HIT_SLOP = 14;

    interface PowerTapListener {
        void onPowerTap();
    }

    private int powerX, powerY, badgeX, badgeY;
    private int dragMode; // 1=power, 2=badge
    private float dragOffX, dragOffY;
    private float downX, downY;
    private boolean dragMoved;
    private final int touchSlop;
    private PowerTapListener powerTapListener;
    private final int[] tmp = new int[4];
    private final float density;
    private float scale = 1f, ox, oy;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    HudLayoutEditor(Context ctx) {
        super(ctx);
        density = ctx.getResources().getDisplayMetrics().density;
        setBackgroundColor(Color.BLACK);
        stroke.setStyle(Paint.Style.STROKE);
        text.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        text.setTextAlign(Paint.Align.CENTER);
        touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        load();
    }

    void setPowerTapListener(PowerTapListener l) {
        powerTapListener = l;
    }

    void load() {
        HudTakeover.getLayout(getContext(), tmp);
        powerX = tmp[0]; powerY = tmp[1];
        badgeX = tmp[2]; badgeY = tmp[3];
        invalidate();
    }

    void reset() {
        HudTakeover.resetLayout(getContext());
        load();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        if (MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED || w <= 0) {
            w = (int) (360 * density);
        }
        int h = Math.max(1, Math.round(w * HudTakeover.H / (float) HudTakeover.W));
        setMeasuredDimension(w, h);
    }

    private void updateScale() {
        float w = getWidth(), h = getHeight();
        scale = Math.min(w / HudTakeover.W, h / HudTakeover.H);
        ox = (w - HudTakeover.W * scale) / 2f;
        oy = (h - HudTakeover.H * scale) / 2f;
    }

    private void rect(float x, float y, float w, float h) {
        r.set(ox + x * scale, oy + y * scale,
                ox + (x + w) * scale, oy + (y + h) * scale);
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        updateScale();
        c.drawColor(Color.BLACK);

        // 整个 HUD 画面边框
        rect(0, 0, HudTakeover.W, HudTakeover.H);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(0xFF080B10);
        c.drawRect(r, fill);
        stroke.setStrokeWidth(2f);
        stroke.setColor(0xFF555E6B);
        c.drawRect(r, stroke);

        // 原车 SR / 地图区域（左下 250×220，顶部留 34px）
        rect(0, HudTakeover.H - 220, 250, 220);
        fill.setColor(0xFF132318);
        c.drawRect(r, fill);
        stroke.setColor(0xFF4C8C5E);
        c.drawRect(r, stroke);
        drawCentered(c, "原车 SR/地图", r.centerX(), r.centerY() - 12 * density, 12f, 0xFF78C78D);
        drawCentered(c, "250×220", r.centerX(), r.centerY() + 12 * density, 10f, 0xFF78C78D);

        // 功率仪表框
        rect(powerX, powerY, HudTakeover.POWER_W, HudTakeover.POWER_H);
        fill.setColor(0x33FFC857);
        c.drawRect(r, fill);
        stroke.setColor(0xFFFFC857);
        stroke.setStrokeWidth(2.5f);
        c.drawRect(r, stroke);
        drawCentered(c, "功率仪表", r.centerX(), r.centerY() - 11 * density, 15f, 0xFFFFE2A6);
        drawCentered(c, HudTakeover.POWER_W + "×" + HudTakeover.POWER_H
                + "  (" + powerX + "," + powerY + ")", r.centerX(), r.centerY() + 12 * density, 11f, 0xFFD8C28A);

        // 转向功率角标框（画在最后，重叠时优先命中它）
        rect(badgeX, badgeY, HudTakeover.BADGE_W, HudTakeover.BADGE_H);
        fill.setColor(0x447BE3FF);
        c.drawRect(r, fill);
        stroke.setColor(0xFF7BE3FF);
        c.drawRect(r, stroke);
        drawCentered(c, "转向角标 " + HudTakeover.BADGE_W + "×" + HudTakeover.BADGE_H
                + " (" + badgeX + "," + badgeY + ")", r.centerX(), r.centerY(), 10f, 0xFFC6F4FF);
    }

    private void drawCentered(Canvas c, String s, float cx, float cy, float sizePx, int color) {
        text.setTextSize(sizePx * density);
        text.setColor(color);
        Paint.FontMetrics fm = text.getFontMetrics();
        float baseline = cy - (fm.ascent + fm.descent) / 2f;
        c.drawText(s, cx, baseline, text);
    }

    private boolean inside(int px, int py, int w, int h, float mx, float my) {
        float slop = HIT_SLOP / Math.max(0.1f, scale);
        return mx >= px - slop && mx <= px + w + slop
                && my >= py - slop && my <= py + h + slop;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        updateScale();
        float mx = (e.getX() - ox) / scale;
        float my = (e.getY() - oy) / scale;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragMoved = false;
                downX = e.getX();
                downY = e.getY();
                if (inside(badgeX, badgeY, HudTakeover.BADGE_W, HudTakeover.BADGE_H, mx, my)) {
                    dragMode = 2;
                    dragOffX = mx - badgeX;
                    dragOffY = my - badgeY;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                if (inside(powerX, powerY, HudTakeover.POWER_W, HudTakeover.POWER_H, mx, my)) {
                    dragMode = 1;
                    dragOffX = mx - powerX;
                    dragOffY = my - powerY;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                return false;
            case MotionEvent.ACTION_MOVE:
                if (dragMode == 1) {
                    if (!dragMoved) {
                        float dx = e.getX() - downX, dy = e.getY() - downY;
                        if (dx * dx + dy * dy < touchSlop * touchSlop) return true;
                        dragMoved = true;
                    }
                    powerX = clamp(Math.round(mx - dragOffX), HudTakeover.W - HudTakeover.POWER_W);
                    powerY = clamp(Math.round(my - dragOffY), HudTakeover.H - HudTakeover.POWER_H);
                    invalidate();
                    return true;
                } else if (dragMode == 2) {
                    badgeX = clamp(Math.round(mx - dragOffX), HudTakeover.W - HudTakeover.BADGE_W);
                    badgeY = clamp(Math.round(my - dragOffY), HudTakeover.H - HudTakeover.BADGE_H);
                    invalidate();
                    return true;
                }
                return false;
            case MotionEvent.ACTION_UP:
                boolean tapPower = dragMode == 1 && !dragMoved;
                if (dragMode != 0) {
                    dragMode = 0;
                    dragMoved = false;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                    if (tapPower) {
                        if (powerTapListener != null) powerTapListener.onPowerTap();
                    } else {
                        HudTakeover.saveLayout(getContext(), powerX, powerY, badgeX, badgeY);
                        invalidate();
                    }
                    return true;
                }
                return false;
            case MotionEvent.ACTION_CANCEL:
                if (dragMode != 0) {
                    dragMode = 0;
                    dragMoved = false;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                    HudTakeover.saveLayout(getContext(), powerX, powerY, badgeX, badgeY);
                    invalidate();
                    return true;
                }
                return false;
        }
        return super.onTouchEvent(e);
    }

    private static int clamp(int v, int max) {
        return Math.max(0, Math.min(Math.max(0, max), v));
    }
}
