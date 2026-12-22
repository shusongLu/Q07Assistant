package com.lushu.plugin;

/** 功率以电池为参照，负值为输出。量程只作用于条长，不能反算读数。 */
final class PowerDisplay {
    static final float OUTPUT_KW = 150f, RECOVERY_KW = 80f;
    static final int BLUE = 0xff64c6ff, GREEN = 0xff45f2b3, CYAN = 0xff41f5ec, MUTED = 0xffa6b6c9;

    static float fraction(float kw, boolean charging, float soc) {
        if (charging) return soc >= 0 && soc <= 100 ? soc / 100f : Float.NaN;
        if (!Float.isFinite(kw)) return Float.NaN;
        if (Math.abs(kw) < .05f) return 0;
        return Math.max(-1f, Math.min(1f, -kw / (kw < 0 ? OUTPUT_KW : RECOVERY_KW)));
    }

    static int color(float kw, boolean charging) {
        if (charging) return CYAN;
        return kw >= .05f ? GREEN : kw <= -.05f ? BLUE : MUTED;
    }

    static String value(float kw) {
        if (!Float.isFinite(kw)) return "—";
        long tenths = Math.round(Math.abs((double)kw) * 10);
        if (tenths == 0) return "0.0";
        return (kw > 0 ? "+" : "-") + tenths / 10 + "." + tenths % 10;
    }
}
