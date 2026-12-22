package com.lushu.plugin;

import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;

/** 三套方案独立记忆内容、顺序、尺寸和条件显示，保留旧版开关。 */
final class StripOptions {
    enum Item {
        POWER("电池功率", "kW", "strip0", true),
        ENERGY("剩余可用能量", "kWh", "stripEnergy", true),
        TEMP("电池平均温度", "°C", "stripTemp", true),
        ENGINE("增程器转速", "rpm", "strip3", true),
        SOC("剩余电量", "%", "strip1", false),
        RANGE("剩余里程", "km", "strip2", false),
        VOLT("电池电压", "V", "stripVolt", false),
        CURRENT("电池电流", "A", "stripCurrent", false),
        USE("近 10 km 平均电耗", "kWh/100km", "stripUse", false);

        final String label, unit, key;
        final boolean initial;
        Item(String label, String unit, String key, boolean initial) {
            this.label = label;
            this.unit = unit;
            this.key = key;
            this.initial = initial;
        }
    }

    static final String TEMP_KEY = "vehicle.drive.averageTemperature";
    static final String USE_KEY = "vehicle.energyRecycle.tenKmAvgUse";
    final List<Item> order = new ArrayList<>();
    final int scale;
    enum Rule {
        ALWAYS("始终显示"), HIDDEN("隐藏"), CHARGE("充电时"), RUN("增程器运行时"),
        LOW("低于"), HIGH("高于");
        final String title;
        Rule(String title) { this.title = title; }
    }

    final boolean bar, gradient, peak, vertical, separators, transparent, followNight;
    final boolean effects, sweep, meters, scan, transitions, glow;
    final int density, intensity, speed;
    final int output, input, thickness, duration;
    private final Rule[] rules = new Rule[Item.values().length];
    private final int[] limits = new int[rules.length];
    private final SharedPreferences sp;
    private final String prefix;
    private final int slot;

    StripOptions(SharedPreferences sp) {
        this.sp = sp;
        slot = sp.getInt("stripSlot", 0);
        prefix = slot == 0 ? "" : "profile" + slot + ".";
        scale = sp.getInt(prefix + "stripScale", 100);
        bar = sp.getBoolean(prefix + "strip4", true);
        vertical = sp.getBoolean(prefix + "vertical", false);
        density = number("density", 1);
        separators = sp.getBoolean(prefix + "separators", true);
        transparent = sp.getBoolean(prefix + "transparent", false);
        followNight = sp.getBoolean(prefix + "followNight", false);
        effects = sp.getBoolean(prefix + "effects", true);
        sweep = sp.getBoolean(prefix + "sweep", true);
        meters = sp.getBoolean(prefix + "meters", true);
        scan = sp.getBoolean(prefix + "scan", true);
        transitions = sp.getBoolean(prefix + "transitions", true);
        glow = sp.getBoolean(prefix + "glow", true);
        intensity = number("intensity", 80);
        speed = number("speed", 100);
        gradient = sp.getBoolean(prefix + "gradient", true);
        peak = sp.getBoolean(prefix + "peak", false);
        output = number("output", 200);
        input = number("input", 80);
        thickness = number("thickness", 5);
        duration = number("duration", 500);
        for (Item item : Item.values()) {
            Rule fallback = !legacyEnabled(item) ? Rule.HIDDEN :
                    item == Item.ENGINE && sp.getBoolean(prefix + "autoEngine", slot != 2)
                            ? Rule.RUN : Rule.ALWAYS;
            rules[item.ordinal()] = Rule.valueOf(sp.getString(prefix + item.key + ".rule", fallback.name()));
            limits[item.ordinal()] = number(item.key + ".limit", defaultLimit(item));
        }
        String saved = sp.getString(prefix + "stripOrder", "");
        for (String name : saved.split(",")) {
            for (Item item : Item.values()) {
                if (item.name().equals(name) && !order.contains(item)) order.add(item);
            }
        }
        for (Item item : Item.values()) if (!order.contains(item)) order.add(item);
    }

    private int defaultLimit(Item item) {
        switch (item) {
            case SOC: return 20;
            case RANGE: return 50;
            case TEMP: return 40;
            case ENERGY: return 5;
            case ENGINE: return 1500;
            case VOLT: return 350;
            default: return 0;
        }
    }

    Rule rule(Item item) { return rules[item.ordinal()]; }
    int limit(Item item) { return limits[item.ordinal()]; }
    boolean enabled(Item item) { return rule(item) != Rule.HIDDEN; }

    String summary(Item item) {
        Rule rule = rule(item);
        if (rule == Rule.LOW || rule == Rule.HIGH)
            return rule.title + " " + limit(item) + " " + item.unit;
        return rule.title;
    }

    void save(Item item, Rule rule, int threshold) {
        String key = prefix + item.key;
        sp.edit().putString(key + ".rule", rule.name()).putInt(key + ".limit", threshold).apply();
    }

    private int number(String key, int fallback) {
        return sp.getInt(prefix + key, fallback);
    }

    void setNumber(String key, int value) {
        sp.edit().putInt(prefix + key, value).apply();
    }

    private boolean legacyEnabled(Item item) {
        boolean initial = item.initial;
        if (slot == 1) initial = item == Item.POWER || item == Item.ENGINE;
        if (slot == 2) initial = item == Item.POWER || item == Item.SOC || item == Item.RANGE || item == Item.ENGINE;
        return sp.getBoolean(prefix + item.key, initial);
    }

    void toggle(String key, boolean on) {
        sp.edit().putBoolean(prefix + key, on).apply();
    }

    void move(int from, int to) {
        order.add(to, order.remove(from));
        sp.edit().putString(prefix + "stripOrder", android.text.TextUtils.join(",", order)).apply();
    }
}
