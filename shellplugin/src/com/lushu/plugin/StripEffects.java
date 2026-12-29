package com.lushu.plugin;

import android.graphics.*;
import android.util.SparseArray;

/** 只缓存固定状态色。所有位置使用 430 × 100 的设计坐标。 */
final class StripEffects {
    boolean light;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final SparseArray<RadialGradient> halos = new SparseArray<>();
    private final LinearGradient streak = new LinearGradient(0, 0, 1, 0,
            0x00edffff, 0xffedffff, Shader.TileMode.CLAMP);
    private final LinearGradient fade = new LinearGradient(0, 0, 1, 0,
            0x66ffffff, 0xffffffff, Shader.TileMode.CLAMP);
    private long lastFrame, trailAt, crossing = -10000;
    private float phase, previous, trail;
    private int direction;

    void halo(Canvas c, float x, float y, float radius, int color, float strength) {
        if (strength <= 0) return;
        RadialGradient shader = halos.get(color);
        if (shader == null) {
            shader = new RadialGradient(0, 0, 1, color, color & 0xffffff, Shader.TileMode.CLAMP);
            halos.put(color, shader);
        }
        c.save();
        c.translate(x, y);
        c.scale(radius, radius);
        p.setShader(shader);
        p.setAlpha(Math.round((light ? 104 : 204) * strength));
        c.drawRect(-1, -1, 1, 1, p);
        p.setShader(null);
        c.restore();
    }

    void reset() {
        previous = trail = phase = 0;
        direction = 0;
        crossing = -10000;
        lastFrame = 0;
    }

    boolean bar(Canvas c, long now, float fraction, boolean charging, boolean full, int color) {
        return bar(c, now, fraction, charging, full, color, 215, 191, 191);
    }

    /**
     * 零点可在轨道内偏移的条形：非充电时零点在 center，左右按 leftLen/rightLen 映射各自量程。
     * 充电仍然从轨道左端按电量百分比铺满整条。
     */
    boolean bar(Canvas c, long now, float fraction, boolean charging, boolean full, int color,
                float center, float leftLen, float rightLen) {
        float start = charging ? 24 : center;
        float length = charging ? fraction * 382f
                : (fraction >= 0 ? fraction * rightLen : fraction * leftLen);
        float end = start + length;
        float strength = Math.abs(fraction);
        float dt = Math.min(100, now - lastFrame);
        lastFrame = now;
        int sign = (int) Math.signum(length);
        if (!charging && sign != 0 && direction != sign) {
            if (direction != 0) crossing = now;
            direction = sign;
            phase = trail = 0;
        }
        p.setColor(light ? 0x16405e82 : 0x52000000);
        c.drawRoundRect(23,83.5f,407,91,4,4,p);
        p.setColor(light ? 0x31405e82 : 0x35ffffff);
        c.drawRoundRect(24, 84.5f, 406, 89.5f, 2.5f, 2.5f, p);
        if (!charging && previous * length >= 0 && Math.abs(previous) > Math.abs(length)
                && (now - trailAt >= 300 || Math.abs(previous) > Math.abs(trail))) {
            trail = previous;
            trailAt = now;
        }
        previous = length;
        float remaining = 1 - (now - trailAt) / 300f;
        boolean ghost = !charging && remaining > 0 && Math.abs(trail) > Math.abs(length);
        if (ghost) {
            p.setColor(trail < 0 ? PowerDisplay.GREEN : PowerDisplay.BLUE);
            p.setAlpha((int)(95 * remaining));
            float tip = end + (start + trail - end) * remaining;
            c.drawRect(Math.min(end, tip), 85, Math.max(end, tip), 89, p);
        }
        boolean moving = length != 0 && !full;
        if (length != 0) {
            if (moving) phase = (phase + dt * (charging ? .00036f - strength * .00014f
                    : .00065f + strength * .0012f)) % 1;
            float pulse = charging && !full ? .13f * (float)Math.sin(phase * 6.283) : 0;
            halo(c, end, 87, 32 + 22 * strength, color, .5f + .2f * strength + pulse);
            p.setColor(color); p.setAlpha(58);
            c.drawRoundRect(Math.min(start,end),82,Math.max(start,end),92,5,5,p);
            c.save();
            c.translate(start, 87);
            c.scale(length, 1);
            p.setColor(color);
            c.drawRect(0, -2.5f, 1, 2.5f, p);
            p.setShader(fade);
            p.setAlpha(63);
            c.drawRect(0, -2.5f, 1, 2.5f, p);
            p.setShader(null);
            c.restore();
            if (moving) {
                // 输出向右，回收从左端汇入中心。
                c.save();
                c.translate(Math.min(start, end), 87);
                c.scale(Math.abs(length), 1);
                c.clipRect(0, -2.5f, 1, 2.5f);
                c.translate(phase * 1.4f - .4f, 0);
                c.scale(.4f, 1);
                p.setShader(streak);
                p.setAlpha(230);
                c.drawRect(0, -2.5f, 1, 2.5f, p);
                p.setShader(null);
                c.restore();
            }
            p.setColor(light ? 0xff183450 : 0xffe7ffff);
            if (charging) c.drawCircle(end, 87, 3.5f, p);
            else c.drawRect(end - 1, 84, end + 1, 90, p);
        }
        float flash = Math.max(0, 1 - (now - crossing) / 240f);
        if (!charging) {
            halo(c, center, 87, 22, Color.WHITE, .23f + flash * .55f);
            p.setColor(light ? 0xff183450 : Color.WHITE);
            c.drawCircle(center, 87, 3.9f + flash, p);
        }
        return moving || ghost || flash > 0;
    }
}
