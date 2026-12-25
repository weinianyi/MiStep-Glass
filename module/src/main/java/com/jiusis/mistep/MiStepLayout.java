package com.jiusis.mistep;

/**
 * Mi Step的自适应几何（纯整数运算，不依赖任何 Android 类，便于离线验证）。
 *
 * 来源与两次更正：
 *   官方量测（报告六原始数值，R2 1080×2340）：满宽顶栏 592、主区 807 宽（自顶栏下沿至底）、
 *   官方侧栏容器 273（= 267 格宽 + 6 间隔）、格起始 y=592、格 267×579。
 *   2026-10-16 用户产品指令：**不要圆角**；2026-10-17 用户补充：**要一点缝隙区分窗口**（恢复官方 6px）。
 *
 * 主区和三个副任务均按当前屏幕宽高比等比显示。按三格总高度反求侧栏宽度，
 * 间隔按密度换算；顶栏内容适应剩余空间，不再以固定dp高度挤压应用画面。
 */
public final class MiStepLayout {

    /** 官方量测出的主区占比（= MODE_RIGHT_PERCENT = WIDTH_SCALE = 0.7472）。 */
    public static final float RATIO_MAIN = 0.7472f;

    /**
     * 目标机 freeform/multi-window 任务的最小宽度预算（dp）。
     * v0.8.0 真机实测：格子 273px（≈99dp）时应用 appBounds 被撑到 550px（=200dp@440dpi）导致被裁一半，
     * 因此格子容器要按"最小宽不超过格子宽"反推密度；实际值在 200–220dp 之间，取 220 保守。
     */
    public static final int ASSUMED_MIN_APP_DP = 220;

    public static final int CELL_COUNT = 4;
    public static final int MAX_CELL_COUNT = 4;
    /** 1000461: push notch -1 shows six narrower side cells
     *  (user: count grows proportionally toward the side).
     *  Geometry arrays hold all six; built pages stay 4 rows. */
    public static final int PUSH_CELL_COUNT = 6;
    public final boolean tabletLandscape;
    /** 1000427 side-dock layout (bottom bar hidden on the side,
     *  wide top panel, windows eat the old pill row). Tablet
     *  landscape ignores it: no pill row exists there. */
    public final boolean sideDock;
    public final int cellCount;
    public final int toolHeight;

    public static final float TOPBAR_HEADER_TOP_DP = 88f;
    public static final float TOPBAR_HEADER_HEIGHT_DP = 48f;
    public static final float TOPBAR_RAIL_TOP_DP = 142f;
    public static final float TOPBAR_RAIL_HEIGHT_DP = 56f;
    public static final float TOPBAR_CONTROL_BUTTON_DP = 48f;
    public static final float TOPBAR_CONTROL_SAFE_DP = 20f;

    public static float topBarTitleInsetDp(int buttonCount) {
        return TOPBAR_CONTROL_SAFE_DP + TOPBAR_CONTROL_BUTTON_DP * Math.max(0, buttonCount);
    }

    public final float sideCollapse;
    public final float topCollapse;
    /** 1000458 push/pull stage 0..2 (see PushPullPolicy). */
    public final float pushStage;
    public final int visibleCellCount;
    /** 1000459 user: pushing four side windows to three/two
     *  sends the overflow windows to the second page. Paging
     *  therefore repaginates by the visible count: page size
     *  = visibleCellCount (4/3/2), row order unchanged, so
     *  overflow rows land on page 2 and pushing back to four
     *  returns them to page 1. Fullscreen notch keeps 4. */
    public int pageCellCount;
    /** 1000473: freeze repagination during push/pull motion.
     *  pageCellCount stepping at the +-0.5/1.5 thresholds
     *  remapped every row to another cell mid-gesture (rows
     *  teleported/overlapped -- user "小窗乱跳"). The host
     *  pins the start-of-gesture page size on motion layouts;
     *  settle layouts repaginate as before. */
    void freezePageCellCount(int cells) {
        if (cells > 0) pageCellCount = cells;
    }
    private final float pushCellHeight;
    public final float density;
    public final float mainRatio;
    public final int width;
    public final int height;
    /** The 0.7472 main pane can occupy either side while the cell column stays opposite. */
    public final boolean mainOnRight;
    /** 侧栏（副任务列）宽度 = 格子宽（无缝）。 */
    public final int sideWidth;
    /** 顶部横条高度（满宽，含标题栏与快捷栏）；主区与格子都从它的下沿开始。 */
    public final int topStrip;
    /** Bottom dock reserve: workspace lifts above it, quick-app rail lives there. */
    public final int bottomReserve;
    /** 窗口间隔（px）。 */
    public final int gap;
    public final int cellWidth;
    /** 渲染图四周留边（手机）；平板为 0。 */
    public final int marginX;
    public final int marginTop;
    final int cellGapY;
    final int dotsReserve;
    /** Built side pages (host-owned); bounds wrap page deltas modulo this. */
    int sidePageCount = 1;
    /** Fitted cell inset inside its column (wedge aspect fix). */
    final int cellFitInset;
    final int sideViewportLeft, sideViewportTop, sideViewportRight, sideViewportBottom;
    public final int[] cellHeight = new int[PUSH_CELL_COUNT];
    private final int[] cellLeft = new int[PUSH_CELL_COUNT];
    private final int[] cellWidths = new int[PUSH_CELL_COUNT];

