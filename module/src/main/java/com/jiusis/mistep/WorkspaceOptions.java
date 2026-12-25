package com.jiusis.mistep;

/** Immutable user choices. Invalid stored values retain the existing workspace behavior. */
final class WorkspaceOptions {
    static final int GROW_IN_PLACE = 0, FIXED_MAIN = 1;
    static final int STATUS_BAR_INWARD = 0, BOTTOM_CENTER_OUTWARD = 1;
    static final int CONTROL_CENTER = 0, WIFI = 1, MOBILE_DATA = 2, BLUETOOTH = 3,
            VPN = 4, DEVICE_NAME = 5, PAYMENT = 6, SCANNER = 7, TRANSIT = 8,
            VOLUME = 9, BRIGHTNESS = 10, EXIT = 11, SYSTEM_SETTINGS = 12,
            CLIPBOARD = 13, PREVIOUS_APP = 14, NEXT_APP = 15, TORCH = 16,
            SCREENSHOT = 17, SCREEN_RECORD = 18;
    static final int[] CONTROL_IDS = {CONTROL_CENTER, WIFI, MOBILE_DATA, BLUETOOTH, VPN,
            DEVICE_NAME, PAYMENT, SCANNER, TRANSIT, VOLUME, BRIGHTNESS};
    static final int[] HEADER_IDS = {EXIT, SYSTEM_SETTINGS, CLIPBOARD, PREVIOUS_APP,
            NEXT_APP, TORCH, SCREENSHOT, SCREEN_RECORD};
    private static final int KNOWN_BUTTONS = (1 << 19) - 1;
    static final WorkspaceOptions DEFAULT = new WorkspaceOptions(0, GROW_IN_PLACE, STATUS_BAR_INWARD);
    final int hiddenButtons, swapMode, entryGesture;
    final boolean keepOnLock, scrollSideTasks, lockHighRefresh;
    // v1.0.41 bar customization + IME scaling switch. Strings are the
    // BarCustomPolicy stored forms; empty means defaults.
    final boolean imeNoScale;
    // 1000427: bottom bar docks hidden on the side, top panel
    // widens, windows eat the old pill row. Default ON (new layout
    // is the shipped default); off restores the 1000426 layout.
    final boolean sideDock;
    // 1000430: floating-ball state (edge/height/alpha/metrics/fixed),
    // FloatingBallPolicy stored form; empty means defaults.
    final String ballState;
    // 1000437: per-window corner radii, design units; -1 =
    // default (1000438 user-set top 70 / main 70 / side 58).
    final int topRadius, mainRadius, cellRadius;
    // 1000442: screen-corner anti-clip switch (default on).
    final boolean antiClip;
    // 1000451: hide every window border/stroke (default off =
    // borders as before). Corner radii/anti-clip are unaffected.
    final boolean hideBorders;
    // 1000458 anti burn-in pixel shift (default on, user).
    final boolean antiBurn;
    final int centerStyle;
    final String bottomOrder, centerText, centerMetrics, topWidgets,
            topWidgetsSide;
    // 1000476: left (music) page widget grid, same stored form;
    // empty seeds the default music widget, "v2;" stays empty.
    final String topWidgetsMusic;

    WorkspaceOptions(int hiddenButtons, int swapMode) {
        this(hiddenButtons, swapMode, STATUS_BAR_INWARD);
    }

    WorkspaceOptions(int hiddenButtons, int swapMode, int entryGesture) {
        this(hiddenButtons, swapMode, entryGesture, false);
    }

    WorkspaceOptions(int hiddenButtons, int swapMode, int entryGesture, boolean keepOnLock) {
        this(hiddenButtons, swapMode, entryGesture, keepOnLock, false);
    }

    WorkspaceOptions(int hiddenButtons, int swapMode, int entryGesture, boolean keepOnLock,
            boolean scrollSideTasks) {
        this(hiddenButtons, swapMode, entryGesture, keepOnLock, scrollSideTasks, true);
    }

