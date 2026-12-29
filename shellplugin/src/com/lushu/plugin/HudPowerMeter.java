package com.lushu.plugin;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;

/** 仅由 HUD 合成线程调用。数字显示最新反馈，动画只插值显示值。 */
final class HudPowerMeter {
    // 与数据页 NumericTransition 保持一致：80 ms，先加速后减速。
    private static final float NUMBER_ANIM_MS = 80f;

    // 新条形样式：回收 80 / 输出 160 按同一比例铺开，零点在轨道左侧 1/3。
    private static final float BAR_TRACK_LEFT = 24f, BAR_TRACK_RIGHT = 406f;
    private static final float SHIFT_CENTER = BAR_TRACK_LEFT + (BAR_TRACK_RIGHT - BAR_TRACK_LEFT) / 3f;
    private static final float SHIFT_LEFT_LEN = SHIFT_CENTER - BAR_TRACK_LEFT;
    private static final float SHIFT_RIGHT_LEN = BAR_TRACK_RIGHT - SHIFT_CENTER;
    private static final float SHIFT_OUTPUT_KW = 160f, SHIFT_RECOVERY_KW = 80f;
    private static final float SHIFT_DIVIDER_X = 110f;
    /** 功率条的垂直中心；比原先的 45 上移 10px，尽量靠近上面的数字。 */
    private static final float BAR_Y = 35f;
    private static final int OFF_LABEL = 0xff77899a;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final StripEffects effects = new StripEffects();
    private int style;
    private float kw = Float.NaN, from, target = Float.NaN;
    private int soc = -1;
    private boolean charging, engine;
    private long started;
    private String text = "—", percent = "—";

    // 功率数字的短过渡（显示值，不是目标值）。
    private float shownKw = Float.NaN, numFrom, numTo;
    private long numStart;
    private boolean numAnimating;

    private float position(long now) {
        float t = Math.min(1, (now - started) / (charging ? 700f : 160f));
        return t >= 1 ? target : from + (target - from) * t * t * (3 - 2 * t);
    }

    /** 样式在 HUD 页切换时立即生效；当前数据不变，条形直接落到新刻度上。 */
    void setStyle(int nextStyle, long now) {
        if (style == nextStyle) return;
        style = nextStyle;
        float next = fractionFor(kw, charging, soc);
        effects.reset();
        from = next;
        target = next;
        started = now;
    }

    private float fractionFor(float value, boolean plugged, int level) {
        if (style == HudTakeover.POWER_STYLE_BAR_SHIFTED) {
            if (plugged) return level >= 0 && level <= 100 ? level / 100f : Float.NaN;
            if (!Float.isFinite(value)) return Float.NaN;
            if (Math.abs(value) < .05f) return 0f;
            float max = value < 0 ? SHIFT_OUTPUT_KW : SHIFT_RECOVERY_KW;
            return Math.max(-1f, Math.min(1f, -value / max));
        }
        return PowerDisplay.fraction(value, plugged, level);
    }

