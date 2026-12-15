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