    WorkspaceOptions(int hiddenButtons, int swapMode, int entryGesture, boolean keepOnLock,
            boolean scrollSideTasks, boolean lockHighRefresh) {
        this(hiddenButtons, swapMode, entryGesture, keepOnLock, scrollSideTasks,
                lockHighRefresh, false, BarCustomPolicy.CENTER_BRAND, "", "Mi Step",
                BarCustomPolicy.DEFAULT_METRICS, "");
    }

    WorkspaceOptions(int hiddenButtons, int swapMode, int entryGesture, boolean keepOnLock,
            boolean scrollSideTasks, boolean lockHighRefresh, boolean imeNoScale,
            int centerStyle, String bottomOrder, String centerText,
            String centerMetrics, String topWidgets) {
        this(hiddenButtons, swapMode, entryGesture, keepOnLock, scrollSideTasks,
                lockHighRefresh, imeNoScale, centerStyle, bottomOrder,
                centerText, centerMetrics, topWidgets, "");
    }

    WorkspaceOptions(int hiddenButtons, int swapMode, int entryGesture,
            boolean keepOnLock, boolean scrollSideTasks,
            boolean lockHighRefresh, boolean imeNoScale,
            int centerStyle, String bottomOrder, String centerText,
            String centerMetrics, String topWidgets, String topWidgetsSide) {
        this(hiddenButtons, swapMode, entryGesture, keepOnLock,
                scrollSideTasks, lockHighRefresh, imeNoScale, centerStyle,
                bottomOrder, centerText, centerMetrics, topWidgets,
                topWidgetsSide, true);
    }

    WorkspaceOptions(int hiddenButtons, int swapMode, int entryGesture,
            boolean keepOnLock, boolean scrollSideTasks,
            boolean lockHighRefresh, boolean imeNoScale,
            int centerStyle, String bottomOrder, String centerText,
            String centerMetrics, String topWidgets, String topWidgetsSide,
            boolean sideDock) {
        this(hiddenButtons, swapMode, entryGesture, keepOnLock,
                scrollSideTasks, lockHighRefresh, imeNoScale,
                centerStyle, bottomOrder, centerText, centerMetrics,
                topWidgets, topWidgetsSide, sideDock, "");
    }

    WorkspaceOptions(int hiddenButtons, int swapMode, int entryGesture,
            boolean keepOnLock, boolean scrollSideTasks,
            boolean lockHighRefresh, boolean imeNoScale,
            int centerStyle, String bottomOrder, String centerText,
            String centerMetrics, String topWidgets, String topWidgetsSide,
            boolean sideDock, String ballState) {
        this(hiddenButtons, swapMode, entryGesture, keepOnLock,
                scrollSideTasks, lockHighRefresh, imeNoScale,
                centerStyle, bottomOrder, centerText, centerMetrics,
                topWidgets, topWidgetsSide, sideDock,
                ballState, -1, -1, -1, true);
    }

    WorkspaceOptions(int hiddenButtons, int swapMode, int entryGesture,
            boolean keepOnLock, boolean scrollSideTasks,
            boolean lockHighRefresh, boolean imeNoScale,
            int centerStyle, String bottomOrder, String centerText,
            String centerMetrics, String topWidgets, String topWidgetsSide,
            boolean sideDock, String ballState,
            int topRadius, int mainRadius, int cellRadius) {
        this(hiddenButtons, swapMode, entryGesture, keepOnLock,
                scrollSideTasks, lockHighRefresh, imeNoScale,
                centerStyle, bottomOrder, centerText, centerMetrics,
                topWidgets, topWidgetsSide, sideDock,
                ballState, topRadius, mainRadius, cellRadius, true);
    }

