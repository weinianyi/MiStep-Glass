package com.jiusis.mistep;

/**
 * v1.0.37 adaptive audit: geometry/touch/gesture thresholds must scale
 * by screen proportion or density, never by one device's raw pixels.
 * Covers phone sizes, tablet portrait/landscape, four densities and
 * both main-on-left/right states. Host-side geometry only; tablet and
 * cutout/foldable shapes are NOT device-verified by this test.
 */
public final class AdaptiveAuditTest {
    private static int checks;
    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }
    private static int dp(float value, float density) {
        return Math.round(value * density);
    }
    private static float cx(int[] r) { return (r[0] + r[2]) / 2f; }
    private static float cy(int[] r) { return (r[1] + r[3]) / 2f; }
    private static boolean inside(int[] inner, int[] outer) {
        return inner[0] >= outer[0] && inner[1] >= outer[1]
                && inner[2] <= outer[2] && inner[3] <= outer[3]
                && inner[2] > inner[0] && inner[3] > inner[1];
    }
    private static boolean disjointX(int[] a, int[] b) {
        return a[2] <= b[0] || b[2] <= a[0];
    }

    public static void main(String[] args) {
        int[][] phones = {{720, 1600}, {1080, 2400}, {1200, 2670},
                {1220, 2712}, {1440, 3200}};
        float[] densities = {2.0f, 2.75f, 3.25f, 4.0f};

        for (int[] size : phones) for (float d : densities)
            for (boolean right : new boolean[]{false, true})
                phone(size[0], size[1], d, right, false);
        // Tablet portrait keeps the phone block geometry (not landscape).
        for (float d : densities) for (boolean right : new boolean[]{false, true})
            phone(800, 1280, d, right, true);
        // Tablet landscape: top row of four cells + main below.
        for (float d : densities) for (boolean right : new boolean[]{false, true})
            tabletLandscape(1280, 800, d, right);

        gestures(phones, densities);
        tabletClassification();
        System.out.println("AdaptiveAudit: " + checks + " checks passed");
    }

    private static void phone(int w, int h, float d, boolean right, boolean tablet) {
        String at = w + "x" + h + " d=" + d + " right=" + right;
        MiStepLayout l = MiStepLayout.of(w, h, right, d, tablet);
        int[] panel = RenderGeometry.panelBounds(w, h);
        int[] top = RenderGeometry.topBounds(w, h);
        int[] main = RenderGeometry.mainBounds(w, h, right);
        int[] pill = RenderGeometry.pillBounds(w, h);
        int[] band = RenderGeometry.pillTouchableBounds(w, h);

        // Proportion invariance: every block edge is the design fraction
        // of the actual screen (±1px rounding), at any size.
        check(Math.abs(panel[0] - 18f * w / 920) <= 1
                && Math.abs(panel[3] - 443f * h / 2048) <= 1
                && Math.abs(main[1] - 460f * h / 2048) <= 1
                && Math.abs(main[3] - 1922f * h / 2048) <= 1
                && Math.abs(pill[1] - 1940f * h / 2048) <= 1
                && Math.abs(pill[3] - 2022f * h / 2048) <= 1,
                "design fractions hold " + at);
        check(l.fillsScreen() && !l.tabletLandscape, "layout fills " + at);
        check(l.mainX == main[0] && l.mainY == main[1]
                && l.mainWidth == main[2] - main[0]
                && l.mainHeight == main[3] - main[1], "layout==render main " + at);
        check(panel[1] == top[1] && panel[3] == top[3]
                && panel[0] == top[0] && panel[2] == top[2],
                "top panel/window same rect " + at);
        check(panel[3] < main[1] && main[3] < pill[1] && pill[3] < h
                && panel[0] > 0 && panel[2] < w, "blocks ordered, inset " + at);

        // Side cells: column opposite main, aligned top/bottom, gapped.
        int[] prev = null;
        for (int i = 0; i < 3; i++) {
            int[] cell = l.cellBounds(i);
            int[] render = RenderGeometry.cellBounds(w, h, right, i);
            check(Math.abs(cell[0] - render[0]) <= 1
                    && Math.abs(cell[2] - render[2]) <= 1
                    && Math.abs(cell[1] - render[1]) <= 1
                    && Math.abs(cell[3] - render[3]) <= 1,
                    "cell " + i + " layout==render " + at);
            check(disjointX(cell, main), "cell " + i + " clear of main " + at);
            check(right ? cell[2] < main[0] : cell[0] > main[2],
                    "cell column opposite main " + at);
            if (prev != null) check(cell[1] > prev[3], "cell vertical gap " + at);
            prev = cell;
        }
        check(l.cellBounds(0)[1] == main[1] && l.cellBounds(2)[3] < main[3]
                && main[3] - l.cellBounds(2)[3] == l.dotsReserve,
                "cell column spans main height " + at);

        // Pill hit band: centre exactly on icon centre, whole pill
        // inside, never steals main, never past the physical bottom.
        check(band[1] + band[3] == pill[1] + pill[3]
                && band[1] <= pill[1] && band[3] >= pill[3]
                && band[1] >= main[3] && band[3] <= h
                && band[0] == pill[0] && band[2] == pill[2],
                "pill band centred/contained " + at);

        // Radius/stroke scale with width, never collapse.
        // Radius scales by width, block heights by height; on squat
        // aspects (tablet portrait) radius can exceed half the pill
        // height and the drawable clamps it — capsule exactness is
        // pinned at design/phone aspects in RenderGeometryTest.
        check(Math.abs(RenderGeometry.radius(RenderGeometry.MAIN_RADIUS, w)
                        - 50f * w / 920) <= 1
                && RenderGeometry.strokeWidth(w) >= 1,
                "radius/stroke proportional " + at);

        // Top panel internals + clipboard fixed area at this density.
        int panelW = panel[2] - panel[0], panelH = panel[3] - panel[1];
        for (boolean headerExternal : new boolean[]{false, true}) {
            TopBarGeometry g = new TopBarGeometry(panelW, panelH,
                    Math.min(dp(24, d), panelH - 1), d, tablet, 0,
                    headerExternal, headerExternal);
            // Phone path is headerExternal=true (MiStepTopBar setup).
            // The legacy in-panel header at extreme density on a narrow
            // panel (720px @4.0 = 180dp wide) can collapse the blank
            // band to zero height; bounds must still stay sane/clamped.
            check(g.blankTop >= 0 && g.blankBottom >= g.blankTop
                    && g.blankBottom <= panelH && g.edge >= 2
                    && g.controlWidth == panelW - 2 * g.edge
                    && g.buttonWidth >= 1 && g.titleInset < panelW / 2
                    && (!headerExternal || g.blankBottom > g.blankTop),
                    "top bar geometry sane " + at + " ext=" + headerExternal);
            int[] clip = RenderGeometry.clipboardArea(w, h,
                    g.edge, g.blankTop, g.blankBottom);
            check(inside(clip, panel), "clipboard fixed area in panel " + at);
            // MiStepClipboard caps panel width at dp(304): the cap is a
            // dp value, so in dp the panel never exceeds 304 and never
            // exceeds the fixed area either.
            int capped = Math.min(clip[2] - clip[0], dp(304, d));
            check(capped > 0 && capped <= clip[2] - clip[0]
                    && capped / d <= 304.5f, "clipboard dp(304) cap " + at);
            // Control-center cards inside their controls band.
            int controlsH = g.blankBottom - g.blankTop;
            if (controlsH <= 0) continue; // collapsed legacy band, above
            ControlCenterGeometry cc =
                    new ControlCenterGeometry(g.controlWidth, controlsH, dp(8, d));
            check(cc.networkWidth >= 1 && cc.networkWidth <= controlsH
                    && cc.cardTop >= 0
                    && cc.cardTop + cc.controlsHeight <= controlsH
                    && cc.brightnessLeft + cc.sliderWidth == g.controlWidth
                    && cc.volumeLeft >= 0 && cc.modelLeft >= 0
                    && cc.tileLeft(1) + cc.tileWidth <= cc.networkWidth
                    && cc.tileTop(3) + cc.tileHeight
                            <= cc.cardTop + cc.networkWidth,
                    "control center proportional " + at);
        }

        dragSwap(l, main, top, at);
    }

    /** Drop resolution by cell-rect proportions, not absolute pixels. */
    private static void dragSwap(MiStepLayout l, int[] main, int[] top, String at) {
        int n = l.cellCount;
        int[] slots = new int[n];
        int[][] cells = new int[n][];
        for (int i = 0; i < n; i++) { slots[i] = i; cells[i] = l.cellBounds(i); }
        for (float f : new float[]{0.25f, 0.5f, 0.75f}) {
            float x = cells[1][0] + f * (cells[1][2] - cells[1][0]);
            float y = cells[1][1] + f * (cells[1][3] - cells[1][1]);
            DragSwapPolicy.Target t = DragSwapPolicy.resolve(
                    false, 0, cells[0], top, slots, cells, main, x, y);
            check(t.kind == DragSwapPolicy.SIDE && t.slotIndex == 1,
                    "drop at cell fraction " + f + " " + at);
        }
        check(DragSwapPolicy.resolve(false, 0, cells[0], top, slots, cells,
                main, cx(main), cy(main)).kind == DragSwapPolicy.MAIN,
                "drop on main centre " + at);
        if (top != null)
            check(DragSwapPolicy.resolve(false, 0, cells[0], top, slots, cells,
                    main, cx(top), cy(top)).kind == DragSwapPolicy.TOP,
                    "drop on top centre " + at);
        check(DragSwapPolicy.resolve(false, 0, cells[0], top, slots, cells,
                main, cx(cells[0]), cy(cells[0])).kind == DragSwapPolicy.NONE,
                "drop back on source cancels " + at);
        // Half-open edges: left/top edge belongs to the cell, right
        // edge does not.
        check(DragSwapPolicy.resolve(false, 0, cells[0], top, slots, cells,
                main, cells[1][0], cy(cells[1])).kind == DragSwapPolicy.SIDE,
                "cell left edge inclusive " + at);
        check(DragSwapPolicy.resolve(false, 0, cells[0], top, slots, cells,
                main, cells[1][2], cy(cells[1])).slotIndex != 1,
                "cell right edge exclusive " + at);
        // Gap between main and the cell column is a cancel, both states.
        float gapX = l.mainOnRight ? (cells[0][2] + main[0]) / 2f
                : (main[2] + cells[0][0]) / 2f;
        if (!l.tabletLandscape)
            check(DragSwapPolicy.resolve(false, 0, cells[0], top, slots, cells,
                    main, gapX, cy(main)).kind == DragSwapPolicy.NONE,
                    "drop in main/cell gap cancels " + at);
    }

    private static void tabletLandscape(int w, int h, float d, boolean right) {
        String at = w + "x" + h + " d=" + d + " right=" + right;
        MiStepLayout l = MiStepLayout.of(w, h, right, d, true);
        check(l.tabletLandscape && l.cellCount == 4 && l.fillsScreen(),
                "tablet landscape fills " + at);
        check(l.toolHeight == dp(36, d)
                && l.gap == Math.max(2, Math.round(MiStepLayout.DESIGN_GAP_DP * d)),
                "tablet tool/gap density-scaled " + at);
        int[] main = l.mainBounds();
        check(main[3] == h && (right ? main[2] == w : main[0] == 0),
                "tablet main reaches its side " + at);
        int[] prev = null;
        for (int i = 0; i < 4; i++) {
            int[] cell = l.cellBounds(i);
            check(cell[1] == l.toolHeight + l.gap && cell[3] == l.topStrip - l.gap
                    && cell[0] >= 0 && cell[2] <= w && cell[3] <= main[1],
                    "tablet cell row " + i + " " + at);
            if (prev != null)
                check(cell[0] == prev[2] + l.gap, "tablet cell gutter " + at);
            prev = cell;
        }
        check(prev[2] == w, "tablet cell row spans width " + at);
        dragSwap(l, main, null, at);
    }

    private static void gestures(int[][] phones, float[] densities) {
        for (int[] size : phones) for (float d : densities) {
            int w = size[0], h = size[1];
            String at = w + "x" + h + " d=" + d;
            // Pill tap: limit is 32dp at the call site (HotZoneGesture).
            int[] band = RenderGeometry.pillTouchableBounds(w, h);
            int limit = dp(32, d);
            PillTapGesture pill = new PillTapGesture();
            check(pill.down(0, 1, cx(band), cy(band), 1000, band)
                    == PillTapGesture.DOWN_IN_BAND, "pill down in band " + at);
            check(pill.up(0, 1, cx(band) + limit / 2f, cy(band), 1400,
                    band, limit, 800) == PillTapGesture.TAP,
                    "pill tap within 32dp " + at);
            pill.down(0, 1, cx(band), cy(band), 2000, band);
            check(pill.move(0, 1, cx(band) + limit + 1, cy(band), limit)
                    == PillTapGesture.CANCELLED, "pill drift past 32dp cancels " + at);

            // Corner swipe: region/sweep/drift arrive as 72/58/24dp.
            int region = dp(72, d), sweep = dp(58, d), drift = dp(24, d);
            CornerSwipe corner = new CornerSwipe();
            corner.down(0, 1, region / 2f, region / 2f, 1000, w, h, 0,
                    region, sweep, drift);
            check(corner.isCandidate()
                    && corner.move(0, 1, region / 2f + sweep, region / 2f,
                            1200, w, h, 0),
                    "corner swipe at 58dp " + at);
            corner.down(0, 1, w - region / 2f, region / 2f, 2000, w, h, 0,
                    region, sweep, drift);
            check(corner.move(0, 1, w - region / 2f - sweep, region / 2f,
                    2200, w, h, 0), "corner swipe mirrored " + at);
            // Fallback thresholds (caller passes 0) scale by width/1080.
            int fallback = Math.round(58f * (w / 1080f));
            corner.down(0, 1, region / 2f, region / 2f, 3000, w, h, 0,
                    region, 0, 0);
            check(!corner.move(0, 1, region / 2f + fallback - 1, region / 2f,
                    3200, w, h, 0), "corner fallback below threshold " + at);
            check(corner.move(0, 1, region / 2f + fallback, region / 2f,
                    3300, w, h, 0), "corner fallback at width/1080 " + at);

            // Side dismiss: threshold is max(28% cell width, 32dp, 3*slop).
            MiStepLayout l = MiStepLayout.of(w, h, false, d);
            int cellW = l.cellBounds(0)[2] - l.cellBounds(0)[0];
            int slop = dp(8, d);
            float threshold = Math.max(cellW * .28f,
                    Math.max(32f * d, slop * 3f));
            check(MiStepSideDismissGesture.accepts(false, threshold, 0,
                    cellW, d, slop, 300), "side dismiss at threshold " + at);
            check(!MiStepSideDismissGesture.accepts(false, threshold - 1, 0,
                    cellW, d, slop, 300), "side dismiss below threshold " + at);

            // Top-edge back swipe thresholds are density multiples.
            TopEdgeBackSwipe back = new TopEdgeBackSwipe();
            Object owner = new Object();
            back.event(0, 1, 0, 10f * d, h / 2f, 1000, w, h, d, 1, owner);
            check(back.event(2, 1, 0, 10f * d + 18f * d, h / 2f, 1100,
                    w, h, d, 1, owner) == TopEdgeBackSwipe.CLAIM,
                    "edge back claim at 18dp " + at);
            check(back.event(1, 1, 0, 10f * d + 58f * d, h / 2f, 1200,
                    w, h, d, 1, owner) == TopEdgeBackSwipe.BACK,
                    "edge back at 58dp " + at);
        }
        // v1.0.37 fix pin: no raw 640px width gate. A 600px-wide
        // display whose 72dp corner zones do not overlap is a valid
        // candidate; overlapping zones are not, at any width.
        CornerSwipe narrow = new CornerSwipe();
        narrow.down(0, 1, 50, 50, 1000, 600, 1200, 0, 144, 116, 48);
        check(narrow.isCandidate()
                && narrow.move(0, 1, 50 + 116, 50, 1200, 600, 1200, 0),
                "corner swipe below old 640px gate");
        narrow.down(0, 1, 50, 50, 2000, 288, 1200, 0, 144, 116, 48);
        check(!narrow.isCandidate(), "overlapping corner zones rejected");
    }

    private static void tabletClassification() {
        // 600dp smallest-width rule, computed from real pixels+dpi.
        check(WorkspaceDisplayPolicy.isTablet(1200, 1920, 320),
                "exactly 600dp smallest width is tablet");
        check(!WorkspaceDisplayPolicy.isTablet(1199, 1920, 320),
                "below 600dp is phone");
        check(!WorkspaceDisplayPolicy.isTablet(1200, 2670, 520),
                "1200x2670 phone is not tablet");
        check(WorkspaceDisplayPolicy.isTablet(1280, 800, 213),
                "1280x800 @213dpi is tablet");
        check(WorkspaceDisplayPolicy.width(false, 2670, 1200) == 1200
                && WorkspaceDisplayPolicy.height(false, 2670, 1200) == 2670
                && WorkspaceDisplayPolicy.width(true, 1280, 800) == 1280
                && WorkspaceDisplayPolicy.height(true, 1280, 800) == 800,
                "phone forced portrait, tablet keeps direction");
    }
}
