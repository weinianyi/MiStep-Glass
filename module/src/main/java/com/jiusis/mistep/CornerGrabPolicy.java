package com.jiusis.mistep;

/**
 * Corner-grab push/pull geometry (pure math, offline-testable).
 *
 * One wedge grab at the main window's top corner on the side-column
 * side drives BOTH axes together: drag diagonally outward+up to dock
 * side+top into icon strips and grow the main window at unchanged
 * density (direct large-screen path); drag diagonally inward+down
 * (or tap the wedge / a strip) to restore.
 *
 * The side divider seam is the second path: drag it sideways to dock
 * only the side column. 1000415: that path also stays fitted scale
 * at unchanged density/logical size (no logical-width adaptation,
 * no bounds/mode/dpi writes); the fitted main picture centres in
 * the widened frame. Pulling back restores the expanded geometry.
 */
final class CornerGrabPolicy {
    /** 1000432 user: corner grab removed for now (fights page dots);
     *  CANCELLED 2026-12-24 user decision, do not re-add. Code kept, entry off. */
    static final boolean ENABLED = false;
    private CornerGrabPolicy() {}

    /** Wedge reaches this far past the main corner (into the
     *  rounded-corner cutout only, inside the main corner radius);
     *  its concave arc follows the corner so no main content is
     *  covered. The rest of the box is exactly the seam gap. */
    static final float GRAB_CUTOUT_DP = 20f;
    static final float GRAB_BELOW_TOP_DP = GRAB_CUTOUT_DP;
    /** Hot zone grows mostly outward/up, barely into the main app. */
    static final float HOT_OUT_DP = 30f;
    static final float HOT_IN_DP = 0f;
    static final long TAP_MAX_MS = 400L;
    static final float STRIP_TAP_MIN_FRAC = 0.95f;
    static final float RESTORE_HYSTERESIS_FRAC = 0.65f;
    static final float FLING_FRAC_PER_SEC = 1.4f;
    /** Diagonal projection (outward + up) for a full dock, in dp. */
    static final float TRAVEL_DP = 170f;
    static final float SNAP_FRAC = 0.35f;
    /** Above this the squeezed live surfaces swap to icon strips. */
    static final float ICON_MODE_FRAC = 0.8f;