    WorkspaceOptions(int hiddenButtons, int swapMode, int entryGesture,
            boolean keepOnLock, boolean scrollSideTasks,
            boolean lockHighRefresh, boolean imeNoScale,
            int centerStyle, String bottomOrder, String centerText,
            String centerMetrics, String topWidgets, String topWidgetsSide,
            boolean sideDock, String ballState,
            int topRadius, int mainRadius, int cellRadius, boolean antiClip) {
        this(hiddenButtons, swapMode, entryGesture, keepOnLock,
                scrollSideTasks, lockHighRefresh, imeNoScale,
                centerStyle, bottomOrder, centerText, centerMetrics,
                topWidgets, topWidgetsSide, sideDock,
                ballState, topRadius, mainRadius, cellRadius, antiClip,
                false);
    }

    WorkspaceOptions(int hiddenButtons, int swapMode, int entryGesture,
            boolean keepOnLock, boolean scrollSideTasks,
            boolean lockHighRefresh, boolean imeNoScale,
            int centerStyle, String bottomOrder, String centerText,
            String centerMetrics, String topWidgets, String topWidgetsSide,
            boolean sideDock, String ballState,
            int topRadius, int mainRadius, int cellRadius, boolean antiClip,
            boolean hideBorders) {
        this(hiddenButtons, swapMode, entryGesture, keepOnLock,
                scrollSideTasks, lockHighRefresh, imeNoScale,
                centerStyle, bottomOrder, centerText, centerMetrics,
                topWidgets, topWidgetsSide, sideDock,
                ballState, topRadius, mainRadius, cellRadius, antiClip,
                hideBorders, true, "");
    }

    WorkspaceOptions(int hiddenButtons, int swapMode, int entryGesture,
            boolean keepOnLock, boolean scrollSideTasks,
            boolean lockHighRefresh, boolean imeNoScale,
            int centerStyle, String bottomOrder, String centerText,
            String centerMetrics, String topWidgets, String topWidgetsSide,
            boolean sideDock, String ballState,
            int topRadius, int mainRadius, int cellRadius, boolean antiClip,
            boolean hideBorders, boolean antiBurn, String topWidgetsMusic) {
        this.hiddenButtons = hiddenButtons & KNOWN_BUTTONS;
        this.swapMode = swapMode == FIXED_MAIN ? FIXED_MAIN : GROW_IN_PLACE;
        this.entryGesture = entryGesture == BOTTOM_CENTER_OUTWARD
                ? BOTTOM_CENTER_OUTWARD : STATUS_BAR_INWARD;
        this.keepOnLock = keepOnLock;
        // v1.0.40 prototype: side column paging (max 3 pages x 3 cells,
        // two-finger swipe) reuses the side-row chain; always on, stored
        // value ignored. Single-finger side scrolling stays disabled.
        this.scrollSideTasks = true;
        this.lockHighRefresh = lockHighRefresh;
        this.imeNoScale = imeNoScale;
        this.centerStyle = BarCustomPolicy.clampCenterStyle(centerStyle);
        this.bottomOrder = bottomOrder == null ? "" : bottomOrder;
        this.centerText = BarCustomPolicy.cleanCenterText(centerText);
        this.centerMetrics = centerMetrics == null || centerMetrics.isEmpty()
                ? BarCustomPolicy.DEFAULT_METRICS : centerMetrics;
        this.topWidgets = topWidgets == null ? "" : topWidgets;
        this.topWidgetsSide = topWidgetsSide == null ? "" : topWidgetsSide;
        this.topWidgetsMusic = topWidgetsMusic == null ? "" : topWidgetsMusic;
        this.sideDock = sideDock;
        this.ballState = ballState == null ? "" : ballState;
        this.topRadius = RenderGeometry.clampUserRadius(
                topRadius, RenderGeometry.TOP_RADIUS_MAX);
        this.mainRadius = RenderGeometry.clampUserRadius(
                mainRadius, RenderGeometry.MAIN_RADIUS_MAX);
        this.cellRadius = RenderGeometry.clampUserRadius(
                cellRadius, RenderGeometry.CELL_RADIUS_MAX);
        this.antiClip = antiClip;
        this.hideBorders = hideBorders;
        this.antiBurn = antiBurn;
    }

