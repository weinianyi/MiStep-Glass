package com.jiusis.mistep;

/** Verify that the main pane and the three-cell column exchange sides without gaps. */
public final class LayoutOrientationTest {
    private static int checks;

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    public static void main(String[] args) {
        MiStepLayout left = MiStepLayout.of(1080, 2460, false);
        MiStepLayout right = MiStepLayout.of(1080, 2460, true);

        check(left.mainX == left.marginX && left.cellX + left.cellWidth < 1080 - left.marginX
                && left.cellX > left.mainX + left.mainWidth, "left main/cell columns fitted");
        check(right.mainX + right.mainWidth == 1080 - right.marginX
                && right.cellX - right.cellFitInset == right.marginX, "right main/cell columns");
        check(left.mainWidth == right.mainWidth, "main width is stable");
        check(left.cellWidth == right.cellWidth, "cell width is stable");
        check(left.topStrip == right.topStrip, "top strip is stable");
        check(left.fillsScreen() && right.fillsScreen(), "both orientations fill the screen");
        check(left.mainBounds()[3] == right.mainBounds()[3], "main bottoms align");
        for (int i = 0; i < MiStepLayout.CELL_COUNT; i++) {
            check(left.cellBounds(i)[1] == right.cellBounds(i)[1], "cell " + i + " top");
            check(left.cellBounds(i)[3] == right.cellBounds(i)[3], "cell " + i + " bottom");
        }
        int[] from = left.mainBounds();
        int[] to = right.cellBounds(0);
        check(from[0] == left.marginX && to[0] - right.cellFitInset == right.marginX, "shrinking window stays anchored at opposite edges");
        int[] sideFrom = left.cellBounds(0);
        int[] mainTo = right.mainBounds();
        check(Math.abs(sideFrom[2] + left.cellFitInset - (1080 - left.marginX)) <= 1
                && mainTo[2] == 1080 - right.marginX,
                "growing window stays anchored at opposite edges");
        System.out.println("Layout orientation regression passed: " + checks + " checks");
    }
}
