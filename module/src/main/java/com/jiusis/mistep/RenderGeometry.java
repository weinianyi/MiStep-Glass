package com.jiusis.mistep;

/**
 * 定版渲染图几何（920x2048 坐标系，render-main-left/right、render-top-window）。
 * 所有区域按屏幕宽高比例缩放，一比一复刻：四周留边、每块单独圆角、
 * 全局壁纸取色磨砂、白色细边高光。纯整数运算，便于离线验证。
 */
final class RenderGeometry {
    static final int DESIGN_W = 920;
    static final int DESIGN_H = 2048;

    // v1.0.19: 顶面板/顶窗/底栏左右宽度缩小，与下面界面（主窗+小窗列
    // 总宽）左右边缘对齐：横向留边 = MAIN_MARGIN，三处共用同一边界。
    // 顶底边距 26 一致，顶窗顶角与气泡底角离开屏幕圆角裁切区。
    static final int BAR_INSET = 18, EDGE_SPACING = 26;
    // 顶栏+App 栏同一块面板。v1.0.17: 用户纠正"宽度"=上下边距离=高度，
    // 初始顶面板高度必须与双指下滑后顶窗高度一致，今后无论怎么改都一致：
    // 两者共用同一 TOP_BOTTOM 常量，几何上不可能再分叉。
    static final int TOP_BOTTOM = 443;
    static final int PANEL_LEFT = BAR_INSET, PANEL_TOP = EDGE_SPACING,
            PANEL_RIGHT = DESIGN_W - BAR_INSET, PANEL_BOTTOM = TOP_BOTTOM;
    static final int PANEL_RADIUS = 58; // 1000436 larger overall radius (Xiaomi 15 corners)
    // 主窗（左）/ 镜像（右）。v1.0.14: 主窗与小窗同时与整屏同宽高比，
    // 消除小窗上下 letterbox 黑条：657x1462 与 215x479 均约等于 920:2048，
    // 三小窗加两缝 = 1461，与主窗高差 1。内容恰好填满框，无黑条。
    static final int MAIN_MARGIN = 18;
    static final int MAIN_LEFT = MAIN_MARGIN, MAIN_TOP = 460,
            MAIN_RIGHT = 675, MAIN_BOTTOM = 1922;
    static final int MAIN_MIRROR_LEFT = 245, MAIN_MIRROR_RIGHT = DESIGN_W - MAIN_MARGIN;
    static final int MAIN_RADIUS = 62;
    // 侧边小窗列
    static final int CELL_WIDTH = 215, CELL_RADIUS = 34, CELL_GAP = 12; // side cells stay small-radius (user: not capsule-like)
    // v1.0.41: side cells lift slightly; bottom strip holds page dots,
    // top stays put so cells never cover the top panel.
    static final int CELL_DOTS_RESERVE = 30;
    static final int CELL_BOTTOM = MAIN_BOTTOM - CELL_DOTS_RESERVE;
    // v1.0.42 wedge fix: dots reserve shortened cells but not their width,
    // breaking the screen aspect (215x469 vs 920:2048) so the scaled task
    // letterboxed inside the cell and corner wedges reappeared. Fit width
    // to the new cell height (469*920/2048=211), centred in the column.
    static final int CELL_WIDTH_FIT = 211;
    static final int CELL_FIT_INSET = (CELL_WIDTH - CELL_WIDTH_FIT) / 2;
    // 顶窗横窗：与顶栏同宽同高同位（双指下滑前后完全一致）。
    static final int TOP_LEFT = PANEL_LEFT, TOP_TOP = PANEL_TOP,
            TOP_RIGHT = PANEL_RIGHT;
    static final int TOP_RADIUS = 58; // == PANEL_RADIUS: same rect, same corners
    // 底部工具栏悬浮气泡：加宽到与顶栏同宽，底边距 = 顶边距，轻微抬升。
    static final int PILL_LEFT = BAR_INSET, PILL_TOP = 1940,
            PILL_RIGHT = DESIGN_W - BAR_INSET, PILL_BOTTOM = DESIGN_H - EDGE_SPACING;
    static final int PILL_RADIUS = 41; // 气泡高 82，41 即全胶囊上限

