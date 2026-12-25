package com.jiusis.mistep;

/** 1000458 push/pull stages (user 2026-12-21): 0 = one main +
 *  four side cells; push the side column toward the main window
 *  one notch -> three bigger side cells, main shrinks, whole
 *  block moves down; push again -> two big side cells, main
 *  shrinks further (no top window: space too small, user).
 *  Pull back reverses. Reverse push: -1 = six narrower side
 *  cells filling the main height (never taller than main),
 *  plus adds apps there, no still; -2 = main near-fullscreen
 *  leaving a narrow seam for the return key (user 2026-12-22:
 *  not true fullscreen, key must not hinder main operation,
 *  key narrower left-right), no icons, other apps live
 *  underneath (no auto still).
 *  Pure math, offline-verifiable. */
final class PushPullPolicy {
    private PushPullPolicy() {}
    static final float MAX_STAGE = 2f;
    static final float MIN_STAGE = -2f;
    /** Finger travel (dp) for one full notch. */
    static final float NOTCH_DP = 90f;
    /** Down-shift of the main/side block per notch (fraction of height). */
    static final float DOWN_FRAC = 0.055f;
    /** Stage -2 seam reserved for the return key (dp). */
    static final float FULL_SEAM_DP = 20f;
    /** Stage -2 return key visual width (dp), inside the seam. */
    static final float FULL_KEY_W_DP = 16f;

    static float clampStage(float v) {
        return Float.isFinite(v) ? Math.max(MIN_STAGE, Math.min(MAX_STAGE, v)) : 0f;
    }
    static int visibleCells(float stage) {
        return stage < -1.5f ? 0 : stage < -0.5f ? 6 : stage < 0.5f ? 4
                : stage < 1.5f ? 3 : 2;
    }
    /** Push toward main grows the stage; mirrored by layout side. */
    static float dragDelta(float dx, boolean mainOnRight, float density) {
        float d = density > 0f ? density : 2.75f;
        return (mainOnRight ? dx : -dx) / (NOTCH_DP * d);
    }
    /** Release snap: nearest notch, fling can carry one extra. */
    static float snapTarget(float stage, float velocity, float startStage) {
        float target = Math.round(clampStage(stage));
        if (velocity > 1.6f) target = Math.min(MAX_STAGE, Math.round(startStage) + 1f);
        else if (velocity < -1.6f) target = Math.max(MIN_STAGE, Math.round(startStage) - 1f);
        return clampStage(target);
    }
    static float lerp(float a, float b, float t) { return a + (b - a) * t; }
    /** Interpolate per-notch keyframes [-2,-1,0,1,2] at a stage. */
    static float keyframe(float[] values, float stage) {
        float s = clampStage(stage) + 2f;
        int i = Math.min(values.length - 2, (int) Math.floor(s));
        return lerp(values[i], values[i + 1], s - i);
    }
    // Anti burn-in pixel shift: 1-2px orbit, one step per interval.
    static final long BURN_SHIFT_MS = 3L * 60L * 1000L;
    private static final int[][] BURN_OFFSETS = {
            {0, 0}, {2, 0}, {2, 2}, {0, 2},
            {-2, 2}, {-2, 0}, {-2, -2}, {0, -2}};
    static int[] burnOffset(int step) {
        return BURN_OFFSETS[Math.floorMod(step, BURN_OFFSETS.length)];
    }
}
