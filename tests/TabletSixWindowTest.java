package com.jiusis.mistep;

import java.util.Arrays;

public final class TabletSixWindowTest {
    private static int checks;
    private static void check(boolean value, String reason) {
        checks++;
        if (!value) throw new AssertionError(reason);
    }

    private static void scrollingGeometry(MiStepLayout layout) {
        int count = layout.cellCount;
        if (!layout.tabletLandscape) {
            // v1.0.40 phone paging: pages slide horizontally, one page
            // is cellCount rows; settled page seats rows at cell bounds.
            for (int i = 0; i < count; i++) {
                check(Arrays.equals(layout.sideScrollBounds(i, 0), layout.cellBounds(i)),
                        "page 1 seats each task at swap position");
                check(Arrays.equals(layout.sideScrollBounds(i + count, count),
                        layout.cellBounds(i)), "page 2 seats each task at swap position");
                check(Arrays.equals(layout.sideScrollBounds(i + 2 * count, 2 * count),
                        layout.cellBounds(i)), "page 3 seats each task at swap position");
            }
            float half = count / 2f;
            int[] leaving = layout.sideScrollBounds(0, half);
            int[] entering = layout.sideScrollBounds(count, half);
            check(leaving[0] < layout.sideViewportLeft
                            && leaving[2] > layout.sideViewportLeft,
                    "leaving page moves partially past the leading edge");
            check(entering[0] < layout.sideViewportRight
                            && entering[2] > layout.sideViewportRight,
                    "entering page crosses the trailing edge");
            // v1.0.46 push-and-squeeze: at half progress both pages are
            // squeezed narrower than a cell and share the column (the
            // entering page pushes the leaving page), not translated
            // at full width.
            check(leaving[2] - leaving[0] < layout.cellWidth
                            && entering[2] - entering[0] < layout.cellWidth,
                    "both pages squeeze mid-slide");
            check(Math.abs(entering[0] - leaving[2]) <= 2,
                    "entering page pushes leaving page, edges meet");
            check(leaving[0] < layout.cellX, "leaving page squeezed past leading edge");
            int[] quarter = layout.sideScrollBounds(0, count / 4f);
            int[] quarterIn = layout.sideScrollBounds(count, count / 4f);
            check(quarter[2] - quarter[0] > leaving[2] - leaving[0]
                            && quarterIn[2] - quarterIn[0] < entering[2] - entering[0],
                    "squeeze follows progress monotonically");
            int[] before = layout.sideScrollBounds(count, count - .0001f);
            int[] after = layout.sideScrollBounds(count, count);
            check(Math.abs(before[0] - after[0]) <= 1, "page snap is continuous");
            // v1.0.47 occupied-window row pinning: across the whole
            // finger-follow sweep (including fractional offsets crossing
            // integers, both directions and wrap offsets) every row
            // stays in its own cell row, order never rotates.
            for (int row = 0; row < count * 3; row++) {
                int[] cell = layout.cellBounds(row % count);
                for (float off = -count; off <= count * 3f; off += .25f) {
                    int[] b = layout.sideScrollBounds(row, off);
                    check(b[1] == cell[1] && b[3] == cell[3],
                            "row " + row + " pinned at offset " + off);
                }
                // Continuity across integer crossings: no row jump.
                for (int k = -1; k <= 3; k++) {
                    int[] a = layout.sideScrollBounds(row, k - .0001f);
                    int[] c = layout.sideScrollBounds(row, k + .0001f);
                    check(a[1] == c[1] && a[3] == c[3],
                            "row " + row + " continuous across offset " + k);
                }
            }
            // v1.0.48 occupied-window scale: the task leash scale is
            // the full seated cell at every offset, both layouts.
            // Deriving it from the squeezed bounds width shrank the
            // task uniformly mid-slide and stranded it narrow at
            // settle (right-layout screenshots: half-size strip
            // anchored at the cell's top-left).
            for (int row = 0; row < count * 3; row++) {
                float want = layout.cellScale(row % count);
                check(layout.sideTaskScale(row) == want,
                        "row " + row + " task scale is the full cell scale");
                for (float off = -count; off <= count * 3f; off += .25f) {
                    int[] b = layout.sideScrollBounds(row, off);
                    check(layout.sideTaskScale(row) == want,
                            "row " + row + " task scale invariant at offset " + off);
                    // Squeezed bounds must never feed the leash scale:
                    // content height at want scale fills the cell.
                    check(Math.abs(layout.height * want
                                    - (layout.cellBounds(row % count)[3]
                                            - layout.cellBounds(row % count)[1])) <= 1.5f,
                            "row " + row + " task height fills its cell");
                    if (b[2] - b[0] < layout.cellWidth)
                        check(want > (b[2] - b[0]) / (float) layout.width,
                                "row " + row + " squeezed bounds do not shrink task");
                }
            }
            // Mirrored layouts: side column sits opposite the main
            // window and squeezed pages still meet edge to edge.
            int[] cell0 = layout.cellBounds(0);
            if (layout.mainOnRight)
                check(cell0[2] <= layout.mainX, "side column left of main");
            else
                check(cell0[0] >= layout.mainX + layout.mainWidth,
                        "side column right of main");
            check(Math.abs(entering[0] - leaving[2]) <= 2,
                    "squeezed pages meet in mirrored layout");
            return;
        }
        int axis = 0;
        int start = layout.sideViewportLeft;
        int end = layout.sideViewportRight;
        check(Math.abs(layout.sideScrollPitch() * count - (end - start + layout.cellGapY)) < .01f,
                "scrolling pitch covers each group and one gutter");
        for (int i = 0; i < count; i++) {
            check(Arrays.equals(layout.sideScrollBounds(i + 2, 2), layout.cellBounds(i)),
                    "settled scroll seats each task at the same position used by swap");
        }
        int[] leaving = layout.sideScrollBounds(0, .5f);
        int[] entering = layout.sideScrollBounds(count, .5f);
        check(leaving[axis] < start && leaving[axis + 2] > start,
                "first task moves partially past the leading edge");
        check(entering[axis] < end && entering[axis + 2] > end,
                "next task enters the trailing edge");
        int[] before = layout.sideScrollBounds(count, .9999f);
        int[] after = layout.sideScrollBounds(count, 1f);
        check(Math.abs(before[axis] - after[axis]) <= 1, "snap preserves continuous placement");
    }

