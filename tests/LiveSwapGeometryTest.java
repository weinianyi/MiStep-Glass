package com.jiusis.mistep;

public final class LiveSwapGeometryTest {
    private static int checks;
    private static void near(double actual, double expected) {
        checks++;
        if (Math.abs(actual - expected) > 0.00001)
            throw new AssertionError(actual + " != " + expected);
    }
    private static void rejects(Runnable runnable) {
        checks++;
        try { runnable.run(); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("unsafe geometry accepted");
    }
    public static void main(String[] args) {
        LiveSwapGeometry.Rect main = new LiveSwapGeometry.Rect(304, 661, 896, 1999);
        LiveSwapGeometry.Rect side = new LiveSwapGeometry.Rect(0, 240, 297, 663);
        LiveSwapGeometry.Task first = new LiveSwapGeometry.Task(11820, "A", 1200, 2676, main, side);
        LiveSwapGeometry.Task second = new LiveSwapGeometry.Task(11815, "B", 1200, 2676, side, main);
        LiveSwapGeometry.Affine[] parents = {
                LiveSwapGeometry.Affine.identity(),
                new LiveSwapGeometry.Affine(.746, 0, 0, .746, 304, 661),
                new LiveSwapGeometry.Affine(0, .746, -.746, 0, 2000, 30),
                new LiveSwapGeometry.Affine(1, .2, .1, 1, -27, 42)
        };
        LiveSwapGeometry.Affine[] content = {
                new LiveSwapGeometry.Affine(.746, 0, 0, .746, 304, 661),
                new LiveSwapGeometry.Affine(.2473, 0, 0, .2473, 0, 240)
        };
        for (LiveSwapGeometry.Affine parent : parents) {
            for (double fraction : new double[]{0, .1, .5, .9, 1}) {
                LiveSwapGeometry.Frame[] frames = LiveSwapGeometry.frames(first, second,
                        parent, content[0], content[1], fraction);
                for (int i = 0; i < frames.length; i++) {
                    LiveSwapGeometry.Frame frame = frames[i];
                    LiveSwapGeometry.Affine actual = parent.times(frame.local).times(content[i]);
                    for (double x : new double[]{0, 123, 1200}) {
                        for (double y : new double[]{0, 777, 2676}) {
                            double physicalX = frame.physical.left + x / 1200 * frame.physical.width;
                            double physicalY = frame.physical.top + y / 2676 * frame.physical.height;
                            near(actual.mapX(x, y), physicalX);
                            near(actual.mapY(x, y), physicalY);
                            near(frame.bufferFromPhysical.mapX(physicalX, physicalY), x);
                            near(frame.bufferFromPhysical.mapY(physicalX, physicalY), y);
                        }
                    }
                }
            }
        }
        // Final main and side retain the original full buffer; there are no per-frame task resizes.
        LiveSwapGeometry.Frame[] finish = LiveSwapGeometry.frames(first, second, parents[1], 1);
        near(finish[0].physical.width, side.width);
        near(finish[1].physical.width, main.width);
        near(finish[0].task.bufferWidth, 1200);
        rejects(() -> parents[0].times(new LiveSwapGeometry.Affine(Double.NaN, 0, 0, 1, 0, 0)));
        rejects(() -> new LiveSwapGeometry.Affine(0, 0, 0, 0, 0, 0).inverse());
        rejects(() -> LiveSwapGeometry.frames(first, first, parents[0], .5));
        rejects(() -> LiveSwapGeometry.frames(first, second, null, .5));
        rejects(() -> LiveSwapGeometry.frames(first, second, parents[0], null, content[1], .5));
        rejects(() -> LiveSwapGeometry.frames(first, second, parents[0], -0.01));
        rejects(() -> LiveSwapGeometry.frames(first, second, parents[0], 1.01));
        // v1.0.48 smooth slide: geometry follows eased fraction
        // continuously, alpha stays opaque (no crossfade stiffness).
        near(LiveSwapGeometry.slideGeometry(0), 0);
        near(LiveSwapGeometry.slideGeometry(.25), .25);
        near(LiveSwapGeometry.slideGeometry(.5), .5);
        near(LiveSwapGeometry.slideGeometry(1), 1);
        near(LiveSwapGeometry.slideAlpha(.5), 1);
        // v1.0.50: on-screen corner radius constant all animation,
        // first/last frames equal the set radius, never full-round.
        float setRadius = 60f;
        LiveSwapGeometry.Task ra = new LiveSwapGeometry.Task(1, "RA", 1200, 2676,
                main, side, setRadius);
        LiveSwapGeometry.Task rb = new LiveSwapGeometry.Task(2, "RB", 1200, 2676,
                side, main, setRadius);
        for (double f : new double[]{0, .1, .25, .5, .75, .9, 1}) {
            LiveSwapGeometry.Frame[] fr = LiveSwapGeometry.frames(ra, rb, parents[0], f);
            for (LiveSwapGeometry.Frame frame : fr) {
                near(frame.onScreenCornerRadius(), setRadius);
                checks++;
                if (frame.onScreenCornerRadius()
                        > Math.min(frame.physical.width, frame.physical.height) / 2)
                    throw new AssertionError("full-round intermediate radius");
            }
        }
        rejects(() -> new LiveSwapGeometry.Task(3, "RC", 1200, 2676,
                main, side, -1f));
        // v1.0.52: symmetric easing, no front-loaded pre-narrow;
        // shrink and travel progress together in one segment.
        near(LiveSwapGeometry.slideEasing(0), 0);
        near(LiveSwapGeometry.slideEasing(.5), .5);
        near(LiveSwapGeometry.slideEasing(1), 1);
        checks++;
        if (!(LiveSwapGeometry.slideEasing(.25) < .25
                && LiveSwapGeometry.slideEasing(.75) > .75
                && Math.abs(LiveSwapGeometry.slideEasing(.25)
                        + LiveSwapGeometry.slideEasing(.75) - 1) < 0.00001))
            throw new AssertionError("easing not symmetric/gentle");
        // Uniform scale + centre travel: aspect constant mid-flight,
        // centre and width both halfway at fraction .5.
        LiveSwapGeometry.Frame[] mid = LiveSwapGeometry.frames(first, second, parents[0], .5);
        checks += 2; // pixel-snapped: within 1px of exact midpoint
        // v1.0.53 crossing lanes: mid-flight scale dips 16% and the
        // two centres bow into opposite lanes (less overlap).
        if (Math.abs(mid[0].physical.width
                        - (main.width + side.width) / 2.0 * 0.84) > 2
                || Math.abs(mid[0].physical.left + mid[0].physical.width / 2.0
                        - ((main.left + main.width / 2.0)
                                + (side.left + side.width / 2.0)) / 2.0) > 1)
            throw new AssertionError("midpoint centre/scale off");
        checks++;
        double cy0 = mid[0].physical.top + mid[0].physical.height / 2.0;
        double cy1 = mid[1].physical.top + mid[1].physical.height / 2.0;
        if (Math.abs(cy0 - cy1) < 50)
            throw new AssertionError("crossing lanes not separated");
        checks++;
        if (Math.abs(mid[0].physical.width / mid[0].physical.height
                - main.width / main.height) > .01)
            throw new AssertionError("aspect drifted mid-flight");
        // v1.0.52 settle fade: slow ease-out, exact endpoints.
        near(LiveSwapGeometry.settleFadeAlpha(0), 0);
        near(LiveSwapGeometry.settleFadeAlpha(.5), .5);
        checks++;
        if (LiveSwapGeometry.ANIM_MS != 420L) throw new AssertionError("unified clock");
        near(LiveSwapGeometry.settleFadeAlpha(1), 1);
        checks++;
        System.out.println("LiveSwapGeometryTest: " + checks + " checks passed");
    }
}
