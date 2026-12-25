package com.jiusis.mistep;

import android.graphics.Rect;




/**
 * Keyboard visibility shared by host touch region and gesture spy.
 *
 * Two independent slots, OR-ed for the effective state; each slot has
 * exactly one writer so no source can clear another source's report:
 *   - broadcast slot: system_server IME-window hooks (primary). Every
 *     broadcast carries a sequence number + elapsed-realtime stamp;
 *     out-of-order deliveries are dropped.
 *   - insets slot: host root WindowInsets.Type.ime() (local fallback,
 *     the official visibility signal). It only ever sets/clears itself.
 * The old InputMethodManager visible-height poller is gone: it could
 * clear a fresh broadcast "true" (keyboard taps leaked to the pill
 * band) and could also stick "true" after the keyboard closed (pill
 * long-press/drag dead). Effective visible = either slot reports the
 * keyboard up; it clears only when both report it down, so closing
 * the keyboard always restores pill tap/long-press/drag.
 */
final class MiStepImeVisibility {
    static final String ACTION = "com.jiusis.mistep.IME_VISIBILITY";

    private static final Object LOCK = new Object();
    private static volatile boolean visible;
    private static volatile Rect rect = new Rect();
    private static volatile Runnable listener;

    // Broadcast slot (guarded by LOCK).
    private static boolean broadcastVisible;
    private static Rect broadcastRect = new Rect();
    // 1000518: broadcast rect is the IME window's real
    // visible frame (key area), not the full window frame;
    // it must never be 0.78-clamped (tall keyboards were
    //截顶 and taps above the clamp leaked to cells).
    private static boolean broadcastRealFrame;
    private static long broadcastSeq;
    private static long broadcastSentAt;
    // Insets slot (guarded by LOCK).
    private static boolean insetsVisible;
    private static Rect insetsRect = new Rect();
    private static long insetsAt;

    private MiStepImeVisibility() {}

    static boolean visible() { return visible; }

    /** 1000481 B5: true when the effective rect is a real
     *  keyboard frame (insets slot, or a broadcast frame no
     *  taller than a keyboard). A full-display broadcast frame
     *  carries no visible-frame, so sanitized() 0.78-width
     *  clamp remains the fallback guess for that source only;
     *  the insets rect (real key top) wins whenever present. */
    static boolean rectIsReal() {
        synchronized (LOCK) {
            if (insetsVisible) return true;
            if (!broadcastVisible) return false;
            if (broadcastRealFrame) return true;
            int w = broadcastRect.width();
            return w > 0 && broadcastRect.height()
                    <= Math.round(w * 0.78f);
        }
    }

    static Rect rect() { return copy(rect); }

    static boolean contains(float x, float y) {
        // rect is stored already sanitized for non-real
        // sources and exact for real frames; never re-clamp.
        Rect r = rect;
        return visible && x >= r.left && x < r.right
                && y >= r.top && y < r.bottom;
    }

    /** IME window frame can be the full display (content only at
     *  the bottom); using it raw carved the WHOLE host touch
     *  region and blocked divider/top/bottom gestures whenever
     *  the keyboard was up (2026-12-19 user). A keyboard is never
     *  taller than ~75% of its width in portrait; clamp the top. */
    static Rect sanitized(Rect source) {
        Rect r = copy(source);
        int maxH = Math.round(r.width() * 0.78f);
        if (maxH > 0 && r.height() > maxH) r.top = r.bottom - maxH;
        return r;
    }

    static void setListener(Runnable next) { listener = next; }

