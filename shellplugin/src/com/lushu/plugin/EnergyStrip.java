package com.lushu.plugin;

import android.content.Context;
import android.graphics.*;
import android.view.View;
import android.view.animation.AnimationUtils;

/** 电池流入为正。温度和转速共用右栏，数字与单位整体居中。 */
final class EnergyStrip extends View {
    private static final float CELL = 430f / 3;
    private static final int WHITE = 0xfff1f7ff, MUTED = PowerDisplay.MUTED, AMBER = 0xffffb95d;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final StripEffects fx = new StripEffects();
    private final Path clip = new Path();
    private static final int HEIGHT = 88;
    private final Typeface face = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Typeface bold = Typeface.create(face, 600, false);
    private final Typeface regular = Typeface.DEFAULT;
    private LinearGradient divider, edge;
    private boolean dark;
    private int foreground, secondary, amber;
    private LinearGradient surface;
    private float scale = 1;
    private boolean charging, motor, full;
    private long switchAt = -10000, warningAt = -10000;
    private int warning;
    private String powerText = "—";
    private final Reading power = new Reading(), energy = new Reading(), temp = new Reading(),
            rpm = new Reading(), soc = new Reading();

    private static class Reading {
        float from, target = Float.NaN;
        long start;
        int duration, last = Integer.MIN_VALUE;
        String text = "—";

        boolean set(float next, long now, int ms) {
            if (Float.compare(target, next) == 0) return false;
            from = at(now);
            target = next;
            start = now;
            duration = Float.isFinite(from) && Float.isFinite(next) ? ms : 0;
            return true;
        }

        boolean moving(long now) { return now - start < duration; }

        float at(long now) {
            if (!moving(now)) return target;
            float t = (now - start) / (float)duration;
            return from + (target - from) * t * t * (3 - 2 * t);
        }

        String format(long now, boolean integer) {
            float value = at(now);
            int n = Float.isFinite(value) ? Math.round(value * (integer ? 1 : 10)) : Integer.MIN_VALUE;
            if (n != last) {
                last = n;
                if (n == Integer.MIN_VALUE) text = "—";
                else if (integer) text = Integer.toString(n);
                else text = (n < 0 ? "-" : "")
                        + Math.abs(n) / 10 + "." + Math.abs(n) % 10;
            }
            return text;
        }
    }