    /** 主区矩形（宿主视图布局区域）。 */
    public final int mainX;
    public final int mainY;
    public final int mainWidth;
    public final int mainHeight;

    /** 整屏内容等比放进主区后的实际缩放/居中显示矩形（不裁切）。 */
    public final float mainScale;
    public final int mainOffsetX;
    public final int mainOffsetY;
    public final int mainDispWidth;
    public final int mainDispHeight;

    /** 格子列 x（无缝：= 主区宽）。 */
    public final int cellX;
    /** 三个格子的起始 y，顺序为从上到下。 */
    public final int[] cellY = new int[PUSH_CELL_COUNT];

    private MiStepLayout(int width, int height, boolean mainOnRight, float density) {
        this(width, height, mainOnRight, density, false);
    }

    private MiStepLayout(int width, int height, boolean mainOnRight, float density, boolean tablet) {
        this(width, height, mainOnRight, density, tablet, 0f, 0f);
    }

    private MiStepLayout(int width, int height, boolean mainOnRight, float density, boolean tablet,
            float sideCollapse, float topCollapse) {
        this(width, height, mainOnRight, density, tablet, sideCollapse, topCollapse, false);
    }

    private MiStepLayout(int width, int height, boolean mainOnRight, float density, boolean tablet,
            float sideCollapse, float topCollapse, boolean sideDock) {
        this(width, height, mainOnRight, density, tablet, sideCollapse, topCollapse, sideDock, 0f);
    }

