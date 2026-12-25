package com.jiusis.mistep;

/**
 * 1000631 refactor (REFACTOR-TABLE-20261224): ONE geometry owner for
 * main / side / top windows. Before this, placeholder, content,
 * stroke, backing, empty-cell frame and parent clip each computed
 * their own radius/margin and fought during push/pull (square
 * frames, black corner wedges, capsule cells, white opaque cover).
 *
 * Rules fixed by the user 2026-12-24:
 *  - Radius is a RATIO, unified and adjustable: every window reads
 *    the same ratio function; the pixel radius scales with the
 *    window rect, capped at 36% of the short side (1000643 user approved relaxing the marked cap: 22% locked the side slider at 90 to almost no visible effect; 36% reads clearly rounder, capsule is 50%) so a narrow
 *    notch can never become a capsule. One adjust scale multiplies
 *    all windows together (settings sliders keep their stored
 *    values as the per-type base, the ratio law is shared).
 *  - Margin is FIXED and identical everywhere: screen edge,
 *    window-to-window, top panel inset all read gapPx(). Making it
 *    adjustable is a later, separately tested step.
 *  - Anti-clip touches ONLY the screen corner(s) in the mask and
 *    adapts to the physical display corner radius; every other
 *    corner keeps the ratio radius exactly.
 *  - Push/pull mask covers ONLY the four corner flash zones
 *    (corner square outside the arc), never the whole window:
 *    content stays visible, no opaque white block.
 *  - Left/right mirror is by construction: bounds functions take
 *    mainOnRight and mirror the same rects.
 *
 * Pure integer/float math, no Android imports: self-checked.
 */
// ★重要代码（2026-12-25 大石头定）：小窗几何单一主人（主/侧/顶同读一套半径边距防裁），删改前必须提醒他
final class WindowGeometry {
    private WindowGeometry() {}

    static final int DESIGN_W = 920;
    /** Fixed uniform gap, design units (SideDockPolicy.GAP_DESIGN). */
    static final int GAP_DESIGN = 11;
    /** Radius cap as a fraction of the short side: never capsule. */
    // ★重要代码（2026-12-25 大石头定）：圆角上限短边36%防胶囊（1000633定22%，1000643大石头批准放宽到36%），删改前必须提醒他
    static final float RADIUS_CAP_RATIO = 0.36f; // 1000643 user approved: 22% too tight (slider 90 invisible in narrow cells); 36% of 161px short side ~= 58px, still under half-side capsule

    static int gapPx(int screenW) {
        return Math.max(2, Math.round(GAP_DESIGN * screenW / (float) DESIGN_W));
    }

    /**
     * The one radius law. basePx is the radius at the window's
     * reference width refPx (design width scaled to screen);
     * the live rect width scales it proportionally, then the
     * 22% short-side cap applies. Same inputs -> same radius for
     * frame, content, backing, placeholder and mask, always.
     */
    // ★重要代码（2026-12-25 大石头定）：唯一圆角比例法则，框/内容/玻璃/占位同口径，删改前必须提醒他
    static float radiusPx(float basePx, float refPx, int rectW, int rectH) {
        if (rectW <= 0) return Math.max(0f, basePx);
        float r = refPx > 0f ? basePx * rectW / refPx : basePx;
        int shortSide = rectH > 0 ? Math.min(rectW, rectH) : rectW;
        return Math.min(Math.max(0f, r), shortSide * RADIUS_CAP_RATIO);
    }

    /**
     * Per-corner radii [TL,TR,BR,BL] (x2 array for Path/Gradient):
     * base from the one ratio law; only masked screen corners may
     * rise to the anti-clip floor (physical corner - edge gap).
     * 1000640 (user approved): the masked corner takes the FULL
     * floor, no 40% cap; every other corner keeps the 36% base.
     */
    static float[] cornerRadiiPx(float basePx, float refPx,
            int rectW, int rectH, int mask,
            int physicalCornerPx, int edgeGapPx, boolean antiClip) {
        float base = radiusPx(basePx, refPx, rectW, rectH);
        float floored = base;
        if (antiClip && physicalCornerPx > 0) {
            float floor = Math.max(0f, physicalCornerPx - Math.max(0, edgeGapPx));
            // Floor may exceed base (that is its job at the screen
            // corner) and since 1000640 is not capped at 40%;
            // never below base.
            floored = Math.max(base, floor); // anti-clip floor only
        }
        if (rectW > 0 && mask != 0)
            base = Math.min(base, Math.max(0f, rectW - floored - 1f));
        float tl = (mask & RenderGeometry.CORNER_TL) != 0 ? floored : base;
        float tr = (mask & RenderGeometry.CORNER_TR) != 0 ? floored : base;
        float br = (mask & RenderGeometry.CORNER_BR) != 0 ? floored : base;
        float bl = (mask & RenderGeometry.CORNER_BL) != 0 ? floored : base;
        return new float[]{tl, tl, tr, tr, br, br, bl, bl};
    }

    /**
     * Four corner flash zones for the push/pull mask: the square
     * at each corner, side = that corner's radius. The mask paints
     * only (square - arc) there, covering black wedges while the
     * window body stays transparent. Returns [l,t,r,b] x4 (TL,TR,BR,BL).
     */
    static int[][] cornerMaskZones(int left, int top, int right, int bottom,
            float[] radii8) {
        int[] r = new int[4];
        for (int i = 0; i < 4; i++)
            r[i] = radii8 != null && radii8.length == 8
                    ? Math.max(0, Math.round(radii8[i * 2])) : 0;
        return new int[][]{
            {left, top, left + r[0], top + r[0]},
            {right - r[1], top, right, top + r[1]},
            {right - r[2], bottom - r[2], right, bottom},
            {left, bottom - r[3], left + r[3], bottom},
        };
    }

    /** Mirror a rect horizontally inside the screen (left/right swap). */
    static int[] mirrorX(int[] rect, int screenW) {
        return new int[]{screenW - rect[2], rect[1],
                screenW - rect[0], rect[3]};
    }

    /**
     * Uniform-spacing check used by self-check: every gap in the
     * chain edge->window->gap->window->edge equals gapPx (within
     * 1px rounding). Returns true when the layout is uniform.
     */
    static boolean uniformGaps(int screenW, int[] rectsFlat) {
        int gap = gapPx(screenW);
        if (rectsFlat == null || rectsFlat.length < 4) return false;
        if (Math.abs(rectsFlat[0] - gap) > 1) return false;
        for (int i = 4; i + 3 < rectsFlat.length; i += 4) {
            int between = rectsFlat[i] - rectsFlat[i - 2];
            if (Math.abs(between - gap) > 1) return false;
        }
        int lastRight = rectsFlat[rectsFlat.length - 2];
        return Math.abs((screenW - lastRight) - gap) <= 1;
    }
}
