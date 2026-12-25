package com.jiusis.mistep;

/** Dense visible rows: preserve the 10px main gap and remove internal toolbar whitespace. */
final class TopBarGeometry {
    static final int MAIN_GAP_PX = 2;
    final int headerTop, headerHeight, railTop, railHeight;
    final int edge, buttonWidth, titleInset;
    final int blankTop, blankBottom;
    final int controlWidth;

    TopBarGeometry(int width, int height, int inset, float density) {
        this(width, height, inset, density, false);
    }

    TopBarGeometry(int width, int height, int inset, float density, boolean tablet) {
        this(width, height, inset, density, tablet, 0);
    }

    TopBarGeometry(int width, int height, int inset, float density, boolean tablet, int externalHeaderHeight) {
        this(width, height, inset, density, tablet, externalHeaderHeight, false);
    }

    TopBarGeometry(int width, int height, int inset, float density, boolean tablet,
                   int externalHeaderHeight, boolean railExternal) {
        this(width, height, inset, density, tablet, externalHeaderHeight, railExternal, false);
    }

    /** headerExternal: toolbar lives in the bottom pill; panel = controls + app rail. */
    TopBarGeometry(int width, int height, int inset, float density, boolean tablet,
                   int externalHeaderHeight, boolean railExternal, boolean headerExternal) {
        this(width, height, inset, density, tablet, externalHeaderHeight,
                railExternal, headerExternal, 0);
    }

    /** basePanelHeight: panel height at the base notch.
     *  1000648 user: the bottom app-icon rail must not change
     *  -- its height (and bottom margin) are fixed from the
     *  base notch at every push notch; only the widget area
     *  above it grows/shrinks with the grid rows. Icon size
     *  itself is already fixed dp in QuickAppRail. */
    TopBarGeometry(int width, int height, int inset, float density, boolean tablet,
                   int externalHeaderHeight, boolean railExternal, boolean headerExternal,
                   int basePanelHeight) {
        density = density > 0f ? density : 1f;
        int usable = Math.max(3, height - MAIN_GAP_PX);
        float scale = Math.min(1f, usable / (63f * density));
        int railBase = basePanelHeight > 0 ? basePanelHeight : height;
        // Render panel (407 tall): app icons 300-378, controls 40-275.
        railHeight = headerExternal
                ? Math.max(1, Math.min(usable,
                        Math.round(railBase * 78f / 407f)))
                : Math.max(1, Math.round(34f * density * scale));
        int rowGap = Math.max(1, Math.round(1f * density * scale));
        headerHeight = Math.max(1, Math.min(usable - railHeight - rowGap,
                Math.round(28f * density * scale)));
        railTop = headerExternal
                ? height - Math.round(railBase * 20f / 407f) - railHeight
                : height - MAIN_GAP_PX - railHeight;
        // Rail moved to the bottom dock: header takes its row, controls gain the space.
        headerTop = headerExternal ? height
                : railExternal ? height - MAIN_GAP_PX - headerHeight
                : railTop - rowGap - headerHeight;
        edge = Math.max(2, Math.round(8f * density * scale));
        // 1000442 user: control area fills to the top. The 1000440
        // status-bar reservation left a blank band above the grid
        // and widgets could not be dragged into it; the status bar
        // lives in the main window, not over this panel. Grid now
        // spans edge..rail-edge (same margin as the sides), 16 rows
        // tall, columns = 16 * area aspect (BarCustomPolicy), so
        // cells stay near-square on any screen. No tablet centring
        // cap either -- that reintroduced top/bottom blanks.
        int controlsLimit = (externalHeaderHeight > 0 || headerExternal ? railTop : headerTop) - edge;
        int controlsTop = externalHeaderHeight > 0
                ? Math.min(Math.max(0, controlsLimit), externalHeaderHeight + edge)
                : Math.min(edge, Math.max(0, controlsLimit));
        int controlsBottom = Math.max(controlsTop, controlsLimit);
        blankTop = controlsTop;
        blankBottom = controlsBottom;
        controlWidth = Math.max(1, width - 2 * edge);
        // Four controls per side, with a symmetric title reservation even at large font scales.
        int titleBudget = Math.max(1, Math.round(76f * density * scale));
        buttonWidth = Math.max(1, Math.min(Math.round(36f * density * scale),
                (width - 2 * edge - titleBudget) / 8));
        titleInset = edge + 4 * buttonWidth;
    }
}
