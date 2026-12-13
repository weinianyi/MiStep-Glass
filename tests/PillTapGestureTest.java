package com.jiusis.mistep;

/**
 * Regression tests for the spy pill-tap recognizer (v1.0.33).
 * Band mirrors the device pill touch band (1200x2670): visual pill
 * y 2529..2636, band y 2506..2659; icon centre y=2582 is inside
 * the bottom system-gesture area where host delivery fails.
 */
public final class PillTapGestureTest {
    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
    }

    private static final int[] BAND = {24, 2506, 1176, 2659};
    private static final int LIMIT = 96; // 32dp at density 3
    private static final long MAX_HELD = 800L;

    public static void main(String[] args) {
        PillTapGesture g = new PillTapGesture();

        // Clean tap on the icon centre fires.
        check(g.down(0, 1, 600, 2582, 1000, BAND) == PillTapGesture.DOWN_IN_BAND,
                "down on icon centre in band");
        check(g.move(0, 1, 604, 2578, LIMIT) == PillTapGesture.NONE, "jitter ok");
        check(g.up(0, 1, 604, 2578, 1150, BAND, LIMIT, MAX_HELD) == PillTapGesture.TAP,
                "icon centre tap fires");

        // Tap above the icons (host-delivered zone) also recognized;
        // host dedupe decides who executes.
        check(g.down(0, 1, 200, 2535, 2000, BAND) == PillTapGesture.DOWN_IN_BAND,
                "down above icon in band");
        check(g.up(0, 1, 200, 2535, 2100, BAND, LIMIT, MAX_HELD) == PillTapGesture.TAP,
                "above-icon tap recognized");

        // DOWN outside the band never arms: main window, below band,
        // side margins, no band (workspace inactive / tablet).
        check(g.down(0, 1, 600, 2400, 3000, BAND) == PillTapGesture.NONE, "main down ignored");
        check(g.down(0, 1, 600, 2665, 3000, BAND) == PillTapGesture.NONE, "below band ignored");
        check(g.down(0, 1, 10, 2582, 3000, BAND) == PillTapGesture.NONE, "margin ignored");
        check(g.down(0, 1, 600, 2582, 3000, null) == PillTapGesture.NONE, "no band ignored");
        check(g.down(0, 2, 600, 2582, 3000, BAND) == PillTapGesture.NONE, "two fingers ignored");
        check(!g.active(), "inactive after ignored downs");

        // Swipe-up intent (drift past limit) cancels, never taps.
        g.down(0, 1, 600, 2582, 4000, BAND);
        check(g.move(0, 1, 600, 2582 - LIMIT - 1, LIMIT) == PillTapGesture.CANCELLED,
                "swipe-up drift cancels");
        check(g.up(0, 1, 600, 2400, 4200, BAND, LIMIT, MAX_HELD) == PillTapGesture.NONE,
                "no tap after drift cancel");

        // Horizontal drift cancels too.
        g.down(0, 1, 600, 2582, 5000, BAND);
        check(g.move(0, 1, 600 + LIMIT + 1, 2582, LIMIT) == PillTapGesture.CANCELLED,
                "horizontal drift cancels");

        // Long hold is not a tap.
        g.down(0, 1, 600, 2582, 6000, BAND);
        check(g.up(0, 1, 600, 2582, 6000 + MAX_HELD + 1, BAND, LIMIT, MAX_HELD)
                == PillTapGesture.CANCELLED, "long hold not a tap");
        g.down(0, 1, 600, 2582, 7000, BAND);
        check(g.up(0, 1, 600, 2582, 7000 + MAX_HELD, BAND, LIMIT, MAX_HELD)
                == PillTapGesture.TAP, "held edge still a tap");

        // Release far from DOWN / outside band x-range cancels.
        g.down(0, 1, 600, 2582, 8000, BAND);
        check(g.up(0, 1, 600, 2582 - LIMIT - 1, 8100, BAND, LIMIT, MAX_HELD)
                == PillTapGesture.CANCELLED, "release drift cancels");
        g.down(0, 1, 100, 2582, 9000, BAND);
        check(g.up(0, 1, 10, 2582, 9100, BAND, LIMIT, MAX_HELD)
                == PillTapGesture.CANCELLED, "release outside band cancels");

        // Wrong pointer / second finger / cancel stream.
        g.down(1, 1, 600, 2582, 10000, BAND);
        check(g.move(0, 1, 600, 2582, LIMIT) == PillTapGesture.CANCELLED,
                "wrong pointer cancels");
        g.down(0, 1, 600, 2582, 11000, BAND);
        check(g.move(0, 2, 600, 2582, LIMIT) == PillTapGesture.CANCELLED,
                "second finger cancels");
        g.down(0, 1, 600, 2582, 12000, BAND);
        check(g.cancel() == PillTapGesture.CANCELLED, "cancel stream");
        check(g.cancel() == PillTapGesture.NONE, "cancel idempotent");

        // Band edges are inclusive.
        check(g.down(0, 1, BAND[0], BAND[1], 13000, BAND) == PillTapGesture.DOWN_IN_BAND,
                "band top-left edge in");
        check(g.up(0, 1, BAND[0], BAND[1], 13100, BAND, LIMIT, MAX_HELD)
                == PillTapGesture.TAP, "band edge tap");
        check(g.down(0, 1, BAND[2], BAND[3], 14000, BAND) == PillTapGesture.DOWN_IN_BAND,
                "band bottom-right edge in");
        g.reset();

        System.out.println("PillTapGestureTest OK");
    }
}