    static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, Float.isFinite(v) ? v : 0f));
    }

    /**
     * Visual corner wedge [l,t,r,b] stuffed into the actual seam:
     * top edge flush with seamTop (top panel / docked strip
     * bottom, never rising above it), side edge flush with the
     * side column edge (seamLeft/seamRight are the vertical gap
     * edges), and only GRAB_CUTOUT_DP past the main corner into
     * the rounded-corner cutout. Earlier fixed 36x30dp box
     * centred on the corner stuck ~8dp above the panel bottom
     * and ~15dp over the side cell (device screenshots).
     */
    static int[] grabRect(int[] mainFitted, int seamLeft, int seamRight,
            int seamTop, boolean mainOnRight, float density,
            int screenW, int screenH) {
        float d = density > 0f ? density : 2.75f;
        int cut = Math.round(GRAB_CUTOUT_DP * d);
        int cornerX = mainOnRight ? mainFitted[0] : mainFitted[2];
        int left = mainOnRight ? seamLeft : cornerX - cut;
        int right = mainOnRight ? cornerX + cut : seamRight;
        int top = seamTop;
        int bottom = mainFitted[1] + cut;
        left = clamp(left, 0, Math.max(0, screenW - 4));
        right = clamp(right, left + 4, screenW);
        top = clamp(top, 0, Math.max(0, screenH - 4));
        bottom = clamp(bottom, top + 4, screenH);
        return new int[]{left, top, right, bottom};
    }

    /** Touch rect: generous along the seam and upward; bottom
     *  follows the wedge box into the corner cutout only. */
    static int[] hotRect(int[] grab, boolean mainOnRight, float density,
            int screenW, int screenH) {
        float d = density > 0f ? density : 2.75f;
        int out = Math.round(HOT_OUT_DP * d);
        int up = Math.round(34f * d);
        return new int[]{Math.max(0, grab[0] - out),
                Math.max(0, grab[1] - up),
                Math.min(screenW, grab[2] + out),
                Math.min(screenH, grab[3])};
    }

    /** Hot rect bottom clamped to the wedge box (corner cutout). */
    static int[] hotRect(int[] grab, int[] mainFitted, boolean mainOnRight,
            float density, int screenW, int screenH) {
        int[] hot = hotRect(grab, mainOnRight, density, screenW, screenH);
        hot[3] = Math.min(hot[3], grab[3]);
        return hot;
    }

    /**
     * Difference arbitration: the visual capsule always grabs; the
     * hot ring around it must not steal taps from the main window
     * (at all), the first side cell, or the top panel/controls.
     */
    static boolean containsHot(float x, float y, int[] hot, int[] grab,
            int[] mainFitted, int[] firstCell, int[] topPanel,
            boolean mainOnRight, float density) {
        if (containsGrabVisual(x, y, grab, mainFitted, mainOnRight,
                density)) return true;
        if (!contains(hot, x, y)) return false;
        float d = density > 0f ? density : 2.75f;
        float in = HOT_IN_DP * d;
        boolean intoMain = mainOnRight ? x > mainFitted[0] + in
                : x < mainFitted[2] - in;
        if (intoMain && y > mainFitted[1] + in) return false;
        if (contains(firstCell, x, y) || contains(topPanel, x, y)) return false;
        return true;
    }

    /**
     * Painted wedge region only (arc cutout), not the whole box:
     * top leg above fitted top, side leg in the seam, and the
     * rounded-corner cutout outside the main arc. Points inside
     * the main rounded rect belong to the app, never the wedge.
     */
    static boolean containsGrabVisual(float x, float y, int[] grab,
            int[] mainFitted, boolean mainOnRight, float density) {
        if (!contains(grab, x, y)) return false;
        if (y < mainFitted[1]) return true;
        if (mainOnRight ? x < mainFitted[0] : x > mainFitted[2])
            return true;
        float d = density > 0f ? density : 2.75f;
        float r = GRAB_BELOW_TOP_DP * d;
        float inward = mainOnRight ? x - mainFitted[0]
                : mainFitted[2] - x;
        float down = y - mainFitted[1];
        if (inward >= r || down >= r) return false;
        float dx = r - inward, dy = r - down;
        return dx * dx + dy * dy > r * r;
    }

    static boolean contains(int[] rect, float x, float y) {
        return rect != null && x >= rect[0] && x < rect[2]
                && y >= rect[1] && y < rect[3];
    }

    /**
     * Follow-finger fraction: linear in the diagonal projection, so
     * the main window / strips move exactly as far as the finger's
     * outward+up travel, every MOVE, no easing in between.
     */
    static float dragFrac(float startFrac, float dx, float dy,
            boolean mainOnRight, float density) {
        return clamp01(startFrac + dragDelta(dx, dy, mainOnRight, density));
    }

    /** Signed diagonal travel fraction (outward+up positive), so a
     *  wedge drag from the side-only state moves the top axis from
     *  its own start instead of assuming both axes started equal. */
    static float dragDelta(float dx, float dy, boolean mainOnRight,
            float density) {
        float d = density > 0f ? density : 2.75f;
        return Math.max(dragDeltaSide(dx, mainOnRight, density),
                dragDeltaTop(dy, density));
    }

    /** 1000431 split axes: outward drives side only, up drives
     *  top only (combined delta made top bar outrun finger). */
    static float dragDeltaSide(float dx, boolean mainOnRight,
            float density) {
        float d = density > 0f ? density : 2.75f;
        float outward = mainOnRight ? -dx : dx;
        return outward / (TRAVEL_DP * d);
    }

    static float dragDeltaTop(float dy, float density) {
        float d = density > 0f ? density : 2.75f;
        return -dy / (TRAVEL_DP * d);
    }

    /** Release snap: position, or a clear fling either way. */
    static float snapTarget(float frac, float fracPerSecond) {
        return snapTarget(frac, fracPerSecond, frac);
    }

    /** Hysteresis: docking needs >0.35, restoring from docked needs
     *  to pull back to <=0.65, so a half-hearted tug stays docked. */
    static float snapTarget(float frac, float fracPerSecond, float startFrac) {
        if (fracPerSecond > FLING_FRAC_PER_SEC) return 1f;
        if (fracPerSecond < -FLING_FRAC_PER_SEC) return 0f;
        if (startFrac > 0.5f) return frac <= RESTORE_HYSTERESIS_FRAC ? 0f : 1f;
        return frac > SNAP_FRAC ? 1f : 0f;
    }

    static boolean tapToggle(long downAt, long upAt) {
        return upAt >= downAt && upAt - downAt <= TAP_MAX_MS;
    }

    /** Live surface opacity: exact inverse of the strip ramp. */
    static float liveAlpha(float frac) {
        return 1f - stripAlpha(frac);
    }

    /** Icon-strip opacity ramp while docking (0 expanded, 1 docked). */
    static float stripAlpha(float frac) {
        return clamp01((frac - 0.45f) / 0.4f);
    }

    static boolean iconMode(float frac) {
        return frac > ICON_MODE_FRAC;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
}
}
