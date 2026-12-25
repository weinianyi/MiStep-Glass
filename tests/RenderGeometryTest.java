package com.jiusis.mistep;

import java.util.Arrays;

/** Approved render replication: exact blocks at design size, scaled on device. */
public final class RenderGeometryTest {
    private static int checks;
    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }
    private static void eq(int[] actual, int[] expected, String name) {
        check(Arrays.equals(actual, expected),
                name + " " + Arrays.toString(actual) + " != " + Arrays.toString(expected));
    }

    public static void main(String[] args) {
        int w = 920, h = 2048;
        eq(RenderGeometry.panelBounds(w, h), new int[]{18, 26, 902, 443}, "panel height equals top window height");
        eq(RenderGeometry.mainBounds(w, h, false), new int[]{18, 460, 675, 1922}, "main left");
        eq(RenderGeometry.mainBounds(w, h, true), new int[]{245, 460, 902, 1922}, "main right");
        eq(RenderGeometry.topBounds(w, h), new int[]{18, 26, 902, 443}, "top window same width as panel");
        eq(RenderGeometry.pillBounds(w, h), new int[]{18, 1940, 902, 2022}, "pill aligned with window block");
        eq(RenderGeometry.cellBounds(w, h, false, 0), new int[]{689, 460, 900, 929}, "cell0 fitted width");
        eq(RenderGeometry.cellBounds(w, h, true, 0), new int[]{20, 460, 231, 929}, "cell0 mirror fitted");
        check(RenderGeometry.cellBounds(w, h, false, 2)[3] == 1891, "last cell lifted for dots");
        // v1.0.42 wedge regression: fitted cell keeps screen aspect so the
        // scaled task fills the cell (no letterbox wedges).
        for (int i = 0; i < 3; i++) {
            int[] c = RenderGeometry.cellBounds(w, h, false, i);
            double aspectErr = Math.abs((c[2]-c[0])/(double)(c[3]-c[1]) - w/(double)h);
            check(aspectErr < 0.01, "cell aspect fitted " + i + " err=" + aspectErr);
        }
        // v1.0.14 user five: bars widened, edge spacing equal, top == panel
        // width, top/main gap compact, cell aspect == display (no letterbox).
        int[] panelD = RenderGeometry.panelBounds(w, h);
        int[] topD = RenderGeometry.topBounds(w, h);
        int[] pillD = RenderGeometry.pillBounds(w, h);
        int[] mainD = RenderGeometry.mainBounds(w, h, false);
        check(panelD[1] == h - pillD[3], "top spacing equals bottom spacing");
        check(topD[2] - topD[0] == panelD[2] - panelD[0]
                && topD[0] == panelD[0], "top window width equals top bar width");
        check(pillD[2] - pillD[0] == panelD[2] - panelD[0]
                && pillD[0] == 18 && panelD[0] == 18, "both bars same width");
        check(mainD[1] - topD[3] <= 18 && pillD[1] - mainD[3] <= 18,
                "top/main and main/pill gaps compact");
        check(topD[3] == panelD[3] && topD[3] - topD[1] == panelD[3] - panelD[1],
                "initial panel height equals post-swipe top height");
        check(topD[1] >= 26 && h - pillD[3] >= 26
                && panelD[1] == h - pillD[3],
                "top/bottom corners clear of screen edge, spacing equal");
        int[] cellD = RenderGeometry.cellBounds(w, h, false, 1);
        double cellAspect = (cellD[2] - cellD[0]) / (double) (cellD[3] - cellD[1]);
        check(Math.abs(cellAspect - w / (double) h) < 0.01,
                "cell aspect equals display, no letterbox bars");
        check(RenderGeometry.PILL_TINT == RenderGeometry.PANEL_TINT
                && RenderGeometry.PILL_ALPHA < RenderGeometry.PANEL_ALPHA
                && RenderGeometry.PILL_ALPHA <= 0.20f,
                "pill glass truly translucent");
        check(RenderGeometry.radius(RenderGeometry.PANEL_RADIUS, w) == 46, "panel radius enlarged");
        check(RenderGeometry.radius(RenderGeometry.MAIN_RADIUS, w) == 50, "main radius enlarged");
        check(RenderGeometry.radius(RenderGeometry.CELL_RADIUS, w) == 46, "cell radius enlarged");
        check(RenderGeometry.radius(RenderGeometry.PILL_RADIUS, w) == 41, "pill radius full capsule");
        check(RenderGeometry.strokeWidth(w) == 2, "white hairline width");
        // Double stroke: outer light, inner dark translucent (readable on
        // both white and black content, not a thick dirty border).
        check(((RenderGeometry.STROKE >> 16) & 0xff) > 180
                && ((RenderGeometry.STROKE_INNER >> 24) & 0xff) < 128
                && ((RenderGeometry.STROKE_INNER >> 16) & 0xff) < 90,
                "double stroke outer light inner dark translucent");
        // v1.0.16: initial panel width == post-swipe top width (same rect
        // horizontally), edge spacing enlarged equally, pill radius bigger,
        // empty-cell glass is the light panel tint, wedge alpha shared.
        check(panelD[0] == topD[0] && panelD[2] == topD[2]
                && panelD[1] == topD[1], "initial top width equals swipe top width");
        check(panelD[1] == 26 && h - pillD[3] == 26, "edge spacing enlarged equal");
        check(RenderGeometry.PILL_RADIUS > 32
                && RenderGeometry.PILL_RADIUS * 2 <= pillD[3] - pillD[1] + 2,
                "pill radius enlarged within pill height");
        check(RenderGeometry.CELL_TINT == RenderGeometry.PANEL_TINT
                && RenderGeometry.CELL_ALPHA <= 0.35f,
                "empty cell glass light tint, not deep blue");
        check(RenderGeometry.GLOBAL_ALPHA <= 0.26f
                && RenderGeometry.GLOBAL_ALPHA > 0f,
                "global wedge composite alpha lowered");
        // v1.0.19: top/pill left-right edges align with the window block
        // below/above (main + cell column total width), radii one step up.
        int[] cellMirror = RenderGeometry.cellBounds(w, h, true, 0);
        int[] mainMirror = RenderGeometry.mainBounds(w, h, true);
        // v1.0.42 fitted cells sit CELL_FIT_INSET inside the column edge.
        check(panelD[0] == mainD[0] && panelD[2] == cellD[2] + RenderGeometry.CELL_FIT_INSET
                && topD[0] == mainD[0] && pillD[2] == cellD[2] + RenderGeometry.CELL_FIT_INSET,
                "top and pill edges align with window block");
        check(panelD[0] == cellMirror[0] - RenderGeometry.CELL_FIT_INSET
                && panelD[2] == mainMirror[2]
                && pillD[0] == cellMirror[0] - RenderGeometry.CELL_FIT_INSET
                && pillD[2] == mainMirror[2],
                "edges align mirrored too");
        check(RenderGeometry.PANEL_RADIUS > 38 && RenderGeometry.MAIN_RADIUS > 42
                && RenderGeometry.CELL_RADIUS > 38 && RenderGeometry.TOP_RADIUS > 36
                && RenderGeometry.PILL_RADIUS > 40,
                "all region radii enlarged one step");

        // Device size: margins/gaps/no-overlap hold, pill never covers windows.
        for (int[] screen : new int[][]{{1200, 2670}, {1080, 2460}, {1220, 2712}}) {
            for (boolean right : new boolean[]{false, true}) {
                MiStepLayout l = MiStepLayout.of(screen[0], screen[1], right, 2.75f);
                int[] main = RenderGeometry.mainBounds(screen[0], screen[1], right);
                int[] pill = RenderGeometry.pillBounds(screen[0], screen[1]);
                int[] panel = RenderGeometry.panelBounds(screen[0], screen[1]);
                check(l.fillsScreen(), "layout fills with margins");
                check(l.mainX == main[0] && l.mainY == main[1], "layout main matches render");
                check(panel[3] < main[1], "panel above main, gap between");
                check(pill[1] > main[3], "pill below main, no overlap");
                check(pill[3] < screen[1], "pill bottom margin");
                for (int i = 0; i < 3; i++) {
                    int[] cell = l.cellBounds(i);
                    check(cell[0] >= l.marginX && cell[2] <= screen[0] - l.marginX,
                            "cell inside margins");
                    if (i > 0) check(cell[1] > l.cellBounds(i - 1)[3], "cell vertical gap");
                }
                int[] cell0 = l.cellBounds(0);
                int gapX = right ? main[0] - cell0[2] : cell0[0] - main[2];
                check(Math.abs(gapX - RenderGeometry.x(
                        RenderGeometry.CELL_GAP + RenderGeometry.CELL_FIT_INSET,
                        screen[0])) <= 1,
                        "main/cell gap matches render fitted");
            }
        }
        // v1.0.13 regressions, both orientations at device sizes.
        for (int[] screen : new int[][]{{1200, 2670}, {1080, 2460}, {1220, 2712}}) {
            for (boolean right : new boolean[]{false, true}) {
                MiStepLayout l = MiStepLayout.of(screen[0], screen[1], right, 2.75f);
                int[] main = RenderGeometry.mainBounds(screen[0], screen[1], right);
                int[] cell0 = l.cellBounds(0), cell2 = l.cellBounds(2);
                // #9: cell column total height == main height, tops/bottoms aligned.
                // v1.0.41: top aligned, bottom lifted by dots reserve.
                check(cell0[1] == main[1]
                        && main[3] - cell2[3] == l.dotsReserve,
                        "cell column top aligned, bottom lifted for dots");
                check(cell2[3] - cell0[1]
                        == main[3] - main[1] - l.dotsReserve,
                        "cell column height equals main minus dots");
                check(Math.abs(l.cellHeight[0] - l.cellHeight[2]) <= 1,
                        "cells split evenly");
                // #2: fitted main content fills its frame (no overflow/letterbox).
                check(Math.abs(l.mainDispWidth - l.mainWidth) <= 1
                        && Math.abs(l.mainDispHeight - l.mainHeight) <= 1,
                        "main content fits frame exactly");
                check(l.mainOffsetX == l.mainX && l.mainOffsetY == l.mainY,
                        "main content offset equals frame origin");
                // #6: cell column inset by the render margin on its outer edge.
                int outer = right ? cell0[0] - l.cellFitInset
                        : screen[0] - cell0[2] - l.cellFitInset;
                check(Math.abs(outer - l.marginX) <= 1 && l.marginX > 0,
                        "cell column margin, no edge cut");
                // #10: top window full width, same margins as panel, above main.
                int[] top = RenderGeometry.topBounds(screen[0], screen[1]);
                int[] panel = RenderGeometry.panelBounds(screen[0], screen[1]);
                check(top[0] == panel[0] && top[2] == panel[2],
                        "top window full width, panel margins");
                check(top[3] < main[1], "top window above main, no overlap");
                // v1.0.32 A2 acceptance: tapping the icon must trigger;
                // expansion is only extra tolerance. Hit band is
                // centred exactly on the icon centre (doubled-centre
                // difference 0) and contains the whole visual pill, so
                // the icon centre and every point of the icon range
                // hit, both orientations. Top edge never enters the
                // main window, bottom never passes the physical edge.
                int[] pillTouch = RenderGeometry.pillTouchableBounds(screen[0], screen[1]);
                int[] pill = RenderGeometry.pillBounds(screen[0], screen[1]);
                check(pillTouch[1] + pillTouch[3] == pill[1] + pill[3],
                        "hit centre minus icon centre == 0");
                check(pillTouch[1] <= pill[1] && pillTouch[3] >= pill[3],
                        "whole icon range inside hit band");
                for (int y = pill[1]; y < pill[3]; y++)
                    check(y >= pillTouch[1] && y < pillTouch[3],
                            "every icon y hits y=" + y);
                check(pill[1] - pillTouch[1] == pillTouch[3] - pill[3]
                        && pill[1] - pillTouch[1] > 0,
                        "expansion symmetric extra tolerance only");
                check(pillTouch[1] >= main[3],
                        "pill touch never steals main window");
                check(pillTouch[3] <= screen[1],
                        "pill touch within physical bottom");
                check(pillTouch[0] == pill[0] && pillTouch[2] == pill[2]
                        && pillTouch[0] > 0 && pillTouch[2] < screen[0],
                        "pill touch inside margins, same both orientations");
                // #7/#8: gesture spy crop reaches physical left/right/bottom.
                int[] crop = RenderGeometry.gestureCrop(screen[0], screen[1],
                        l.mainScale, l.mainOffsetX, l.mainOffsetY);
                check(l.mainOffsetX + crop[0] * l.mainScale <= 0.5f,
                        "gesture crop reaches physical left edge");
                check(l.mainOffsetX + crop[2] * l.mainScale >= screen[0] - 0.5f,
                        "gesture crop reaches physical right edge");
                check(l.mainOffsetY + crop[3] * l.mainScale >= screen[1] - 0.5f,
                        "gesture crop reaches physical bottom edge");
                // #5: global backdrop area is the full display; workspace inset.
                check(main[0] > 0 && main[1] > panel[3] && main[3] < pill[1]
                        && pill[3] < screen[1], "workspace inset, backdrop shows around");
                // v1.0.14: widened bars, equal edge spacing, top == panel
                // width, compact top/main gap, raised pill keeps gesture band.
                check(Math.abs(panel[1] - (screen[1] - pill[3])) <= 1,
                        "top/bottom edge spacing equal on device");
                check(top[0] == panel[0] && top[2] == panel[2]
                        && pill[0] == panel[0] && pill[2] == panel[2],
                        "top window and pill same width as top bar");
                check(panel[0] == pill[0] && panel[0] == l.marginX
                        && panel[2] == screen[0] - panel[0],
                        "bars aligned with window block margins, symmetric");
                check(top[3] == panel[3] && top[1] == panel[1]
                        && main[1] - top[3] <= RenderGeometry.y(18, screen[1]) + 1
                        && pill[1] - main[3] <= RenderGeometry.y(18, screen[1]) + 1,
                        "top/main gap compact on device");
                check(pillTouch[3] <= screen[1]
                        && pill[3] < screen[1] - RenderGeometry.y(20, screen[1]),
                        "band within bottom edge, visual pill keeps margin");
            }
        }
        // v1.0.31 adaptive: geometry scales with screen size, no device
        // pixels hard-coded. Same proportions at common phone sizes and
        // densities; pill hit centre tracks icon centre everywhere.
        for (int[] screen : new int[][]{{1080, 2400}, {1200, 2670},
                {1220, 2712}, {1440, 3200}, {720, 1600}}) {
            for (float density : new float[]{2.0f, 2.75f, 3.25f, 4.0f}) {
                for (boolean right : new boolean[]{false, true}) {
                    MiStepLayout l = MiStepLayout.of(screen[0], screen[1], right, density);
                    int[] main = RenderGeometry.mainBounds(screen[0], screen[1], right);
                    int[] pill = RenderGeometry.pillBounds(screen[0], screen[1]);
                    int[] touch = RenderGeometry.pillTouchableBounds(screen[0], screen[1]);
                    int[] panel = RenderGeometry.panelBounds(screen[0], screen[1]);
                    int[] top = RenderGeometry.topBounds(screen[0], screen[1]);
                    check(l.fillsScreen(), "adaptive layout fills " + screen[0] + "x" + screen[1]);
                    check(panel[3] == top[3] && panel[1] == top[1],
                            "adaptive top panel/window same height");
                    check(pill[1] > main[3] && pill[3] < screen[1]
                            && touch[1] >= main[3] && touch[3] <= screen[1],
                            "adaptive band no main steal, within bottom");
                    // Centre alignment + icon containment at every
                    // size/density/orientation: difference exactly 0.
                    check(touch[1] + touch[3] == pill[1] + pill[3],
                            "adaptive hit centre == icon centre");
                    check(touch[1] <= pill[1] && touch[3] >= pill[3]
                            && pill[1] - touch[1] == touch[3] - pill[3]
                            && pill[1] - touch[1] > 0,
                            "adaptive icon range hits, symmetric tolerance");
                    check(RenderGeometry.strokeWidth(screen[0]) >= 1
                            && RenderGeometry.radius(RenderGeometry.PILL_RADIUS, screen[0]) > 0,
                            "adaptive stroke/radius positive");
                    int[] cell0 = l.cellBounds(0), cell2 = l.cellBounds(2);
                    check(cell0[1] == main[1]
                            && main[3] - cell2[3] == l.dotsReserve,
                            "adaptive cell top aligned, bottom lifted");
                }
            }
        }
        // v1.0.32 A2 anchored band: if the host window frame drifts
        // (pill measured off design geometry), the band follows the
        // measured pill rect; centre stays exact and the whole icon
        // range stays inside even when expansion shrinks to zero.
        for (int drift : new int[]{-80, -40, 0, 40}) {
            int[] pill = RenderGeometry.pillBounds(1200, 2670);
            int[] measured = new int[]{pill[0], pill[1] + drift,
                    pill[2], pill[3] + drift};
            int[] band = RenderGeometry.pillTouchableFrom(measured, 2670);
            check(band[0] == measured[0] && band[2] == measured[2]
                    && band[1] + band[3] == measured[1] + measured[3]
                    && band[1] <= measured[1] && band[3] >= measured[3],
                    "anchored centre exact, icon contained drift=" + drift);
        }
        // Device evidence anchor (1200x2670): visual pill 2529..2636,
        // icon centre 2582.5, main bottom 2506 -> band 2506..2659.
        eq(RenderGeometry.pillBounds(1200, 2670),
                new int[]{23, 2529, 1177, 2636}, "device pill bounds");
        eq(RenderGeometry.pillTouchableBounds(1200, 2670),
                new int[]{23, 2506, 1177, 2659}, "device hit band centred on icon");
        // v1.0.36 clipboard one fixed position both faces: pure screen
        // proportions inside the shared panel/top-window region, no
        // face/transform input, so panel face and top face coincide.
        eq(RenderGeometry.clipboardArea(w, h, 24, 40, 300),
                new int[]{42, 66, 878, 326}, "clipboard fixed area design");
        for (int[] size : new int[][]{{1200, 2670}, {1080, 2400}, {1440, 3200}, {800, 1280}}) {
            int[] panel = RenderGeometry.panelBounds(size[0], size[1]);
            int[] clip = RenderGeometry.clipboardArea(size[0], size[1],
                    RenderGeometry.x(24, size[0]), RenderGeometry.y(40, size[1]),
                    RenderGeometry.y(300, size[1]));
            check(clip[0] >= panel[0] && clip[2] <= panel[2]
                    && clip[1] >= panel[1] && clip[3] <= panel[3]
                    && clip[2] > clip[0] && clip[3] > clip[1],
                    "clipboard area inside top region " + size[0] + "x" + size[1]);
            // Same call = same rect: opening on either face cannot jump.
            eq(RenderGeometry.clipboardArea(size[0], size[1],
                    RenderGeometry.x(24, size[0]), RenderGeometry.y(40, size[1]),
                    RenderGeometry.y(300, size[1])), clip,
                    "clipboard area deterministic " + size[0] + "x" + size[1]);
        }
        // v1.0.41 dots strip mirrors with main/side swap.
        for (int[] size : new int[][]{{920, 2048}, {1200, 2670}, {1080, 2400}}) {
            MiStepLayout left = MiStepLayout.of(size[0], size[1], false, 2.75f);
            MiStepLayout right = MiStepLayout.of(size[0], size[1], true, 2.75f);
            check(left.dotsReserve == right.dotsReserve && left.dotsReserve > 0,
                    "dots reserve same both layouts");
            check(left.cellBounds(0)[1] == right.cellBounds(0)[1]
                    && left.cellBounds(2)[3] == right.cellBounds(2)[3],
                    "cell lift same both layouts");
            check(Math.abs(left.cellX + left.cellWidth + left.cellFitInset
                        + right.cellX - right.cellFitInset - size[0]) <= 1,
                    "dots strip x mirrored");
            check(left.sideViewportBottom == right.sideViewportBottom
                    && left.sideViewportBottom + left.dotsReserve
                            == size[1] - left.bottomReserve,
                    "dots strip under cells both layouts");
            check(left.cellBounds(0)[1] > RenderGeometry.panelBounds(
                    size[0], size[1])[3], "cells clear top panel");
            // v1.0.43 wedge: equal heights, width at exact screen aspect.
            for (MiStepLayout l : new MiStepLayout[]{left, right}) {
                check(l.cellHeight[0] == l.cellHeight[1]
                        && l.cellHeight[1] == l.cellHeight[2],
                        "cells equal height no wedge drift");
                double aspectErr = Math.abs(l.cellWidth / (double) l.cellHeight[0]
                        - size[0] / (double) size[1]);
                check(aspectErr < 0.002, "cell aspect == screen aspect");
            }
        }
        System.out.println("RenderGeometry: " + checks + " checks passed");
    }
}
