package com.lushu.plugin;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.SparseArray;

/** 每个悬浮窗独立记录状态边沿。重复上报同一读数不会重新触发动画。 */
final class StripEffects {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final SparseArray<RadialGradient> halos = new SparseArray<>();
    private final LinearGradient streak = new LinearGradient(0, 0, 1, 0,
            0x00edffff, 0xffedffff, Shader.TileMode.CLAMP);
    private long surge = -10000, motor = -10000, battery = -10000, charge = -10000;
    private float lastSweep = Float.NaN;
    private StripOptions options;
    private long now;
    private boolean charging, full, running, again;
    private int warning;

    void update(long time, float kw, float rpm, float soc, boolean plugged) {
        if (plugged && !charging) charge = time;
        if ((rpm > 0) != running) motor = time;
        running = rpm > 0;
        int level = soc < 10 ? 2 : soc < 20 ? 1 : 0;
        boolean filled = plugged && soc == 100;
        if (level > warning || (filled && !full)) battery = time;
        else if (level < warning) battery = -10000;
        warning = level;
        full = filled;
        if (!Float.isFinite(kw) || Math.abs(kw) < .05f || plugged) {
            lastSweep = Float.NaN;
            surge = -10000;
        } else if (!Float.isFinite(lastSweep) || kw * lastSweep < 0
                || (Math.abs(kw - lastSweep) >= 8 && time - surge >= 1200)) {
            surge = time;
            lastSweep = kw;
        }
        charging = plugged;
    }

    void begin(StripOptions style, long time) {
        options = style;
        now = time;
        again = false;
    }

    boolean animating() { return again; }

    private float elapsed(long start) {
        return Math.max(0, now - start) * (options.speed / 100f);
    }

    private float progress(long start, int duration) {
        if (!options.transitions) return 1;
        float t = Math.min(1, elapsed(start) / duration);
        again |= t < 1;
        return t;
    }

    private static float ease(float t) {
        float k = 1 - Math.min(1, Math.max(0, t));
        return 1 - k * k * k;
    }

    // 仅缓存固定状态色，避免为数值过渡的每一帧分配渐变。
    void halo(Canvas c, float x, float y, float radius, int color, float strength) {
        if (!options.glow || options.intensity == 0 || options.transparent || strength <= 0) return;
        RadialGradient shader = halos.get(color);
        if (shader == null) {
            shader = new RadialGradient(0, 0, 1, color, color & 0xffffff, Shader.TileMode.CLAMP);
            halos.put(color, shader);
        }
        c.save();
        c.translate(x, y);
        c.scale(radius, radius);
        paint.setShader(shader);
        paint.setAlpha(Math.round(255 * strength * options.intensity / 100f));
        c.drawRect(-1, -1, 1, 1, paint);
        paint.setShader(null);
        c.restore();
    }

    void motorHalo(Canvas c, float x, float y, int color) {
        halo(c, x, y, 84, color, .13f + .25f * (1 - progress(motor, 1100)));
    }

    void batteryHalo(Canvas c, float x, float y, int color) {
        if (warning == 0 && !full) return;
        float t = progress(battery, 1100);
        float pulse = t == 1 ? 0 : (float) Math.pow(Math.sin(Math.PI * (full ? 1 : 2) * t), 2);
        halo(c, x, y, 105, color, (full ? 0 : warning == 2 ? .24f : .12f) + .34f * pulse);
    }

    void motorIcon(Canvas c, float x, float rpm, int color) {
        paint.setColor(color);
        if (!running) {
            halo(c, x + 6, 0, 20, color, .48f);
            paint.setColor(color);
            paint.setAlpha(Math.round(255 * ease(progress(motor, 350))));
            c.drawCircle(x + 6, 0, 5.5f, paint);
            return;
        }
        float t = progress(motor, 630) * 630;
        float height = 20 + 9 * Math.min(1, rpm / 2800);
        for (int i = 0; i < 3; i++) {
            float h = height * (.44f + .27f * i) * (.25f + .75f * ease((t - i * 110) / 410));
            float left = x + 7.5f * i;
            c.drawRoundRect(left, 13 - h, left + 4.5f, 13, 1.5f, 1.5f, paint);
        }
    }

    float chargeProgress() {
        return ease(progress(charge, 540));
    }

    private float phase() {
        if (charging && !full) {
            again = true;
            return (elapsed(charge) % 2700) / 2700;
        }
        if (charging) return 1;
        float t = (elapsed(surge) - 200) / 690;
        again |= t < 1;
        return t;
    }

    private void sweep(Canvas c, float width, float half) {
        float t = phase();
        if (t <= 0 || t >= 1) return;
        float tail = width * Math.max(0, t - .36f);
        c.save();
        c.translate(tail, 0);
        c.scale(width * t - tail, 1);
        paint.setShader(streak);
        paint.setAlpha(Math.round(255 * Math.min(1, (1 - t) * 7)));
        c.drawRect(0, -half, 1, half, paint);
        paint.setShader(null);
        c.restore();
    }

    void batteryScan(Canvas c, float x, float length) {
        if (!charging || !options.scan || full || length < 1) return;
        c.save();
        c.translate(x, -.5f);
        sweep(c, length, 5.5f);
        c.restore();
    }

    // 与功率条共用旋转坐标系。负方向只需镜像一次，竖向时流光也随之转向。
    void bar(Canvas c, float start, float end, float half, int color) {
        float length = Math.abs(end - start);
        if (length < .6f) return;
        halo(c, end, 87, 44, color, .43f);
        c.save();
        c.translate(start, 87);
        if (end < start) c.scale(-1, 1);
        if (options.sweep) sweep(c, length, half);
        paint.setColor(0xffe7ffff);
        c.drawRoundRect(length - 1, -half * 1.3f, length + 1, half * 1.3f, 1, 1, paint);
        c.restore();
    }
}