    // 玻璃配色（render.py frost tint/alpha + 白色细边）
    static final int PANEL_TINT = 0xffcdddee;   // (205,222,236)
    static final float PANEL_ALPHA = 0.55f;
    static final int MAIN_TINT = 0xffbed2e4;    // (190,210,228)
    static final float MAIN_ALPHA = 0.35f;
    // 空窗与占用窗一致的壁纸玻璃：浅色 tint（旧深蓝 0x285a7d 读作深蓝实色）。
    static final int CELL_TINT = PANEL_TINT;
    static final float CELL_ALPHA = 0.32f;
    // 全局背景合成 alpha：楔区 backing 必须用同一值同合成才无色差；
    // 0.38 时浅色楔在深色壁纸上太显眼，降到 0.24。
    static final float GLOBAL_ALPHA = 0.24f;
    // 气泡与顶面板同取色同透明度，且只画半透明色层透出全局磨砂壁纸，
    // 不再用不透明壁纸裁剪（底部壁纸暗，裁剪加色后成实灰）。
    static final int PILL_TINT = PANEL_TINT;
    static final float PILL_ALPHA = 0.18f;
    static final int STROKE = 0xffc8dceb;       // (200,220,235) 白色细边
    // 双层描边内线：深色半透明细线，白内容上靠它、黑内容上靠外白边。
    static final int STROKE_INNER = 0x59333f4d;
    static final int PLUS = 0xffd2e1ee;         // (210,225,238)

    private RenderGeometry() {}

