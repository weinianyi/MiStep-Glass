package com.jiusis.mistep;

/** Side column paging: at most 6 pages, each page one full column of cells.
 *  Pages are only added from the dots popup (+) and swipes wrap around. */
final class SidePagePolicy {
    static final int MAX_PAGES = 6;

    private SidePagePolicy() {}

    static int clampPage(int page) {
        return Math.max(0, Math.min(MAX_PAGES - 1, page));
    }

    static int pageCount(int count) {
        return Math.max(1, Math.min(MAX_PAGES, count));
    }

    static boolean canAddPage(int count) {
        return pageCount(count) < MAX_PAGES;
    }

    /** Wrap-around target within existing pages; never adds a page.
     *  direction > 0: next (left swipe), last wraps to first; < 0: previous. */
    static int targetPage(int current, int direction, int count) {
        int pages = pageCount(count);
        int page = Math.floorMod(current, pages);
        if (direction > 0) page = (page + 1) % pages;
        else if (direction < 0) page = (page - 1 + pages) % pages;
        return page;
    }

    /** Virtual page to animate to so wrap keeps sliding the swipe way:
     *  last -> first animates to pageCount, first -> last to -1. */
    static int virtualTargetPage(int current, int target, int direction, int count) {
        int pages = pageCount(count);
        int cur = Math.floorMod(current, pages);
        int tgt = Math.floorMod(target, pages);
        if (direction > 0) return tgt > cur ? tgt : tgt + pages;
        if (direction < 0) return tgt < cur ? tgt : tgt - pages;
        return tgt;
    }

    static int pageOffsetRows(int page, int cellCount) {
        return page * Math.max(1, cellCount);
    }

    static int rowsForPage(int page, int cellCount) {
        return (clampPage(page) + 1) * Math.max(1, cellCount);
    }

    static int maxRows(int cellCount) {
        return MAX_PAGES * Math.max(1, cellCount);
    }

    static int pageOfRow(int row, int cellCount) {
        return clampPage(Math.max(0, row) / Math.max(1, cellCount));
    }

    static int pageOfOffset(float offsetRows, int cellCount, int count) {
        int pages = pageCount(count);
        return Math.floorMod(Math.round(offsetRows / Math.max(1, cellCount)), pages);
    }

    /** Dots shown = built pages only, capped at 6; starts at 1. */
    static int dotCount(int count) {
        return pageCount(count);
    }

    /** Current page after closing {@code closed} of {@code count}. */
    static int pageAfterClose(int current, int closed, int count) {
        int pages = Math.max(1, pageCount(count) - 1);
        int page = current > closed ? current - 1 : current;
        return Math.max(0, Math.min(pages - 1, page));
    }

    /** Finger-follow drag: dx<0 (left swipe) moves toward next page.
     *  One page width of finger travel = one page, clamped to the
     *  adjacent pages so a long drag never reveals a third page. */
    static float dragOffsetRows(float startOffsetRows, float dxPx,
            float pageWidthPx, int cellCount) {
        float width = Math.max(1f, pageWidthPx);
        float rows = startOffsetRows - dxPx / width * Math.max(1, cellCount);
        float span = Math.max(1, cellCount);
        return Math.max(startOffsetRows - span,
                Math.min(startOffsetRows + span, rows));
    }

    /** Page to settle on after a finger drag: past 35% of a page, or a
     *  fling in the drag direction, completes; otherwise returns.
     *  velocityPxPerSec is finger velocity (left swipe negative). */
    static int settlePage(int startPage, float progressPages,
            float velocityPxPerSec, float pageWidthPx, int count) {
        float flingPages = velocityPxPerSec / Math.max(1f, pageWidthPx);
        float projected = progressPages - flingPages * 0.12f;
        int dir = projected > 0.35f ? 1 : projected < -0.35f ? -1 : 0;
        return dir == 0 ? Math.floorMod(startPage, pageCount(count))
                : targetPage(startPage, dir, count);
    }

    /** Virtual page a drag settles to, relative to the (possibly
     *  virtual, e.g. -1 or count during a wrap) start page. The
     *  direction comes from the projected landing, never from the
     *  raw progress sign: a fast reverse fling after a small
     *  forward drag lands on the previous page, and animating to
     *  the next virtual page then rebasing read as a jump.
     *  A cancelled drag returns to its virtual start page so the
     *  rebase lands on the wrapped real page, not a negative or
     *  past-the-end offset. */
    static int settleVirtualPage(int startVirtualPage, float progressPages,
            float velocityPxPerSec, float pageWidthPx, boolean cancelled) {
        if (cancelled) return startVirtualPage;
        float flingPages = velocityPxPerSec / Math.max(1f, pageWidthPx);
        float projected = progressPages - flingPages * 0.12f;
        int dir = projected > 0.35f ? 1 : projected < -0.35f ? -1 : 0;
        return startVirtualPage + dir;
    }

    /** Settle duration scales with remaining travel; a full page is
     *  the unified 420ms, a short snap-back is quicker. */
    static long settleDurationMs(float remainingPages) {
        float remaining = Math.min(1f, Math.abs(remainingPages));
        return Math.max(120L, Math.round(420f * remaining));
    }

    /** Nearest-copy page distance of a row from the seated offset, in
     *  pages: 0 = current page, +1 = next waiting, -1 = previous gone.
     *  Wrap copies keep the slide direction (last -> first enters from
     *  the trailing edge). Single page never wraps. */
    static float pageDelta(int row, float offsetRows, int cellCount, int count) {
        int cells = Math.max(1, cellCount);
        float delta = Math.floorDiv(row, cells) - offsetRows / (float) cells;
        int pages = pageCount(count);
        if (pages > 1) delta -= pages * Math.round(delta / pages);
        return delta;
    }

    /** Rows kept warm (prepared) around the seated page. With 2-3 pages
     *  every page is current/next/previous, so all stay prepared and a
     *  returning page never sees a preparing edge. */
    static boolean nearPage(int row, float offsetRows, int cellCount, int count) {
        float delta = pageDelta(row, offsetRows, cellCount, count);
        return delta > -1.2f && delta < 1.2f;
    }

    /** A seated/returning occupied row whose task was hidden while its
     *  page was away needs the unhide repair. The preparing edge alone
     *  misses 2-page returns (both pages stay prepared, so no edge
     *  fires and the first page stayed transparent until a 3rd page
     *  created a preparing edge); the shown edge must trigger it too. */
    static boolean needsVisibilityRepair(boolean shownEdge, boolean preparing,
            boolean occupied, boolean still, boolean taskVisible) {
        return (shownEdge || preparing) && occupied && !still && !taskVisible;
    }

    /** Alpha an occupied side row must present at rest: current page
     *  rows are fully opaque at any page count. */
    static float seatedRowAlpha(int row, float offsetRows, int cellCount,
            int count, float workspaceAlpha) {
        return Math.abs(pageDelta(row, offsetRows, cellCount, count)) < 0.5f
                ? workspaceAlpha : 0f;
    }

    static String label(int page, int count) {
        return (Math.floorMod(page, pageCount(count)) + 1) + "/" + pageCount(count);
    }
}
