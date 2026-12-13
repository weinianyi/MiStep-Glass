package com.jiusis.mistep;

/**
 * Workspace bottom swipe-up recognizer (physical coordinates), v1.0.20:
 * quick swipe-up + release returns the main window to the desktop and
 * stays in the workspace; swipe-up then hold (~350ms, roughly still)
 * opens native recents. Desktop main behaves the same.
 *
 * The system home gesture monitor is owned by the launcher; while an app
 * occupies the main window it no longer pilfers the swipe, so Mi Step's
 * own gesture spy recognizes it from raw physical coordinates regardless
 * of the foreground task. Down must start in the main window's bottom
 * gesture strip (the scaled white-bar zone), so app scrolling that
 * starts above the strip never arms.
 */
final class BottomExitSwipe {
    static final int NONE = 0;
    static final int ARMED = 1;   // threshold crossed: start hold timer
    // v1.0.22: pilfer at clear upward INTENT (~8dp), not at the 40dp arm
    // threshold. The native bottom monitor cancels/pilfers after ~5dp
    // (entry-gesture evidence), so waiting for 40dp meant the system
    // home gesture always won: quick swipe exited the workspace and
    // hold never armed on device.
    static final int INTENT = 2;
    static final long HOLD_MS = 350L;

    private boolean candidate;
    private boolean armed;
    private boolean intentSent;
    private boolean holdFired;
    private int pointer;
    private float x, y;
    private float armX, armY;
    private float lastX, lastY;
    private float anchorX, anchorY;
    private long time;
    private long armTime;
    private long lastMoveTime;
    private long lastSignificantTime;
    private long lastEventTime = -1;
    private float lastEventX, lastEventY;

    /** Zone: physical main-window bottom strip (x within main bounds). */
    void down(int pointer, int count, float x, float y, long time,
            int zoneLeft, int zoneTop, int zoneRight) {
        reset();
        if (count != 1 || zoneTop < 0 || y < zoneTop
                || x < zoneLeft || x > zoneRight) return;
        this.pointer = pointer;
        this.x = this.lastX = this.anchorX = x;
        this.y = this.lastY = this.anchorY = y;
        this.time = this.lastMoveTime = this.lastSignificantTime = time;
        lastEventTime = -1;
        candidate = true;
    }

    /** Returns ARMED once when the upward threshold is crossed. */
    int move(int pointer, int count, float x, float y, long time,
            int intentThresholdPx, int upThresholdPx, int maxDriftPx) {
        if (!candidate) return NONE;
        // HotZoneGesture feeds each MOVE twice (pre-binder retain +
        // onBottomExitMotion); exact duplicates must not refresh the
        // stillness clock or re-run thresholds.
        if (time == lastEventTime && x == lastEventX && y == lastEventY)
            return NONE;
        lastEventTime = time; lastEventX = x; lastEventY = y;
        if (pointer != this.pointer || count != 1 || time < this.time
                || Math.abs(x - this.x) > maxDriftPx) {
            reset();
            return NONE;
        }
        lastX = x; lastY = y; lastMoveTime = time;
        // Stillness anchor: only movement beyond jitter slop counts as
        // significant. Touch panels report continuous jitter MOVEs while
        // holding, so "no MOVE for 120ms" (old rule) never became true
        // and hold deferred until release turned it into quick-home.
        if (Math.abs(x - anchorX) > maxDriftPx / 3
                || Math.abs(y - anchorY) > maxDriftPx / 3) {
            anchorX = x; anchorY = y; lastSignificantTime = time;
        }
        if (armed) return NONE;
        // Slow drags that never cross promptly are app scrolls, not home.
        // But once INTENT pilfered the stream, resetting kills a slow
        // swipe-hold mid-gesture (stream already stolen from the app);
        // give pilfered candidates a longer window to arm.
        if (time - this.time > (intentSent ? 2000 : 700)) {
            reset();
            return NONE;
        }
        if (this.y - y < upThresholdPx) {
            if (!intentSent && this.y - y >= intentThresholdPx
                    && Math.abs(x - this.x) <= (this.y - y)) {
                intentSent = true;
                return INTENT;
            }
            return NONE;
        }
        armed = true;
        armX = anchorX = x; armY = anchorY = y;
        armTime = lastSignificantTime = time;
        return ARMED;
    }

    /**
     * Hold check at/after HOLD_MS from arming: finger still down and
     * roughly still (within slop of the arm point, or no significant
     * movement in the last 120ms). Returns true once.
     */
    boolean holdReady(long now, int slopPx) {
        if (!candidate || !armed || holdFired) return false;
        if (now - armTime < HOLD_MS) return false;
        // Still = no significant movement (beyond jitter anchor) for
        // 150ms. Finger creep re-anchors instead of deferring forever:
        // creep pauses, then hold fires 150ms after the last creep.
        if (now - lastSignificantTime < 150) return false;
        holdFired = true;
        return true;
    }

    boolean holdFired() { return holdFired; }

    /** Release: quick swipe (armed, hold not fired) means home. */
    boolean releaseHome() {
        boolean home = candidate && armed && !holdFired;
        reset();
        return home;
    }

    boolean active() { return candidate; }
    boolean armed() { return candidate && armed; }
    void reset() { candidate = false; armed = false; holdFired = false; intentSent = false; }
}
