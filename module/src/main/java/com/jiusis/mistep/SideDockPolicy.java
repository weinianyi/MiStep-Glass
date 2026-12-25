package com.jiusis.mistep;

/**
 * 1000427 side-dock layout policy (pure integer math, no Android).
 *
 * User request: bottom toolbar docks to the side and hides behind a
 * handle, the top panel widens toward the screen edges, and the
 * main/side windows move down into the old bottom-bar row. Turning
 * the switch off restores the exact 1000426 geometry; every function
 * here takes the switch explicitly so old/new can never mix silently.
 *
 * The drawer adsorbs on the side opposite the side windows (the
 * main-window edge), so left/right layouts mirror by construction.
 * Expanded it is modal: only toolbar tools operate, a tap anywhere
 * outside adsorbs it back to the hidden 16dp handle strip.
 */
final class SideDockPolicy {
    private SideDockPolicy() {}

    /** Top panel side inset in 920-wide design units: 18 -> 8. */
    static final int WIDE_BAR_INSET = 8;
    /**
     * Bottom reserve in the new layout (dp). The physical system
     * gesture strip is 28dp (SwipeRegionPolicy); 32dp keeps the main
     * frame bottom above it with a 4dp gap, so swipe-up home and the
     * white bar keep their proven zones while the windows eat most
     * of the old pill row (old reserve ~56dp on the test phone).
     */
    static final float BOTTOM_RESERVE_DP = 10f;
    static final float SLOT_DP = 54f;
    static final float CENTER_DP = 64f;
    static final long AUTO_HIDE_MS = 10000L; // 1000436 user: capsule vanished too fast

    /** 1000435 user: overall spacing smaller and every spacing
     *  the same size. One gap value (11 design units, converted
     *  by screen width to px) drives screen-edge margins, the
     *  top panel/window inset and top margin, panel-to-main,
     *  main-to-side, cell-to-cell and the bottom reserve in
     *  ball mode, so measured px gaps are identical on every
     *  side. Was: margins 18/26 design, window gaps 12, bottom
     *  reserve 10dp, panel-to-main blank band 65. */
    static final int GAP_DESIGN = 11;
    static int gapPx(int width) {
        return Math.max(2, Math.round(
                GAP_DESIGN * width / (float) RenderGeometry.DESIGN_W));
    }

    static int barInsetDesign(boolean sideDock) {
        // Top panel/window side inset = the uniform gap, aligned
        // with the main/side outer margins.
        return sideDock ? GAP_DESIGN : RenderGeometry.BAR_INSET;
    }

    /** 1000435 user: the two top interfaces (top bar panel and
     *  top window) keep the same vertical height -- one shared
     *  bottom, never panel 395 vs top window 448 again. Main
     *  top stays 460 design (main/side arrangement untouched);
     *  the shared top bottom sits one uniform gap above it.
     *  Page dots move into that gap above the side windows. */
    static final int BALL_MAIN_TOP = 460;
    static int panelBottomDesign(boolean sideDock) {
        return sideDock ? BALL_MAIN_TOP - GAP_DESIGN
                : RenderGeometry.PANEL_BOTTOM;
    }
    /** Exact px bottom shared by panel and top window. */
    static int topBottomPx(int width, int height, boolean sideDock) {
        return sideDock
                ? RenderGeometry.y(BALL_MAIN_TOP, height) - gapPx(width)
                : RenderGeometry.y(RenderGeometry.PANEL_BOTTOM, height);
    }

    /** Four narrower side cells, main window bigger (user 2026-12-20). */
    static int cellWidthDesign(boolean sideDock) {
        return sideDock ? 175 : RenderGeometry.CELL_WIDTH;
    }

    static int mainTopDesign(boolean sideDock) {
        return sideDock ? BALL_MAIN_TOP : RenderGeometry.MAIN_TOP;
    }
    /** Top window bottom == panel bottom (same height, 1000435). */
    static int topWindowBottomDesign(boolean sideDock) {
        return panelBottomDesign(sideDock);
    }

    /** Bottom reserve px = the uniform gap in ball mode (1000435);
     *  old layout keeps the render value. */
    static int bottomReservePx(int width, int height, float density,
            boolean sideDock) {
        if (!sideDock) {
            return height - RenderGeometry.y(RenderGeometry.MAIN_BOTTOM, height);
        }
        return gapPx(width);
    }

    static int mainBottomPx(int width, int height, float density,
            boolean sideDock) {
        return height - bottomReservePx(width, height, density, sideDock);
    }

}