    private MiStepLayout(int width, int height, boolean mainOnRight, float density, boolean tablet,
            float sideCollapse, float topCollapse, boolean sideDock, float pushStage) {
        this.density = density > 0f ? density : 2.75f;
        this.sideCollapse = tablet ? 0f : clamp01(sideCollapse);
        this.topCollapse = tablet ? 0f : clamp01(topCollapse);
        this.pushStage = tablet ? 0f : PushPullPolicy.clampStage(pushStage);
        this.visibleCellCount = PushPullPolicy.visibleCells(this.pushStage);
        this.pageCellCount = this.visibleCellCount > 0
                ? this.visibleCellCount : CELL_COUNT;
        this.width = width;
        this.height = height;
        tabletLandscape = tablet && width > height && width <= 2L * height;
        this.sideDock = sideDock && !tabletLandscape;
        cellCount = tabletLandscape ? MAX_CELL_COUNT : CELL_COUNT;
        this.mainOnRight = mainOnRight;
        toolHeight = tabletLandscape ? Math.round(36f * density) : 0;

        // Phone geometry replicates the approved render (920x2048 fractions):
        // margins on all sides, main/cells/top/pill as separate rounded blocks.
        // 1000435 ball mode: one uniform gap for every spacing
        // (edge margins, window gaps, bottom reserve).
        this.gap = tabletLandscape
                ? Math.max(2, Math.round(DESIGN_GAP_DP * density))
                : this.sideDock ? SideDockPolicy.gapPx(width)
                : Math.max(2, RenderGeometry.x(RenderGeometry.CELL_GAP, width));
        this.marginX = tabletLandscape ? 0
                : this.sideDock ? SideDockPolicy.gapPx(width)
                : RenderGeometry.x(RenderGeometry.MAIN_MARGIN, width);
        this.marginTop = tabletLandscape ? 0
                : this.sideDock ? SideDockPolicy.gapPx(width)
                : RenderGeometry.y(RenderGeometry.PANEL_TOP, height);
        if (tabletLandscape) {
            this.bottomReserve = 0;
            int widestCell = (width - gap * (cellCount - 1) + cellCount - 1) / cellCount;
            int rowHeight = Math.round(widestCell * (height / (float) width));
            this.topStrip = toolHeight + gap * 2 + rowHeight;
            // The toolbar consumes display height, so both task rows must be
            // solved together instead of shortening only the small task panes.
            int fittedMainWidth = Math.round((height - topStrip) * (width / (float) height));
            this.sideWidth = width - fittedMainWidth;
            pushCellHeight = 0f;
        } else {
            // Render: cell column 213/920 wide; top strip ends where the main
            // window starts (443/2048); bottom reserve holds the toolbar pill
            // below the main window (1954/2048) without overlapping it.
            // 1000639: side-dock notches are SOLVED so every
            // visible margin equals the one fixed gap: outer
            // margins, main-to-side middle gap (content, not
            // just frame), panel-to-window gap, inter-cell
            // gaps and bottom margin, all pages, both faces.
            // User photo 1000638 six cells: middle content gap
            // measured 44px against 14px around (stage 0: 23,
            // stage 1: 34, stage 2: 14) because the fitted
            // main picture is height-limited and its aspect
            // inset landed on the seam side. Growing the
            // window block (panel strip shorter) until
            // dispW + cellW == width - 3*gap makes the middle
            // gap the same 14px without touching the outer
            // anchoring or distorting either picture.
            float[][] notch = this.sideDock
                    ? solvedNotches(width, height, gap, this.density)
                    : null;
            int fullColumn = notch != null ? Math.round(notch[1][1])
                    : RenderGeometry.x(
                    SideDockPolicy.cellWidthDesign(this.sideDock), width);
            int narrowColumn = Math.max(28, Math.round(40f * this.density));
            int column = Math.round(fullColumn + (narrowColumn - fullColumn) * this.sideCollapse);
            int fullTop = notch != null ? Math.round(notch[1][0])
                    : RenderGeometry.y(
                    SideDockPolicy.mainTopDesign(this.sideDock), height);
            int narrowTop = Math.max(marginTop + Math.round(44f * this.density),
                    Math.round(72f * this.density));
            int baseTop = Math.round(fullTop + (narrowTop - fullTop) * this.topCollapse);
            this.bottomReserve = SideDockPolicy.bottomReservePx(
                    width, height, this.density, this.sideDock);
            if (this.pushStage != 0f) {
                // Push/pull keyframes [-2,-1,0,1,2]: positive
                // notches move the block down and side cells grow
                // with one fewer cell; -1 six narrower cells, top
                // retracts a little; -2 seam fullscreen: main
                // leaves a 20dp seam for the narrow return key
                // (no icons), other windows pressed underneath,
                // still live.
                int dots = Math.max(0, Math.round(10f * this.density) - gap);
                float[] tops = new float[5];
                float[] cols = new float[5];
                float[] cellHs = new float[5];
                cols[0] = Math.round(PushPullPolicy.FULL_SEAM_DP * this.density);
                tops[0] = 0f;
                cellHs[0] = 0f;
                if (notch != null) {
                    // 1000639 solved notches [-1,0,1,2] =
                    // notch[0..3]; motion lerps between them,
                    // margins continuous, exact at settle.
                    // No dots reserve: dots live in the one
                    // uniform gap strip above the cells.
                    for (int i = 0; i < 4; i++) {
                        tops[i + 1] = notch[i][0];
                        cols[i + 1] = notch[i][1];
                        cellHs[i + 1] = notch[i][2];
                    }
                } else {
                // 1000461 user: top window/panel must not retract
                // so high at -1 (was 0.10H + 0.45 squash, leaving
                // a blank band); retract only 0.04H now.
                tops[1] = Math.max(0, baseTop - Math.round(0.04f * height));
                cols[1] = Math.round(60f * this.density);
                // Six cells fill exactly the main height (dots
                // strip included): column never taller than main.
                int mh1 = height - Math.round(tops[1]) - this.bottomReserve;
                cellHs[1] = (mh1 - dots - gap * (PUSH_CELL_COUNT - 1))
                        / (float) PUSH_CELL_COUNT;
                for (int i = 0; i < 3; i++) {
                    // 1000458 user: no top window at two side
                    // windows (space too small) -- down-shift
                    // stops at one notch, stage 2 only widens.
                    int extra = Math.round(PushPullPolicy.DOWN_FRAC * height)
                            * Math.min(i, 1);
                    tops[i + 2] = baseTop + extra;
                    int mh = height - (baseTop + extra) - this.bottomReserve;
                    int vis = 4 - i;
                    cellHs[i + 2] = (mh - dots - gap * (vis - 1)) / (float) vis;
                    cols[i + 2] = i == 0 ? fullColumn
                            : cellHs[i + 2] * width / (float) height;
                }
                // Stage 2 (two big side windows): main picture
                // and the two side windows equal height, tops and
                // bottoms aligned; top panel/window fills all
                // space above. Solve mh2 so fitted main height
                // == mh2 - dots (side column total).
                float aspect = width / (float) height;
                float availW = width - 2f * marginX - gap;
                float mh2 = (availW / aspect + 1.5f * dots + gap / 2f) / 1.5f;
                tops[4] = height - this.bottomReserve - mh2;
                cellHs[4] = (mh2 - dots - gap) / 2f;
                cols[4] = cellHs[4] * aspect;
                }
                this.topStrip = Math.round(PushPullPolicy.keyframe(tops, this.pushStage));
                column = Math.round(PushPullPolicy.keyframe(cols, this.pushStage));
                pushCellHeight = PushPullPolicy.keyframe(cellHs, this.pushStage);
            } else {
                this.topStrip = baseTop;
                pushCellHeight = 0f;
            }
            this.sideWidth = column + gap;
        }

        // 主区在顶栏下方；交换主副角色时整条主屏可移到右侧，侧栏同时移到左侧。
        // 手机按渲染图：主窗四周留边，与小窗列之间留 gap。
        int[] renderMain = tabletLandscape ? null
                : RenderGeometry.mainBounds(width, height, mainOnRight,
                        this.sideDock, this.density);
        if (tabletLandscape) {
            this.mainX = mainOnRight ? sideWidth : 0;
            this.mainWidth = width - sideWidth;
        } else if (this.sideCollapse > 0f || this.pushStage != 0f
                || this.sideDock) {
            int column = sideWidth - gap;
            // Fullscreen notch eats margin and seam gap too;
            // the 20dp column keyframe remains as the key seam.
            float fullFrac = Math.max(0f, Math.min(1f, -this.pushStage - 1f));
            int margin = Math.round(marginX * (1f - fullFrac));
            int seamGap = Math.round(gap * (1f - fullFrac));
            if (mainOnRight) {
                this.mainX = margin + column + seamGap;
                this.mainWidth = width - margin - this.mainX;
            } else {
                this.mainX = margin;
                this.mainWidth = width - margin - column - seamGap - margin;
            }
        } else {
            this.mainX = renderMain[0];
            this.mainWidth = renderMain[2] - renderMain[0];
        }
        this.mainY = topStrip;
        this.mainRatio = mainWidth / (float) width;
        float fullFracH = Math.max(0f, Math.min(1f, -this.pushStage - 1f));
        this.mainHeight = height - topStrip
                - Math.round(bottomReserve * (1f - fullFracH));
        float widthRatio = mainWidth / (float) width;
        float fitScale = Math.min(widthRatio, mainHeight / (float) height);
        // 1000472 user: seam-fullscreen main sits flush bottom
        // and fills the top, only the side key seam remains.
        // Scale to full height at the notch (seam side cropped
        // under the key seam) instead of centring a shorter
        // fitted picture with blank bands top and bottom.
        fitScale = fitScale + (1f - fitScale) * fullFracH;
        this.mainScale = fitScale;
        this.mainDispWidth = Math.round(fitScale * width);
        this.mainDispHeight = Math.round(fitScale * height);
        // ★重要代码（2026-12-25 大石头定）：主窗fitted锚定外侧屏边、内缩去缝侧（1000638黑带修复），删改前必须提醒他
        // 1000638: anchor fitted main to the OUTER screen edge;
        // the aspect inset goes to the seam side inside the
        // frame instead. Seam anchoring put the whole inset on
        // the outer margin: at the three-cell notch (1200px
        // panel) main-on-left content started at x=34 while the
        // side cells ended 14px from the right edge -- left and
        // right margins visibly unequal (user marked photo),
        // mirrored on main-on-right. Frame margins and the
        // frame-to-cell gap were already the one fixed gap
        // (14px) at every notch; outer anchoring makes the
        // visible content margins match them on both faces.
        int outerAnchoredX = mainOnRight
                ? mainX + mainWidth - mainDispWidth
                : mainX;
        this.mainOffsetX = tabletLandscape
                ? mainX + (mainWidth - mainDispWidth) / 2
                : Math.round(outerAnchoredX
                        + (0 - outerAnchoredX) * fullFracH);
        // Center the fitted main task in its render frame (frosted frame shows
        // evenly); tablet keeps the squeeze-up placement.
        // Side-dock: fitted main picture sits on the frame bottom
        // (贴底, no glass blank band below); old layout centres.
        int bottomAligned = mainY + Math.max(0, mainHeight - mainDispHeight);
        int centred = mainY + Math.max(0, (mainHeight - mainDispHeight) / 2);
        // Seam-fullscreen: bottom flush, never centred/lifted;
        // at full height offsetY lands on 0 (top filled too).
        this.mainOffsetY = tabletLandscape ? mainY
                : this.sideDock ? bottomAligned
                : Math.round(centred
                        + (bottomAligned - centred) * fullFracH);

        // v1.0.43 wedge: three cells exactly equal height (remainder goes
        // to the dots strip, not the first cells) and cell width derived
        // from that height at the exact screen aspect, centred in the
        // column. Design-unit width/height scaled independently drifted
        // 1-2px off aspect on real screens, letterboxing the scaled task
        // inside the frame and exposing corner wedges.
        cellGapY = tabletLandscape || this.sideDock ? gap
                : RenderGeometry.y(RenderGeometry.CELL_GAP, height);
        // 1000436 user: page dots were too small squeezed into
        // the uniform gap, but must not get too big either.
        // 1000438 user: dots smaller again, side windows up a
        // little: ball-mode strip gap + reserve = 14dp (was
        // 18dp), cells shift up 4dp and grow equally, bottom
        // stays on the uniform gap, inter-cell gaps stay equal.
        // 1000441 user: side column up a little more, dots
        // smaller again: strip 14dp -> 10dp, cells shift up
        // another 4dp and grow equally, bottom/gaps unchanged.
        // Old layout keeps its 24dp dots strip.
        // 1000639: no dots reserve in side-dock -- the dots
        // sit in the one uniform gap strip above the cells,
        // so panel-to-cell gap == panel-to-main gap == gap
        // (was gap+14=28 above cells against 14 elsewhere).
        int dotsBase = tabletLandscape ? 0
                : this.sideDock ? 0
                        : Math.max(RenderGeometry.y(RenderGeometry.CELL_DOTS_RESERVE, height),
                                Math.round(24f * this.density));
        int usable = mainHeight - dotsBase - cellGapY * (CELL_COUNT - 1);
        // 1000459 user: at the two-window notch the side windows
        // measured unequal height on device. At a settled notch
        // (1 = three cells, 2 = two cells) derive the cell height
        // by exact division of the real available column height
        // (main height minus dots strip minus inter-cell gaps),
        // never from the interpolated keyframe: every visible
        // cell gets the identical height and the last one lands
        // on the bottom reserve (remainder < visible count px
        // stays in the bottom gap, never in one cell). Motion
        // frames between notches keep the keyframe lerp.
        boolean settledPush = !tabletLandscape
                && (Math.abs(this.pushStage + 1f) < 0.001f
                        || Math.abs(this.pushStage - 1f) < 0.001f
                        || Math.abs(this.pushStage - 2f) < 0.001f);
        int base = settledPush
                ? Math.max(1, (mainHeight - dotsBase
                        - cellGapY * (this.visibleCellCount - 1))
                        / this.visibleCellCount)
                : this.pushStage != 0f && !tabletLandscape
                        ? Math.max(1, Math.round(pushCellHeight))
                        : usable / CELL_COUNT;
        dotsReserve = tabletLandscape ? 0
                : this.sideDock ? dotsBase
                : dotsBase + (usable - base * CELL_COUNT);
        // 1000639: remainder px to the first cells at settled
        // notches (stage 0 already did) so the bottom margin
        // is exactly gap at every notch (was 17px at six
        // cells, 15px at three); heights differ by <=1px.
        int cellRemainder = !this.sideDock ? 0
                : settledPush
                        ? (mainHeight - dotsBase
                                - cellGapY * (this.visibleCellCount - 1))
                                - base * this.visibleCellCount
                        : this.pushStage == 0f
                                ? usable - base * CELL_COUNT : 0;
        if (tabletLandscape) {
            this.cellWidth = sideWidth - gap;
            this.cellFitInset = 0;
            this.cellX = mainOnRight ? 0 : mainWidth + gap;
        } else {
            int columnWidth = sideWidth - gap;
            this.cellWidth = Math.max(1, Math.min(columnWidth,
                    Math.round(base * width / (float) height)));
            // 1000638: anchor cells to the OUTER screen edge like
            // the fitted main picture; the aspect inset goes to
            // the seam side of the column. Centring split it
            // across both sides, so the visible cell outer
            // margin was 19px at six cells / 16px at four
            // against the fixed 14px gap (1200px panel).
            // cellFitInset now means the outer inset (0), which
            // is what the anti-clip edgeGap readers expect.
            this.cellFitInset = 0;
            float fullFracC = Math.max(0f, Math.min(1f, -this.pushStage - 1f));
            int marginEff = Math.round(marginX * (1f - fullFracC));
            int columnLeft = mainOnRight ? marginEff
                    : width - marginEff - columnWidth;
            this.cellX = mainOnRight ? columnLeft
                    : columnLeft + columnWidth - cellWidth;
        }
        int y = topStrip + dotsReserve;
        for (int i = 0; i < PUSH_CELL_COUNT; i++) {
            // Ball mode remainder px go to the first cells (<=1px
            // height difference) so gaps/bottom stay exactly gap.
            cellHeight[i] = base + (i < cellRemainder ? 1 : 0);
            cellY[i] = y;
            cellLeft[i] = cellX;
            cellWidths[i] = cellWidth;
            y += cellHeight[i] + cellGapY;
        }
        if (tabletLandscape) {
            int available = width - gap * (cellCount - 1);
            int x = 0;
            for (int i = 0; i < cellCount; i++) {
                cellLeft[i] = x;
                cellWidths[i] = available / cellCount + (i < available % cellCount ? 1 : 0);
                cellY[i] = toolHeight + gap;
                cellHeight[i] = Math.max(1, topStrip - toolHeight - gap * 2);
                x += cellWidths[i] + gap;
            }
        }
        sideViewportLeft = tabletLandscape ? 0 : cellX;
        sideViewportTop = tabletLandscape ? toolHeight + gap
                : topStrip + dotsReserve;
        sideViewportRight = tabletLandscape ? width : cellX + cellWidth;
        sideViewportBottom = tabletLandscape ? topStrip - gap
                : height - bottomReserve;
        // sideWidth is the cell column plus its gap to the main window; keep
        // the invariant mainWidth + sideWidth + margins == width on phones.
    }

