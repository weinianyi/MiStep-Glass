package com.jiusis.mistep;

/**
 * 1000430 floating-ball toolbar policy (pure math, no Android).
 *
 * The ball replaces the 1000429 bottom drawer / corner handle: it
 * lives only inside the workspace root, snaps to the nearest left /
 * right edge, remembers its height as a screen fraction (mirror
 * layouts never move it), half-hides after idle, and expands into a
 * horizontal glass capsule holding only the custom tools. All sizes
 * are dp scaled by density; nothing is written for one phone model.
 */
final class FloatingBallPolicy {
    private FloatingBallPolicy() {}

    static final float BALL_DP = 56f;          // default; adjustable 40..64
    /** Ball size slider (long-press menu + settings): 40..64dp. */
    static final int SIZE_MIN_DP = 40, SIZE_MAX_DP = 64, SIZE_STEP_DP = 2;
    static final int SIZE_SLIDER_MAX = (SIZE_MAX_DP - SIZE_MIN_DP) / SIZE_STEP_DP;
    static int clampSizeDp(int dp) {
        return Math.max(SIZE_MIN_DP, Math.min(SIZE_MAX_DP, dp));
    }
    static int sizeForSlider(int step) {
        int s = Math.max(0, Math.min(SIZE_SLIDER_MAX, step));
        return SIZE_MIN_DP + s * SIZE_STEP_DP;
    }
    static int sliderForSize(int dp) {
        return Math.round((clampSizeDp(dp) - SIZE_MIN_DP) / (float) SIZE_STEP_DP);
    }
    static final float EDGE_MARGIN_DP = 6f;
    static final float DRAG_SLOP_DP = 10f;     // beyond = drag, not tap
    static final float CAPSULE_H_DP = 64f; // one row: 2*pad + row
    static final float CAPSULE_ROW_DP = 52f; // 1000438 multi-row
    static final float CAPSULE_SLOT_DP = 44f;  // 1000436 user: tools closer together
    static final float CAPSULE_PAD_DP = 6f;
    static final float CAPSULE_GAP_DP = 8f;    // ball -> capsule gap
    static final long IDLE_HALF_HIDE_MS = 3000L;
    /** 1000431: half-hide slides out only 32% (was 50%, metric text
     *  centred on the ball was cut by the screen edge). */
    static final float HALF_HIDE_SHIFT_FRACTION = 0.32f;
    static final long METRIC_ROTATE_MS = 3000L;
    static final long LONG_PRESS_MS = 450L;
    /** Drag-to-hide (x) zone: bottom-centre disc while dragging. */
    static final float CLOSE_ZONE_R_DP = 44f;
    static final float CLOSE_ZONE_BOTTOM_DP = 72f;

    // Metric display modes (long-press menu: 显示项选择/固定).
    static final int METRICS_ROTATE = 0;   // memory/net <-> power/temp
    static final int METRICS_MEM_NET = 1;
    static final int METRICS_POWER_TEMP = 2;
    static final int METRICS_MEM_TEMP = 3;
    static final int METRICS_NET_POWER = 4;
    static final int METRICS_MODE_COUNT = 5;

    /** Persisted ball state; yFrac is centre height / screen height. */
    static final class State {
        boolean rightEdge = true;
        float yFrac = 0.62f;
        int alphaPercent = 100;
        int metricsMode = METRICS_ROTATE;
        boolean fixed;
        /** 1000431 capsule (弹出栏) transparency, separate from ball. */
        int capsuleAlphaPercent = 100;
        /** 1000431 settings "show ball" generation counter. */
        int showGen;
        /** 1000432 idle auto edge half-hide (long-press menu). */
        boolean autoHalfHide = true;
        /** 1000441 ball diameter dp (long-press menu + settings). */
        int sizeDp = (int) BALL_DP;
    }

