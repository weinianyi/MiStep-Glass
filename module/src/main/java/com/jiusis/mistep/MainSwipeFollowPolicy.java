package com.jiusis.mistep;

/**
 * Pure geometry replicating the system swipe-up animation measured
 * frame-by-frame from the user's recordings (2026-12-18, 1200x2670):
 *  - Follow (system re-measure 2026-12-18): card shrinks to 0.82
 *    (coefficient 0.18) over 0.24 screen-height travel, power 1.15,
 *    centre rises 3.4% of screen height. Slowed again 2026-12-18 per
 *    user: hover follow acceptable, animation too fast, app
 *    swipe jumped/flashed -- longer travel, gentler shrink. Background stays fixed
 *    coordinates, only blur grows. Shell/frame/backdrop never move:
 *    translateY applies to the app card leash alone, never to any
 *    background layer (the whole-layer slide was the landing jank).
 *  - Recents: held 0.72 pose dropped (rectangle-layer fix); settle
 *    to identity, recents animates its own cards.
 *  - Home: card keeps shrinking toward the bottom dock area
 *    (bottom edge roughly anchored, alpha leaves late) while the
 *    desktop is already full-size behind it, unblurring in place.
 *    It does NOT re-expand from card pose.
 */
final class MainSwipeFollowPolicy {
    static final class Frame {
        final float progress;
        final float scale;
        /** Card-only lift in main-rect px (negative = up). */
        final float translateY;
        final float alpha;
        /** Gradient blur for the fixed background, 0 at rest. */
        final float backdropBlur;

        Frame(float progress, float scale, float translateY, float alpha) {
            this.progress = Float.isFinite(progress) ? progress : 0f;
            this.scale = Float.isFinite(scale) ? scale : 1f;
            this.translateY = Float.isFinite(translateY) ? translateY : 0f;
            this.alpha = Float.isFinite(alpha) ? alpha : 1f;
            float p = Math.max(0f, Math.min(1f, this.progress));
            // Fill reaches full alpha before travel saturates, else
            // vacated margins show the black backdrop hole.
            this.backdropBlur = Math.min(1f, p * 1.5f);
        }
    }

    private MainSwipeFollowPolicy() {}

    static Frame frame(float upPx, int mainHeightPx, int screenHeightPx) {
        float up = Float.isFinite(upPx) ? Math.max(0f, upPx) : 0f;
        float mainH = Math.max(1f, mainHeightPx);
        // System follow saturates after ~20% of screen travel and
        // responds from the first pixels (no smootherstep dead zone:
        // at the 40dp arm point the old curve had scale 0.995, read
        // as half-beat lag). Damped power curve: fast start, soft end.
        // 2026-12-19 user: too fast; longer travel and strictly
        // linear shrink (progress == raw, no power curve).
        float fullTravel = Math.max(240f, screenHeightPx * 0.34f);
        float raw = Math.min(1f, up / fullTravel);
        float progress = raw;
        float scale = 1f - 0.18f * progress;
        float translateY = -Math.max(1f, screenHeightPx) * 0.034f * progress;
        return new Frame(progress, scale, translateY, 1f);
    }

    static Frame settleTarget(boolean home, int mainHeightPx) {
        float mainH = Math.max(1f, mainHeightPx);
        // Home: continue toward dock pose, still opaque; the
        // crossfade finishes the shrink/fade over full-size Home.
        // Recents: identity (0.72 pose is dead, removed not restored).
        // Single-segment home settle end pose: scale 0.52 toward
        // the dock (bottom roughly anchored), alpha gone by the
        // end (settleFrame delays the fade). Commit overlaps the
        // settle instead of waiting for a second crossfade stage.
        return home
                ? new Frame(1f, 0.52f, mainH * 0.20f, 0f)
                : identity();
    }

    static Frame identity() {
        return new Frame(0f, 1f, 0f, 1f);
    }

    /** Home surface during crossfade: full-size, blur unwinding. */
    static Frame homeCrossfadeFrame(float fraction) {
        float f = Math.max(0f, Math.min(1f, fraction));
        return new Frame(1f - f, 1f, 0f, f);
    }

    /**
     * App card during Home crossfade: keeps shrinking toward the
     * dock (bottom edge roughly anchored => centre moves down as
     * scale falls), alpha leaves in the last stretch. Mirrors the
     * recording: 0.87 -> 0.69 -> 0.39 scale, bottom ~fixed.
     */
    static Frame crossfadeFrame(Frame card, float fraction, int mainHeightPx) {
        float f = Math.max(0f, Math.min(1f, fraction));
        float mainH = Math.max(1f, mainHeightPx);
        Frame end = new Frame(1f, 0.52f, mainH * 0.20f, 0f);
        Frame base = interpolate(card, end, f);
        float alphaFraction = smootherStep((f - 0.20f) / 0.80f);
        return new Frame(base.progress, base.scale, base.translateY,
                card.alpha * (1f - alphaFraction));
    }

    static Frame settleFrame(Frame from, Frame to, float fraction) {
        Frame base = interpolate(from, to, fraction);
        if (to.alpha >= from.alpha) return base;
        float f = Math.max(0f, Math.min(1f, fraction));
        float alphaFraction = smootherStep((f - 0.25f) / 0.75f);
        return new Frame(base.progress, base.scale, base.translateY,
                from.alpha + (to.alpha - from.alpha) * alphaFraction);
    }

    static Frame interpolate(Frame from, Frame to, float fraction) {
        float f = Math.max(0f, Math.min(1f, fraction));
        return new Frame(
                from.progress + (to.progress - from.progress) * f,
                from.scale + (to.scale - from.scale) * f,
                from.translateY + (to.translateY - from.translateY) * f,
                from.alpha + (to.alpha - from.alpha) * f);
    }

    /** Accelerating ease for the single-segment home settle:
     *  starts at finger speed, gains toward the dock pose. */
    static float easeIn(float fraction) {
        // 2026-12-19 user: linear smooth shrink, no easing curve.
        return Math.max(0f, Math.min(1f, fraction));
    }

    /** Ease-out: settle inherits finger velocity, no zero-speed start. */
    static float easeOut(float fraction) {
        return Math.max(0f, Math.min(1f, fraction));
    }

    private static float smootherStep(float value) {
        float x = Math.max(0f, Math.min(1f, value));
        return x * x * x * (x * (x * 6f - 15f) + 10f);
    }
}
