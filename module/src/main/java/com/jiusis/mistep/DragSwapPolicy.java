package com.jiusis.mistep;

/**
 * Pure drop-target / swap-plan policy for long-press drag swap (v1.0.31+).
 *
 * Extracted from MiStepHost so the coordinate rules are unit-testable
 * without Android: every rect is in physical screen coordinates
 * ([left, top, right, bottom), half-open like slotAtPoint), the caller
 * supplies the *visible* rects (side cells already clipped to the side
 * viewport, top window already resolved for phone vs tablet), and this
 * class only decides. It never touches tasks, views or the scene.
 *
 * Rules that the v1.0.31 inline version got wrong and this class pins:
 *  - dropping back on the source window is a cancel, never a swap with
 *    whatever happens to overlap underneath it;
 *  - overlapping candidates resolve to the smallest containing rect
 *    (most specific window), deterministically, instead of whichever
 *    branch happened to be checked first (tablet top row vs top window);
 *  - half-open edges: a point on a shared edge belongs to exactly one
 *    window, gaps between windows are a cancel.
 */
final class DragSwapPolicy {
    static final int NONE = 0, MAIN = 1, TOP = 2, SIDE = 3;

    /** What executeDragSwap must do for a resolved drop. */
    static final int PLAN_CANCEL = 0;
    /** Side cell -> main: live swap, main app enters the cell. */
    static final int PLAN_SIDE_TO_MAIN = 1;
    /** Top task -> main: top comes to front, old main takes the origin cell if free. */
    static final int PLAN_TOP_TO_MAIN = 2;
    /** Side cell -> empty top window: claim, cell becomes empty. */
    static final int PLAN_CELL_TO_TOP_EMPTY = 3;
    /** Side cell <-> occupied top window: true one-to-one swap. */
    static final int PLAN_CELL_TOP_SWAP = 4;
    /** Top task -> empty side cell: move, top becomes empty. */
    static final int PLAN_TOP_TO_CELL_EMPTY = 5;
    /** Top task <-> occupied side cell: true one-to-one swap. */
    static final int PLAN_TOP_CELL_SWAP = 6;
    /** Side cell <-> side cell (either may be empty): exchange positions. */
    static final int PLAN_SIDE_SIDE = 7;

    /** Long-press arm expires with the close badge; a stale arm must never drag. */
    static final long ARM_TIMEOUT_MS = CloseBadgeGesture.BADGE_TIMEOUT_MS;
    /** A drag whose UP/CANCEL never arrives is cancelled, ghost removed. */
    static final long DRAG_TIMEOUT_MS = 15_000L;
    /**
     * Async transfer watchdog: normal return/adopt chains settle in
     * ~3s (1.5s viewport prepare + bounded adoption checks). Past this,
     * restore operability (input, ghost, badge) instead of freezing
     * SystemUI behind a stuck transition.
     */
    static final long TRANSFER_TIMEOUT_MS = 8_000L;

    static final class Target {
        final int kind;
        /** Slot index for SIDE, -1 otherwise. */
        final int slotIndex;
        final int[] rect;

        Target(int kind, int slotIndex, int[] rect) {
            this.kind = kind;
            this.slotIndex = slotIndex;
            this.rect = rect == null ? null : rect.clone();
        }
    }

    private DragSwapPolicy() {}

    static boolean contains(int[] rect, float x, float y) {
        return rect != null && rect[2] > rect[0] && rect[3] > rect[1]
                && x >= rect[0] && x < rect[2] && y >= rect[1] && y < rect[3];
    }

    private static long area(int[] rect) {
        return (long) (rect[2] - rect[0]) * (rect[3] - rect[1]);
    }

    /**
     * Resolve the drop target at (x, y).
     *
     * @param sourceIsTop    source window is the top window
     * @param sourceSlot     source slot index (side cell), -1 for top
     * @param sourceRect     visible rect of the source window
     * @param topRect        top window rect, or null when it cannot accept
     *                       a drop right now (busy / rolling / not ready)
     * @param cellSlots      slot indices of candidate side cells
     * @param cellRects      visible (viewport-clipped) rect per cellSlots
     *                       entry; null entries are not candidates
     * @param mainRect       main window rect, or null when unavailable
     */
    static Target resolve(boolean sourceIsTop, int sourceSlot, int[] sourceRect,
                          int[] topRect, int[] cellSlots, int[][] cellRects,
                          int[] mainRect, float x, float y) {
        if (!Float.isFinite(x) || !Float.isFinite(y)) return new Target(NONE, -1, null);
        // Back on the source window: cancel, even if another window's
        // rect overlaps underneath (scroll-clipped cells, tablet rows).
        if (contains(sourceRect, x, y)) return new Target(NONE, -1, null);

        Target best = null;
        long bestArea = Long.MAX_VALUE;
        if (!sourceIsTop && contains(topRect, x, y)) {
            best = new Target(TOP, -1, topRect);
            bestArea = area(topRect);
        }
        if (cellSlots != null && cellRects != null) {
            int count = Math.min(cellSlots.length, cellRects.length);
            for (int i = 0; i < count; i++) {
                if (cellSlots[i] == sourceSlot) continue;
                int[] rect = cellRects[i];
                if (!contains(rect, x, y)) continue;
                long candidateArea = area(rect);
                if (candidateArea < bestArea) {
                    best = new Target(SIDE, cellSlots[i], rect);
                    bestArea = candidateArea;
                }
            }
        }
        if (contains(mainRect, x, y) && area(mainRect) < bestArea) {
            best = new Target(MAIN, -1, mainRect);
        }
        return best == null ? new Target(NONE, -1, null) : best;
    }