    static State parse(String stored) {
        State state = new State();
        if (stored == null || stored.isEmpty()) return state;
        try {
            String[] parts = stored.split(",");
            if (parts.length >= 1) state.rightEdge = !"0".equals(parts[0].trim());
            if (parts.length >= 2)
                state.yFrac = clampFrac(Float.parseFloat(parts[1].trim()));
            if (parts.length >= 3)
                state.alphaPercent = clampAlpha(
                        Integer.parseInt(parts[2].trim()));
            if (parts.length >= 4) {
                int mode = Integer.parseInt(parts[3].trim());
                state.metricsMode = mode >= 0 && mode < METRICS_MODE_COUNT
                        ? mode : METRICS_ROTATE;
            }
            if (parts.length >= 5) state.fixed = "1".equals(parts[4].trim());
            if (parts.length >= 6) state.capsuleAlphaPercent = clampAlpha(
                    Integer.parseInt(parts[5].trim()));
            if (parts.length >= 7) state.showGen =
                    Integer.parseInt(parts[6].trim());
            if (parts.length >= 8)
                state.autoHalfHide = !"0".equals(parts[7].trim());
            if (parts.length >= 9)
                state.sizeDp = clampSizeDp(Integer.parseInt(parts[8].trim()));
        } catch (Throwable ignored) {
            return new State();
        }
        return state;
    }

    static String serialize(State state) {
        return (state.rightEdge ? "1" : "0") + ","
                + clampFrac(state.yFrac) + ","
                + clampAlpha(state.alphaPercent) + ","
                + state.metricsMode + ","
                + (state.fixed ? "1" : "0") + ","
                + clampAlpha(state.capsuleAlphaPercent) + ","
                + state.showGen + ","
                + (state.autoHalfHide ? "1" : "0") + ","
                + clampSizeDp(state.sizeDp);
    }

    static float clampFrac(float frac) {
        if (Float.isNaN(frac)) return 0.62f;
        return Math.max(0.08f, Math.min(0.92f, frac));
    }

    static int clampAlpha(int percent) {
        return Math.max(40, Math.min(100, percent));
    }

    /** 1000432 transparency slider: 40..100 in 5% steps (13 stops).
     *  Floor stays 40: capsule glass and ball legibility assume it. */
    static final int ALPHA_MIN = 40, ALPHA_MAX = 100, ALPHA_STEP = 5;
    static final int ALPHA_SLIDER_MAX =
            (ALPHA_MAX - ALPHA_MIN) / ALPHA_STEP;
    static int alphaForSlider(int step) {
        int s = Math.max(0, Math.min(ALPHA_SLIDER_MAX, step));
        return ALPHA_MIN + s * ALPHA_STEP;
    }
    static int sliderForAlpha(int percent) {
        return Math.round((clampAlpha(percent) - ALPHA_MIN)
                / (float) ALPHA_STEP);
    }

    /** Idle half-hide only when auto-edge on and not fixed. */
    static boolean shouldHalfHide(State state) {
        return state != null && state.autoHalfHide && !state.fixed;
    }

    private static int dp(float value, float density) {
        float d = density > 0f ? density : 2.75f;
        return Math.max(1, Math.round(value * d));
    }

    static int ballPx(float density) { return ballPx(density, (int) BALL_DP); }
    static int ballPx(float density, int sizeDp) {
        return dp(clampSizeDp(sizeDp), density);
    }

    /**
     * Ball rect at rest on its remembered edge. halfHidden slides it
     * out by half its width so only a half-disc shows; the touch
     * rect (ballTouchRect) stays the full disc so a touch wakes it.
     * imeTop > 0 (keyboard up) lifts the ball above the keyboard.
     */
    static int[] ballRect(int width, int height, float density,
            boolean rightEdge, float yFrac, boolean halfHidden, int imeTop) {
        return ballRect(width, height, density, rightEdge, yFrac,
                halfHidden, imeTop, (int) BALL_DP);
    }
    static int[] ballRect(int width, int height, float density,
            boolean rightEdge, float yFrac, boolean halfHidden, int imeTop,
            int sizeDp) {
        int ball = ballPx(density, sizeDp);
        int margin = dp(EDGE_MARGIN_DP, density);
        int centreY = Math.round(clampFrac(yFrac) * height);
        int top = clampTop(centreY - ball / 2, height, ball, imeTop, density);
        int left = rightEdge ? width - margin - ball : margin;
        if (halfHidden) {
            int shift = Math.round(ball * HALF_HIDE_SHIFT_FRACTION);
            left += rightEdge ? shift : -shift;
        }
        return new int[]{left, top, left + ball, top + ball};
    }