    /** 1000639 solved side-dock notches for vis 6/4/3/2:
     *  returns [topStrip, columnWidth, avgCellHeight] per
     *  notch. Window block height is solved from
     *  aspect*mainH + aspect*cellH == width - 3*gap with
     *  cellH = (mainH - (vis-1)*gap)/vis (no dots reserve),
     *  then integer-searched +-a few px for the mainH whose
     *  rounded dispW leaves middle gap == gap and fitted
     *  height == mainH (panel-to-content gap == gap too).
     *  Panel strip keeps a minimum usable height on odd
     *  aspect screens; there margins degrade gracefully. */
    private static float[][] solvedNotches(int width, int height,
            int gap, float density) {
        float aspect = width / (float) height;
        int[] vis = {6, 4, 3, 2};
        float[][] out = new float[4][3];
        int minTop = gap + Math.round(44f * density);
        for (int i = 0; i < 4; i++) {
            int v = vis[i];
            float solvedMainH = ((width - 3f * gap) / aspect
                    + (v - 1) * gap / (float) v) / (1f + 1f / v);
            int bestMainH = Math.round(solvedMainH);
            int bestCol = 1;
            int bestScore = Integer.MAX_VALUE;
            int lo = Math.max(1, (int) Math.floor(solvedMainH) - 2);
            int hi = Math.min(height - gap - minTop,
                    (int) Math.ceil(solvedMainH) + v + 2);
            for (int mh = lo; mh <= hi; mh++) {
                int base = (mh - (v - 1) * gap) / v;
                if (base <= 0) continue;
                int col = Math.round(base * aspect);
                int mainW = width - 3 * gap - col;
                if (col <= 0 || mainW <= 0) continue;
                float scale = Math.min(mainW / (float) width,
                        mh / (float) height);
                int dispW = Math.round(scale * width);
                int dispH = Math.round(scale * height);
                int mid = gap + (mainW - dispW);
                int score = Math.abs(mid - gap) * 2
                        + Math.abs(mh - dispH);
                if (score < bestScore) {
                    bestScore = score;
                    bestMainH = mh;
                    bestCol = col;
                }
            }
            if (bestScore == Integer.MAX_VALUE) {
                bestMainH = Math.min(height - gap - minTop,
                        Math.max(1, Math.round(solvedMainH)));
                int base = Math.max(1,
                        (bestMainH - (v - 1) * gap) / v);
                bestCol = Math.max(1, Math.round(base * aspect));
            }
            out[i][0] = height - gap - bestMainH;
            out[i][1] = bestCol;
            out[i][2] = (bestMainH - (v - 1) * gap) / (float) v;
        }
        return out;
    }

