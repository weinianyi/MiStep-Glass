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

    // v1.0.41 three-tier geometry by aspect ratio (no model table):
    // compact portrait (phones, fold outer), wide portrait (fold inner
    // / tablet portrait), landscape (fold inner rotated, tablets).
    // Tiers drive the top grid column count, bottom-bar density and
    // panel spacing; main/side task frames keep the aspect-exact
    // fractions in every tier so tasks never letterbox.
    static final int TIER_COMPACT = 0, TIER_WIDE = 1, TIER_LANDSCAPE = 2;

    static int tier(int widthPx, int heightPx) {
        if (widthPx <= 0 || heightPx <= 0) return TIER_COMPACT;
        float aspect = widthPx / (float) heightPx;
        if (aspect >= 1.0f) return TIER_LANDSCAPE;
        if (aspect >= 0.62f) return TIER_WIDE;
        return TIER_COMPACT;
    }

    /** Bottom-bar button cap (dp) per tier: wide screens get roomier
     *  targets, compact keeps the v1.0.40 rhythm. */
    static float bottomButtonCapDp(int tier) {
        return tier == TIER_COMPACT ? 44f : 52f;
    }

    /** Centre reservation fraction of the pill width per tier. */
    static float centerFraction(int tier) {
        return tier == TIER_COMPACT ? 0.29f : tier == TIER_WIDE ? 0.24f : 0.20f;
    }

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