    private WorkspaceOptions copy(boolean imeNoScale, int centerStyle, String bottomOrder,
            String centerText, String centerMetrics, String topWidgets) {
        return copy(imeNoScale, centerStyle, bottomOrder, centerText,
                centerMetrics, topWidgets, topWidgetsSide);
    }

    private WorkspaceOptions copy(boolean imeNoScale, int centerStyle,
            String bottomOrder, String centerText, String centerMetrics,
            String topWidgets, String topWidgetsSide) {
        return new WorkspaceOptions(hiddenButtons, swapMode, entryGesture,
                keepOnLock, scrollSideTasks, lockHighRefresh, imeNoScale,
                centerStyle, bottomOrder, centerText, centerMetrics,
                topWidgets, topWidgetsSide, sideDock, ballState, topRadius, mainRadius, cellRadius, antiClip, hideBorders, antiBurn, topWidgetsMusic);
    }

    WorkspaceOptions withSideDock(boolean enabled) {
        return new WorkspaceOptions(hiddenButtons, swapMode, entryGesture,
                keepOnLock, scrollSideTasks, lockHighRefresh, imeNoScale,
                centerStyle, bottomOrder, centerText, centerMetrics,
                topWidgets, topWidgetsSide, enabled, ballState, topRadius, mainRadius, cellRadius, antiClip, hideBorders, antiBurn, topWidgetsMusic);
    }

    WorkspaceOptions withBallState(String state) {
        return new WorkspaceOptions(hiddenButtons, swapMode, entryGesture,
                keepOnLock, scrollSideTasks, lockHighRefresh, imeNoScale,
                centerStyle, bottomOrder, centerText, centerMetrics,
                topWidgets, topWidgetsSide, sideDock, state, topRadius, mainRadius, cellRadius, antiClip, hideBorders, antiBurn, topWidgetsMusic);
    }

    WorkspaceOptions withCornerRadii(int top, int main, int cell) {
        return new WorkspaceOptions(hiddenButtons, swapMode, entryGesture,
                keepOnLock, scrollSideTasks, lockHighRefresh, imeNoScale,
                centerStyle, bottomOrder, centerText, centerMetrics,
                topWidgets, topWidgetsSide, sideDock, ballState,
                top, main, cell, antiClip, hideBorders, antiBurn, topWidgetsMusic);
    }

    WorkspaceOptions withAntiClip(boolean enabled) {
        return new WorkspaceOptions(hiddenButtons, swapMode, entryGesture,
                keepOnLock, scrollSideTasks, lockHighRefresh, imeNoScale,
                centerStyle, bottomOrder, centerText, centerMetrics,
                topWidgets, topWidgetsSide, sideDock, ballState,
                topRadius, mainRadius, cellRadius, enabled, hideBorders, antiBurn, topWidgetsMusic);
    }

