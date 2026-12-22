package com.lushu.plugin;

public class TestPowerDisplay {
    private static void check(float kw, float bar, String text) {
        if (PowerDisplay.fraction(kw, false, 72) != bar || !PowerDisplay.value(kw).equals(text))
            throw new AssertionError(kw);
    }

    public static void main(String[] args) {
        check(-75, .5f, "-75.0");
        check(-150, 1, "-150.0");
        check(-186.4f, 1, "-186.4");
        check(40, -.5f, "+40.0");
        check(80, -1, "+80.0");
        check(96.8f, -1, "+96.8");
        check(0, 0, "0.0");
        if (PowerDisplay.fraction(62.8f, true, 72) != .72f
                || PowerDisplay.fraction(5, true, 100) != 1
                || !Float.isNaN(PowerDisplay.fraction(50, true, -1))
                || !Float.isNaN(PowerDisplay.fraction(Float.NaN, false, 80))
                || !PowerDisplay.value(Float.NaN).equals("—")) throw new AssertionError();
        System.out.println("PowerDisplay OK");
    }
}