    /** Full-disc touch rect (never half-hidden, keyboard-aware). */
    static int[] ballTouchRect(int width, int height, float density,
            boolean rightEdge, float yFrac, int imeTop) {
        return ballTouchRect(width, height, density, rightEdge, yFrac,
                imeTop, (int) BALL_DP);
    }
    static int[] ballTouchRect(int width, int height, float density,
            boolean rightEdge, float yFrac, int imeTop, int sizeDp) {
        return ballRect(width, height, density, rightEdge, yFrac,
                false, imeTop, sizeDp);
    }

    private static int clampTop(int top, int height, int ball,
            int imeTop, float density) {
        int margin = dp(EDGE_MARGIN_DP, density);
        int maxTop = height - margin - ball;
        if (imeTop > 0) maxTop = Math.min(maxTop, imeTop - margin - ball);
        // Keyboard nearly full-screen: keep the ball reachable at the
        // top instead of pushing it off-screen.
        maxTop = Math.max(margin, maxTop);
        return Math.max(margin, Math.min(top, maxTop));
    }

    /** Nearest edge for a dragged ball centre x. */
    static boolean snapRight(float centreX, int width) {
        return centreX >= width / 2f;
    }

    /** Dragged centre clamped inside the screen (ball fully visible). */
    static float[] clampCentre(float centreX, float centreY,
            int width, int height, float density) {
        return clampCentre(centreX, centreY, width, height, density,
                (int) BALL_DP);
    }
    static float[] clampCentre(float centreX, float centreY,
            int width, int height, float density, int sizeDp) {
        int half = ballPx(density, sizeDp) / 2;
        return new float[]{
                Math.max(half, Math.min(width - half, centreX)),
                Math.max(half, Math.min(height - half, centreY))};
    }

    /** Columns that fit a capsule width (1000438 multi-row). */
    static int capsuleColumns(int capsuleWidthPx, float density) {
        int slot = dp(CAPSULE_SLOT_DP, density);
        int pad = dp(CAPSULE_PAD_DP, density);
        return Math.max(1, (capsuleWidthPx - pad * 2) / Math.max(1, slot));
    }

    static int capsuleRows(int toolCount, int columns) {
        return Math.max(1, (Math.max(1, toolCount)
                + Math.max(1, columns) - 1) / Math.max(1, columns));
    }

    static int capsuleHeightPx(int rows, float density) {
        return dp(CAPSULE_PAD_DP, density) * 2
                + Math.max(1, rows) * dp(CAPSULE_ROW_DP, density);
    }

    /** 1000443: capsule touch height MUST follow the row count.
     *  The overlay touch rect and the pill layout both derive from
     *  capsuleRect/capsuleHeightPx, so a two-row capsule is exactly
     *  two rows tall for touch as well as for drawing. */
    static int capsuleTouchHeightPx(int toolCount, int capsuleWidthPx,
            float density) {
        int rows = capsuleRows(toolCount,
                capsuleColumns(capsuleWidthPx, density));
        return capsuleHeightPx(rows, density);
    }

    /** 1000443 root-cause fix (two-row capsule: lower row tapped
     *  the upper tool): hit-test is 2D row-major. x/y are offsets
     *  inside the capsule rect; returns the tool index or -1.
     *  The old pill hit test compared only X for horizontal bars,
     *  so any lower-row tap matched the same-column upper button. */
    static int capsuleHitIndex(int toolCount, int capsuleWidthPx,
            float density, float x, float y) {
        int pad = dp(CAPSULE_PAD_DP, density);
        int slot = dp(CAPSULE_SLOT_DP, density);
        int row = dp(CAPSULE_ROW_DP, density);
        int cols = capsuleColumns(capsuleWidthPx, density);
        if (x < pad || y < pad) return -1;
        int col = (int) ((x - pad) / slot);
        int r = (int) ((y - pad) / row);
        if (col < 0 || col >= cols || r < 0) return -1;
        int index = r * cols + col;
        return index < Math.max(0, toolCount) ? index : -1;
    }

