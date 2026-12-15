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

    public static final int CELL_COUNT = 3;
    public static final int MAX_CELL_COUNT = 4;
    public final boolean tabletLandscape;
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
    public final int[] cellHeight = new int[MAX_CELL_COUNT];
    private final int[] cellLeft = new int[MAX_CELL_COUNT];
    private final int[] cellWidths = new int[MAX_CELL_COUNT];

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
    public final int[] cellY = new int[MAX_CELL_COUNT];

    private MiStepLayout(int width, int height, boolean mainOnRight, float density) {
        this(width, height, mainOnRight, density, false);
    }

    private MiStepLayout(int width, int height, boolean mainOnRight, float density, boolean tablet) {
        this.width = width;
        this.height = height;
        tabletLandscape = tablet && width > height && width <= 2L * height;
        cellCount = tabletLandscape ? MAX_CELL_COUNT : CELL_COUNT;
        this.mainOnRight = mainOnRight;
        toolHeight = tabletLandscape ? Math.round(36f * density) : 0;

        // Phone geometry replicates the approved render (920x2048 fractions):
        // margins on all sides, main/cells/top/pill as separate rounded blocks.
        this.gap = tabletLandscape
                ? Math.max(2, Math.round(DESIGN_GAP_DP * density))
                : Math.max(2, RenderGeometry.x(RenderGeometry.CELL_GAP, width));
        this.marginX = tabletLandscape ? 0 : RenderGeometry.x(RenderGeometry.MAIN_MARGIN, width);
        this.marginTop = tabletLandscape ? 0 : RenderGeometry.y(RenderGeometry.PANEL_TOP, height);
        if (tabletLandscape) {
            this.bottomReserve = 0;
            int widestCell = (width - gap * (cellCount - 1) + cellCount - 1) / cellCount;
            int rowHeight = Math.round(widestCell * (height / (float) width));
            this.topStrip = toolHeight + gap * 2 + rowHeight;
            // The toolbar consumes display height, so both task rows must be
            // solved together instead of shortening only the small task panes.
            int fittedMainWidth = Math.round((height - topStrip) * (width / (float) height));
            this.sideWidth = width - fittedMainWidth;
        } else {
            // Render: cell column 213/920 wide; top strip ends where the main
            // window starts (443/2048); bottom reserve holds the toolbar pill
            // below the main window (1954/2048) without overlapping it.
            this.sideWidth = RenderGeometry.x(RenderGeometry.CELL_WIDTH, width) + gap;
            this.topStrip = RenderGeometry.y(RenderGeometry.MAIN_TOP, height);
            this.bottomReserve = height - RenderGeometry.y(RenderGeometry.MAIN_BOTTOM, height);
        }

        // 主区在顶栏下方；交换主副角色时整条主屏可移到右侧，侧栏同时移到左侧。
        // 手机按渲染图：主窗四周留边，与小窗列之间留 gap。
        int[] renderMain = tabletLandscape ? null
                : RenderGeometry.mainBounds(width, height, mainOnRight);
        this.mainX = tabletLandscape ? (mainOnRight ? sideWidth : 0) : renderMain[0];
        this.mainY = topStrip;
        this.mainWidth = tabletLandscape ? width - sideWidth : renderMain[2] - renderMain[0];
        this.mainRatio = mainWidth / (float) width;
        this.mainHeight = height - topStrip - bottomReserve;
        float widthRatio = mainWidth / (float) width;
        float fitScale = Math.min(widthRatio, mainHeight / (float) height);
        this.mainScale = fitScale;
        this.mainDispWidth = Math.round(fitScale * width);
        this.mainDispHeight = Math.round(fitScale * height);
        this.mainOffsetX = mainX + (mainWidth - mainDispWidth) / 2;
        // Center the fitted main task in its render frame (frosted frame shows
        // evenly); tablet keeps the squeeze-up placement.
        this.mainOffsetY = tabletLandscape ? mainY
                : mainY + Math.max(0, (mainHeight - mainDispHeight) / 2);

        // v1.0.43 wedge: three cells exactly equal height (remainder goes
        // to the dots strip, not the first cells) and cell width derived
        // from that height at the exact screen aspect, centred in the
        // column. Design-unit width/height scaled independently drifted
        // 1-2px off aspect on real screens, letterboxing the scaled task
        // inside the frame and exposing corner wedges.
        cellGapY = tabletLandscape ? gap : RenderGeometry.y(RenderGeometry.CELL_GAP, height);
        int dotsBase = tabletLandscape ? 0
                : RenderGeometry.y(RenderGeometry.CELL_DOTS_RESERVE, height);
        int usable = mainHeight - dotsBase - cellGapY * (CELL_COUNT - 1);
        int base = usable / CELL_COUNT;
        dotsReserve = tabletLandscape ? 0 : dotsBase + (usable - base * CELL_COUNT);
        if (tabletLandscape) {
            this.cellWidth = sideWidth - gap;
            this.cellFitInset = 0;
            this.cellX = mainOnRight ? 0 : mainWidth + gap;
        } else {
            int columnWidth = RenderGeometry.x(RenderGeometry.CELL_WIDTH, width);
            this.cellWidth = Math.max(1, Math.min(columnWidth,
                    Math.round(base * width / (float) height)));
            this.cellFitInset = (columnWidth - cellWidth) / 2;
            int columnLeft = mainOnRight ? marginX
                    : width - marginX - columnWidth;
            this.cellX = columnLeft + cellFitInset;
        }
        int y = topStrip;
        for (int i = 0; i < CELL_COUNT; i++) {
            cellHeight[i] = base;
            cellY[i] = y;
            cellLeft[i] = cellX;
            cellWidths[i] = cellWidth;
            y += base + cellGapY;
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
        sideViewportTop = tabletLandscape ? toolHeight + gap : topStrip;
        sideViewportRight = tabletLandscape ? width : cellX + cellWidth;
        sideViewportBottom = tabletLandscape ? topStrip - gap
                : height - bottomReserve - dotsReserve;
        // sideWidth is the cell column plus its gap to the main window; keep
        // the invariant mainWidth + sideWidth + margins == width on phones.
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
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("bad screen size");
        return new MiStepLayout(width, height, right, density > 0f ? density : 2.75f, tablet);
    }

    public float cellScale(int i) {
        if (i < 0 || i >= cellCount) throw new IllegalArgumentException("cell index " + i);
        return Math.min(cellWidths[i] / (float) width, cellHeight[i] / (float) height);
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
        return cellScale(Math.floorMod(row, cellCount));
    }

    /** 第 i 个格子的矩形，顺序即 [左, 上, 右, 下]。 */
    public int[] cellBounds(int i) {
        if (i < 0 || i >= cellCount) {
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
        return sideScrollStride() / (float) cellCount;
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
        int[] pinned = cellBounds(Math.floorMod(row, cellCount));
        bounds[1] = pinned[1];
        bounds[3] = pinned[3];
        // v1.0.40 paging: whole pages slide horizontally with the
        // two-finger swipe; offset is in rows, one page = cellCount rows.
        // Content follows the finger: next page enters from the right on
        // a left swipe, previous page from the left on a right swipe.
        // v1.0.42 wrap paging: nearest copy of each page, so last->first
        // keeps sliding left (first page enters from the right).
        float pageDelta = SidePagePolicy.pageDelta(row, offset, cellCount,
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
        return new int[]{cellX, topStrip, cellX + cellWidth,
                height - bottomReserve - dotsReserve};
    }

    public int[] mainGapBounds() {
        if (!tabletLandscape) {
            int left = mainOnRight ? cellX + cellWidth : mainX + mainWidth;
            return new int[]{left, topStrip, left + gap,
                    height - bottomReserve - dotsReserve};
        }
        int left = mainOnRight ? cellWidth : mainWidth;
        return new int[]{left, topStrip, left + gap, height - bottomReserve};
    }

    public int[] mainBounds() {
        return new int[]{mainX, mainY, mainX + mainWidth, mainY + mainHeight};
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
        boolean sideFits = mainOnRight
                ? Math.abs(cellX - cellFitInset - marginX) <= 1
                        && mainX + mainWidth == width - marginX
                : Math.abs(cellX + cellWidth + cellFitInset
                        - (width - marginX)) <= 1
                        && mainX == marginX;
        return sideFits && last[3] == height - bottomReserve - dotsReserve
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

    public String describe() {
        StringBuilder sb = new StringBuilder();
        sb.append("screen=").append(width).append('x').append(height)
                .append(" mainOnRight=").append(mainOnRight)
                .append(" main=").append(java.util.Arrays.toString(mainBounds()))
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
