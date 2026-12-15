package com.jiusis.mistep;

public final class RefreshRatePolicyTest {
    private static void eq(float want, float got, String what) {
        if (Math.abs(want - got) > 0.01f)
            throw new AssertionError(what + " want=" + want + " got=" + got);
    }

    public static void main(String[] args) {
        eq(120f, RefreshRatePolicy.desiredRate(true, true, true, false, false, 120f),
                "visible workspace locks max");
        eq(0f, RefreshRatePolicy.desiredRate(false, true, true, false, false, 120f),
                "option off restores system");
        eq(0f, RefreshRatePolicy.desiredRate(true, false, true, false, false, 120f),
                "exit restores system");
        eq(0f, RefreshRatePolicy.desiredRate(true, true, false, false, false, 120f),
                "screen off restores system");
        eq(0f, RefreshRatePolicy.desiredRate(true, true, true, true, false, 120f),
                "keyguard restores system");
        eq(0f, RefreshRatePolicy.desiredRate(true, true, true, false, true, 120f),
                "battery saver wins, no lock");
        eq(0f, RefreshRatePolicy.desiredRate(true, true, true, false, false, 0f),
                "unknown rate no lock");
        float[] rates = {60f, 90f, 120f, 144f};
        int[] widths = {1080, 1080, 1080, 720};
        int[] heights = {2400, 2400, 2400, 1600};
        eq(120f, RefreshRatePolicy.maxRate(rates, widths, heights, 1080, 2400),
                "max at current resolution, not a lower-res mode");
        eq(144f, RefreshRatePolicy.maxRate(rates, widths, heights, 999, 999),
                "fallback to overall max");
        eq(0f, RefreshRatePolicy.maxRate(null, null, null, 1080, 2400), "null modes");
        System.out.println("RefreshRatePolicyTest OK");
    }
}
