package com.jiusis.mistep;

/**
 * External Activity arrival gate (v1.0.69): a call/notification/fullscreen
 * intent landing inside a side/top/retained mode-6 task inherits that
 * task's form, so without this the call page is squeezed in a cell,
 * re-hidden by still, or hidden with the retained task. Side tasks are
 * normally passive/unfocused and internal navigation happens after a
 * tap-swap to main, so "task suddenly focused + topActivity changed"
 * is the external-arrival signature.
 */
final class IncomingActivityPolicy {
    static final int NONE = 0, PROMOTE_TO_MAIN = 1, RELEASE_RETAINED = 2;

    private IncomingActivityPolicy() {}

    /**
     * 1000483: the top-activity baseline belongs to one task.
     * A slot whose occupant just changed (our own main/side swap
     * binds the old main into the cell) must treat the first
     * report as a fresh baseline, never as an external arrival:
     * the previous occupant's topActivity differs by definition,
     * and the direct-window focus refresh then supplied the
     * "focused" half of the signature, so the cell promoted
     * itself back to main and the pair swapped 8-9 times on
     * their own (user recording 2026-12-23 18:47).
     */
    static boolean topChangedForSameTask(int baselineTaskId, int taskId,
                                         String previousTop, String top) {
        return baselineTaskId == taskId && top != null
                && previousTop != null && !top.equals(previousTop);
    }

    static boolean hadPreviousTopForSameTask(int baselineTaskId, int taskId,
                                             String previousTop) {
        return baselineTaskId == taskId && previousTop != null;
    }

    static int decide(boolean sceneActive, boolean sceneSuspendedRetained,
                      boolean running, boolean visible, boolean focused,
                      int windowMode, boolean topActivityChanged,
                      boolean hadPreviousTop, boolean busy) {
        return decide(sceneActive, sceneSuspendedRetained, running, visible,
                focused, windowMode, topActivityChanged, hadPreviousTop, busy, false);
    }

    static int decide(boolean sceneActive, boolean sceneSuspendedRetained,
                      boolean running, boolean visible, boolean focused,
                      int windowMode, boolean topActivityChanged,
                      boolean hadPreviousTop, boolean busy, boolean still) {
        // A still task is deliberately hidden, so visible=false is its
        // normal state; focused + topActivity change is still the
        // external-arrival signature and must promote (resuming still).
        if (!running || (!visible && !still) || !focused || windowMode != 6
                || !topActivityChanged || !hadPreviousTop || busy) return NONE;
        if (sceneActive) return PROMOTE_TO_MAIN;
        if (sceneSuspendedRetained) return RELEASE_RETAINED;
        return NONE;
    }
}
