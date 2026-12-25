package com.jiusis.mistep;

import android.graphics.Rect;
import android.util.Log;

import de.robv.android.xposed.XposedBridge;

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
    private static long broadcastSeq;
    private static long broadcastSentAt;
    // Insets slot (guarded by LOCK).
    private static boolean insetsVisible;
    private static Rect insetsRect = new Rect();
    private static long insetsAt;

    private MiStepImeVisibility() {}

    static boolean visible() { return visible; }

    static Rect rect() { return copy(rect); }

    static boolean contains(float x, float y) {
        Rect r = rect;
        return visible && x >= r.left && x < r.right
                && y >= r.top && y < r.bottom;
    }

    static void setListener(Runnable next) { listener = next; }

    /**
     * Primary signal from system_server. seq/sentAt (elapsed realtime,
     * comparable across processes on the same boot) reject stale or
     * reordered broadcasts; an unsequenced broadcast is accepted only
     * before any sequenced one has been seen.
     */
    static void updateBroadcast(boolean nextVisible, Rect nextRect,
            long seq, long sentAt, String source) {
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
        if (broadcastVisible && insetsVisible) {
            nextRect.left = Math.min(broadcastRect.left, insetsRect.left);
            nextRect.top = Math.min(broadcastRect.top, insetsRect.top);
            nextRect.right = Math.max(broadcastRect.right, insetsRect.right);
            nextRect.bottom = Math.max(broadcastRect.bottom, insetsRect.bottom);
        } else if (broadcastVisible) {
            nextRect = copy(broadcastRect);
        } else if (insetsVisible) {
            nextRect = copy(insetsRect);
        }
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
        try { Log.i("MiStepProbe", message); } catch (Throwable ignored) {}
        try { XposedBridge.log("MiStepProbe: " + message); }
        catch (Throwable ignored) {}
    }

    private static Rect copy(Rect source) {
        return source == null ? new Rect()
                : new Rect(source.left, source.top, source.right, source.bottom);
    }
}
