package com.lushu.plugin;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;
import android.view.animation.AnimationUtils;
import com.lushu.plugin.StripOptions.Item;
import static com.lushu.plugin.StripOptions.Item.*;

/** 横向数据条。功率正值表示流入电池。 */
final class EnergyStrip extends View {
    private static final int BLUE = 0xff65b9ff, GREEN = 0xff45dfad, CYAN = 0xff43d8da;
    private static final int WHITE = 0xfff1f5fa, MUTED = 0xffa6b3c3, AMBER = 0xffffbb68;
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

    void update(float[] data, boolean plugged) {
        long now = AnimationUtils.currentAnimationTimeMillis();
        boolean changed = charging != plugged;
        charging = plugged;

        for (int i = 0; i < readings.length; i++) {
            int ms = i == SOC.ordinal() || i == RANGE.ordinal() ? Math.max(650, options.duration) : options.duration;
            changed |= readings[i].set(data[i], now, ms);
        }
        layoutItems(false);
        if (changed) invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        int saved = c.save();
        drawPanel(c);
        c.restoreToCount(saved);
    }

    private void drawPanel(Canvas c) {
        long now = AnimationUtils.currentAnimationTimeMillis();
        if (width.moving(now)) {
            requestLayout();
            postInvalidateOnAnimation();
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
        if (!options.transparent) {
            if (surface == null || surfaceHeight != height) {
                surfaceHeight = height;
                int alpha = background & 0xff000000;
                surface = new android.graphics.LinearGradient(0, 0, 0, height,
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
        int flow = flowColor(charging ? CYAN : kw > 0 ? GREEN : kw < 0 ? BLUE : MUTED, now);
        for (int i = 0; i < count; i++) {
            Item field = visible[i];
            Reading r = readings[field.ordinal()];
            if (r.moving(now)) postInvalidateOnAnimation();
            float cell = options.vertical ? dataWidth : w / count;
            float x = options.vertical ? 0 : i * cell;
            c.save();
            if (options.vertical) c.translate(0, i * rowHeight);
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
            if (field == SOC && soc < 20) color = soc < 10 ? 0xffff646b : AMBER;
            if (field == ENGINE) {
                color = charging ? CYAN : value > 0 ? AMBER : value == 0 ? GREEN : MUTED;
                if (charging || !(value > 0)) {
                    text = charging ? "充电中" : value == 0 ? "EV" : "—";
                    unit = "";
                }
            }
            drawCell(c, field, text, unit, x, cell, color, soc);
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
        p.setColor(!charging && !(Math.abs(kw) > .05f) ? 0x1affffff : 0x35ffffff);
        c.drawRoundRect(barInset, y - half, barLength - barInset, y + half, half, half, p);
        p.setColor(flow);
        if (charging) {
            peakValue = 0;
            if (readings[SOC.ordinal()].moving(now)) postInvalidateOnAnimation();
            if (soc > 0) drawBar(c, barInset, barInset + soc * (barLength - 2 * barInset) / 100, half, flow);
        } else {
            float fraction = Math.max(-1, Math.min(1, -kw / (kw < 0 ? options.output : options.input)));
            float span = mid - barInset;
            if (Float.isFinite(fraction)) drawBar(c, mid, mid + fraction * span, half, flow);
            if (options.peak && Float.isFinite(fraction)) {
                if (now >= peakUntil || Math.abs(fraction) > Math.abs(peakValue)
                        || fraction * peakValue < 0) {
                    peakValue = fraction;
                    peakUntil = now + 1200;
                }
                if (Math.abs(peakValue - fraction) > .001f && now < peakUntil) postInvalidateOnAnimation();
                if (Math.abs(peakValue) > .01f) {
                    float xPeak = mid + peakValue * span;
                    p.setColor(WHITE);
                    c.drawRect(xPeak - 1, y - half - 2, xPeak + 1, y + half + 2, p);
                }
            }
            p.setColor(WHITE);
            c.drawCircle(mid, y, 3, p);
        }
    }

    private int startColor = MUTED, endColor = MUTED;
    private long colorStart;

    private int flowColor(int target, long now) {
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
        if (current != endColor) postInvalidateOnAnimation();
        return current;
    }

    private float peakValue;
    private long peakUntil;
    private android.graphics.LinearGradient gradient;
    private int gradientColor;
    private float gradientStart, gradientEnd;

    private void drawBar(Canvas c, float start, float end, float half, int color) {
        if (Math.abs(start - end) < .1f) return;
        if (options.gradient) {
            float edge = end < start ? barInset : barLength - barInset;
            if (gradient == null || gradientColor != color || gradientStart != start || gradientEnd != edge) {
                gradientStart = start;
                gradientEnd = edge;
                gradientColor = color;
                gradient = new android.graphics.LinearGradient(start, 0, edge, 0,
                        (color & 0xffffff) | 0x99_000000, color, android.graphics.Shader.TileMode.CLAMP);
            }
            p.setShader(gradient);
        }
        c.drawRoundRect(Math.min(start, end), 87 - half, Math.max(start, end), 87 + half, half, half, p);
        p.setShader(null);
    }

    private void drawCell(Canvas c, Item field, String text, String unit, float left,
                          float width, int color, float soc) {
        // 电池图标与百分比整体居中，个位数和满电时保持相同间距。
        float icon = field == SOC ? (options.vertical ? 30 : 46) : field == ENGINE && unit.isEmpty() ? 24 : 0;
        p.setTextSize(20);
        float suffix = unit.isEmpty() ? 0 : p.measureText(unit) + 6;
        float size = field == POWER ? 44 : charging && field == ENGINE ? 32 : 39;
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
        if ("—".equals(text)) {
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
            if (soc > 0) c.drawRect(x + 4, -6, x + 4 + soc * .22f, 5, p);
            c.restore();
        } else if (icon > 0) c.drawCircle(x + 6, 0, 6, p);
        x += icon;
        float actual = p.measureText(text);
        if (actual > number) p.setTextScaleX(number / actual);
        float origin = x + Math.max(0, number - actual);
        if (text.startsWith("+") || text.startsWith("-")) {
            float signWidth = p.measureText(text, 0, 1);
            p.setTextSize(size * .78f);
            c.drawText(text.startsWith("+") ? "+" : "−", origin, 10, p);
            p.setTextSize(size);
            c.drawText(text, 1, text.length(), origin + signWidth, 14, p);
        } else {
            c.drawText(text, origin, 14, p);
        }
        p.setTextScaleX(1);
        p.setTextSize(20);
        p.setColor(MUTED);
        c.drawText(unit, x + number + 6, 14, p);
        p.clearShadowLayer();
        c.restore();
    }
}
