package com.jiusis.mistep;

/**
 * Bottom pill tap recognizer for the gesture spy (v1.0.33).
 *
 * The pill sits in the former gesture-bar strip: its icon centre is
 * inside the bottom system-gesture area, where the host window may
 * never receive the DOWN (touchable region clipped by the gesture
 * inset) or may lose the stream to the native home monitor, while
 * taps above the icons (outside the gesture area) arrive normally.
 * That is the device report "keys sit above the icons" with host
 * coordinates proven aligned. Bottom-edge system gestures cannot be
 * excluded via setSystemGestureExclusionRects (left/right only), so
 * the input-monitor spy — which sees the full stream — recognizes a
 * clean tap in the pill band and forwards it to the host, which
 * dedupes against taps it already handled itself.
 *
 * A tap is: single pointer, DOWN inside the band, UP inside the
 * band, movement within limit, held at most maxHeldMs. Anything
 * else (swipe-up intent, drift, second finger, long hold) is not
 * a tap and must never fire a pill button.
 */
final class PillTapGesture {
    static final int NONE = 0;
    static final int DOWN_IN_BAND = 1;
    static final int TAP = 2;
    static final int CANCELLED = 3;

    private boolean active;
    private int pointer;
    private float downX, downY;
    private long downTime;

    boolean active() { return active; }
    float downX() { return downX; }
    float downY() { return downY; }
    long downTime() { return downTime; }

    void reset() { active = false; }

    /** band = [left, top, right, bottom] screen coords, or null. */
    int down(int pointer, int count, float x, float y, long time, int[] band) {
        reset();
        if (count != 1 || band == null
                || x < band[0] || x > band[2] || y < band[1] || y > band[3])
            return NONE;
        this.pointer = pointer;
        downX = x;
        downY = y;
        downTime = time;
        active = true;
        return DOWN_IN_BAND;
    }

    int move(int pointer, int count, float x, float y, int limitPx) {
        if (!active) return NONE;
        if (pointer != this.pointer || count != 1
                || Math.abs(x - downX) > limitPx
                || Math.abs(y - downY) > limitPx) {
            reset();
            return CANCELLED;
        }
        return NONE;
    }

    int up(int pointer, int count, float x, float y, long time,
           int[] band, int limitPx, long maxHeldMs) {
        if (!active) return NONE;
        boolean tap = pointer == this.pointer && count == 1
                && band != null
                && x >= band[0] && x <= band[2]
                && y >= band[1] - limitPx && y <= band[3] + limitPx
                && Math.abs(x - downX) <= limitPx
                && Math.abs(y - downY) <= limitPx
                && time >= downTime && time - downTime <= maxHeldMs;
        reset();
        return tap ? TAP : CANCELLED;
    }

    int cancel() {
        if (!active) return NONE;
        reset();
        return CANCELLED;
    }
}