    WorkspaceOptions withHideBorders(boolean enabled) {
        return new WorkspaceOptions(hiddenButtons, swapMode, entryGesture,
                keepOnLock, scrollSideTasks, lockHighRefresh, imeNoScale,
                centerStyle, bottomOrder, centerText, centerMetrics,
                topWidgets, topWidgetsSide, sideDock, ballState,
                topRadius, mainRadius, cellRadius, antiClip, enabled, antiBurn, topWidgetsMusic);
    }
    WorkspaceOptions withAntiBurn(boolean enabled) {
        return new WorkspaceOptions(hiddenButtons, swapMode, entryGesture,
                keepOnLock, scrollSideTasks, lockHighRefresh, imeNoScale,
                centerStyle, bottomOrder, centerText, centerMetrics,
                topWidgets, topWidgetsSide, sideDock, ballState,
                topRadius, mainRadius, cellRadius, antiClip, hideBorders, enabled, topWidgetsMusic);
    }
    WorkspaceOptions withImeNoScale(boolean enabled) {
        return copy(enabled, centerStyle, bottomOrder, centerText, centerMetrics, topWidgets, topWidgetsSide);
    }
    WorkspaceOptions withCenterStyle(int style) {
        return copy(imeNoScale, style, bottomOrder, centerText, centerMetrics, topWidgets, topWidgetsSide);
    }
    WorkspaceOptions withBottomOrder(String order) {
        return copy(imeNoScale, centerStyle, order, centerText, centerMetrics, topWidgets, topWidgetsSide);
    }
    WorkspaceOptions withCenterText(String text) {
        return copy(imeNoScale, centerStyle, bottomOrder, text, centerMetrics, topWidgets);
    }
    WorkspaceOptions withCenterMetrics(String metrics) {
        return copy(imeNoScale, centerStyle, bottomOrder, centerText, metrics, topWidgets);
    }
    WorkspaceOptions withTopWidgets(String widgets) {
        return copy(imeNoScale, centerStyle, bottomOrder, centerText, centerMetrics, widgets);
    }
    WorkspaceOptions withTopWidgetsSide(String widgets) {
        return copy(imeNoScale, centerStyle, bottomOrder, centerText,
                centerMetrics, topWidgets, widgets);
    }
    WorkspaceOptions withTopWidgetsMusic(String widgets) {
        return new WorkspaceOptions(hiddenButtons, swapMode, entryGesture,
                keepOnLock, scrollSideTasks, lockHighRefresh, imeNoScale,
                centerStyle, bottomOrder, centerText, centerMetrics,
                topWidgets, topWidgetsSide, sideDock, ballState, topRadius, mainRadius, cellRadius, antiClip, hideBorders, antiBurn, widgets);
    }
    WorkspaceOptions withMusicReset() {
        return withTopWidgetsMusic("");
    }
    /** v1.0.50: restore-default is split per bar. Top reset only
     *  touches the main top grid; side reset only the left-swipe
     *  page; bottom reset only bottom order + centre three. */
    WorkspaceOptions withTopReset() {
        return copy(imeNoScale, centerStyle, bottomOrder, centerText,
                centerMetrics, "");
    }
    WorkspaceOptions withSideReset() {
        return copy(imeNoScale, centerStyle, bottomOrder, centerText,
                centerMetrics, topWidgets, "");
    }
    WorkspaceOptions withBottomReset() {
        // Reset also clears hidden legacy buttons: a hidden tool
        // stayed invisible even in the restored default bar and
        // could not be re-added from the library (v1.0.57).
        return new WorkspaceOptions(0, swapMode, entryGesture,
                keepOnLock, scrollSideTasks, lockHighRefresh, imeNoScale,
                BarCustomPolicy.CENTER_BRAND, "", "Mi Step",
                BarCustomPolicy.DEFAULT_METRICS, topWidgets, topWidgetsSide, sideDock, ballState, topRadius, mainRadius, cellRadius, antiClip, hideBorders, antiBurn, topWidgetsMusic);
    }
    /** Restore both bars (bottom order, centre, top grids). */
    WorkspaceOptions withBarsReset() {
        return copy(imeNoScale, BarCustomPolicy.CENTER_BRAND, "", "Mi Step",
                BarCustomPolicy.DEFAULT_METRICS, "", "").withMusicReset();
    }

    boolean visible(int button) {
        if (button < 0 || button > SCREEN_RECORD) throw new IllegalArgumentException("Unknown button");
        return (hiddenButtons & (1 << button)) == 0;
    }

