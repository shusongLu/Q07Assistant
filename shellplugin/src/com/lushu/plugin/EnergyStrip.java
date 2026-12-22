package com.lushu.plugin;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;
import android.view.animation.AnimationUtils;
import com.lushu.plugin.StripOptions.Item;
import static com.lushu.plugin.StripOptions.Item.*;

/** 横竖共用的能量悬浮窗。功率正值表示流入电池。 */
final class EnergyStrip extends View {
    private static final int BLUE = 0xff64c6ff, GREEN = 0xff45f2b3, CYAN = 0xff41f5ec;
    private static final int WHITE = 0xfff1f7ff, MUTED = 0xffa6b6c9, AMBER = 0xffffb95d;
    private static final int EV = 0xff62ebc2, RED = 0xffff796f;
    private final StripEffects fx = new StripEffects();
    private final android.graphics.Path clip = new android.graphics.Path();
    private float clipWidth, clipHeight;
    private boolean parked, offline, animate;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Reading[] readings = new Reading[Item.values().length];
    private final Reading width = new Reading();
    private final Item[] visible = new Item[readings.length];
    private int count, background;
    private int rows = 1;
    private float rowHeight, contentHeight, barLength, barInset;
    private android.graphics.LinearGradient divider;
    private float dividerLength;
    private boolean dividerVertical;
    private android.graphics.LinearGradient surface;
    private float surfaceHeight;
    private boolean hasPower;
    private boolean editing, charging;
    private StripOptions options;

    private static final class Reading {
        float from, target = Float.NaN;
        long start;
        int duration;
        boolean eased;
        int last = Integer.MIN_VALUE;
        String text = "—";

        boolean set(float next, long now, int ms) {
            if (Float.compare(target, next) == 0) return false;
            from = at(now);
            target = next;
            start = now;
            duration = Float.isFinite(from) && Float.isFinite(next) ? ms : 0;
            return true;
        }

        boolean moving(long now) {
            return now - start < duration;
        }

        float at(long now) {
            if (!moving(now)) return target;
            float t = Math.max(0, now - start) / (float) duration;
            if (eased) t = 1 - (1 - t) * (1 - t) * (1 - t);
            return from + (target - from) * t;
        }

        String format(Item field, float value) {
            boolean integer = field == SOC || field == ENGINE || field == RANGE;
            int n = Float.isFinite(value) ? Math.round(value * (integer ? 1 : 10)) : Integer.MIN_VALUE;
            if (n != last) {
                last = n;
                if (n == Integer.MIN_VALUE) text = "—";
                else if (integer) text = Integer.toString(n);
                else {
                    String sign = n < 0 ? "-" : n > 0 && (field == POWER || field == CURRENT) ? "+" : "";
                    text = sign + Math.abs(n) / 10 + "." + Math.abs(n) % 10;
                }
            }
            return text;
        }
    }

    EnergyStrip(Context context) {
        super(context);
        for (int i = 0; i < readings.length; i++) readings[i] = new Reading();
        p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        p.setFontFeatureSettings("tnum");
    }

    void style(StripOptions config, float alpha, boolean edit) {
        options = config;

        background = (Math.round(alpha * 255) << 24) | 0x101923;
        surface = null;
        editing = edit;
        peakUntil = 0;
        layoutItems(true);
    }

    private final long[] holdUntil = new long[readings.length];
    private int mask;

    private boolean matches(Item item) {
        float value = readings[item.ordinal()].target;
        switch (options.rule(item)) {
            case ALWAYS: return true;
            case CHARGE: return charging;
            case RUN: return readings[ENGINE.ordinal()].target > 0;
            case LOW: return value < options.limit(item);
            case HIGH: return value > options.limit(item);
            default: return false;
        }
    }

