package com.jiusis.mistep;

/** Pure decision for taps while the clipboard panel is open (v1.0.35). */
final class ClipboardTapPolicy {
    private ClipboardTapPolicy() {}

    /**
     * True when a DOWN should close the panel: outside the panel bounds
     * and outside the bottom pill band (pill taps toggle via the pill
     * path, so they must not be swallowed here). Bounds are
     * {left, top, right, bottom} in the same space as x/y; pillBand may
     * be null on tablet where there is no pill.
     */
    static boolean closesOnDown(int[] panel, float x, float y, int[] pillBand) {
        if (panel == null) return false;
        if (x >= panel[0] && x < panel[2] && y >= panel[1] && y < panel[3])
            return false;
        if (pillBand != null && x >= pillBand[0] && x < pillBand[2]
                && y >= pillBand[1] && y < pillBand[3])
            return false;
        return true;
    }
}