    static int x(int design, int width) { return Math.round(design * width / (float) DESIGN_W); }
    static int y(int design, int height) { return Math.round(design * height / (float) DESIGN_H); }
    // 1000436: physical display corner radius (px), fed by the
    // host from WindowInsets. K50 corners are small (no clipping);
    // Xiaomi 15 corners are large and cut the panel corners off.
    // Nesting rule: panel radius >= physical - edge gap keeps the
    // whole arc inside the display's rounded rect.
    // 1000437: per-window user corner radii (design units).
    // 1000438 user-set defaults: top 70 / main 70 / side 58;
    // -1 (never dragged, or restore-default) means exactly
    // these. Kept separate from the PANEL/MAIN/CELL design keys
    // above (58/62/34) because radius() maps by key value and
    // top==main==70 would collide. A slider drag stores an
    // explicit value, respected exactly.
    static final int DEFAULT_TOP_RADIUS = 70,
            DEFAULT_MAIN_RADIUS = 70, DEFAULT_CELL_RADIUS = 58;
    // 1000642 user: side slider max 70 -> 90, same as top/main.
    // Default stays 58; the 36% short-edge anti-capsule cap (1000643 user approved relaxing) and
    // screen-corner floor still bound the drawn arc in narrow
    // cells, so 90 only takes full effect in wide cells.
    static final int TOP_RADIUS_MAX = 90, MAIN_RADIUS_MAX = 90,
            CELL_RADIUS_MAX = 90;
    private static volatile int userTopRadius = -1,
            userMainRadius = -1, userCellRadius = -1;
    static int clampUserRadius(int value, int max) {
        return value < 0 ? -1 : Math.min(value, max);
    }
    /** 1000491 gate (user: defaults must not steal the
     *  setting): a -1 (unset/missing extra) NEVER overwrites
     *  an explicit user radius. Only the explicit
     *  restore-default operation may write -1 back, via
     *  setUserRadiiRestoring. Push/pull, side swap,
     *  placeholder and broadcasts only read the user value. */
    static void setUserRadii(int top, int main, int cell) {
        if (top >= 0)
            userTopRadius = clampUserRadius(top, TOP_RADIUS_MAX);
        if (main >= 0)
            userMainRadius = clampUserRadius(main, MAIN_RADIUS_MAX);
        if (cell >= 0)
            userCellRadius = clampUserRadius(cell, CELL_RADIUS_MAX);
    }
    static void setUserRadiiRestoring(int top, int main, int cell) {
        userTopRadius = clampUserRadius(top, TOP_RADIUS_MAX);
        userMainRadius = clampUserRadius(main, MAIN_RADIUS_MAX);
        userCellRadius = clampUserRadius(cell, CELL_RADIUS_MAX);
    }
    static boolean hasExplicitUserRadii() {
        return userTopRadius >= 0 || userMainRadius >= 0
                || userCellRadius >= 0;
    }
    private static volatile int physicalCornerRadiusPx;
    static int physicalCornerRadiusPx() { return physicalCornerRadiusPx; }
    static void setPhysicalCornerRadius(int px) {
        // 1000498: missing/zero never clears a known value;
        // HotZone broadcasts without the extra used to zero
        // the anti-clip floor in the android process.
        if (px > 0) physicalCornerRadiusPx = px;
    }
    /** 1000441 screen-corner anti-clip floor (px): a window sitting
     *  in a screen corner (top panel top corners, main bottom
     *  corner, bottom side cell) with a user radius smaller than
     *  physical-minus-gap has its arc cut by the display's own
     *  rounded corner. Floor = physical - edge gap, capped at the
     *  slider maximum so an extreme physical radius cannot turn
     *  the window into a capsule. Interior windows/cells are not
     *  floored: only the screen-corner region is adjusted. */
    private static volatile boolean antiClipEnabled = true;
    static void setAntiClipEnabled(boolean enabled) { antiClipEnabled = enabled; }
    static boolean antiClipEnabled() { return antiClipEnabled; }
    static int antiClipFloorPx(int width) {
        return antiClipFloorPx(width, SideDockPolicy.gapPx(width), true);
    }
    /** 1000473: edgeGap = the window's real distance to the
     *  physical edge (0 at the seam-fullscreen notch, where the
     *  main frame touches the screen corners: subtracting the
     *  old margin gap left the arc inside the display corner
     *  and the stroke was cut -- user "防裁切没了"). capped
     *  keeps the 90-design ceiling for inset windows; flush
     *  fullscreen must reach the physical radius itself. */
    static int antiClipFloorPx(int width, int edgeGapPx, boolean capped) {
        if (!antiClipEnabled || physicalCornerRadiusPx <= 0 || width <= 0) return 0;
        int floor = physicalCornerRadiusPx - Math.max(0, edgeGapPx);
        if (capped) floor = Math.min(floor, x(TOP_RADIUS_MAX, width));
        return Math.max(0, floor);
    }
    /** 圆角半径按宽度比例（渲染图半径以 920 宽为基准）。 */
    static int radius(int design, int width) {
        // Explicit per-window user radius wins over auto nesting:
        // top panel/top window share one, main and side separate.
        int user = design == PANEL_RADIUS ? userTopRadius
                : design == MAIN_RADIUS ? userMainRadius
                : design == CELL_RADIUS ? userCellRadius : -1;
        int base = user >= 0 ? x(user, width)
                : design == PANEL_RADIUS ? x(DEFAULT_TOP_RADIUS, width)
                : design == MAIN_RADIUS ? x(DEFAULT_MAIN_RADIUS, width)
                : design == CELL_RADIUS ? x(DEFAULT_CELL_RADIUS, width)
                : Math.max(1, x(design, width));
        // 1000442 user: slider value is exact; anti-clip adjusts
        // ONLY the screen corners (cornerRadiiPx), never the
        // whole window, so other corners keep the setting and
        // the slider stays adjustable (not topped/floored to 0).
        return base;
    }
    // Screen-corner masks for cornerRadiiPx.
    static final int CORNER_TL = 1, CORNER_TR = 2, CORNER_BR = 4, CORNER_BL = 8;
    /** Per-corner radii [TL,TR,BR,BL] x2 for GradientDrawable /
     *  Path.addRoundRect: masked screen corners floored to the
     *  anti-clip minimum, every other corner = slider value. */
    static float[] cornerRadiiPx(int design, int width, int mask) {
        return cornerRadiiPx(design, width, mask, 0, 0,
                SideDockPolicy.gapPx(width), true);
    }
    /** 1000473: radii fitted to the actual window rect. The
     *  six-cell column is ~156px wide with a ~76px slider
     *  radius: an uncapped anti-clip floor (~117px) made
     *  BL+BR exceed the cell width, GradientDrawable rescaled
     *  every arc differently per layer and the bottom/right
     *  stroke broke (user photo). Cap the floored corner so a
     *  straight segment survives on both adjoining edges, and
     *  cap the slider radius itself at half the short side
     *  (geometrically impossible otherwise). Only the masked
     *  screen corner moves; other corners keep the slider
     *  value whenever it fits the rect. */
    /** 1000498 user clarification: uniform scale, no corner
     *  redraw; the radius scales naturally with the window
     *  and must not cap into a capsule. Slider value is the
     *  radius at the window's design width; other widths
     *  scale proportionally, keeping the rectangle-like
     *  shape at every notch. */
    static float proportionalRadiusPx(int design, int width,
            int rectW) {
        float base = radius(design, width);
        if (rectW <= 0 || width <= 0) return base;
        int refDesign = design == PANEL_RADIUS ? PANEL_RIGHT - PANEL_LEFT
                : design == MAIN_RADIUS ? MAIN_RIGHT - MAIN_LEFT
                : design == CELL_RADIUS ? CELL_WIDTH_FIT
                : design == PILL_RADIUS ? PILL_RIGHT - PILL_LEFT : 0;
        if (refDesign <= 0) return base;
        float refPx = Math.max(1f, x(refDesign, width));
        // 1000631 refactor: WindowGeometry is the one radius owner.
        return WindowGeometry.radiusPx(base, refPx, rectW, 0);
    }
    // ★重要代码（2026-12-25 大石头定）：四角半径+防裁只抬屏幕角（其余角按滑杆），删改前必须提醒他
    static float[] cornerRadiiPx(int design, int width, int mask,
            int rectW, int rectH, int edgeGapPx, boolean capped) {
        float base = proportionalRadiusPx(design, width, rectW);
        if (rectW > 0 && rectH > 0)
            base = Math.min(base, Math.max(0f,
                    Math.min(rectW, rectH)
                            * WindowGeometry.RADIUS_CAP_RATIO));
        // 1000640 (user approved relaxing the marked cap):
        // masked screen corner reaches the full anti-clip
        // floor (physical - edge gap, slider-max capped in
        // antiClipFloorPx); the old 40%-of-width cap left the
        // six-cell bottom arc visibly smaller than the
        // display corner. Only masked corners move: base
        // keeps the 36% anti-capsule cap on every other
        // corner and every unmasked window.
        float floored = Math.max(base,
                antiClipFloorPx(width, edgeGapPx, capped));
        // 1000643: 36% base + extreme full floor could eat the
        // whole bottom edge of a narrow cell (no straight
        // segment, drawable rescales arcs); trim base only
        // enough to keep 1px straight. Real floor (86) on a
        // 161px cell never triggers this.
        if (rectW > 0 && mask != 0)
            base = Math.min(base, Math.max(0f, rectW - floored - 1f));
        float tl = (mask & CORNER_TL) != 0 ? floored : base;
        float tr = (mask & CORNER_TR) != 0 ? floored : base;
        float br = (mask & CORNER_BR) != 0 ? floored : base;
        float bl = (mask & CORNER_BL) != 0 ? floored : base;
        return new float[]{tl, tl, tr, tr, br, br, bl, bl};
    }
    /** Main frame mask by push stage (pure, self-checked):
     *  inset notches touch one screen corner (bottom outer);
     *  seam-fullscreen (stage <= -1.5) the frame is flush to
     *  all four physical corners, so all four are screen
     *  corners -- anti-clip there is not diffusion. */
    static int mainFrameMask(float pushStage, boolean mainOnRight) {
        if (pushStage <= -1.5f)
            return CORNER_TL | CORNER_TR | CORNER_BR | CORNER_BL;
        return mainOnRight ? CORNER_BR : CORNER_BL;
    }
    /** 1000447 user: anti-clip must touch ONLY the screen
     *  corner -- border and content alike; every other corner
     *  keeps the slider value. SurfaceControl corner radius is
     *  uniform (no per-corner), so flooring the content radius
     *  (1000446) rounded ALL corners and clipped content the
     *  user never asked to clip. Content therefore stays at
     *  the exact slider value on every corner, and the frame
     *  layer paints a backdrop wedge over just the masked
     *  screen corner (WallpaperCropDrawable.setCornerWedges),
     *  covering the content tip between the slider arc and
     *  the floored frame arc. Mask kept in the signature so
     *  call sites still state which corner is the screen one. */
    static float contentRadiusPx(int design, int width, int mask) {
        return radius(design, width);
    }
    /** 1000481 D4: content radius capped like the frame
     *  (cornerRadiiPx): a slider radius past half the short
     *  side is geometrically impossible and SurfaceControl /
     *  GradientDrawable rescale arcs differently, breaking
     *  the six-cell stroke closure. Cap only, never floor:
     *  anti-clip still touches only the screen corner. */
    // ★重要代码（2026-12-25 大石头定）：内容圆角与边框同36% cap等比例（1000643大石头批准放宽），删改前必须提醒他
    static float contentRadiusPx(int design, int width, int mask,
            int rectW, int rectH) {
        float base = proportionalRadiusPx(design, width, rectW);
        // 1000621 unify, 1000633 cap: content cap = frame cap
        // (36% short side since 1000643, WindowGeometry owner). Half-side
        // cap let narrow-notch content round past its frame;
        // 40% still read as a capsule on tall narrow cells.
        if (rectW > 0 && rectH > 0)
            base = Math.min(base, Math.min(rectW, rectH)
                    * WindowGeometry.RADIUS_CAP_RATIO);
        return base;
    }
    /** Push/pull cover radii: ONE pure per-corner function shared by the
     *  motion cover and the settle frame. Base scales with the actual
     *  rect width (never frozen at a gesture-start size), base capped
     *  at 36% of the short side (1000633 anti-capsule, relaxed 1000643 user approved). Only the
     *  masked screen corner takes the anti-clip floor, and since
     *  1000640 (user approved) it takes the FULL floor: the old
     *  40% cap shrank the six-cell bottom arc below the display
     *  corner. Other corners/windows keep the 36% base exactly. */
    // ★重要代码（2026-12-25 大石头定）：推拉占位与落定边框共用半径函数，删改前必须提醒他
    static float[] pushCoverRadiiPx(int design, int width, int mask,
            int rectW, int rectH, int edgeGapPx) {
        float base = proportionalRadiusPx(design, width, rectW);
        float cap = rectW > 0 && rectH > 0
                ? Math.min(rectW, rectH)
                        * WindowGeometry.RADIUS_CAP_RATIO : 0f;
        if (cap > 0f) base = Math.min(base, cap);
        // 1000640: masked screen corner = full anti-clip
        // floor, no 40% cap (user approved; see above).
        float corner = Math.max(base,
                antiClipFloorPx(width, edgeGapPx, true));
        if (rectW > 0 && mask != 0)
            base = Math.min(base, Math.max(0f, rectW - corner - 1f));
        float tl = (mask & CORNER_TL) != 0 ? corner : base;
        float tr = (mask & CORNER_TR) != 0 ? corner : base;
        float br = (mask & CORNER_BR) != 0 ? corner : base;
        float bl = (mask & CORNER_BL) != 0 ? corner : base;
        return new float[]{tl, tl, tr, tr, br, br, bl, bl};
    }
    static int strokeWidth(int width) { return Math.max(1, Math.round(2f * width / DESIGN_W)); }