    public static MiStepLayout of(int width, int height) {
        return of(width, height, false);
    }

    /** Fit the existing 200dp toolbar design inside the space above the tasks. */
    static float topBarScale(int height, int inset, float density) {
        return Math.min(1f, Math.max(1, height - Math.max(0, inset))
                / (200f * (density > 0f ? density : 2.75f)));
    }

    /** 设计基准间隔 2.18dp（R2 440dpi 下 6px）。 */
    public static final float DESIGN_GAP_DP = 2.18f;

    public static MiStepLayout of(int width, int height, boolean mainOnRight) {
        return of(width, height, mainOnRight, 440f / 160f);
    }

    public static MiStepLayout of(int width, int height, boolean mainOnRight, float density) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("bad screen size " + width + "x" + height);
        }
        return new MiStepLayout(width, height, mainOnRight, density <= 0f ? 2.75f : density);
    }

    public static MiStepLayout of(int width, int height, boolean right, float density, boolean tablet) {
        return of(width, height, right, density, tablet, false);
    }

    public static MiStepLayout of(int width, int height, boolean right, float density,
            boolean tablet, boolean sideDock) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("bad screen size");
        return new MiStepLayout(width, height, right, density > 0f ? density : 2.75f,
                tablet, 0f, 0f, sideDock);
    }

    public float cellScale(int i) {
        if (i < 0 || i >= (tabletLandscape ? cellCount : PUSH_CELL_COUNT))
            throw new IllegalArgumentException("cell index " + i);
        // 1000607 freeze guard: max stage degenerates cell geometry;
        // an unclamped k~0.0003 made SF abort on a 23318px texture.
        return Math.max(0.05f, Math.min(1f,
                Math.min(cellWidths[i] / (float) width, cellHeight[i] / (float) height)));
    }

    /**
     * Task-leash scale for a side row: always the full seated cell,
     * never the mid-slide squeezed bounds. v1.0.46 derived it from
     * the squeezed rect width, so any scale reapply during the
     * finger-follow squeeze shrank the task uniformly (narrow strip
     * anchored top-left, height shrunk too) and nothing restored it
     * at settle -- windows stayed stuck half-squeezed. The squeeze
     * itself is the view scaleX transform; the leash scale must not
     * also follow the rect.
     */
    float sideTaskScale(int row) {
        return cellScale(Math.floorMod(row, pageCellCount));
    }

    /** 第 i 个格子的矩形，顺序即 [左, 上, 右, 下]。 */
    public int[] cellBounds(int i) {
        if (i < 0 || i >= (tabletLandscape ? cellCount : PUSH_CELL_COUNT)) {
            throw new IllegalArgumentException("cell index " + i);
        }
        return new int[]{cellLeft[i], cellY[i], cellLeft[i] + cellWidths[i], cellY[i] + cellHeight[i]};
    }

    boolean sideViewportContains(float x, float y) {
        return x >= sideViewportLeft && x < sideViewportRight
                && y >= sideViewportTop && y < sideViewportBottom;
    }

    private int sideScrollStride() {
        return (tabletLandscape ? width : mainHeight - dotsReserve) + cellGapY;
    }

    float sideScrollPitch() {
        return sideScrollStride() / (float) pageCellCount;
    }

    int[] sideScrollBounds(int row, float offset) {
        int first = (int) Math.floor(offset);
        int relative = row - first;
        int[] bounds = cellBounds(Math.floorMod(relative, cellCount));
        if (tabletLandscape) {
            int shift = Math.floorDiv(relative, cellCount) * sideScrollStride()
                    - Math.round((offset - first) * sideScrollPitch());
            bounds[0] += shift;
            bounds[2] += shift;
            return bounds;
        }
        // v1.0.47: a row is pinned to its own cell row for the whole
        // slide. Deriving Y from (row - floor(offset)) rotated every
        // occupied window to another row each time the fractional
        // offset crossed an integer (visible as windows jumping
        // between rows during the finger-follow squeeze).
        int[] pinned = cellBounds(Math.floorMod(row, pageCellCount));
        bounds[1] = pinned[1];
        bounds[3] = pinned[3];
        // v1.0.40 paging: whole pages slide horizontally with the
        // two-finger swipe; offset is in rows, one page = cellCount rows.
        // Content follows the finger: next page enters from the right on
        // a left swipe, previous page from the left on a right swipe.
        // v1.0.42 wrap paging: nearest copy of each page, so last->first
        // keeps sliding left (first page enters from the right).
        float pageDelta = SidePagePolicy.pageDelta(row, offset, pageCellCount,
                sidePageCount);
        if (Math.abs(pageDelta) >= 1f) {
            int shift = Math.round(pageDelta * (cellWidth + gap));
            bounds[0] += shift;
            bounds[2] += shift;
            return bounds;
        }
        // v1.0.46 push-and-squeeze, same feel as the top roll: the
        // incoming page pushes in while both pages squeeze (cos/sin
        // quarter-turn projection), never a whole-page translation
        // or crossfade. pageDelta 0 = seated full width, +1 = next
        // page waiting at the trailing edge, -1 = previous page gone.
        double angle = pageDelta * Math.PI / 2;
        float scale = (float) Math.cos(angle);
        float x = 0.5f * (1f - scale + (float) Math.sin(angle));
        bounds[0] = cellX + Math.round(x * cellWidth);
        bounds[2] = bounds[0] + Math.max(1, Math.round(scale * cellWidth));
        return bounds;
    }

    public int[] interactiveBounds() {
        return new int[]{cellX, topStrip + dotsReserve,
                cellX + cellWidth, height - bottomReserve};
    }

    public int[] mainGapBounds() {
        if (!tabletLandscape) {
            int left = mainOnRight ? cellX + cellWidth : mainX + mainWidth;
            return new int[]{left, topStrip, left + gap,
                    height - bottomReserve};
        }
        int left = mainOnRight ? cellWidth : mainWidth;
        return new int[]{left, topStrip, left + gap, height - bottomReserve};
    }

    public int[] mainBounds() {
        return new int[]{mainX, mainY, mainX + mainWidth, mainY + mainHeight};
    }

    /** Fitted task rect inside the main frame (aspect-preserved).
     *  Swipe leash geometry must use this, not the frame rect. */
    public int[] mainFittedBounds() {
        return new int[]{mainOffsetX, mainOffsetY,
                mainOffsetX + mainDispWidth, mainOffsetY + mainDispHeight};
    }

    /** 布局是否铺满且不越界（用于离线自检；无缝版应恰好到屏幕底边）。 */
    public boolean fillsScreen() {
        if (tabletLandscape) return cellBounds(3)[2] == width
                && mainY + mainHeight == height
                && (mainOnRight ? cellX == 0 && mainX + mainWidth == width
                                : mainX == 0 && cellX + cellWidth == width);
        int[] last = cellBounds(CELL_COUNT - 1);
        // Render margins: content is inset on every side, never flush.
        // 1px tolerance: design-unit scaling rounds each term separately.
        // 1000638: cells outer-anchored, outer margin == marginX.
        boolean sideFits = mainOnRight
                ? Math.abs(cellX - marginX) <= 1
                        && mainX + mainWidth == width - marginX
                : Math.abs(cellX + cellWidth
                        - (width - marginX)) <= 1
                        && mainX == marginX;
        return sideFits && last[3] == height - bottomReserve
                && mainY + mainHeight == height - bottomReserve
                && mainY == topStrip;
    }

    /**
     * 让给定像素宽度不触发应用最小宽夹取的最大密度（dpi）。
     * 例：格子 273px、假定最小 220dp → floor(273×160/220) = 198dpi；
     * 主区 807px → 586dpi，因此在原密度 440dpi 下主区不受限。
     */
    public static int densityForWidth(int widthPx, int nativeDensity) {
        int max = (int) Math.floor(widthPx * 160f / ASSUMED_MIN_APP_DP);
        max = Math.max(120, max);
        return Math.min(nativeDensity, max);
    }

    /** 副格容器密度（用于 WCT setDensityDpi）。 */
    public int cellDensityFor(int nativeDensity) {
        return densityForWidth(cellWidth, nativeDensity);
    }

    /** 主区容器密度；当前屏幕尺寸下等于原生密度（不需要改）。 */
    public int mainDensityFor(int nativeDensity) {
        return densityForWidth(mainWidth, nativeDensity);
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, Float.isFinite(value) ? value : 0f));
    }

    /** Push/pull geometry: side column narrows, top strip shortens, main grows. */
    public MiStepLayout withCollapse(float side, float top) {
        MiStepLayout next = new MiStepLayout(width, height, mainOnRight, density,
                tabletLandscape, side, top, sideDock, pushStage);
        next.sidePageCount = sidePageCount;
        return next;
    }

    /** 1000458 push/pull stage (0..2), geometry interpolates. */
    public MiStepLayout withPushPull(float stage) {
        MiStepLayout next = new MiStepLayout(width, height, mainOnRight, density,
                tabletLandscape, sideCollapse, topCollapse, sideDock, stage);
        next.sidePageCount = sidePageCount;
        return next;
    }

    /** Top panel/window shared bottom: fills down to one gap
     *  above the main/side block at every push notch (dots seam
     *  stays clear). Stage 2 panel fills the whole upper block. */
    public int panelBottom() {
        int original = SideDockPolicy.topBottomPx(width, height, sideDock);
        if (tabletLandscape) return original;
        return topStrip - gap;
    }

    public String describe() {
        StringBuilder sb = new StringBuilder();
        sb.append("screen=").append(width).append('x').append(height)
                .append(" mainOnRight=").append(mainOnRight)
                .append(" main=").append(java.util.Arrays.toString(mainBounds()))
                .append(" sideDock=").append(sideDock)
                .append(" push=").append(pushStage)
                .append(" bottomReserve=").append(bottomReserve)
                .append(" sideWidth=").append(sideWidth)
                .append(" topStrip=").append(topStrip)
                .append(" gap=").append(gap)
                .append(" cell=").append(cellWidth).append("x")
                .append(java.util.Arrays.toString(cellHeight));
        for (int i = 0; i < cellCount; i++) {
            sb.append(" cell").append(i).append('=').append(java.util.Arrays.toString(cellBounds(i)));
        }
        return sb.toString();
    }
}
