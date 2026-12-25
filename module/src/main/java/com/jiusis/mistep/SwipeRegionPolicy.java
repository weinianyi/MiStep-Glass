package com.jiusis.mistep;

/**
 * White-bar strip geometry for bottom swipe-up release (2026-12-18, user root-cause): the original
 * MiStep main window sat on the physical bottom edge, so the system
 * gesture strip (bottom ~65px on the test device) covered its white
 * bar and the launcher claimed the swipe with the native animation.
 * Our bottom pill lifted the main window: main bottom is at design
 * 1922/2048 of the height, the white-bar strip top at ~1851/2048,
 * both above the physical gesture strip top (2605/2670). Device
 * evidence: swipe starting at the physical bottom edge is claimed
 * with the native animation retained; swipe starting on the white
 * bar is never claimed (no CANCEL, no homekey), even though the
 * scaled monitor coordinates map the white bar into the logical
 * strip -- the launcher judges the physical start position / its
 * registered region. (Historical: expanding the registered region was
 * white-bar strip top; displacement, hold and animation stay the
 * system's. Pure integer policy, unit-tested at several heights.
 */
final class SwipeRegionPolicy {
    private SwipeRegionPolicy() {}

    // Two-region contract (2026-12-18 user decision): SYSTEM strip at
    // the physical bottom is the system's, untouched -- no pilfer, no
    // redraw, no hold takeover. MAIN strip (white bar to system strip,
    // pill excluded) is ours to call: pilfer at intent and redraw the
    // inner card. PILL is tap/long-press only.
    static final int REGION_NONE = 0;
    static final int REGION_MAIN = 1;
    static final int REGION_SYSTEM = 2;
    static final int REGION_PILL = 3;

    static int systemStripTop(int screenH, float density) {
        return screenH - Math.round(28f * Math.max(0.5f, density));
    }

    static int classify(float x, float y, int left, int right,
            int screenH, float density, boolean inPill) {
        return classify(x, y, left, right, screenH, density, inPill,
                whiteBarStripTop(screenH));
    }

    /** mainStripTop = same zone top the recognizer armed with
     *  (single geometry source; design estimate only as fallback). */
    static int classify(float x, float y, int left, int right,
            int screenH, float density, boolean inPill, int mainStripTop) {
        return classify(x, y, left, right, screenH, density, inPill,
                mainStripTop, left, right);
    }

    /**
     * MAIN is only the main window's own x-range above the bottom
     * bar's y-band: the recognizer zone spans main union pill, so a
     * DOWN on a side window's bottom (x outside main, y above the
     * pill) used to arm home/recents from the side column. Such a
     * start is NONE (caller disarms); pill y-band starts stay PILL
     * at any x, physical-bottom starts stay SYSTEM.
     */
    static int classify(float x, float y, int left, int right,
            int screenH, float density, boolean inPill, int mainStripTop,
            int mainLeft, int mainRight) {
        if (screenH <= 0 || right <= left || x < left || x > right)
            return REGION_NONE;
        // Pill rect is ours even where it overlaps the system
        // strip: a direct swipe-up starting on the bottom bar
        // must follow like the system (user video: it did not --
        // pill starts were excluded / released to a system that
        // never claims them). Below the pill stays SYSTEM.
        if (inPill) return REGION_PILL;
        if (y >= systemStripTop(screenH, density)) return REGION_SYSTEM;
        if (y >= mainStripTop && x >= mainLeft && x <= mainRight)
            return REGION_MAIN;
        return REGION_NONE;
    }

    static String regionName(int region) {
        return region == REGION_SYSTEM ? "system"
                : region == REGION_MAIN ? "main"
                : region == REGION_PILL ? "pill" : "none";
    }

    /** Physical top of the white-bar swipe strip for a display height. */
    static int whiteBarStripTop(int screenH) {
        if (screenH <= 0) return 0;
        // Design: main bottom 1922, strip ~71 design units above it
        // (40dp * density * main scale on the test device).
        return RenderGeometry.y(RenderGeometry.MAIN_BOTTOM - 71, screenH);
    }

    /**
     * Logical crop bottom for the scaled swipe-up monitor surface so
     * its input region reaches the physical bottom edge (previously
     * clamped to the logical height = main-window bottom, which cut
     * the pill / bottom-edge strip out of the launcher monitor).
     * Physical y = offsetY + scale * logical y.
     */
    static int monitorCropBottom(int screenH, float scale, float offsetY) {
        if (screenH <= 0) return 0;
        float k = Math.max(0.1f, Math.min(1f, scale));
        return Math.max(screenH,
                (int) Math.ceil((screenH - offsetY) / k));
    }
}