    /**
     * Expanded capsule: glass panel anchored inward from the ball,
     * vertically centred on it, clamped on-screen and above the
     * keyboard. 1000438 user: tools wrap into multiple rows, no
     * scrolling -- width caps at the screen (ball + margins kept),
     * height grows by rows so every tool is visible at once.
     */
    static int[] capsuleRect(int width, int height, float density,
            boolean rightEdge, float yFrac, int toolCount, int imeTop) {
        return capsuleRect(width, height, density, rightEdge, yFrac,
                toolCount, imeTop, (int) BALL_DP);
    }
    static int[] capsuleRect(int width, int height, float density,
            boolean rightEdge, float yFrac, int toolCount, int imeTop,
            int sizeDp) {
        int ball = ballPx(density, sizeDp);
        int margin = dp(EDGE_MARGIN_DP, density);
        int gap = dp(CAPSULE_GAP_DP, density);
        int want = dp(CAPSULE_PAD_DP, density) * 2
                + Math.max(1, toolCount) * dp(CAPSULE_SLOT_DP, density);
        int maxW = Math.max(ball, width - margin * 2 - ball - gap);
        int columns = capsuleColumns(maxW, density);
        int rows = capsuleRows(toolCount, columns);
        int capsuleH = capsuleHeightPx(rows, density);
        int capsuleW = Math.min(want,
                dp(CAPSULE_PAD_DP, density) * 2
                        + columns * dp(CAPSULE_SLOT_DP, density));
        int left = rightEdge
                ? width - margin - ball - gap - capsuleW
                : margin + ball + gap;
        left = Math.max(margin, Math.min(left, width - margin - capsuleW));
        int centreY = Math.round(clampFrac(yFrac) * height);
        int top = clampTop(centreY - capsuleH / 2, height, capsuleH,
                imeTop, density);
        return new int[]{left, top, left + capsuleW, top + capsuleH};
    }

    /** Bottom-centre x zone shown while dragging the ball. */
    static int[] closeZoneRect(int width, int height, float density) {
        int r = dp(CLOSE_ZONE_R_DP, density);
        int cy = height - dp(CLOSE_ZONE_BOTTOM_DP, density);
        return new int[]{width / 2 - r, cy - r, width / 2 + r, cy + r};
    }

    static boolean inCloseZone(float x, float y, int width, int height,
            float density) {
        int[] zone = closeZoneRect(width, height, density);
        float cx = (zone[0] + zone[2]) / 2f;
        float cy = (zone[1] + zone[3]) / 2f;
        float r = (zone[2] - zone[0]) / 2f;
        float dx = x - cx, dy = y - cy;
        return dx * dx + dy * dy <= r * r;
    }

    static boolean contains(int[] rect, float x, float y) {
        return rect != null && x >= rect[0] && x <= rect[2]
                && y >= rect[1] && y <= rect[3];
    }

    /**
     * Two metric ids shown on the ball for a mode + rotation tick.
     * Rotate alternates (memory, network) and (power, temperature)
     * every METRIC_ROTATE_MS; fixed modes never rotate.
     */
    static String[] metricPair(int mode, long tick) {
        switch (mode) {
            case METRICS_MEM_NET: return new String[]{"memory", "network"};
            case METRICS_POWER_TEMP: return new String[]{"power", "temperature"};
            case METRICS_MEM_TEMP: return new String[]{"memory", "temperature"};
            case METRICS_NET_POWER: return new String[]{"network", "power"};
            default:
                return (tick & 1L) == 0L
                        ? new String[]{"memory", "network"}
                        : new String[]{"power", "temperature"};
        }
    }

    /** 1000437: editor menu + capsule popups centre-aligned:
     *  both share the screen centre while editing. */
    static int centeredLeft(int screenW, int width) {
        return Math.max(0, (screenW - width) / 2);
    }

    /** 1000431 editor menu follows capsule: default above it, below
     *  when above lacks room, always clamped on-screen. Returns top. */
    static int editorMenuTop(int capsuleTop, int capsuleBottom,
            int menuH, int screenH, float density) {
        int gap = dp(10f, density);
        int margin = dp(8f, density);
        int above = capsuleTop - gap - menuH;
        if (above >= margin) return above;
        int below = capsuleBottom + gap;
        if (below + menuH <= screenH - margin) return below;
        return Math.max(margin, Math.min(above, screenH - margin - menuH));
    }

    static String metricsModeLabel(int mode) {
        switch (mode) {
            case METRICS_MEM_NET: return "固定：内存+网速";
            case METRICS_POWER_TEMP: return "固定：功耗+温度";
            case METRICS_MEM_TEMP: return "固定：内存+温度";
            case METRICS_NET_POWER: return "固定：网速+功耗";
            default: return "轮显：内存/网速/功耗/温度";
        }
    }
}