    EnergyStrip(Context context) {
        super(context);
        p.setFontFeatureSettings("tnum");
        clip.addRoundRect(0, 0, 430, HEIGHT, 19, 19, Path.Direction.CW);
        setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), 19 * v.getWidth() / 430f);
            }
        });
        setElevation(8);
        style(1, FloatingPanel.DEFAULT_ALPHA / 100f, true);
    }

    void style(float size, float opacity, boolean dark) {
        this.dark = dark;
        fx.light = !dark;
        foreground = dark ? WHITE : 0xff182230;
        secondary = dark ? 0xffb0c0d5 : 0xff526173;
        amber = dark ? AMBER : 0xffa74900;
        divider = new LinearGradient(0, 21, 0, 55, dark
                ? new int[]{0xffffff, 0x56ffffff, 0xffffff}
                : new int[]{0x00364a64, 0x66364a64, 0x00364a64}, null, Shader.TileMode.CLAMP);
        edge = new LinearGradient(0, 0, 0, HEIGHT, dark
                ? new int[]{0x89ffffff, 0x15ffffff, 0x66000000}
                : new int[]{0x65a6bbd4, 0x5095aac1, 0x88849ab3}, null, Shader.TileMode.CLAMP);
        scale = size;
        int alpha = Math.round(255 * opacity) << 24;
        surface = new LinearGradient(0, 0, 38, HEIGHT, alpha | (dark ? 0x293a4d : 0xffffff),
                alpha | (dark ? 0x111b28 : 0xeaf1fa), Shader.TileMode.CLAMP);
        requestLayout();
        invalidate();
    }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(resolveSize(Math.round(430 * scale), w), resolveSize(Math.round(HEIGHT * scale), h));
    }

    void update(float kw, float kwh, float temperature, int level, int engineRpm, boolean plugged) {
        long now = AnimationUtils.currentAnimationTimeMillis();
        boolean changed = charging != plugged;
        if (changed || !Float.isFinite(kw)) fx.reset();
        charging = plugged;
        if (Float.compare(kw, power.target) != 0) powerText = PowerDisplay.value(kw);
        if (motor != (engineRpm > 0)) {
            motor = engineRpm > 0;
            switchAt = engineRpm < 0 ? -10000 : now;
            changed = true;
        }
        int next = level < 0 ? 0 : level < 10 ? 2 : level < 20 ? 1 : 0;
        boolean filled = plugged && level == 100;
        if (next > warning || (filled && !full)) warningAt = now;
        else if (next < warning || (full && !filled)) warningAt = -10000;
        warning = next;
        full = filled;
        changed |= power.set(kw, now, changed || charging ? 0 : 160);
        changed |= energy.set(kwh, now, 700);
        changed |= temp.set(temperature, now, 900);
        changed |= soc.set(level < 0 ? Float.NaN : level, now, 700);
        if (motor) changed |= rpm.set(engineRpm, now, 0);
        if (changed) invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        long now = AnimationUtils.currentAnimationTimeMillis();
        int saved = c.save();
        float zoom = Math.min(getWidth()/430f, getHeight()/(float)HEIGHT);
        c.translate((getWidth()-430*zoom)/2, (getHeight()-HEIGHT*zoom)/2);
        c.scale(zoom, zoom);
        c.clipPath(clip);
        p.setColor(WHITE);
        p.setShader(surface);
        c.drawRect(0,0,430,HEIGHT,p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.25f);
        p.setShader(edge);
        c.drawRoundRect(.65f,.65f,429.35f,HEIGHT-.65f,19,19,p);
        p.setStyle(Paint.Style.FILL);
        p.setShader(divider);
        for (int i = 1; i < 3; i++) c.drawRect(i*CELL-.65f, HEIGHT/2-23, i*CELL+.65f, HEIGHT/2+11, p);
        p.setShader(null);

        float kw = power.at(now);
        int tone = PowerDisplay.color(power.target, charging);
        int battery = warning == 2 ? (dark ? 0xffff796f : 0xffbc2633) : warning == 1 ? amber : foreground;
        if (tone != MUTED) {
            float powerLevel=Math.min(1,Math.abs(kw)/100f);
            float light=charging?.08f*(float)Math.sin(now*.002):0;
            fx.halo(c, CELL*.5f,HEIGHT,118,tone,.34f+powerLevel*.2f+light);
        }
        if (warning>0) fx.halo(c,215,HEIGHT,98,battery,.16f);
        float alert = (now - warningAt) / 1200f;
        if (alert < 1) {
            float pulse = (float)Math.sin(Math.PI * (full ? 1 : 2) * alert);
            fx.halo(c, CELL*1.5f, 44, 96, full ? tone : battery, .38f * pulse * pulse);
        }
        float t = Math.min(1, (now - switchAt) / 300f);
        if (motor) fx.halo(c, CELL*2.5f, 0, 84, AMBER, .13f + .25f * Math.max(0, 1-(now-switchAt)/1100f));
        cell(c, powerText, "kW", 0, 40, contrast(tone), 1, 0);
        cell(c, energy.format(now, false), "kWh", 1, 36, battery, 1, 0);
        float mix = motor ? t : 1-t;
        if (mix < 1) cell(c, temp.format(now, false), "°C", 2, 36, foreground, 1-mix, -14*mix);
        if (mix > 0) cell(c, rpm.format(now, true), "rpm", 2, 35, amber, mix, 14*(1-mix));

        float fraction = PowerDisplay.fraction(kw, charging, soc.at(now));
        c.translate(0, HEIGHT - 100); // 功率条基准坐标为 100px 高，保持底边距 13px。
        boolean bar = Float.isFinite(fraction) && fx.bar(c, now, fraction, charging, full, contrast(PowerDisplay.color(kw, charging)));
        c.restoreToCount(saved);
        boolean active = power.moving(now) || energy.moving(now) || (motor ? rpm : temp).moving(now)
                || (charging && soc.moving(now)) || t < 1 || alert < 1 || (motor && now-switchAt < 1100);
        if ((active || bar) && isShown()) postInvalidateDelayed(active ? 33 : charging ? 80 : 50);
    }

    private int contrast(int tone) {
        if (dark) return tone;
        if (tone == PowerDisplay.BLUE) return 0xff1157b6;
        if (tone == PowerDisplay.GREEN) return 0xff006b46;
        if (tone == PowerDisplay.CYAN) return 0xff006875;
        return secondary;
    }

    private void cell(Canvas c, String value, String unit, int column, float size,
                      int color, float opacity, float offset) {
        boolean missing = "—".equals(value);
        p.setTypeface(regular);
        p.setTextSize(16);
        float suffix = missing ? 0 : 4 + p.measureText(unit);
        p.setTypeface(column==0?bold:face);
        p.setTextSize(size);
        float number = p.measureText(value);
        float width = number + suffix;
        float fit = Math.min(1, (CELL - 14) / width);
        c.save();
        c.translate((column + .5f) * CELL, HEIGHT/2f - 7 + offset);
        c.scale(fit, fit);
        p.setColor(missing ? (dark ? MUTED : secondary) : color);
        p.setAlpha(Math.round(255 * opacity));
        c.drawText(value, -width / 2, 13, p);
        if (!missing) {
            p.setTypeface(regular);
            p.setTextSize(16);
            p.setColor(secondary);
            p.setAlpha(Math.round(255 * opacity));
            c.drawText(unit, number + 4 - width / 2, 12, p);
        }
        c.restore();
    }
}