    WorkspaceOptions withVisible(int button, boolean visible) {
        visible(button);
        return new WorkspaceOptions(visible ? hiddenButtons & ~(1 << button)
                : hiddenButtons | (1 << button), swapMode, entryGesture, keepOnLock,
                scrollSideTasks, lockHighRefresh, imeNoScale, centerStyle, bottomOrder,
                centerText, centerMetrics, topWidgets, topWidgetsSide, sideDock, ballState, topRadius, mainRadius, cellRadius, antiClip, hideBorders, antiBurn, topWidgetsMusic);
    }

    WorkspaceOptions withSwapMode(int mode) {
        return new WorkspaceOptions(hiddenButtons, mode, entryGesture, keepOnLock, scrollSideTasks, lockHighRefresh, imeNoScale, centerStyle, bottomOrder, centerText, centerMetrics, topWidgets, topWidgetsSide, sideDock, ballState, topRadius, mainRadius, cellRadius, antiClip, hideBorders, antiBurn, topWidgetsMusic);
    }
    WorkspaceOptions withEntryGesture(int mode) {
        return new WorkspaceOptions(hiddenButtons, swapMode, mode, keepOnLock, scrollSideTasks, lockHighRefresh, imeNoScale, centerStyle, bottomOrder, centerText, centerMetrics, topWidgets, topWidgetsSide, sideDock, ballState, topRadius, mainRadius, cellRadius, antiClip, hideBorders, antiBurn, topWidgetsMusic);
    }
    WorkspaceOptions withKeepOnLock(boolean keep) {
        return new WorkspaceOptions(hiddenButtons, swapMode, entryGesture, keep, scrollSideTasks, lockHighRefresh, imeNoScale, centerStyle, bottomOrder, centerText, centerMetrics, topWidgets, topWidgetsSide, sideDock, ballState, topRadius, mainRadius, cellRadius, antiClip, hideBorders, antiBurn, topWidgetsMusic);
    }
    WorkspaceOptions withScrollSideTasks(boolean enabled) {
        return new WorkspaceOptions(hiddenButtons, swapMode, entryGesture, keepOnLock, enabled, lockHighRefresh, imeNoScale, centerStyle, bottomOrder, centerText, centerMetrics, topWidgets, topWidgetsSide, sideDock, ballState, topRadius, mainRadius, cellRadius, antiClip, hideBorders, antiBurn, topWidgetsMusic);
    }

    WorkspaceOptions withLockHighRefresh(boolean enabled) {
        return new WorkspaceOptions(hiddenButtons, swapMode, entryGesture, keepOnLock,
                scrollSideTasks, enabled, imeNoScale, centerStyle, bottomOrder,
                centerText, centerMetrics, topWidgets, topWidgetsSide, sideDock, ballState, topRadius, mainRadius, cellRadius, antiClip, hideBorders, antiBurn, topWidgetsMusic);
    }

    boolean mainOnRightAfterSwap(boolean currentRight) {
        return swapMode == FIXED_MAIN ? currentRight : !currentRight;
    }

    static String modeLabel(int mode) { return mode == FIXED_MAIN ? "固定主区域" : "原地放大"; }

    static String label(int button) {
        switch (button) {
            case CONTROL_CENTER: return "显示控制中心";
            case WIFI: return "Wi-Fi";
            case MOBILE_DATA: return "移动数据";
            case BLUETOOTH: return "蓝牙";
            case VPN: return "VPN";
            case DEVICE_NAME: return "机型信息";
            case PAYMENT: return "付款码";
            case SCANNER: return "扫一扫";
            case TRANSIT: return "乘车码";
            case VOLUME: return "音量";
            case BRIGHTNESS: return "亮度";
            case EXIT: return "退出";
            case SYSTEM_SETTINGS: return "系统设置";
            case CLIPBOARD: return "剪贴板";
            case PREVIOUS_APP: return "上一个快捷应用";
            case NEXT_APP: return "下一个快捷应用";
            case TORCH: return "手电筒";
            case SCREENSHOT: return "截图";
            case SCREEN_RECORD: return "录屏";
            default: throw new IllegalArgumentException("Unknown button");
        }
    }
}

