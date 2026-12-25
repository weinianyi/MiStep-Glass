package com.jiusis.mistep;

/** Side column paging: at most 6 pages, each page one full column of cells.
 *  Pages are only added from the dots popup (+) and swipes wrap around. */
final class SidePagePolicy {
    static final int MAX_PAGES = 6;
    /** 1000459 repagination: 24 built rows at two windows per
     *  page = 12 effective pages; wrap/dot math must allow it.
     *  Built rows stay capped by maxRows (6 pages of 4). */
    static final int MAX_EFFECTIVE_PAGES = 12;

    private SidePagePolicy() {}

    /** Dot row geometry: centers equidistant, row centered. */
    static float dotGap(float dotsHeight) {
        return Math.max(3f, dotsHeight * 0.16f) * 3.2f;
    }

    static float dotCenterX(float width, int count, int index, float gap) {
        return width / 2f - gap * (count - 1) / 2f + gap * index;
    }

    static int clampPage(int page) {
        return Math.max(0, Math.min(MAX_EFFECTIVE_PAGES - 1, page));
    }

    static int pageCount(int count) {
        return Math.max(1, Math.min(MAX_EFFECTIVE_PAGES, count));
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

    /** 1000432 two-finger page intent: both fingers land near-
     *  simultaneously, far enough apart, and both travel the same
     *  horizontal direction far enough. One finger dragging then a
     *  second landing (main app pulled in) never qualifies. */
    static boolean twoFingerIntent(long firstDownMs, long secondDownMs,
            float spacingPx, float dx0, float dy0, float dx1, float dy1,
            float density) {
        float d = density > 0f ? density : 2.75f;
        if (secondDownMs - firstDownMs > 250L) return false;
        if (spacingPx < 40f * d) return false;
        if (Math.signum(dx0) != Math.signum(dx1)) return false;
        float each = 24f * d;
        if (Math.abs(dx0) < each || Math.abs(dx1) < each) return false;
        float cx = (dx0 + dx1) / 2f, cy = (dy0 + dy1) / 2f;
        return Math.abs(cx) >= 30f * d
                && Math.abs(cx) > Math.abs(cy) * 1.5f;
    }

    /** Physical slot position per side row. Visible rows take
     *  1..pageCells; overflow rows take the remaining free
     *  positions (unused physical cells first, then positions
     *  past the top slot), never the top slot itself.
     *  1000460: 4 rows in a 6-slot array (main+4 cells+top) at
     *  pageCells=3 overflowed one row; the old tail started at
     *  the top index, skipped it, and wrote index 6 -> SystemUI
     *  crash on push settle (K50 log 2026-12-21). */
    static int[] slotPositions(int rowCount, int firstRow,
            int pageCells, int slotCount, int... reserved) {
        int cells = Math.max(1, pageCells);
        int[] out = new int[Math.max(0, rowCount)];
        boolean[] used = new boolean[Math.max(0, slotCount)];
        if (used.length > 0) used[0] = true;
        // Reserve the top slot; an overflow side row landing on
        // it would evict the top window's Slot from the array.
        if (reserved != null) for (int r : reserved)
            if (r >= 0 && r < used.length) used[r] = true;
        for (int i = 0; i < out.length; i++) {
            int viewportRow = i - firstRow;
            if (viewportRow >= 0 && viewportRow < cells
                    && 1 + viewportRow < used.length) {
                out[i] = 1 + viewportRow;
                used[out[i]] = true;
            } else out[i] = -1;
        }
        int next = 1;
        for (int i = 0; i < out.length; i++) {
            if (out[i] >= 0) continue;
            while (next < used.length && used[next]) next++;
            out[i] = Math.min(next, Math.max(0, used.length - 1));
            if (next < used.length) used[next] = true;
        }
        return out;
    }

    /** 1000464: authoritative row total after adding one page
     *  at the current notch (pageCells rows), capped at built max. */
    static int rowsAfterAdd(int rows, int pageCells, int maxRows) {
        return Math.min(Math.max(1, maxRows),
                Math.max(0, rows) + Math.max(1, pageCells));
    }

    /** 1000464: row total after closing one page at the current
     *  notch; never below one page. Previously only the 4-cell
     *  notch shrank the total, so 6/3/2-cell closes kept the
     *  same dot count and looked undeletable. */
    static int rowsAfterClose(int rows, int pageCells) {
        int cells = Math.max(1, pageCells);
        return Math.max(cells, Math.max(0, rows) - cells);
    }

    static int effectivePages(int rows, int pageCells) {
        int cells = Math.max(1, pageCells);
        return Math.max(1, Math.min(MAX_EFFECTIVE_PAGES,
                (Math.max(0, rows) + cells - 1) / cells));
    }

    static String label(int page, int count) {
        return (Math.floorMod(page, pageCount(count)) + 1) + "/" + pageCount(count);
    }
}
