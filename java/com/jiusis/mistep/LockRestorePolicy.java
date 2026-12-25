package com.jiusis.mistep;

/** v1.0.51: after an authenticated unlock the retained workspace must
 * reconcile every piece of lock state, whichever unlock path arrived
 * first (native handoff, USER_PRESENT, SCREEN_ON, native wake). Any
 * residue -- retained flag, locked flag, hidden window, NOT_TOUCHABLE,
 * faded bottom pill, faded workspace -- leaves a visible but dead
 * workspace, so the watchdog re-checks until all of it is clean.
 * Pure policy so the decision is unit-testable. */
final class LockRestorePolicy {
    private LockRestorePolicy() {}

    static final int MAX_RECONCILE_ATTEMPTS = 6;

    /** True when an unlock reconcile pass should run at all. Never
     * reconcile over a real keyguard: canOpen already requires an
     * interactive, unlocked display. */
    static boolean shouldReconcile(boolean canOpen, boolean screenOn,
            boolean sceneActiveOrResuming, boolean retainedForLock,
            boolean keyguardLocked, boolean windowHidden,
            boolean windowNotTouchable, float pillFade, float workspaceAlpha) {
        if (!canOpen || !screenOn || !sceneActiveOrResuming) return false;
        return retainedForLock || keyguardLocked || windowHidden
                || windowNotTouchable || pillFade < 0.99f
                || workspaceAlpha < 0.99f;
    }

    /** A failed window reveal during unlock is retried by the watchdog
     * instead of leaving the workspace visible-but-untouchable. */
    static boolean shouldRetryReveal(boolean canOpen, boolean retainedForLock,
            boolean windowHidden, int attemptsSoFar) {
        return canOpen && retainedForLock && windowHidden
                && attemptsSoFar < MAX_RECONCILE_ATTEMPTS;
    }

    static boolean retryAllowed(int attemptsSoFar) {
        return attemptsSoFar < MAX_RECONCILE_ATTEMPTS;
    }

    /** v1.0.52: after unlock, chrome (bottom pill, touch region,
     * zoom, alpha) is force-reasserted unconditionally at each
     * watchdog pass, not only when a known residue flag is set --
     * the occasional freeze left no flag we knew to check. Never
     * over a real keyguard, and never while an animation/swap owns
     * the chrome. */
    static boolean shouldForceChrome(boolean canOpen, boolean screenOn,
            boolean sceneActive, boolean retainedForLock,
            boolean keyguardLocked, boolean windowHidden,
            boolean chromeBusy) {
        return canOpen && screenOn && sceneActive && !retainedForLock
                && !keyguardLocked && !windowHidden && !chromeBusy;
    }

    /** Visible-but-dead workspace signature checked seconds after
     * unlock: any of these means full restore + log, even if every
     * lock flag already reads clean. */
    static boolean stuckDetected(boolean windowNotTouchable,
            float windowAlpha, float workspaceAlpha, float pillAlpha,
            boolean rootVisible, boolean pillVisible) {
        return windowNotTouchable || windowAlpha < 0.99f
                || workspaceAlpha < 0.99f || pillAlpha < 0.99f
                || !rootVisible || !pillVisible;
    }

    /** Bottom pill fade only restores when no swap owns it. */
    static boolean shouldRestorePill(float pillFade, boolean swapInFlight) {
        return pillFade < 0.99f && !swapInFlight;
    }
}
