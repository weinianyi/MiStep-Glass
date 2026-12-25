package com.jiusis.mistep;

import android.view.Choreographer;
import android.view.animation.Interpolator;

import java.util.function.Consumer;

/**
 * v1.0.45: one Choreographer-driven animation clock for every workspace
 * animation (enter/exit fade, left/right flip, drag settle, top roll,
 * top transition, swap preview). ValueAnimator's default 10ms frame
 * delay skips/irregularises frames on a 120Hz panel (8.3ms vsync),
 * which read as judder/ghosting on device even after the flip alone
 * moved to vsync in v1.0.43. Frames here land exactly on vsync, the
 * first frame is fraction 0 and the last is exactly 1, and each run
 * logs frame count / worst frame gap / worst frame work so remaining
 * jank is diagnosable from a diagnostic bundle instead of guessed at.
 */
final class VsyncAnim {
    interface Handle { void cancel(); }

    private VsyncAnim() {}

    /** Pure easing/fraction math, unit-testable without Android. */
    static float fraction(long startNanos, long frameNanos, long durationMs) {
        if (durationMs <= 0) return 1f;
        double f = (frameNanos - startNanos) / (durationMs * 1_000_000d);
        return f <= 0d ? 0f : f >= 1d ? 1f : (float) f;
    }

    static Handle start(String name, long durationMs, Interpolator curve,
                        Consumer<Float> frame, Runnable end,
                        Consumer<String> log) {
        Choreographer choreographer = Choreographer.getInstance();
        boolean[] cancelled = {false};
        long[] startNanos = {0L};
        long[] virtualNanos = {0L};
        long[] lastFrameNanos = {0L};
        long[] worstGapMs = {0L};
        long[] worstWorkMs = {0L};
        int[] frames = {0};
        int[] dropped = {0};
        long[] wallStart = {0L};
        Choreographer.FrameCallback[] callback = new Choreographer.FrameCallback[1];
        callback[0] = frameTimeNanos -> {
            if (cancelled[0]) return;
            if (startNanos[0] == 0L) { startNanos[0] = frameTimeNanos; virtualNanos[0] = frameTimeNanos; wallStart[0] = frameTimeNanos; }
            // v1.0.45 anti-jump: a dropped frame must not teleport the
            // animation. Virtual time advances at most 28ms per vsync,
            // so a hitch stretches the tail slightly instead of a
            // visible position/alpha jump (flash/jitter on device).
            virtualNanos[0] = Math.min(frameTimeNanos,
                    virtualNanos[0] + 28_000_000L);
            if (lastFrameNanos[0] != 0L) {
                long gapMs = (frameTimeNanos - lastFrameNanos[0]) / 1_000_000L;
                worstGapMs[0] = Math.max(worstGapMs[0], gapMs);
                if (gapMs > 14L) dropped[0]++;
            }
            lastFrameNanos[0] = frameTimeNanos;
            float raw = fraction(startNanos[0], virtualNanos[0], durationMs);
            long workStart = System.nanoTime();
            // 1000499: a frame exception must not kill SystemUI
            // main thread nor strand the episode (placeholder /
            // suspend locks never released, gestures dead).
            try {
                frame.accept(curve == null ? raw : curve.getInterpolation(raw));
            } catch (Throwable frameError) {
                if (log != null) log.accept("anim " + name
                        + " frame failed, finishing: " + frameError);
                raw = 1f;
            }
            worstWorkMs[0] = Math.max(worstWorkMs[0],
                    (System.nanoTime() - workStart) / 1_000_000L);
            frames[0]++;
            if (cancelled[0]) return;
            if (raw >= 1f) {
                if (log != null) log.accept("anim " + name + " frames=" + frames[0]
                        + " duration=" + durationMs
                        + " worstGapMs=" + worstGapMs[0]
                        + " worstWorkMs=" + worstWorkMs[0]
                        + " dropped=" + dropped[0]
                        + " wallMs=" + ((frameTimeNanos - wallStart[0]) / 1_000_000L));
                if (end != null) {
                    try { end.run(); }
                    catch (Throwable endError) {
                        if (log != null) log.accept("anim " + name
                                + " end failed: " + endError);
                    }
                }
            } else {
                choreographer.postFrameCallback(callback[0]);
            }
        };
        if (log != null) log.accept("anim " + name + " start duration=" + durationMs);
        choreographer.postFrameCallback(callback[0]);
        return () -> {
            cancelled[0] = true;
            choreographer.removeFrameCallback(callback[0]);
        };
    }
}
