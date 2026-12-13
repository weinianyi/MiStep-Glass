package com.jiusis.mistep;

/**
 * Long-press recognizer for the close badge (v1.0.21): pressing and
 * holding an occupied side cell or the top window for ~450ms pops a
 * small close (✕) badge; tapping it truly removes the task.
 *
 * Pure state machine in physical coordinates so it is unit-testable.
 * A quick tap never fires (tap-to-swap / top app taps keep working),
 * drifting past touch slop cancels (scroll / outward dismiss swipe /
 * two-finger top swipe keep their own gestures), and a second pointer
 * cancels. The host owns the timer and calls {@link #ready(long)}.
 */
final class CloseBadgeGesture {
    static final long LONG_PRESS_MS = 450L;
    /** Badge auto-dismisses after this long without a tap. */
    static final long BADGE_TIMEOUT_MS = 3500L;

    private boolean candidate;
    private boolean fired;
    private int pointer;
    private float x, y;
    private long downTime;

    void down(int pointer, int count, float x, float y, long time) {
        reset();
        if (count != 1) return;
        this.pointer = pointer;
        this.x = x;
        this.y = y;
        this.downTime = time;
        candidate = true;
    }

    /** Returns false once the press can no longer become a long press. */
    boolean move(int pointer, int count, float x, float y, int slopPx) {
        if (!candidate) return false;
        if (pointer != this.pointer || count != 1
                || Math.abs(x - this.x) > slopPx || Math.abs(y - this.y) > slopPx) {
            reset();
            return false;
        }
        return true;
    }

    /** True exactly once when the hold reaches LONG_PRESS_MS still down. */
    boolean ready(long now) {
        if (!candidate || fired || now - downTime < LONG_PRESS_MS) return false;
        fired = true;
        return true;
    }

    boolean active() { return candidate; }
    float downX() { return x; }
    float downY() { return y; }
    boolean fired() { return candidate && fired; }
    void reset() { candidate = false; fired = false; }
}
