package com.jiusis.mistep;

/** v1.0.46 borrow-7: lock the highest refresh rate inside the
 *  workspace, restore the system default outside it, and never fight
 *  battery saver. Pure policy so the decision is unit-testable. */
final class RefreshRatePolicy {
    private RefreshRatePolicy() {}

    /** Desired preferredRefreshRate for the host window; 0 = system. */
    static float desiredRate(boolean optionOn, boolean workspaceVisible,
            boolean screenOn, boolean keyguardLocked, boolean powerSave,
            float maxSupportedRate) {
        if (!optionOn || !workspaceVisible || !screenOn || keyguardLocked
                || powerSave || !(maxSupportedRate > 0f)) return 0f;
        return maxSupportedRate;
    }

    /** Highest rate among modes at the current resolution; falls back
     *  to the highest rate overall when no mode matches. */
    static float maxRate(float[] rates, int[] widths, int[] heights,
            int currentWidth, int currentHeight) {
        float bestSame = 0f, bestAny = 0f;
        if (rates == null) return 0f;
        for (int i = 0; i < rates.length; i++) {
            if (!(rates[i] > 0f)) continue;
            bestAny = Math.max(bestAny, rates[i]);
            if (widths != null && heights != null && i < widths.length
                    && i < heights.length && widths[i] == currentWidth
                    && heights[i] == currentHeight)
                bestSame = Math.max(bestSame, rates[i]);
        }
        return bestSame > 0f ? bestSame : bestAny;
    }
}