    public static void main(String[] args) {
        for (int h : new int[]{800,1200,1600,2032,2400})
            for (float ratio : new float[]{1.2f,1.5f,1.6f,1.8f,2f})
                for (float density : new float[]{1,1.5f,2,2.5f,3})
                    for (boolean right : new boolean[]{false,true}) {
                    int w=Math.round(h*ratio);
                    MiStepLayout l=MiStepLayout.of(w,h,right,density,true);
                    check(l.tabletLandscape && l.mainOnRight==right && l.cellCount==4,
                            "landscape preserves the main side selected by the entry gesture");
                    check(l.gap==Math.max(2,Math.round(MiStepLayout.DESIGN_GAP_DP*density)),
                            "tablet uses the same physical gap rule as portrait");
                    check(l.fillsScreen(),"regions reach display edges");
                    int end=0;
                    for(int i=0;i<4;i++) {
                        int[] b=l.cellBounds(i);
                        check(b[0]==(i==0?0:end+l.gap) && b[1]==l.toolHeight+l.gap
                                && b[2]<=w && b[3]==l.topStrip-l.gap,"top cells preserve shared gutters");
                        check(b[2]-b[0]>b[3]-b[1],"landscape panel");
                        check(l.cellScale(i)>0 && l.cellScale(i)<l.mainScale,"full display viewport fits cell");
                        float shownWidth=w*l.cellScale(i), shownHeight=h*l.cellScale(i);
                        check(Math.abs(shownWidth-(b[2]-b[0]))<=1.5f,
                                "cell "+i+" must not expose a horizontal backing strip");
                        check(Math.abs(shownHeight-(b[3]-b[1]))<=1.5f,
                                "cell "+i+" must not expose a vertical backing strip");
                        end=b[2];
                    }
                    int[] r=l.interactiveBounds();
                    check(r[0]==(right?0:l.mainWidth+l.gap) && r[2]==(right?l.cellWidth:w)
                            && r[1]==l.mainY && r[3]==h-l.bottomReserve,"interactive task follows the entry edge");
                    check(right?r[2]+l.gap==l.mainX:l.mainWidth+l.gap==r[0],
                            "main and interactive task retain exactly one shared gutter");
                    int[] gap=l.mainGapBounds();
                    check(gap[0]==(right?r[2]:l.mainWidth) && gap[2]-gap[0]==l.gap
                            && gap[1]==l.mainY && gap[3]==h-l.bottomReserve,
                            "wallpaper gutter follows the mirrored main and interactive task");
                    // Real tablet admission requires a short edge of at least 600dp.
                    if (h>=600*density) check(r[2]-r[0]<r[3]-r[1],"right panel portrait");
                    TopTaskGeometry g=new TopTaskGeometry(r,density);
                    check(g.left==r[0] && g.top==r[1],"right app configuration uses the panel origin");
                    if (h>=600*density) check(g.logicalWidth<g.logicalHeight,"portrait app configuration");
                    check(Math.abs(g.logicalWidth*g.scale-(r[2]-r[0]))<=.5f,"one horizontal transform");
                    check(Math.abs(g.logicalHeight*g.scale-(r[3]-r[1]))<=.5f,"one vertical transform");
                    MiStepLayout old=MiStepLayout.of(w,h,false,density);
                    check(old.cellCount==3 && !old.tabletLandscape,"legacy caller unchanged");
                    // Phone layout now also lifts above the bottom dock, so only
                    // the origin comparison still isolates the tablet toolbar.
                    check(l.mainOffsetY>old.mainOffsetY,
                            "toolbar height is included in the tablet task layout");
                    check(Math.abs(l.mainDispWidth-l.mainWidth)<=1
                            && Math.abs(l.mainDispHeight-l.mainHeight)<=1,
                            "main task retains display aspect without exposed backing");
                    check(l.mainOffsetX==(right?l.sideWidth:0) && l.mainOffsetY==l.mainY,
                            "main surface and input use the same origin");
                    scrollingGeometry(l);
                }
        MiStepLayout pad=MiStepLayout.of(3048,2032,false,2.5f,true);
        check(pad.topStrip==606 && pad.mainWidth==2139 && pad.mainHeight==1426,
                "Pad toolbar and proportional row determine the remaining main rectangle");
        check(pad.cellBounds(0)[2]==759 && pad.cellBounds(0)[3]-pad.cellBounds(0)[1]==506,
                "Pad top task fills 759 by 506 instead of 612 by 408");
        MiStepLayout leftEntry=MiStepLayout.of(3048,2032,true,2.5f,true);
        check(java.util.Arrays.equals(leftEntry.mainBounds(),new int[]{909,606,3048,2032})
                && java.util.Arrays.equals(leftEntry.interactiveBounds(),new int[]{0,606,904,2032}),
                "left corner opens the portrait task at left and real main at right");
        for(int i=0;i<4;i++)check(java.util.Arrays.equals(pad.cellBounds(i),leftEntry.cellBounds(i)),
                "entry edge leaves the four top cells in place");
        for (boolean right : new boolean[]{false, true}) {
            MiStepLayout portrait = MiStepLayout.of(2032, 3048, right, 2.5f, true);
            scrollingGeometry(portrait);
            check(portrait.sideViewportContains(portrait.cellX, portrait.topStrip)
                            && !portrait.sideViewportContains(portrait.cellX, portrait.topStrip - 1),
                    "portrait scroll starts below the toolbar");
        }
        check(pad.sideViewportContains(0, pad.toolHeight + pad.gap)
                        && !pad.sideViewportContains(0, pad.toolHeight)
                        && !pad.sideViewportContains(0, pad.topStrip - pad.gap),
                "landscape scroll excludes the toolbar and bottom gutter");
        check(!pad.sideViewportContains(pad.cellX, pad.topStrip),
                "independent interactive task is outside the scrolling strip");
        check(!MiStepLayout.of(1200,2608,false,2.75f,true).tabletLandscape,"portrait keeps legacy layout");
        check(!MiStepLayout.of(4000,1200,false,2,true).tabletLandscape,"ultrawide outside supported geometry");
        System.out.println("TabletSixWindow: "+checks+" checks passed");
    }
}
