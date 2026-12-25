package com.jiusis.mistep;

/** Project a native-density app into the upper rectangle at the selected interface size. */
final class TopTaskGeometry {
    final int logicalWidth, logicalHeight;
    final int left, top, right, bottom;
    final float scale;
    final int densityDpi;
    static final int DISPLAY_DPI = 320; // 1000432 user: top-window buttons still small, dpi up again
    TopTaskGeometry(int[] region, float density) {
        left=region[0];top=region[1];right=region[2];bottom=region[3];
        densityDpi=Math.max(1,Math.round((Float.isFinite(density)&&density>0f?density:1f)*160f));
        scale=Math.min(.9f,DISPLAY_DPI/(float)densityDpi);
        logicalWidth=Math.min(4096,Math.max(1,Math.round((right-left)/scale)));
        logicalHeight=Math.min(4096,Math.max(1,Math.round((bottom-top)/scale)));
    }
    TopTaskGeometry(int width, int height, int strip, int inset, float density) {
        this(width, height, strip, inset, density, false);
    }
    TopTaskGeometry(int width, int height, int strip, int inset, float density,
            boolean sideDock) {
        // Render top window: inset horizontal block, same glass as side cells.
        // 1000427 side-dock widens it together with the top panel.
        int[] render = RenderGeometry.topBounds(width, height, sideDock);
        left=render[0];top=render[1];right=Math.max(left+1,render[2]);
        // Dock-aware: strip is the (possibly collapsed) main top; the
        // panel bottom keeps its render gap above it, so a docked top
        // window stays narrow instead of re-expanding over main.
        // 1000435: gap below top window = the uniform gap, so the
        // top task bottom equals the panel bottom exactly.
        int gap = sideDock ? SideDockPolicy.gapPx(width)
                : Math.max(0, RenderGeometry.y(RenderGeometry.CELL_GAP, height));
        // 1000464: no render-bottom cap -- at push notch 1 the
        // strip moved down and the top window fills with the
        // panel (same bottom, same height); docked strip still
        // shrinks it. Panel bottom == strip-gap (layout.panelBottom).
        bottom=Math.max(top+1, strip - gap);
        int longEdge=Math.max(1,Math.max(width,height));
        int shortEdge=Math.max(1,Math.min(width,height));
        float fit=Math.min(1f,Math.min((right-left)/(float)longEdge,(bottom-top)/(float)shortEdge));
        densityDpi=Math.max(1,Math.round((Float.isFinite(density)&&density>0f?density:1f)*160f));
        // Keep existing and newly inflated Views on the same resource density.
        // Move the selected density ratio into the one surface/input transform;
        // this preserves the prior dp viewport and correctly resized control size.
        // 1000607 freeze guard: collapsed top strip made scale tiny
        // and logical bounds explode (23318x1569 SF texture abort).
        scale=Math.max(0.2f, Math.min(0.9f,
                (float)Math.sqrt(fit)*DISPLAY_DPI/densityDpi));
        // The logical viewport has the available rectangle's aspect, not the display's.
        // App bounds and resource dimensions must use this same logical viewport.
        logicalWidth=Math.min(4096,Math.max(1,Math.round((right-left)/scale)));
        logicalHeight=Math.min(4096,Math.max(1,Math.round((bottom-top)/scale)));
    }
    int[] bounds() { return new int[]{left, top, right, bottom}; }
}
