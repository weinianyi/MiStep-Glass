package com.jiusis.mistep;

/**
 * v1.0.44 foldable geometry: main content fits its frame unclipped,
 * side column never overlaps main, top panel/pill stay on screen,
 * task config dp matches the current display (outer vs inner), and
 * the quick-app rail fills its panel with whole tiles.
 * Host-side only; foldable hardware is NOT device-verified here.
 */
public final class FoldableGeometryTest {
    private static int checks;
    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }
    private static boolean disjointX(int[] a, int[] b) {
        return a[2] <= b[0] || b[2] <= a[0];
    }

    public static void main(String[] args) {
        // name, w, h, density, tablet
        Object[][] displays = {
            {"Xiaomi15", 1200, 2670, 3.25f, false},
            {"FoldOuter", 1080, 2520, 2.625f, false},
            {"FoldInnerPortrait", 1916, 2160, 2.25f, true},
            {"FoldInnerLandscape", 2160, 1916, 2.25f, true},
            {"TabletPortrait", 1600, 2560, 2.0f, true},
            {"TabletLandscape", 2560, 1600, 2.0f, true},
        };
        for (Object[] d : displays) {
            String name = (String) d[0];
            int w = (Integer) d[1], h = (Integer) d[2];
            float density = (Float) d[3];
            boolean tablet = (Boolean) d[4];
            for (boolean right : new boolean[]{false, true}) {
                String at = name + " right=" + right;
                MiStepLayout l = MiStepLayout.of(w, h, right, density, tablet);
                int[] main = l.mainBounds();
                check(l.fillsScreen(), "fills " + at);
                // Main task display rect inside its frame, unclipped.
                check(l.mainDispWidth <= l.mainWidth
                        && l.mainDispHeight <= l.mainHeight, "main fits " + at);
                check(l.mainOffsetX >= main[0]
                        && l.mainOffsetX + l.mainDispWidth <= main[2]
                        && l.mainOffsetY >= main[1]
                        && l.mainOffsetY + l.mainDispHeight <= main[3],
                        "main disp inside frame " + at);
                // Content aspect preserved (no stretch/crop).
                float dispAspect = l.mainDispWidth / (float) l.mainDispHeight;
                float screenAspect = w / (float) h;
                check(Math.abs(dispAspect - screenAspect) < 0.01f,
                        "main aspect preserved " + at);
                for (int i = 0; i < l.cellCount; i++) {
                    int[] cell = l.cellBounds(i);
                    check(cell[0] >= 0 && cell[2] <= w && cell[1] >= 0 && cell[3] <= h,
                            "cell on screen " + at + " i=" + i);
                    if (!l.tabletLandscape)
                        check(disjointX(cell, main), "cell clear of main " + at + " i=" + i);
                    float k = l.cellScale(i);
                    check(k * w <= (cell[2] - cell[0]) + 0.001f
                            && k * h <= (cell[3] - cell[1]) + 0.001f,
                            "cell content unclipped " + at + " i=" + i);
                }
                if (!l.tabletLandscape) {
                    int[] panel = RenderGeometry.panelBounds(w, h);
                    int[] pill = RenderGeometry.pillBounds(w, h);
                    check(panel[0] > 0 && panel[2] < w && panel[3] < main[1],
                            "panel on screen above main " + at);
                    check(pill[3] < h && pill[1] > main[3], "pill below main " + at);
                    // Rail: whole tiles exactly fill panel width.
                    float padding = 10f * density;
                    float panelW = panel[2] - panel[0];
                    float tile = FoldableGeometryPolicy.railTileWidth(panelW, padding, density);
                    int count = FoldableGeometryPolicy.railTileCount(panelW, padding, density);
                    check(count >= 4, "rail tile count sane " + at);
                    check(Math.abs(2 * padding + tile * count - panelW) < 0.01f,
                            "rail whole tiles fill panel " + at);
                    check(tile >= 40f * density && tile <= 60f * density,
                            "rail tile near nominal " + at);
                }
            }
        }
        // Task config dp must follow the current display: folding to
        // the outer screen drops smallestWidth below the tablet line,
        // unfolding raises it; stale inner config is what cropped.
        int[] outer = FoldableGeometryPolicy.configDp(1080, 2520, 420);
        int[] inner = FoldableGeometryPolicy.configDp(1916, 2160, 360);
        check(outer[0] == 411 && outer[2] == 411 && outer[2] < 600,
                "outer config phone-class");
        check(inner[0] == 852 && inner[2] >= 600, "inner config tablet-class");
        check(!WorkspaceDisplayPolicy.isTablet(1080, 2520, 420)
                && WorkspaceDisplayPolicy.isTablet(1916, 2160, 360),
                "tablet classification flips with fold state");
        int[] phone = FoldableGeometryPolicy.configDp(1200, 2670, 520);
        check(phone[0] == 369 && phone[2] < 600, "Xiaomi15 config unchanged class");
        System.out.println("FoldableGeometry: " + checks + " checks passed");
    }
}
