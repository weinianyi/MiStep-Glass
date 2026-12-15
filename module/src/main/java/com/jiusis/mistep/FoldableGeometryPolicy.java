package com.jiusis.mistep;

/**
 * Pure geometry for foldable /异宽高比 displays.
 *
 * The render fractions (920x2048) keep the main frame at the screen
 * aspect on every display, so the frame itself never crops. What
 * breaks on a foldable is the task configuration: after folding, a
 * retained task (launcher especially) can keep the inner display's
 * screenSizeDp/smallestScreenWidthDp, lay out for the wide inner
 * screen, and then get cut by the side column on the outer screen.
 * These helpers derive the configuration that must be re-asserted
 * for the *current* display, plus a quick-app rail tile width that
 * fills the panel with whole tiles (no half-cut icon at the edge).
 */
final class FoldableGeometryPolicy {
    private FoldableGeometryPolicy() {}

    /** [widthDp, heightDp, smallestWidthDp] for a logical viewport. */
    static int[] configDp(int widthPx, int heightPx, int densityDpi) {
        int dpi = densityDpi > 0 ? densityDpi : 420;
        int w = Math.max(1, Math.round(Math.max(1, widthPx) * 160f / dpi));
        int h = Math.max(1, Math.round(Math.max(1, heightPx) * 160f / dpi));
        return new int[]{w, h, Math.min(w, h)};
    }

    /**
     * Rail tile width: nominal 48dp tiles, count floored so the row
     * fills the panel exactly with whole tiles. Returns nominal when
     * the panel is unmeasured or narrower than one tile.
     */
    static float railTileWidth(float panelWidthPx, float paddingPx, float density) {
        float nominal = 48f * (density > 0f ? density : 2.625f);
        float usable = panelWidthPx - 2f * Math.max(0f, paddingPx);
        if (usable < nominal) return nominal;
        int count = Math.max(1, (int) Math.floor(usable / nominal));
        return usable / count;
    }

    /** Whole tiles visible in the panel at the fitted tile width. */
    static int railTileCount(float panelWidthPx, float paddingPx, float density) {
        float nominal = 48f * (density > 0f ? density : 2.625f);
        float usable = panelWidthPx - 2f * Math.max(0f, paddingPx);
        if (usable < nominal) return 1;
        return Math.max(1, (int) Math.floor(usable / nominal));
    }
}
