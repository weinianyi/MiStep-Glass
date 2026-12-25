package com.jiusis.mistep;

public final class SidePagePolicyTest {
    private static void eq(int want, int got, String what) {
        if (want != got) throw new AssertionError(what + " want=" + want + " got=" + got);
    }

    public static void main(String[] args) {
        // Phone: 3 cells/page, max 6 pages = 18 windows, added only via +.
        eq(18, SidePagePolicy.maxRows(3), "maxRows phone");
        eq(0, SidePagePolicy.targetPage(0, -1, 1), "single page prev stays");
        eq(0, SidePagePolicy.targetPage(0, 1, 1), "single page next stays, no auto-add");
        eq(1, SidePagePolicy.targetPage(0, 1, 3), "next");
        eq(0, SidePagePolicy.targetPage(2, 1, 3), "last wraps to first");
        eq(2, SidePagePolicy.targetPage(0, -1, 3), "first wraps to last");
        eq(0, SidePagePolicy.targetPage(5, 1, 6), "6th wraps to first");
        eq(3, SidePagePolicy.virtualTargetPage(2, 0, 1, 3), "wrap fwd virtual");
        eq(-1, SidePagePolicy.virtualTargetPage(0, 2, -1, 3), "wrap back virtual");
        eq(2, SidePagePolicy.virtualTargetPage(0, 2, 1, 3), "jump fwd virtual");
        if (!SidePagePolicy.canAddPage(5)) throw new AssertionError("can add to 6");
        if (SidePagePolicy.canAddPage(6)) throw new AssertionError("cap 6 pages");
        eq(0, SidePagePolicy.pageOffsetRows(0, 3), "offset p1");
        eq(3, SidePagePolicy.pageOffsetRows(1, 3), "offset p2");
        eq(6, SidePagePolicy.pageOffsetRows(2, 3), "offset p3");
        eq(15, SidePagePolicy.pageOffsetRows(5, 3), "offset p6");
        eq(3, SidePagePolicy.rowsForPage(0, 3), "rows p1");
        eq(9, SidePagePolicy.rowsForPage(2, 3), "rows p3");
        eq(18, SidePagePolicy.rowsForPage(5, 3), "rows p6");
        eq(0, SidePagePolicy.pageOfRow(2, 3), "row2 page1");
        eq(1, SidePagePolicy.pageOfRow(3, 3), "row3 page2");
        eq(2, SidePagePolicy.pageOfRow(8, 3), "row8 page3");
        eq(5, SidePagePolicy.pageOfRow(99, 3), "row clamp");
        eq(1, SidePagePolicy.pageOfOffset(3f, 3, 3), "offset page");
        eq(0, SidePagePolicy.pageOfOffset(9f, 3, 3), "offset wrap page");
        eq(2, SidePagePolicy.pageOfOffset(-3f, 3, 3), "offset wrap back");
        if (!"1/1".equals(SidePagePolicy.label(0, 1))) throw new AssertionError("label 1/1");
        if (!"2/3".equals(SidePagePolicy.label(1, 3))) throw new AssertionError("label 2/3");
        if (!"6/6".equals(SidePagePolicy.label(5, 9))) throw new AssertionError("label clamp");
        eq(1, SidePagePolicy.dotCount(1), "dots 1 page");
        eq(6, SidePagePolicy.dotCount(9), "dots cap 6");
        eq(0, SidePagePolicy.pageAfterClose(0, 1, 3), "close later keeps current");
        eq(1, SidePagePolicy.pageAfterClose(1, 1, 3), "close current next shifts in");
        eq(1, SidePagePolicy.pageAfterClose(2, 0, 3), "close earlier shifts");
        eq(1, SidePagePolicy.pageAfterClose(2, 2, 3), "close last current");
        // Tablet landscape: 4 cells/page, 6 pages.
        eq(24, SidePagePolicy.maxRows(4), "maxRows tablet");
        eq(8, SidePagePolicy.pageOffsetRows(2, 4), "offset tablet p3");
        // v1.0.46 finger-follow drag: displacement maps to progress.
        if (Math.abs(SidePagePolicy.dragOffsetRows(0f, -100f, 200f, 3) - 1.5f) > .001f)
            throw new AssertionError("half page finger = half page progress");
        if (Math.abs(SidePagePolicy.dragOffsetRows(3f, 200f, 200f, 3) - 0f) > .001f)
            throw new AssertionError("full page back drag");
        if (Math.abs(SidePagePolicy.dragOffsetRows(0f, -9999f, 200f, 3) - 3f) > .001f)
            throw new AssertionError("drag clamps to adjacent page");
        eq(1, SidePagePolicy.settlePage(0, .4f, 0f, 200f, 3), "past 35% completes");
        eq(0, SidePagePolicy.settlePage(0, .2f, 0f, 200f, 3), "short drag returns");
        eq(1, SidePagePolicy.settlePage(0, .1f, -1200f, 200f, 3), "left fling completes");
        eq(2, SidePagePolicy.settlePage(0, -.4f, 0f, 200f, 3), "back drag wraps prev");
        eq(0, SidePagePolicy.settlePage(2, .4f, 0f, 200f, 3), "fwd drag wraps first");
        if (SidePagePolicy.settleDurationMs(1f) != 420L)
            throw new AssertionError("full page settle is unified 420ms");
        if (SidePagePolicy.settleDurationMs(.1f) != 120L)
            throw new AssertionError("short snap-back floor");
        // v1.0.47 rapid repeat swipe interrupting a settle: drag starts
        // from the fractional offset, progress measured from the virtual
        // start page, settle lands adjacent without reversing.
        if (Math.abs(SidePagePolicy.dragOffsetRows(2.4f, 0f, 200f, 3) - 2.4f) > .001f)
            throw new AssertionError("interrupted settle drag starts in place");
        eq(1, SidePagePolicy.settlePage(1, (2.4f - 3f) / 3f, 0f, 200f, 3),
                "interrupted near target completes to that page");
        eq(0, SidePagePolicy.settlePage(0, (0.9f - 0f) / 3f, 0f, 200f, 3),
                "dragged back under threshold returns");
        eq(1, SidePagePolicy.settlePage(2, .4f, 0f, 200f, 2),
                "virtual wrap start settles to next page");
        // v1.0.49 add-page transparency: page 1 occupied, add page 2,
        // page 1 went transparent; adding page 3 restored it. With 2-3
        // pages every page stays prepared (near), so a returning page
        // sees no preparing edge -- the shown edge must repair instead.
        for (int count = 1; count <= 6; count++) {
            for (int page = 0; page < count; page++) {
                float offset = SidePagePolicy.pageOffsetRows(page, 3);
                for (int row = page * 3; row < page * 3 + 3; row++) {
                    if (SidePagePolicy.pageDelta(row, offset, 3, count) != 0f)
                        throw new AssertionError("current row delta 0 count="
                                + count + " page=" + page + " row=" + row);
                    if (!SidePagePolicy.nearPage(row, offset, 3, count))
                        throw new AssertionError("current row near count=" + count);
                    if (SidePagePolicy.seatedRowAlpha(row, offset, 3, count, 1f) != 1f)
                        throw new AssertionError("current row opaque count="
                                + count + " page=" + page + " row=" + row);
                }
            }
        }
        // 1->2: both pages prepared at either seat; no preparing edge on
        // return, shown edge + hidden task must need repair.
        if (!SidePagePolicy.nearPage(0, 3f, 3, 2)
                || !SidePagePolicy.nearPage(3, 0f, 3, 2))
            throw new AssertionError("2 pages both stay prepared");
        if (!SidePagePolicy.needsVisibilityRepair(true, false, true, false, false))
            throw new AssertionError("shown edge repairs hidden returning task");
        if (!SidePagePolicy.needsVisibilityRepair(false, true, true, false, false))
            throw new AssertionError("preparing edge still repairs");
        if (SidePagePolicy.needsVisibilityRepair(true, true, true, false, true))
            throw new AssertionError("visible task needs no repair");
        if (SidePagePolicy.needsVisibilityRepair(true, true, true, true, false))
            throw new AssertionError("still task must stay hidden");
        if (SidePagePolicy.needsVisibilityRepair(false, false, true, false, false))
            throw new AssertionError("no edge, no repair spam");
        if (SidePagePolicy.needsVisibilityRepair(true, false, false, false, false))
            throw new AssertionError("empty row needs no repair");
        // 2->3->6 add and close back down: seated alpha stays opaque for
        // the current page at every count, off pages seated alpha 0.
        for (int count = 2; count <= 6; count++) {
            float offset = 0f; // seated on page 1 after add/close/jump back
            for (int row = 0; row < count * 3; row++) {
                float want = row < 3 ? 1f : 0f;
                if (SidePagePolicy.seatedRowAlpha(row, offset, 3, count, 1f) != want)
                    throw new AssertionError("seated alpha count=" + count
                            + " row=" + row);
            }
        }
        // Wrap neighbours are the prepared copies, opposite page of 4+
        // is not prepared (its return does fire a preparing edge).
        if (!SidePagePolicy.nearPage(0, 6f, 3, 3))
            throw new AssertionError("3 pages page1 prepared from page3");
        if (SidePagePolicy.nearPage(6, 0f, 3, 4))
            throw new AssertionError("4 pages opposite page not prepared");
        // v1.0.56 settle virtual page: reverse fling lands previous
        // even though progress is positive; cancel returns to the
        // virtual start (wrap copies included).
        eq(-1, SidePagePolicy.settleVirtualPage(0, .1f, 1600f, 200f, false),
                "reverse fling settles previous");
        eq(1, SidePagePolicy.settleVirtualPage(0, -.1f, -1600f, 200f, false),
                "forward fling settles next");
        eq(3, SidePagePolicy.settleVirtualPage(3, -.4f, 0f, 200f, true),
                "cancel returns to virtual wrap start");
        eq(-1, SidePagePolicy.settleVirtualPage(-1, .4f, 0f, 200f, true),
                "cancel returns to virtual wrap-back start");
        eq(0, SidePagePolicy.settleVirtualPage(0, .2f, 0f, 200f, false),
                "short drag returns");
        System.out.println("SidePagePolicyTest OK");
    }
}