    static int[] panelBounds(int w, int h) {
        return panelBounds(w, h, false);
    }
    /** 1000435 ball mode: panel inset/top/bottom all use the one
     *  uniform gap; bottom is shared with the top window so the
     *  two top interfaces have identical vertical height. */
    static int[] panelBounds(int w, int h, boolean sideDock) {
        if (sideDock) {
            int gap = SideDockPolicy.gapPx(w);
            return new int[]{gap, gap, w - gap,
                    SideDockPolicy.topBottomPx(w, h, true)};
        }
        int inset = x(SideDockPolicy.barInsetDesign(false), w);
        return new int[]{inset, y(PANEL_TOP, h), w - inset,
                y(SideDockPolicy.panelBottomDesign(false), h)};
    }
    static int[] mainBounds(int w, int h, boolean mainOnRight) {
        return mainBounds(w, h, mainOnRight, false, 2.75f);
    }
    /** 1000427: side-dock main frame bottom eats the old pill row,
     *  stopping above the physical gesture strip (density-aware). */
    static int[] mainBounds(int w, int h, boolean mainOnRight,
            boolean sideDock, float density) {
        int margin = sideDock ? SideDockPolicy.gapPx(w) : x(MAIN_MARGIN, w);
        int gap = sideDock ? SideDockPolicy.gapPx(w) : x(CELL_GAP, w);
        int bottom = SideDockPolicy.mainBottomPx(w, h, density, sideDock);
        int top = y(SideDockPolicy.mainTopDesign(sideDock), h);
        int column = x(SideDockPolicy.cellWidthDesign(sideDock), w);
        return mainOnRight
                ? new int[]{margin + column + gap, top,
                        w - margin, bottom}
                : new int[]{margin, top,
                        w - margin - column - gap, bottom};
    }
    static int[] topBounds(int w, int h) {
        return topBounds(w, h, false);
    }
    /** 1000435: top window == panel rect exactly (same width,
     *  same vertical height, same position). */
    static int[] topBounds(int w, int h, boolean sideDock) {
        return panelBounds(w, h, sideDock);
    }
    static int[] pillBounds(int w, int h) {
        return new int[]{x(PILL_LEFT, w), y(PILL_TOP, h), x(PILL_RIGHT, w), y(PILL_BOTTOM, h)};
    }
    /**
     * 剪贴板面板固定区（v1.0.36，用户要求两界面统一位置）：只由
     * 屏幕比例与顶面板内空白带（edge/blankTop/blankBottom，面板
     * 本地坐标）决定，不读顶面板当前变换。顶窗面时顶面板被翻转
     * 变换 scaleY~0/translationY=顶带高推走，旧版按其屏幕位置
     * 偏移，面板飞到主窗上方；顶面板面又在上边。现两面同锚点
     * 同尺寸，落在顶面板/顶窗共用区域内，打开不跳位。
     */
    static int[] clipboardArea(int w, int h, int edge, int blankTop, int blankBottom) {
        return clipboardArea(w, h, edge, blankTop, blankBottom, false);
    }
    static int[] clipboardArea(int w, int h, int edge, int blankTop, int blankBottom,
            boolean sideDock) {
        int[] panel = panelBounds(w, h, sideDock);
        int panelW = panel[2] - panel[0], panelH = panel[3] - panel[1];
        int e = Math.max(0, Math.min(edge, Math.max(0, panelW / 2 - 1)));
        int top = Math.max(0, Math.min(blankTop, Math.max(0, panelH - 1)));
        int bottom = Math.max(top + 1, Math.min(blankBottom, panelH));
        return new int[]{panel[0] + e, panel[1] + top, panel[2] - e, panel[1] + bottom};
    }
    /**
     * 底部气泡可触摸区（v1.0.32 A2，用户验收：点到图标必触发，
     * 扩容只作额外容差）：命中带以图标中心为中心上下对称，
     * 命中中心与图标中心差恒为 0（(top+bottom)==(pillTop+pillBottom)
     * 整数构造，多分辨率成立），且整带必含完整视觉气泡——图标
     * 正中心及图标范围内任意点都在带内。扩容取约束内最大值：
     * 上沿不进主窗（>= 主窗下沿，1200x2670 为 2506，贴缝不抢），
     * 下沿不超物理底边；两约束与中心对齐三者不可兼得下沿贴底
     * （贴底 2670 + 中心 2582.5 需上沿 2495，进主窗 11px），故
     * 下沿对称收至 2659（图标下沿 2636 外扩 23px，与上方等距）。
     * 证据链（1200x2670 真机）：宿主 frame=[0,0][1200,2670]、
     * 输入变换恒等，视觉气泡 2529..2636、按钮 bounds 同高同心、
     * 图标绘制居中，图标中心 2582.5——坐标系无偏移；旧版有效带
     * 下沿截断（v1.0.29 下沿 2619、中心下仅 37px）使有效命中
     * 中心高于图标，用户须瞄图标上方。A 版下沿贴底把几何中心
     * 推到图标下 9px（2513..2670，中心 2591.5）仍不对齐，且若
     * 可触区残留旧值/被系统手势 pilfer，贴底部分根本下发不到，
     * 有效中心照样偏高；A2 改中心对称 + 宿主布局变化强制刷新
     * 可触区 + 整带手势排除 + 下发区日志（MiStepHost），保证
     * 图标点真送达。整带按 x 映射按钮，y 不参与选键；视觉气泡
     * 外起手上滑仍武装 bottom spy，2dp 意图 pilfer 取消点按。
     * 几何不读 mainOnRight，左右两态共用同一带。
     */
    static int[] pillTouchableBounds(int w, int h) {
        return pillTouchableFrom(pillBounds(w, h), h);
    }
    /**
     * 由气泡实际屏幕矩形推导可触摸带：宿主以 toolbarPill 的
     * getLocationOnScreen 实测矩形调用，窗口 frame/insets 若有漂移
     * 命中带跟随视觉气泡，不再假设根窗口原点为 (0,0)。漂移极端
     * 时优先保完整气泡在带内（图标必触发）与中心对齐，扩容先
     * 收缩至零，不牺牲图标范围。
     */
    static int[] pillTouchableFrom(int[] pill, int screenH) {
        int sum = pill[1] + pill[3]; // 2 * 图标中心，构造上差恒 0
        int top = Math.max(y(MAIN_BOTTOM, screenH), sum - screenH);
        top = Math.min(top, pill[1]); // 必含气泡上沿
        return new int[]{pill[0], top, pill[2], sum - top};
    }

