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
    static final int PANEL_RADIUS = 46;
    // 主窗（左）/ 镜像（右）。v1.0.14: 主窗与小窗同时与整屏同宽高比，
    // 消除小窗上下 letterbox 黑条：657x1462 与 215x479 均约等于 920:2048，
    // 三小窗加两缝 = 1461，与主窗高差 1。内容恰好填满框，无黑条。
    static final int MAIN_MARGIN = 18;
    static final int MAIN_LEFT = MAIN_MARGIN, MAIN_TOP = 460,
            MAIN_RIGHT = 675, MAIN_BOTTOM = 1922;
    static final int MAIN_MIRROR_LEFT = 245, MAIN_MIRROR_RIGHT = DESIGN_W - MAIN_MARGIN;
    static final int MAIN_RADIUS = 50;
    // 侧边小窗列
    static final int CELL_WIDTH = 215, CELL_RADIUS = 46, CELL_GAP = 12;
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
    static final int TOP_RADIUS = 44;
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
    /** 圆角半径按宽度比例（渲染图半径以 920 宽为基准）。 */
    static int radius(int design, int width) { return Math.max(1, x(design, width)); }
    static int strokeWidth(int width) { return Math.max(1, Math.round(2f * width / DESIGN_W)); }

    static int[] panelBounds(int w, int h) {
        return new int[]{x(PANEL_LEFT, w), y(PANEL_TOP, h), x(PANEL_RIGHT, w), y(PANEL_BOTTOM, h)};
    }
    static int[] mainBounds(int w, int h, boolean mainOnRight) {
        int margin = x(MAIN_MARGIN, w);
        return mainOnRight
                ? new int[]{margin + x(CELL_WIDTH, w) + x(CELL_GAP, w), y(MAIN_TOP, h),
                        w - margin, y(MAIN_BOTTOM, h)}
                : new int[]{margin, y(MAIN_TOP, h),
                        w - margin - x(CELL_WIDTH, w) - x(CELL_GAP, w), y(MAIN_BOTTOM, h)};
    }
    static int[] topBounds(int w, int h) {
        return new int[]{x(TOP_LEFT, w), y(TOP_TOP, h), x(TOP_RIGHT, w), y(TOP_BOTTOM, h)};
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
        int[] panel = panelBounds(w, h);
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
        int margin = x(MAIN_MARGIN, w);
        int top = y(MAIN_TOP, h);
        int gap = y(CELL_GAP, h);
        int mainHeight = y(MAIN_BOTTOM, h) - top;
        int usable = mainHeight - y(CELL_DOTS_RESERVE, h) - gap * 2;
        int ch = usable / 3;
        int columnWidth = x(CELL_WIDTH, w);
        int cellW = Math.max(1, Math.min(columnWidth,
                Math.round(ch * w / (float) h)));
        int inset = (columnWidth - cellW) / 2;
        int left = (mainOnRight ? margin : w - margin - columnWidth) + inset;
        int cy = top + i * (ch + gap);
        return new int[]{left, cy, left + cellW, cy + ch};
    }
}