    /**
     * Primary signal from system_server. seq/sentAt (elapsed realtime,
     * comparable across processes on the same boot) reject stale or
     * reordered broadcasts; an unsequenced broadcast is accepted only
     * before any sequenced one has been seen.
     */
    static void updateBroadcast(boolean nextVisible, Rect nextRect,
            long seq, long sentAt, String source,
            boolean realFrame) {
        Runnable callback;
        String flip = null;
        synchronized (LOCK) {
            if (seq > 0) {
                if (sentAt < broadcastSentAt
                        || (sentAt == broadcastSentAt && seq <= broadcastSeq)) {
                    return; // stale / out of order
                }
            } else if (broadcastSeq > 0) {
                return; // unsequenced sender after sequenced ones
            }
            boolean slotFlip = broadcastVisible != nextVisible;
            broadcastVisible = nextVisible;
            broadcastRect = nextVisible ? copy(nextRect) : new Rect();
            broadcastRealFrame = nextVisible && realFrame;
            if (seq > 0) {
                broadcastSeq = seq;
                broadcastSentAt = sentAt;
            }
            // A sequenced "keyboard down" from system_server is newer
            // truth than an insets "up" observed before it was sent
            // (e.g. insets dispatch missed while the host was hidden):
            // drop that stale fallback so the pill band recovers. An
            // insets "up" observed after the stamp survives.
            if (!nextVisible && insetsVisible
                    && (sentAt <= 0 || insetsAt <= sentAt)) {
                insetsVisible = false;
                insetsRect = new Rect();
                slotFlip = true;
            }
            callback = publishLocked();
            if (slotFlip) flip = describeLocked("broadcast/" + source, seq);
        }
        if (flip != null) logFlip(flip);
        if (callback != null) callback.run();
    }

    /** Host-local WindowInsets fallback; writes only its own slot. */
    static void updateInsets(boolean nextVisible, Rect nextRect, long atElapsed) {
        Runnable callback;
        String flip = null;
        synchronized (LOCK) {
            boolean slotFlip = insetsVisible != nextVisible;
            insetsVisible = nextVisible;
            insetsRect = nextVisible ? copy(nextRect) : new Rect();
            insetsAt = atElapsed;
            callback = publishLocked();
            if (slotFlip) flip = describeLocked("insets", broadcastSeq);
        }
        if (flip != null) logFlip(flip);
        if (callback != null) callback.run();
    }

    /** Recompute the effective state; returns listener to fire, or null. */
    private static Runnable publishLocked() {
        boolean nextVisible = broadcastVisible || insetsVisible;
        Rect nextRect = new Rect();
        boolean realFrame = false;
        if (broadcastVisible && insetsVisible) {
            // Insets rect is the real keyboard frame; the broadcast
            // window frame can be full-display. Unioning them made
            // the effective rect full-screen (all gestures dead).
            nextRect = copy(insetsRect);
            realFrame = true;
        } else if (broadcastVisible) {
            nextRect = copy(broadcastRect);
            realFrame = broadcastRealFrame;
        } else if (insetsVisible) {
            nextRect = copy(insetsRect);
            realFrame = true;
        }
        // Compare sanitized-to-sanitized: rect is stored clamped, so
        // comparing it against the raw nextRect (full-display IME
        // frame) never matched and every updateInsets/updateBroadcast
        // refired the listener -- host relayout -> insets dispatch ->
        // updateInsets -> listener -> relayout, a per-frame storm
        // that killed SystemUI (DeadSystemException, 2026-12-20 K50).
        if (!realFrame) nextRect = sanitized(nextRect);
        if (visible == nextVisible && rect.equals(nextRect)) return null;
        visible = nextVisible;
        rect = nextRect;
        return listener;
    }

    private static String describeLocked(String source, long seq) {
        Rect r = rect;
        return "ime visibility flip source=" + source
                + " effective=" + visible
                + " broadcast=" + broadcastVisible
                + " insets=" + insetsVisible
                + " seq=" + seq
                + " rect=" + r.left + "," + r.top
                + "-" + r.right + "," + r.bottom;
    }

    private static void logFlip(String message) {
        MiStepLog.i(message);
    }

    private static Rect copy(Rect source) {
        return source == null ? new Rect()
                : new Rect(source.left, source.top, source.right, source.bottom);
    }
}
