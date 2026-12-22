package com.lushu.plugin;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;

/** 仅由 HUD 合成线程调用。数字显示最新反馈，动画只插值条形位置。 */
final class HudPowerMeter {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final StripEffects effects = new StripEffects();
    private float kw = Float.NaN, from, target = Float.NaN;
    private int soc = -1;
    private boolean charging, engine;
    private long started;
    private String text = "—", percent = "—";

    private float position(long now) {
        float t = Math.min(1, (now - started) / (charging ? 700f : 160f));
        return t >= 1 ? target : from + (target - from) * t * t * (3 - 2 * t);
    }

    void update(long now, float value, boolean plugged, boolean running, int level) {
        if (Float.compare(kw, value) != 0) text = PowerDisplay.value(value);
        if (soc != level) percent = level >= 0 && level <= 100 ? level + "%" : "—";
        float next = PowerDisplay.fraction(value, plugged, level);
        boolean reset = plugged != charging || !Float.isFinite(next) || !Float.isFinite(target);
        if (reset || Float.compare(next, target) != 0) {
            if (reset) effects.reset();
            from = reset ? next : position(now);
            target = next;
            started = now;
        }
        kw = value;
        charging = plugged;
        engine = running;
        soc = level;
    }

    private void label(Canvas c, String value, float x, float y, float size, int color) {
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setColor(color);
        paint.setTextSize(size);
        c.drawText(value, x, y - (paint.ascent() + paint.descent()) / 2, paint);
    }

    private void number(Canvas c, float x, float y, float size, float available, int color) {
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(size);
        float digits = paint.measureText(text);
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(16);
        float width = digits + (Float.isFinite(kw) ? 6 + paint.measureText("kW") : 0);
        float fit = Math.min(1, available / width);
        c.save();
        c.translate(x, y);
        c.scale(fit, fit);
        paint.setColor(color);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(size);
        float baseline = -(paint.ascent() + paint.descent()) / 2;
        c.drawText(text, -width / 2, baseline, paint);
        if (Float.isFinite(kw)) {
            paint.setColor(0xffb0c0d5);
            paint.setTypeface(Typeface.DEFAULT);
            paint.setTextSize(16);
            c.drawText("kW", digits + 6 - width / 2, baseline, paint);
        }
        c.restore();
    }

    boolean draw(Canvas c, long now, boolean badge) {
        c.drawColor(Color.BLACK);
        int color = PowerDisplay.color(kw, charging);
        boolean output = color == PowerDisplay.BLUE, input = color == PowerDisplay.GREEN;
        String in = engine && input ? "回充" : "回收";
        if (badge) {
            paint.setColor(color);
            c.drawRoundRect(3, 9, 7, 37, 2, 2, paint);
            label(c, charging ? "充入" : input ? in : output ? "输出" : Float.isFinite(kw) ? "静置" : "功率",
                    36, 23, 18, color);
            number(c, 126, 23, 28, 130, color);
            return false;
        }
        int off = 0xff77899a;
        label(c, charging ? "充入" : input ? "‹‹ " + in : in, 41, 19, 15, charging || input ? color : off);
        label(c, charging ? percent : output ? "输出 ››" : "输出", 279, 19, charging ? 19 : 15,
                charging || output ? color : off);
        number(c, 160, 18, 30, 156, color);
        if (!Float.isFinite(target)) return false;
        float fraction = position(now);
        c.save();
        // 将悬浮窗的 24..406 轨道映射到 HUD 的 10..310。
        c.translate(160, 45);
        c.scale(300f / 382f, 1);
        c.translate(-215, -87);
        int barColor = charging ? color : fraction < 0 ? PowerDisplay.GREEN
                : fraction > 0 ? PowerDisplay.BLUE : PowerDisplay.MUTED;
        boolean moving = effects.bar(c, now, fraction, charging, charging && soc == 100, barColor);
        c.restore();
        return moving || fraction != target;
    }
}
