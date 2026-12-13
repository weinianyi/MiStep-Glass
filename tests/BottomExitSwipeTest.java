package com.jiusis.mistep;

public final class BottomExitSwipeTest {
    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
    }

    public static void main(String[] args) {
        BottomExitSwipe swipe = new BottomExitSwipe();
        // Down above the gesture strip: never a candidate (app scrolling).
        swipe.down(0, 1, 500, 1500, 1000, 0, 1900, 920);
        check(!swipe.active(), "down above strip ignored");
        check(swipe.move(0, 1, 500, 1300, 1100, 20, 100, 100) == BottomExitSwipe.NONE,
                "no arm from app scroll");
        check(!swipe.releaseHome(), "no home from app scroll");

        // Quick swipe-up + release: home, no recents.
        swipe.down(0, 1, 500, 1950, 1000, 0, 1900, 920);
        check(swipe.active(), "down in strip candidate");
        check(swipe.move(0, 1, 505, 1920, 1050, 20, 100, 100) == BottomExitSwipe.INTENT,
                "early upward intent pilfers before native monitor");
        check(swipe.move(0, 1, 506, 1910, 1070, 20, 100, 100) == BottomExitSwipe.NONE,
                "intent fires once");
        check(swipe.move(0, 1, 510, 1830, 1120, 20, 100, 100) == BottomExitSwipe.ARMED,
                "upward swipe arms");
        check(!swipe.holdReady(1200, 60), "hold not ready early");
        check(swipe.releaseHome(), "quick release goes home");
        check(!swipe.active(), "consumed after release");

        // Swipe-up + hold still: recents once, release is not home.
        swipe.down(0, 1, 500, 1950, 2000, 0, 1900, 920);
        check(swipe.move(0, 1, 500, 1830, 2120, 20, 100, 100) == BottomExitSwipe.ARMED,
                "hold swipe arms");
        swipe.move(0, 1, 502, 1828, 2300, 20, 100, 100);
        check(!swipe.holdReady(2400, 60), "hold waits full duration");
        check(swipe.holdReady(2480, 60), "hold fires recents");
        check(!swipe.holdReady(2600, 60), "hold fires once");
        check(!swipe.releaseHome(), "release after hold is not home");

        // Swipe-up, keep moving, then stop: hold fires after stillness.
        swipe.down(0, 1, 500, 1950, 3000, 0, 1900, 920);
        swipe.move(0, 1, 500, 1830, 3100, 20, 100, 100);
        swipe.move(0, 1, 500, 1700, 3400, 20, 100, 100);
        check(!swipe.holdReady(3450, 60), "moving finger defers hold");
        check(swipe.holdReady(3550, 60), "still finger fires hold");
        swipe.reset();

        // Horizontal drift rejects; slow drag rejects; two fingers ignored.
        swipe.down(0, 1, 500, 1950, 4000, 0, 1900, 920);
        check(swipe.move(0, 1, 650, 1830, 4100, 20, 100, 100) == BottomExitSwipe.NONE,
                "drift rejects");
        check(!swipe.active(), "drift resets");
        swipe.down(0, 1, 500, 1950, 5000, 0, 1900, 920);
        check(swipe.move(0, 1, 500, 1830, 5800, 20, 100, 100) == BottomExitSwipe.NONE,
                "slow drag rejects");
        swipe.down(0, 2, 500, 1950, 6000, 0, 1900, 920);
        check(!swipe.active(), "two fingers ignored");
        swipe.down(1, 1, 500, 1950, 7000, 0, 1900, 920);
        check(swipe.move(0, 1, 500, 1830, 7100, 20, 100, 100) == BottomExitSwipe.NONE,
                "wrong pointer rejects");

        // Down outside main x-range never candidates (side column/pill edge).
        swipe.down(0, 1, 100, 1950, 7500, 243, 1900, 902);
        check(!swipe.active(), "down outside main x ignored");

        // Downward move never arms; release below threshold is not home.
        swipe.down(0, 1, 500, 1950, 8000, 0, 1900, 920);
        check(swipe.move(0, 1, 500, 2030, 8100, 20, 100, 100) == BottomExitSwipe.NONE,
                "downward no arm");
        check(!swipe.releaseHome(), "below threshold release not home");
        // Jitter MOVEs while holding must not defer hold forever:
        // continuous small moves, hold fires on schedule.
        swipe.down(0, 1, 500, 1950, 9000, 0, 1900, 920);
        check(swipe.move(0, 1, 500, 1830, 9120, 20, 100, 100) == BottomExitSwipe.ARMED,
                "jitter hold arms");
        for (int i = 1; i <= 10; i++)
            swipe.move(0, 1, 500 + (i % 3), 1830 - (i % 2), 9120 + i * 40, 20, 100, 100);
        check(swipe.holdReady(9500, 60), "jitter hold fires");
        check(!swipe.releaseHome(), "jitter hold release not home");

        // Slow swipe-hold after INTENT pilfer: arming after 700ms works.
        swipe.down(0, 1, 500, 1950, 10000, 0, 1900, 920);
        check(swipe.move(0, 1, 500, 1920, 10100, 20, 100, 100) == BottomExitSwipe.INTENT,
                "slow hold intent");
        check(swipe.move(0, 1, 500, 1830, 10900, 20, 100, 100) == BottomExitSwipe.ARMED,
                "slow pilfered swipe still arms");
        check(swipe.holdReady(11300, 60), "slow hold fires");

        // Duplicate MOVE delivery (pre-binder + main path) is ignored.
        swipe.down(0, 1, 500, 1950, 12000, 0, 1900, 920);
        swipe.move(0, 1, 500, 1830, 12120, 20, 100, 100);
        check(swipe.move(0, 1, 500, 1830, 12120, 20, 100, 100) == BottomExitSwipe.NONE,
                "duplicate move ignored");
        check(swipe.holdReady(12500, 60), "hold after duplicate fires");
        System.out.println("BottomExitSwipeTest OK");
    }
}