    /**
     * Decide the execution plan. Occupancy is read at drop time by the
     * caller and revalidated there; this only maps the combination.
     */
    static int plan(boolean sourceIsTop, int targetKind,
                    boolean targetCellOccupied, boolean topOccupied) {
        switch (targetKind) {
            case MAIN:
                return sourceIsTop ? PLAN_TOP_TO_MAIN : PLAN_SIDE_TO_MAIN;
            case TOP:
                if (sourceIsTop) return PLAN_CANCEL;
                return topOccupied ? PLAN_CELL_TOP_SWAP : PLAN_CELL_TO_TOP_EMPTY;
            case SIDE:
                if (!sourceIsTop) return PLAN_SIDE_SIDE;
                return targetCellOccupied ? PLAN_TOP_CELL_SWAP : PLAN_TOP_TO_CELL_EMPTY;
            default:
                return PLAN_CANCEL;
        }
    }

    /**
     * Any-window plan: every non-main window (top window, every
     * visible side cell incl. empty) can swap with every other.
     * Main keeps its original semantics per source. targetKind
     * SIDE carries the target slot index; TOP is the legacy
     * spelling of the top slot.
     */
    static int planAny(int sourceIndex, int targetKind, int targetIndex,
                       int topIndex,
                       boolean sourceOccupied, boolean targetOccupied) {
        if (!sourceOccupied) return PLAN_CANCEL;
        if (targetKind == MAIN) {
            if (sourceIndex == topIndex) return PLAN_TOP_TO_MAIN;
            return PLAN_SIDE_TO_MAIN;
        }
        if (targetKind == TOP) targetIndex = topIndex;
        else if (targetKind != SIDE) return PLAN_CANCEL;
        if (targetIndex < 0 || targetIndex == sourceIndex) return PLAN_CANCEL;
        boolean sourceTop = sourceIndex == topIndex;
        boolean targetTop = targetIndex == topIndex;
        if (targetTop) return targetOccupied
                ? PLAN_CELL_TOP_SWAP : PLAN_CELL_TO_TOP_EMPTY;
        if (sourceTop) return targetOccupied
                ? PLAN_TOP_CELL_SWAP : PLAN_TOP_TO_CELL_EMPTY;
        return PLAN_SIDE_SIDE;
    }

    /** Side<->side execution mode: swap rows in the scrolling order. */
    static final int SIDE_SIDE_ORDER = 1;
    /** Side<->side execution mode: swap physical cell positions. */
    static final int SIDE_SIDE_PHYSICAL = 2;

    /**
     * How a side<->side drop must execute. The scrolling row order
     * (sideOrder) only exists when the infinite-cells option has run;
     * in the default fixed mode it is never populated, so requiring it
     * made every side<->side drop abort (v1.0.32 device report: top
     * and main drops worked, side<->side never swapped). Fixed mode
     * swaps the physical cell positions instead. A half-populated
     * order (one slot in, one out) is inconsistent state: cancel
     * rather than guess.
     */
    static int sideSideMode(boolean sourceInOrder, boolean targetInOrder,
                            int sourceIndex, int targetIndex, int cellSlotCount) {
        if (sourceInOrder && targetInOrder) return SIDE_SIDE_ORDER;
        if (sourceInOrder != targetInOrder) return PLAN_CANCEL;
        if (sourceIndex <= 0 || targetIndex <= 0
                || sourceIndex >= cellSlotCount || targetIndex >= cellSlotCount
                || sourceIndex == targetIndex) return PLAN_CANCEL;
        return SIDE_SIDE_PHYSICAL;
    }

    /**
     * Start translation for the side<->side swap animation. Cells are
     * positioned with setX/setY, so the resting translation IS the
     * cell origin (non-zero); the animation must run from
     * resting+delta back to resting, never to 0 (v1.0.33: animating
     * to 0 flew both swapped windows to the top-left corner).
     */
    static float swapAnimStart(float restingTranslation, float delta) {
        return restingTranslation + delta;
    }

    /** Armed long press is only valid inside the badge window. */
    static boolean armExpired(long armedAtMs, long nowMs) {
        return armedAtMs <= 0 || nowMs - armedAtMs > ARM_TIMEOUT_MS;
    }

    static boolean expired(long startedAtMs, long nowMs, long timeoutMs) {
        return startedAtMs > 0 && nowMs - startedAtMs > timeoutMs;
    }

    /** Clip rect to bounds; returns null when nothing remains visible. */
    static int[] clip(int[] rect, int[] bounds) {
        if (rect == null || bounds == null) return null;
        int[] clipped = new int[]{
                Math.max(rect[0], bounds[0]), Math.max(rect[1], bounds[1]),
                Math.min(rect[2], bounds[2]), Math.min(rect[3], bounds[3])};
        return clipped[2] > clipped[0] && clipped[3] > clipped[1] ? clipped : null;
    }
}