    private void layoutItems(boolean reset) {
        long now = AnimationUtils.currentAnimationTimeMillis();
        int next = 0;
        for (Item item : options.order) {
            int i = item.ordinal();
            if (reset || !Float.isFinite(readings[i].target)) holdUntil[i] = 0;
            if (matches(item)) {
                holdUntil[i] = now + 1500;
                next |= 1 << i;
            } else if (now < holdUntil[i]) {
                next |= 1 << i;
            }
        }
        if (!reset && next == mask) return;
        mask = next;
        count = 0;
        for (Item field : options.order) {
            if ((mask & (1 << field.ordinal())) == 0) continue;
            visible[count++] = field;
        }
        rows = options.vertical ? Math.max(1, count) : 1;
        hasPower = options.bar && (mask & (1 << POWER.ordinal())) != 0;
        rowHeight = 84 + (options.density - 1) * 14;
        contentHeight = rowHeight * rows + (hasPower && !options.vertical ? 16 : 0);
        int columns = options.vertical ? 1 : count;
        int cellWidth = 204 + (options.density - 1) * 24;
        width.set(count == 0 ? 300 : columns * cellWidth + 16, now,
                isShown() && !reset && !options.vertical ? 260 : 0);
        requestLayout();
        invalidate();
    }

    @Override protected void onMeasure(int w, int h) {
        float base = width.at(AnimationUtils.currentAnimationTimeMillis());
        float scale = options.scale / 100f;
        if (MeasureSpec.getMode(w) != MeasureSpec.UNSPECIFIED)
            scale = Math.min(scale, MeasureSpec.getSize(w) / base);
        if (MeasureSpec.getMode(h) != MeasureSpec.UNSPECIFIED)
            scale = Math.min(scale, MeasureSpec.getSize(h) / contentHeight);
        setMeasuredDimension(resolveSize(Math.round(base * scale), w),
                resolveSize(Math.round(contentHeight * scale), h));
    }

    void update(float[] data, boolean plugged, boolean inPark) {
        long now = AnimationUtils.currentAnimationTimeMillis();
        boolean startedCharging = plugged && !charging;
        boolean changed = charging != plugged || parked != inPark;
        charging = plugged;
        parked = inPark;
        boolean lost = !plugged;
        for (float reading : data) lost &= !Float.isFinite(reading);
        changed |= offline != lost;
        offline = lost;
        fx.update(now, data[POWER.ordinal()], data[ENGINE.ordinal()], data[SOC.ordinal()], plugged);

        for (int i = 0; i < readings.length; i++) {
            int ms = i == SOC.ordinal() || i == RANGE.ordinal() ? Math.max(650, options.duration) : options.duration;
            Reading r = readings[i];
            r.eased = options.effects && options.transitions;
            if (i == POWER.ordinal()) {
                // 充电功率和行驶功率来自不同信号，切换时不沿用上一个负值。
                if (Float.isFinite(data[i]) && (startedCharging || (r.eased && !Float.isFinite(r.target))))
                    changed |= r.set(0, now, 0);
                if (inPark && !plugged && data[ENGINE.ordinal()] == 0 && Math.abs(data[i]) < .05f)
                    ms = 0;
            }
            changed |= r.set(data[i], now, ms);
        }
        layoutItems(false);
        if (changed) invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        long now = AnimationUtils.currentAnimationTimeMillis();
        fx.begin(options, now);
        animate = false;
        int saved = c.save();
        drawPanel(c, now);
        c.restoreToCount(saved);
        if ((animate || fx.animating()) && isShown()) postInvalidateDelayed(33);
    }