    /**
     * 手势 spy 窗裁剪扩展：spy 表面被缩放到主窗矩形，物理左右/底边缘落在
     * 裁剪外，边缘返回/上滑手势的 DOWN 不被 spy 看见。保持矩阵与位置不变，
     * 只把裁剪向外扩到物理边缘，逻辑坐标略越界仍判为边缘手势。
     * 返回 [left, top, right, bottom]（逻辑坐标）。
     */
    static int[] gestureCrop(int width, int height, float scale, float offsetX, float offsetY) {
        float k = Math.max(0.1f, Math.min(1f, scale));
        int left = -(int) Math.ceil(Math.max(0f, offsetX) / k);
        int right = width + (int) Math.ceil(Math.max(0f, width - (offsetX + k * width)) / k);
        int bottom = height + (int) Math.ceil(Math.max(0f, height - (offsetY + k * height)) / k);
        return new int[]{left, 0, right, bottom};
    }

    /** 第 i 个侧边小窗（0..2），列在主窗对侧。v1.0.43: equal cell
     *  heights (remainder to dots strip), width derived from height at
     *  exact screen aspect and centred in the column -- mirrors
     *  MiStepLayout so layout==render and no letterbox wedge. */
    static int[] cellBounds(int w, int h, boolean mainOnRight, int i) {
        return cellBounds(w, h, mainOnRight, i, false, 2.75f);
    }
    static int[] cellBounds(int w, int h, boolean mainOnRight, int i,
            boolean sideDock, float density) {
        int margin = sideDock ? SideDockPolicy.gapPx(w) : x(MAIN_MARGIN, w);
        int top = y(SideDockPolicy.mainTopDesign(sideDock), h);
        int gap = sideDock ? SideDockPolicy.gapPx(w) : y(CELL_GAP, h);
        int mainHeight = SideDockPolicy.mainBottomPx(w, h, density, sideDock) - top;
        // Ball mode: dots live in the uniform gap above the cells,
        // no reserve strip; remainder px go to the first cells so
        // every gap and the bottom margin stay exactly the gap.
        int usable = sideDock ? mainHeight - gap * 3
                : mainHeight - y(CELL_DOTS_RESERVE, h) - gap * 3;
        int ch = usable / 4 + (sideDock && i < usable % 4 ? 1 : 0);
        int columnWidth = x(SideDockPolicy.cellWidthDesign(sideDock), w);
        int cellW = Math.max(1, Math.min(columnWidth,
                Math.round(ch * w / (float) h)));
        int inset = (columnWidth - cellW) / 2;
        int left = (mainOnRight ? margin : w - margin - columnWidth) + inset;
        int cy = top;
        for (int r = 0; r < i; r++)
            cy += usable / 4 + (sideDock && r < usable % 4 ? 1 : 0) + gap;
        return new int[]{left, cy, left + cellW, cy + ch};
    }
}