    void update(long now, float value, boolean plugged, boolean running, int level) {
        updateNumber(now, value);
        if (soc != level) percent = level >= 0 && level <= 100 ? level + "%" : "—";
        float next = fractionFor(value, plugged, level);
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

    /**
     * 和数据页一样的数字过渡：目标值变化时从当前显示值快速过渡过去，
     * 输出/回收反向时从 0 开始，避免把旧方向的符号带到新方向下。
     */
    private void updateNumber(long now, float value) {
        if (Float.compare(kw, value) == 0) return;
        float shown = sampleNumber(now);
        if (!Float.isFinite(value)) {
            numAnimating = false;
            shownKw = Float.NaN;
            text = "—";
            return;
        }
        if (!Float.isFinite(shown)) {
            numAnimating = false;
            shownKw = value;
            text = PowerDisplay.value(value);
            return;
        }
        if (shown == value) {
            numAnimating = false;
            shownKw = value;
            text = PowerDisplay.value(value);
            return;
        }
        numFrom = shown * value < 0 ? 0f : shown;
        numTo = value;
        numStart = now;
        numAnimating = true;
        shownKw = numFrom;
        text = PowerDisplay.value(numFrom);
    }

    private float sampleNumber(long now) {
        if (!numAnimating) return shownKw;
        float t = (now - numStart) / NUMBER_ANIM_MS;
        if (t >= 1f) {
            numAnimating = false;
            shownKw = numTo;
            text = PowerDisplay.value(numTo);
            return shownKw;
        }
        if (t < 0f) t = 0f;
        float eased = (float) (Math.cos((t + 1f) * Math.PI) / 2.0 + .5);
        shownKw = numFrom + (numTo - numFrom) * eased;
        text = PowerDisplay.value(shownKw);
        return shownKw;
    }

    boolean numberAnimating() {
        return numAnimating;
    }

    private void label(Canvas c, String value, float x, float y, float size, int color) {
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setColor(color);
        paint.setTextSize(size);
        c.drawText(value, x, y - (paint.ascent() + paint.descent()) / 2, paint);
    }

    private void labelLeft(Canvas c, String value, float x, float y, float size, int color) {
        paint.setTextAlign(Paint.Align.LEFT);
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

    private void numberRight(Canvas c, float right, float y, float size, float available, int color) {
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(size);
        float digits = paint.measureText(text);
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(16);
        float width = digits + (Float.isFinite(kw) ? 6 + paint.measureText("kW") : 0);
        float fit = Math.min(1, available / width);
        c.save();
        c.translate(right, y);
        c.scale(fit, fit);
        paint.setColor(color);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(size);
        float baseline = -(paint.ascent() + paint.descent()) / 2;
        c.drawText(text, -width, baseline, paint);
        if (Float.isFinite(kw)) {
            paint.setColor(0xffb0c0d5);
            paint.setTypeface(Typeface.DEFAULT);
            paint.setTextSize(16);
            c.drawText("kW", digits + 6 - width, baseline, paint);
        }
        c.restore();
    }

    boolean draw(Canvas c, long now, boolean badge) {
        c.drawColor(Color.BLACK);
        sampleNumber(now);
        boolean numberMoving = numAnimating;
        int color = PowerDisplay.color(kw, charging);
        boolean output = color == PowerDisplay.BLUE, input = color == PowerDisplay.GREEN;
        String in = engine && input ? "回充" : "回收";
        if (badge) {
            paint.setColor(color);
            c.drawRoundRect(3, 9, 7, 37, 2, 2, paint);
            label(c, charging ? "充入" : input ? in : output ? "输出" : Float.isFinite(kw) ? "静置" : "功率",
                    36, 23, 18, color);
            number(c, 126, 23, 28, 130, color);
            return numberMoving;
        }
        if (style == HudTakeover.POWER_STYLE_BAR_SHIFTED) {
            return drawShiftedPanel(c, now, color, input, output, in) || numberMoving;
        }
        label(c, charging ? "充入" : input ? "‹‹ " + in : in, 41, 19, 15, charging || input ? color : OFF_LABEL);
        label(c, charging ? percent : output ? "输出 ››" : "输出", 279, 19, charging ? 19 : 15,
                charging || output ? color : OFF_LABEL);
        number(c, 160, 18, 30, 156, color);
        if (!Float.isFinite(target)) return numberMoving;
        float fraction = position(now);
        c.save();
        // 将悬浮窗的 24..406 轨道映射到 HUD 的 10..310。
        c.translate(160, BAR_Y);
        c.scale(300f / 382f, 1);
        c.translate(-215, -87);
        int barColor = charging ? color : fraction < 0 ? PowerDisplay.GREEN
                : fraction > 0 ? PowerDisplay.BLUE : PowerDisplay.MUTED;
        boolean moving = effects.bar(c, now, fraction, charging, charging && soc == 100, barColor);
        c.restore();
        return moving || fraction != target || numberMoving;
    }

    private boolean drawShiftedPanel(Canvas c, long now, int color, boolean input, boolean output, String in) {
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(15);
        float secondX = 10f + Math.max(paint.measureText("‹‹ 回收"), paint.measureText("‹‹ 回充")) + 16f;
        if (charging) {
            labelLeft(c, "充入", 10, 19, 15, color);
            labelLeft(c, percent, secondX, 19, 17, color);
        } else {
            labelLeft(c, "‹‹ " + in, 10, 19, 15, input ? color : OFF_LABEL);
            labelLeft(c, "输出 ››", secondX, 19, 15, output ? color : OFF_LABEL);
        }
        numberRight(c, 310, 18, 30, 156, color);
        if (!Float.isFinite(target)) return false;
        float fraction = position(now);
        c.save();
        c.translate(160, BAR_Y);
        c.scale(300f / 382f, 1);
        c.translate(-215, -87);
        int barColor = charging ? color : fraction < 0 ? PowerDisplay.GREEN
                : fraction > 0 ? PowerDisplay.BLUE : PowerDisplay.MUTED;
        boolean moving = effects.bar(c, now, fraction, charging, charging && soc == 100, barColor,
                SHIFT_CENTER, SHIFT_LEFT_LEN, SHIFT_RIGHT_LEN);
        c.restore();
        if (!charging) {
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeCap(Paint.Cap.ROUND);
            linePaint.setColor(0x55ffffff);
            linePaint.setStrokeWidth(5f);
            c.drawLine(SHIFT_DIVIDER_X, BAR_Y - 5.5f, SHIFT_DIVIDER_X, BAR_Y + 5.5f, linePaint);
            linePaint.setColor(0xffe7ffff);
            linePaint.setStrokeWidth(1.8f);
            c.drawLine(SHIFT_DIVIDER_X, BAR_Y - 5.5f, SHIFT_DIVIDER_X, BAR_Y + 5.5f, linePaint);
        }
        return moving || fraction != target;
    }
}