    private void drawPanel(Canvas c, long now) {
        if (width.moving(now)) {
            requestLayout();
            animate = true;
        }
        if (count == 0 && !editing) return;
        float height = contentHeight;
        float base = Math.max(1, getHeight()) / height;
        float w = getWidth() / base;
        c.scale(base, base);
        float dataWidth = options.vertical && hasPower ? w - 20 : w;
        boolean night = options.followNight && (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        if (night) c.saveLayerAlpha(0, 0, w, height, 215);
        if (options.effects && !options.transparent) {
            if (clipWidth != w || clipHeight != height) {
                clipWidth = w;
                clipHeight = height;
                clip.rewind();
                clip.addRoundRect(0, 0, w, height, 22, 22, android.graphics.Path.Direction.CW);
                surface = null;
            }
            c.clipPath(clip);
        }
        if (!options.transparent) {
            if (surface == null || surfaceHeight != height) {
                surfaceHeight = height;
                int alpha = background & 0xff000000;
                surface = options.effects ? new android.graphics.LinearGradient(0, 0, w * .48f, height,
                        alpha | 0x111d2d, alpha | 0x040b15, android.graphics.Shader.TileMode.CLAMP)
                        : new android.graphics.LinearGradient(0, 0, 0, height,
                        alpha | 0x1b2532, alpha | 0x101722, android.graphics.Shader.TileMode.CLAMP);
            }
            p.setColor(WHITE);
            p.setShader(surface);
            c.drawRoundRect(0, 0, w, height, 22, 22, p);
            p.setShader(null);
        }
        if (count == 0) {
            p.setColor(MUTED);
            p.setTextSize(27);
            c.drawText("等待显示条件", (w - p.measureText("等待显示条件")) / 2, height / 2 + 10, p);
            return;
        }
        float kw = readings[POWER.ordinal()].at(now);
        float soc = readings[SOC.ordinal()].at(now);
        float rpm = readings[ENGINE.ordinal()].target;
        boolean quiet = parked && !charging && rpm == 0 && Math.abs(readings[POWER.ordinal()].target) < .05f;
        int tone = charging ? CYAN : kw >= .05f ? GREEN : kw <= -.05f ? BLUE : MUTED;
        int flow = flowColor(tone, now);
        float level = readings[SOC.ordinal()].target;
        int battery = !Float.isFinite(level) ? MUTED : level < 10 ? RED : charging ? CYAN : level < 20 ? AMBER : WHITE;
        for (int i = 0; i < count; i++) {
            Item field = visible[i];
            Reading r = readings[field.ordinal()];
            if (r.moving(now)) animate = true;
            float cell = options.vertical ? dataWidth : w / count;
            float x = options.vertical ? 0 : i * cell;
            c.save();
            if (options.vertical) c.translate(0, i * rowHeight);
            if (options.effects && !options.transparent && !offline && options.glow && options.intensity > 0) {
                boolean vertical = options.vertical;
                if (field == POWER && tone != MUTED)
                    fx.halo(c, vertical ? 0 : x + cell * .45f, vertical ? rowHeight / 2 : height, 122, tone, .28f);
                if (field == ENGINE && rpm > 0)
                    fx.motorHalo(c, vertical ? 0 : x + cell / 2, vertical ? rowHeight / 2 : 0, AMBER);
                if (field == SOC)
                    fx.batteryHalo(c, vertical ? 0 : x + cell, rowHeight / 2, battery);
            }
            if (i > 0 && options.separators) {
                float length = options.vertical ? dataWidth - 36 : 40;
                if (divider == null || dividerLength != length || dividerVertical != options.vertical) {
                    dividerLength = length;
                    dividerVertical = options.vertical;
                    divider = new android.graphics.LinearGradient(0, 0, options.vertical ? length : 0,
                            options.vertical ? 0 : length, new int[]{0xffffff, 0x45ffffff, 0xffffff},
                            null, android.graphics.Shader.TileMode.CLAMP);
                }
                c.save();
                p.setColor(WHITE);
                p.setShader(divider);
                if (options.vertical) {
                    c.translate(18, 0);
                    c.drawRect(0, -1, length, 1, p);
                } else {
                    c.translate(x, rowHeight / 2 - 20);
                    c.drawRect(-1, 0, 1, length, p);
                }
                p.setShader(null);
                c.restore();
            }
            float value = r.at(now);
            String text = r.format(field, value);
            String unit = field.unit;
            int color = WHITE;
            if (field == POWER) color = flow;
            if (field == SOC) color = battery;
            if (field == ENGINE) {
                color = charging ? CYAN : rpm > 0 ? AMBER : quiet || !Float.isFinite(rpm) ? MUTED : EV;
                if (charging || !(rpm > 0)) {
                    text = charging ? "充电中" : offline ? "离线" : quiet ? "静置" : rpm == 0 ? "EV" : "—";
                    unit = "";
                }
            }
            drawCell(c, field, text, unit, x, cell, color, soc, value);
            c.restore();
        }
        if (!hasPower) return;
        // 仅旋转功率条坐标系，零点、峰值、充电进度与渐变共用同一方向。
        if (options.vertical) {
            c.translate(w - 100, height);
            c.rotate(-90);
        } else {
            c.translate(0, height - 100);
        }
        barLength = options.vertical ? height : w;
        barInset = options.vertical ? 14 : 24;
        float mid = barLength / 2;
        float y = 87, half = options.thickness / 2f;
        if (!charging && !Float.isFinite(kw)) {
            peakValue = 0;
            p.setColor(0xff8999aa);
            for (int i = -1; i <= 1; i++) {
                float x = mid + i * 13;
                c.drawRoundRect(x - 3, y - 1, x + 3, y + 1, 1, 1, p);
            }
            return;
        }
        p.setColor(!charging && !(Math.abs(kw) > .05f) ? 0x1affffff : 0x35ffffff);
        c.drawRoundRect(barInset, y - half, barLength - barInset, y + half, half, half, p);
        p.setColor(tone);
        if (charging) {
            peakValue = 0;
            if (readings[SOC.ordinal()].moving(now)) animate = true;
            float progress = options.effects ? fx.chargeProgress() : 1;
            if (soc > 0) drawBar(c, barInset, barInset + soc * (barLength - 2 * barInset) / 100 * progress, half, tone);
        } else {
            float fraction = Math.max(-1, Math.min(1, -kw / (kw < 0 ? options.output : options.input)));
            float span = mid - barInset;
            if (Math.abs(kw) >= .05f) drawBar(c, mid, mid + fraction * span, half, tone);
            if (options.peak && Float.isFinite(fraction)) {
                if (now >= peakUntil || Math.abs(fraction) > Math.abs(peakValue)
                        || fraction * peakValue < 0) {
                    peakValue = fraction;
                    peakUntil = now + 1200;
                }
                if (Math.abs(peakValue - fraction) > .001f && now < peakUntil) animate = true;
                if (Math.abs(peakValue) > .01f) {
                    float xPeak = mid + peakValue * span;
                    p.setColor(WHITE);
                    c.drawRect(xPeak - 1, y - half - 2, xPeak + 1, y + half + 2, p);
                }
            }
            p.setColor(WHITE);
            c.drawCircle(mid, y, Math.max(3, half * 1.56f), p);
        }
    }

    private int startColor = MUTED, endColor = MUTED;
    private long colorStart;

    private int flowColor(int target, long now) {
        if (target == MUTED || !options.transitions || !options.effects) {
            startColor = endColor = target;
            return target;
        }
        float t = Math.min(1f, (now - colorStart) / 220f);
        int current = android.graphics.Color.rgb(
                Math.round((startColor >> 16 & 255) * (1 - t) + (endColor >> 16 & 255) * t),
                Math.round((startColor >> 8 & 255) * (1 - t) + (endColor >> 8 & 255) * t),
                Math.round((startColor & 255) * (1 - t) + (endColor & 255) * t));
        if (target != endColor) {
            startColor = current;
            endColor = target;
            colorStart = now;
        }
        if (current != endColor) animate = true;
        return current;
    }

    private float peakValue;
    private long peakUntil;
    private android.graphics.LinearGradient gradient;
    private int gradientColor;
    private void drawBar(Canvas c, float start, float end, float half, int color) {
        float length = Math.abs(start - end);
        if (length < .1f) return;
        c.save();
        c.translate(start, 87);
        c.scale(end - start, 1);
        if (options.gradient) {
            if (gradient == null || gradientColor != color) {
                gradientColor = color;
                gradient = new android.graphics.LinearGradient(0, 0, 1, 0,
                        (color & 0xffffff) | 0x77000000, color, android.graphics.Shader.TileMode.CLAMP);
            }
            p.setShader(gradient);
        }
        c.drawRoundRect(0, -half, 1, half, half / length, half, p);
        p.setShader(null);
        c.restore();
        if (options.effects) fx.bar(c, start, end, half, color);
    }

    private void drawCell(Canvas c, Item field, String text, String unit, float left,
                          float width, int color, float soc, float value) {
        // 电池图标与百分比整体居中，个位数和满电时保持相同间距。
        boolean bars = field == ENGINE && !unit.isEmpty() && options.effects && options.meters;
        float icon = field == SOC ? (options.vertical ? 30 : 46) : bars ? 29 : "EV".equals(text) ? 21 : 0;
        p.setTextSize(20);
        float suffix = unit.isEmpty() ? 0 : p.measureText(unit) + 6;
        float size = field == POWER ? 44 : bars ? 34 : field == ENGINE && icon == 0 && unit.isEmpty() ? 30 : 40;
        p.setTextSize(size);
        // 固定数值槽宽和单位起点，位数变化时小数点不会左右跳动。
        String sample;
        switch (field) {
            case POWER: sample = "+888.8"; break;
            case SOC: sample = text; break;
            case ENGINE: sample = unit.isEmpty() ? text : "8888"; break;
            case RANGE: sample = "8888"; break;
            case CURRENT: sample = "+888.8"; break;
            default: sample = "888.8"; break;
        }
        float number = p.measureText(sample);
        // 用常见位数确定视觉中心，额外位数向左扩展，单位和小数点保持固定。
        float reserve = 0;
        if (field != SOC && field != ENGINE && field != CURRENT && field != VOLT)
            reserve = p.measureText("8");
        if ("—".equals(text) || (field == POWER && "0.0".equals(text))) {
            number = p.measureText(text);
            reserve = 0;
        }
        c.save();
        c.translate(left + width / 2, rowHeight / 2 + (hasPower && !options.vertical ? 3 : 0));
        float fit = Math.max(.01f, Math.min(1, (width - 10) / (icon + number + suffix + reserve)));
        c.scale(fit, fit);
        float x = -(icon + number + suffix + reserve) / 2;
        p.setColor(color);
        if (options.transparent || (background >>> 24) < 90) p.setShadowLayer(5, 0, 2, 0xff000000);
        if (field == SOC) {
            c.save();
            if (options.vertical) {
                // 只旋转电池，正极向上、填充自下而上，百分比保留原方向。
                c.translate(x + 10, 17.5f);
                c.rotate(-90);
                c.translate(-x, 0);
            }
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.5f);
            c.drawRoundRect(x, -10, x + 30, 9, 4, 4, p);
            p.setStyle(Paint.Style.FILL);
            c.drawRect(x + 32, -4, x + 35, 3, p);
            if (soc > 0) {
                c.drawRoundRect(x + 4, -6, x + 4 + soc * .22f, 5, 1.5f, 1.5f, p);
                if (options.effects) fx.batteryScan(c, x + 4, soc * .22f);
            }
            c.restore();
        } else if (icon > 0) {
            if (options.effects) fx.motorIcon(c, x, value, color);
            else c.drawCircle(x + 6, 0, 6, p);
        }
        x += icon;
        float actual = p.measureText(text);
        if (actual > number) p.setTextScaleX(number / actual);
        float origin = x + Math.max(0, number - actual);
        if (text.startsWith("+") || text.startsWith("-")) {
            float digits = p.measureText(text, 1, text.length());
            p.setTextSize(size * .78f);
            String sign = text.startsWith("+") ? "+" : "−";
            float digitX = x + number - digits;
            c.drawText(sign, digitX - p.measureText(sign) - 4, 10, p);
            p.setTextSize(size);
            c.drawText(text, 1, text.length(), digitX, 14, p);
        } else {
            c.drawText(text, origin, 14, p);
        }
        p.setTextScaleX(1);
        p.setTextSize(20);
        p.setColor(offline ? MUTED : 0xffbccddf);
        c.drawText(unit, x + number + 6, 14, p);
        p.clearShadowLayer();
        c.restore();
    }
}
