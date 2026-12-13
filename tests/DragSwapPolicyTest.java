package com.jiusis.mistep;

/**
 * Regression tests for long-press drag-swap drop resolution.
 * Geometry mirrors the phone render (920x2048 design, main left):
 * top window y 26..443, main x 18..675 y 460..1922,
 * side cells x 687..902, three rows y 460..1922 with 12px gaps.
 * Also covers main-on-right mirror and tablet overlap resolution.
 */
public final class DragSwapPolicyTest {
    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
    }

    private static final int[] TOP = {18, 26, 902, 443};
    private static final int[] MAIN = {18, 460, 675, 1922};
    private static final int[] CELL_SLOTS = {1, 2, 3};
    private static final int[][] CELLS = {
            {687, 460, 902, 947},
            {687, 959, 902, 1446},
            {687, 1458, 902, 1922}};

    private static DragSwapPolicy.Target sideDrop(int source, float x, float y) {
        return DragSwapPolicy.resolve(false, source, CELLS[source - 1],
                TOP, CELL_SLOTS, CELLS, MAIN, x, y);
    }

    private static DragSwapPolicy.Target topDrop(float x, float y) {
        return DragSwapPolicy.resolve(true, -1, TOP,
                TOP, CELL_SLOTS, CELLS, MAIN, x, y);
    }

    public static void main(String[] args) {
        // Side -> side: each other row resolves to that slot.
        DragSwapPolicy.Target t = sideDrop(1, 800, 1200);
        check(t.kind == DragSwapPolicy.SIDE && t.slotIndex == 2, "side1->side2");
        t = sideDrop(3, 800, 700);
        check(t.kind == DragSwapPolicy.SIDE && t.slotIndex == 1, "side3->side1");
        t = sideDrop(2, 800, 1700);
        check(t.kind == DragSwapPolicy.SIDE && t.slotIndex == 3, "side2->side3");

        // Side -> main and side -> top.
        t = sideDrop(2, 300, 1000);
        check(t.kind == DragSwapPolicy.MAIN, "side->main");
        t = sideDrop(1, 460, 200);
        check(t.kind == DragSwapPolicy.TOP, "side->top");

        // Top -> side / main; top -> top is a cancel.
        t = topDrop(800, 1200);
        check(t.kind == DragSwapPolicy.SIDE && t.slotIndex == 2, "top->side2");
        t = topDrop(300, 1000);
        check(t.kind == DragSwapPolicy.MAIN, "top->main");
        t = topDrop(460, 200);
        check(t.kind == DragSwapPolicy.NONE, "top->top cancels");

        // Back on the source cell cancels (never swaps with itself).
        t = sideDrop(2, 800, 1200);
        check(t.kind == DragSwapPolicy.NONE, "side->own cell cancels");

        // Gaps and outside areas cancel: column gap, row gap,
        // panel/main seam, pill area, screen edge.
        check(sideDrop(1, 680, 1000).kind == DragSwapPolicy.NONE, "main/cell gap cancels");
        check(sideDrop(1, 800, 953).kind == DragSwapPolicy.NONE, "row gap cancels");
        check(sideDrop(1, 460, 450).kind == DragSwapPolicy.NONE, "top/main seam cancels");
        check(sideDrop(1, 460, 1980).kind == DragSwapPolicy.NONE, "pill area cancels");
        check(sideDrop(1, 5, 1000).kind == DragSwapPolicy.NONE, "left margin cancels");
        check(topDrop(800, 953).kind == DragSwapPolicy.NONE, "top row gap cancels");

        // Half-open edges: right/bottom edge belongs to the gap,
        // left/top edge belongs to the window.
        check(sideDrop(1, 902, 700).kind == DragSwapPolicy.NONE, "cell right edge outside");
        check(sideDrop(2, 687, 700).slotIndex == 1, "cell left edge inside");
        check(sideDrop(1, 675, 1000).kind == DragSwapPolicy.NONE, "main right edge outside");
        check(sideDrop(1, 674, 1000).kind == DragSwapPolicy.MAIN, "main inside near edge");
        check(sideDrop(1, 460, 443).kind == DragSwapPolicy.NONE, "top bottom edge outside");
        check(sideDrop(1, 460, 442).kind == DragSwapPolicy.TOP, "top inside near edge");

        // Main on right (mirrored): cells left, main right.
        int[] mainRight = {245, 460, 902, 1922};
        int[][] cellsLeft = {{18, 460, 233, 947}, {18, 959, 233, 1446}, {18, 1458, 233, 1922}};
        t = DragSwapPolicy.resolve(false, 1, cellsLeft[0], TOP, CELL_SLOTS, cellsLeft,
                mainRight, 600, 1000);
        check(t.kind == DragSwapPolicy.MAIN, "mirrored side->main");
        t = DragSwapPolicy.resolve(false, 1, cellsLeft[0], TOP, CELL_SLOTS, cellsLeft,
                mainRight, 120, 1200);
        check(t.kind == DragSwapPolicy.SIDE && t.slotIndex == 2, "mirrored side->side");
        t = DragSwapPolicy.resolve(true, -1, TOP, TOP, CELL_SLOTS, cellsLeft,
                mainRight, 120, 1700);
        check(t.kind == DragSwapPolicy.SIDE && t.slotIndex == 3, "mirrored top->side");

        // Top not accepting drops (busy/rolling): panel area cancels,
        // it must not fall through to main.
        t = DragSwapPolicy.resolve(false, 1, CELLS[0], null, CELL_SLOTS, CELLS,
                MAIN, 460, 200);
        check(t.kind == DragSwapPolicy.NONE, "top unavailable cancels");

        // Hidden / busy cells are passed as null rects and skipped.
        int[][] withHidden = {CELLS[0], null, CELLS[2]};
        t = DragSwapPolicy.resolve(false, 1, CELLS[0], TOP, CELL_SLOTS, withHidden,
                MAIN, 800, 1200);
        check(t.kind == DragSwapPolicy.NONE, "hidden cell not a target");

        // Scroll-clipped cell: only the visible part is a target.
        int[] clipped = DragSwapPolicy.clip(new int[]{687, 300, 902, 800},
                new int[]{687, 460, 902, 1922});
        check(clipped != null && clipped[1] == 460 && clipped[3] == 800, "clip to viewport");
        check(DragSwapPolicy.clip(new int[]{687, 100, 902, 400},
                new int[]{687, 460, 902, 1922}) == null, "fully clipped is null");
        int[][] clippedCells = {clipped, CELLS[1], CELLS[2]};
        t = DragSwapPolicy.resolve(false, 2, CELLS[1], TOP, CELL_SLOTS, clippedCells,
                MAIN, 800, 400);
        check(t.kind == DragSwapPolicy.TOP, "clipped-away part is not the cell");

        // Overlap resolution: smallest containing rect wins
        // (tablet top row cell overlapping a larger top rect).
        int[] bigTop = {0, 0, 1600, 500};
        int[][] tabletCells = {{0, 60, 390, 440}, {400, 60, 790, 440},
                {800, 60, 1190, 440}, {1200, 60, 1590, 440}};
        int[] tabletSlots = {1, 2, 3, 4};
        int[] tabletMain = {0, 500, 1100, 1200};
        t = DragSwapPolicy.resolve(false, 1, tabletCells[0], bigTop, tabletSlots,
                tabletCells, tabletMain, 600, 200);
        check(t.kind == DragSwapPolicy.SIDE && t.slotIndex == 2,
                "overlap picks smallest cell over top");
        // Tablet top window is the side column below the cell row;
        // dragging it over the cell row picks that cell.
        int[] tabletTop = {1200, 500, 1600, 1200};
        t = DragSwapPolicy.resolve(true, -1, tabletTop, tabletTop, tabletSlots,
                tabletCells, tabletMain, 600, 200);
        check(t.kind == DragSwapPolicy.SIDE && t.slotIndex == 2,
                "tablet top source over cell row picks cell");
        t = DragSwapPolicy.resolve(true, -1, tabletTop, tabletTop, tabletSlots,
                tabletCells, tabletMain, 1400, 800);
        check(t.kind == DragSwapPolicy.NONE, "tablet top back on itself cancels");
        // Source overlap guard: point inside source and main cancels.
        t = DragSwapPolicy.resolve(false, 1, new int[]{600, 460, 902, 947},
                TOP, CELL_SLOTS, CELLS, MAIN, 640, 700);
        check(t.kind == DragSwapPolicy.NONE, "source overlap cancels");

        // Non-finite coordinates never resolve.
        check(sideDrop(1, Float.NaN, 700).kind == DragSwapPolicy.NONE, "NaN x cancels");
        check(sideDrop(1, 800, Float.POSITIVE_INFINITY).kind == DragSwapPolicy.NONE,
                "infinite y cancels");

        // Plans: every source/target/occupancy combination.
        check(DragSwapPolicy.plan(false, DragSwapPolicy.MAIN, false, false)
                == DragSwapPolicy.PLAN_SIDE_TO_MAIN, "plan side->main");
        check(DragSwapPolicy.plan(true, DragSwapPolicy.MAIN, false, true)
                == DragSwapPolicy.PLAN_TOP_TO_MAIN, "plan top->main");
        check(DragSwapPolicy.plan(false, DragSwapPolicy.TOP, false, false)
                == DragSwapPolicy.PLAN_CELL_TO_TOP_EMPTY, "plan cell->empty top");
        check(DragSwapPolicy.plan(false, DragSwapPolicy.TOP, false, true)
                == DragSwapPolicy.PLAN_CELL_TOP_SWAP, "plan cell<->top swap");
        check(DragSwapPolicy.plan(true, DragSwapPolicy.SIDE, false, true)
                == DragSwapPolicy.PLAN_TOP_TO_CELL_EMPTY, "plan top->empty cell");
        check(DragSwapPolicy.plan(true, DragSwapPolicy.SIDE, true, true)
                == DragSwapPolicy.PLAN_TOP_CELL_SWAP, "plan top<->cell swap");
        check(DragSwapPolicy.plan(false, DragSwapPolicy.SIDE, true, false)
                == DragSwapPolicy.PLAN_SIDE_SIDE, "plan side<->side occupied");
        check(DragSwapPolicy.plan(false, DragSwapPolicy.SIDE, false, false)
                == DragSwapPolicy.PLAN_SIDE_SIDE, "plan side<->side empty");
        check(DragSwapPolicy.plan(true, DragSwapPolicy.TOP, false, true)
                == DragSwapPolicy.PLAN_CANCEL, "plan top->top cancel");
        check(DragSwapPolicy.plan(false, DragSwapPolicy.NONE, false, false)
                == DragSwapPolicy.PLAN_CANCEL, "plan none cancel");

        // Side<->side execution mode (v1.0.33 regression): fixed mode
        // has no scrolling row order, so the drop must swap physical
        // positions instead of aborting; scrolling mode swaps rows.
        check(DragSwapPolicy.sideSideMode(false, false, 1, 2, 4)
                == DragSwapPolicy.SIDE_SIDE_PHYSICAL, "fixed side<->side physical");
        check(DragSwapPolicy.sideSideMode(false, false, 3, 1, 4)
                == DragSwapPolicy.SIDE_SIDE_PHYSICAL, "fixed side3<->side1 physical");
        check(DragSwapPolicy.sideSideMode(true, true, 1, 2, 4)
                == DragSwapPolicy.SIDE_SIDE_ORDER, "scrolling side<->side order");
        check(DragSwapPolicy.sideSideMode(true, false, 1, 2, 4)
                == DragSwapPolicy.PLAN_CANCEL, "half-populated order cancels");
        check(DragSwapPolicy.sideSideMode(false, true, 1, 2, 4)
                == DragSwapPolicy.PLAN_CANCEL, "half-populated order cancels 2");
        check(DragSwapPolicy.sideSideMode(false, false, 1, 1, 4)
                == DragSwapPolicy.PLAN_CANCEL, "same cell cancels");
        check(DragSwapPolicy.sideSideMode(false, false, 0, 2, 4)
                == DragSwapPolicy.PLAN_CANCEL, "main is not a side cell");
        check(DragSwapPolicy.sideSideMode(false, false, 1, 4, 4)
                == DragSwapPolicy.PLAN_CANCEL, "past last cell cancels");
        check(DragSwapPolicy.sideSideMode(false, false, 1, 5, 6)
                == DragSwapPolicy.SIDE_SIDE_PHYSICAL, "tablet fourth cell physical");

        // Swap animation translation (v1.0.34 regression): resting
        // translation is the cell origin, start is resting+delta and
        // the end is resting itself, not 0.
        check(DragSwapPolicy.swapAnimStart(920f, 0f) == 920f,
                "swap anim start keeps resting x");
        check(DragSwapPolicy.swapAnimStart(1500f, -500f) == 1000f,
                "swap anim start is resting plus delta");
        check(DragSwapPolicy.swapAnimStart(600f, 500f) == 1100f,
                "swap anim start downward");

        // Arm / watchdog expiry boundaries.
        check(!DragSwapPolicy.armExpired(1000, 1000 + DragSwapPolicy.ARM_TIMEOUT_MS),
                "arm valid at timeout edge");
        check(DragSwapPolicy.armExpired(1000, 1001 + DragSwapPolicy.ARM_TIMEOUT_MS),
                "arm expired past badge window");
        check(DragSwapPolicy.armExpired(0, 5000), "never-armed is expired");
        check(!DragSwapPolicy.expired(1000, 1000 + DragSwapPolicy.TRANSFER_TIMEOUT_MS,
                DragSwapPolicy.TRANSFER_TIMEOUT_MS), "transfer valid at edge");
        check(DragSwapPolicy.expired(1000, 1001 + DragSwapPolicy.TRANSFER_TIMEOUT_MS,
                DragSwapPolicy.TRANSFER_TIMEOUT_MS), "transfer watchdog fires");

        System.out.println("DragSwapPolicyTest OK");
    }
}
