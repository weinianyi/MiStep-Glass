package com.jiusis.mistep;

/**
 * Workspace bottom swipe-up recognizer (physical coordinates), v1.0.20:
 * quick swipe-up + release returns the main window to the desktop and
 * stays in the workspace; swipe-up then hold (~350ms, roughly still)
 * opens native recents. Desktop main behaves the same.
 *
 * Two regions (2026-12-18): the physical-bottom SYSTEM strip is left
 * to the system untouched; the white-bar MAIN strip and the pill are
 * recognized here from raw physical coordinates. Down must start in
 * the bottom gesture zone, so app scrolling above it never arms.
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
    static final long HOLD_MS = 420L;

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
    private float velocityUpPxPerMs;
    private float peakVelocityUpPxPerMs;
    private int upThresholdPx;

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
        if (pointer != this.pointer || count != 1 || time < this.time) {
            reset();
            return NONE;
        }
        // Armed diagonal: once armed, sideways drift beyond the
        // pre-arm limit must not kill a swipe that is still clearly
        // up (system keeps it); only a mostly-horizontal move does.
        float driftLimit = armed ? Math.max(maxDriftPx * 2f,
                (this.y - y) * 1.5f) : maxDriftPx;
        if (Math.abs(x - this.x) > driftLimit) {
            reset();
            return NONE;
        }
        // Pause-then-swipe: finger rested in the strip, then swipes.
        // Re-baseline at the rest point instead of rejecting for the
        // total elapsed time (slow continuous drags still reject:
        // their significant movement keeps refreshing the clock).
        if (!armed && !intentSent && time - lastSignificantTime > 350
                && time - this.time > 700) {
            this.x = x; this.y = y; this.time = time;
            anchorX = x; anchorY = y; lastSignificantTime = time;
            velocityUpPxPerMs = 0f; peakVelocityUpPxPerMs = 0f;
        }
        if (time > lastMoveTime) {
            float v = (lastY - y) / (float) (time - lastMoveTime);
            velocityUpPxPerMs = velocityUpPxPerMs == 0f ? v
                    : velocityUpPxPerMs * 0.6f + v * 0.4f;
            if (velocityUpPxPerMs > peakVelocityUpPxPerMs)
                peakVelocityUpPxPerMs = velocityUpPxPerMs;
        }
        this.upThresholdPx = upThresholdPx;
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
        boolean fling = this.y - y >= upThresholdPx * 0.55f
                && velocityUpPxPerMs >= 1.2f
                && Math.abs(x - this.x) <= (this.y - y);
        if (this.y - y < upThresholdPx && !fling) {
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
    /** Non-consuming hold check: caller may defer (SYSTEM region
     *  waiting for the system to claim) without burning the hold. */
    boolean holdPeek(long now) {
        if (!candidate || !armed || holdFired) return false;
        // AOSP-style pause detection (borrowed idea, semantics kept):
        // deep travel (>=36dp, i.e. 0.9x the 40dp arm threshold)
        // plus a sharp deceleration from peak velocity plus 60ms
        // stillness is a deliberate pause, recognised from 180ms
        // after arming instead of always waiting the full 420ms.
        // Shallow/slow holds keep the 420ms + 140ms rule (slowed
        // again 2026-12-18 per user: hover animation slower).
        boolean paused = upThresholdPx > 0
                && upwardPx() >= upThresholdPx * 0.9f
                && peakVelocityUpPxPerMs >= 0.8f
                && (velocityUpPxPerMs <= peakVelocityUpPxPerMs * 0.25f
                    || now - lastSignificantTime >= 60)
                && now - lastSignificantTime >= 60;
        if (paused && now - armTime >= 260) return true;
        if (now - armTime < HOLD_MS) return false;
        // Still = no significant movement (beyond jitter anchor) for
        // 140ms. Finger creep re-anchors instead of deferring forever.
        return now - lastSignificantTime >= 140;
    }

    boolean holdReady(long now, int slopPx) {
        if (!holdPeek(now)) return false;
        holdFired = true;
        return true;
    }

    void consumeHold() { holdFired = true; }
    boolean intentSent() { return candidate && intentSent; }

    boolean holdFired() { return holdFired; }

    boolean releaseHome() { return releaseHomeAt(lastX, lastY); }

    /** Release at the UP coordinates (batched streams may deliver
     *  the final position only on UP; last MOVE can be stale). */
    boolean releaseHomeAt(float upX, float upY) {
        // System semantics: dragged back near start cancels even if
        // armed earlier; a fast upward fling still goes home.
        if (candidate && upY > lastY) velocityUpPxPerMs = 0f; // dragged back at UP
        if (candidate) { lastX = upX; lastY = upY; }
        float up = candidate ? y - lastY : 0f;
        boolean home = candidate && armed && !holdFired
                && (up >= upThresholdPx * 0.6f
                    || velocityUpPxPerMs >= 1.2f);
        reset();
        return home;
    }

    float upwardPx() { return candidate ? Math.max(0f, y - lastY) : 0f; }
    boolean active() { return candidate; }
    boolean armed() { return candidate && armed; }
    void reset() { candidate = false; armed = false; holdFired = false; intentSent = false; velocityUpPxPerMs = 0f; peakVelocityUpPxPerMs = 0f; }
}
