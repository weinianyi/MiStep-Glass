package com.jiusis.mistep;

public final class WorkspaceBackdropPolicyTest {
    private static int checks;
    private static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError(msg);
    }
    public static void main(String[] args) {
        // Wide matrix: common phones, Fold outer/inner, tablets, odd ratios.
        int[][] screens = {
            {720,1600},{1080,2340},{1080,2400},{1080,2520},{1200,2670},
            {1220,2712},{1264,2780},{1440,3120},{1440,3200},{1600,2560},
            {1916,2160},{2160,1916},{2560,1600},{2048,1536},{1536,2048},
            {800,1280},{1280,800},{900,2700},{2700,900},{1000,1000},
        };
        float[] densities = {2.0f, 2.625f, 2.75f, 3.0f, 3.5f};
        for (int[] s : screens) {
            int w = s[0], h = s[1];
            int[] win = WorkspaceBackdropPolicy.hostWindowSize(w, h);
            check(win[0] == w && win[1] == h, "host window full " + w + "x" + h);
            int[] bd = WorkspaceBackdropPolicy.backdropBounds(w, h);
            check(WorkspaceBackdropPolicy.coversFullDisplay(bd, w, h),
                    "backdrop covers " + w + "x" + h);
            for (float d : densities) {
                for (boolean right : new boolean[]{false, true}) {
                    MiStepLayout l = MiStepLayout.of(w, h, right, d, w >= 1500);
                    check(WorkspaceBackdropPolicy.contains(bd, l.mainBounds()),
                            "main inside backdrop " + w + "x" + h + " d" + d);
                    for (int i = 0; i < l.cellCount; i++)
                        check(WorkspaceBackdropPolicy.contains(bd, l.cellBounds(i)),
                                "cell inside backdrop " + w + "x" + h + " d" + d);
                    // Side margins (the black-bar zones) are inside backdrop.
                    check(WorkspaceBackdropPolicy.contains(bd,
                            new int[]{0, 0, l.marginX, h}), "left margin covered");
                    check(WorkspaceBackdropPolicy.contains(bd,
                            new int[]{w - l.marginX, 0, w, h}), "right margin covered");
                }
            }
        }
        System.out.println("WorkspaceBackdropPolicyTest checks=" + checks);
    }
}
