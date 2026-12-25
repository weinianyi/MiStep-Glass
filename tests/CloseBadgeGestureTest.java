package com.jiusis.mistep;

public final class CloseBadgeGestureTest {
    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
    }

    public static void main(String[] args) {
        CloseBadgeGesture g = new CloseBadgeGesture();

        // Quick tap: never fires, tap-to-swap unaffected.
        g.down(0, 1, 500, 800, 1000);
        check(g.active(), "candidate on down");
        check(!g.ready(1200), "not ready before long press");
        g.reset();
        check(!g.ready(2000), "released tap never fires");

        // Hold still: fires once at 450ms.
        g.down(0, 1, 500, 800, 2000);
        check(g.move(0, 1, 505, 803, 24), "small jitter keeps candidate");
        check(!g.ready(2449), "not ready at 449ms");
        check(g.ready(2450), "fires at 450ms");
        check(!g.ready(3000), "fires only once");
        check(g.fired(), "fired state retained until reset");

        // Drift past slop cancels (scroll / dismiss swipe).
        g.down(0, 1, 500, 800, 4000);
        check(!g.move(0, 1, 540, 800, 24), "horizontal drift cancels");
        check(!g.ready(5000), "cancelled press never fires");
        g.down(0, 1, 500, 800, 6000);
        check(!g.move(0, 1, 500, 760, 24), "vertical drift cancels");

        // Second pointer cancels (two-finger top swipe).
        g.down(0, 1, 500, 800, 8000);
        check(!g.move(0, 2, 500, 800, 24), "second pointer cancels");
        g.down(0, 2, 500, 800, 9000);
        check(!g.active(), "two-finger down never candidate");

        // Wrong pointer id cancels.
        g.down(1, 1, 500, 800, 10000);
        check(!g.move(0, 1, 500, 800, 24), "pointer change cancels");

        System.out.println("CloseBadgeGestureTest OK");
    }
}
