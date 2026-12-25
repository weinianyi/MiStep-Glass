package com.jiusis.mistep;

public final class LockRestorePolicyTest {
    private static int checks;

    private static void check(boolean expected, boolean actual, String name) {
        if (expected != actual) throw new AssertionError(name);
        checks++;
    }

    public static void main(String[] args) {
        // Clean unlocked workspace: no reconcile needed.
        check(false, LockRestorePolicy.shouldReconcile(
                true, true, true, false, false, false, false, 1f, 1f),
                "clean state needs no reconcile");
        // Each residue alone triggers reconcile (the stuck states).
        check(true, LockRestorePolicy.shouldReconcile(
                true, true, true, true, false, false, false, 1f, 1f),
                "retained flag residue reconciles");
        check(true, LockRestorePolicy.shouldReconcile(
                true, true, true, false, true, false, false, 1f, 1f),
                "locked flag residue reconciles");
        check(true, LockRestorePolicy.shouldReconcile(
                true, true, true, false, false, true, false, 1f, 1f),
                "hidden window residue reconciles");
        check(true, LockRestorePolicy.shouldReconcile(
                true, true, true, false, false, false, true, 1f, 1f),
                "not-touchable residue reconciles");
        check(true, LockRestorePolicy.shouldReconcile(
                true, true, true, false, false, false, false, 0f, 1f),
                "faded bottom pill reconciles");
        check(true, LockRestorePolicy.shouldReconcile(
                true, true, true, false, false, false, false, 1f, 0.5f),
                "faded workspace reconciles");
        // Never reconcile over a real keyguard / screen off / suspended.
        check(false, LockRestorePolicy.shouldReconcile(
                false, true, true, true, true, true, true, 0f, 0f),
                "locked device never reconciles");
        check(false, LockRestorePolicy.shouldReconcile(
                true, false, true, true, true, true, true, 0f, 0f),
                "screen off never reconciles");
        check(false, LockRestorePolicy.shouldReconcile(
                true, true, false, true, true, true, true, 0f, 0f),
                "suspended scene never reconciles");
        // Reveal retry: bounded, only while retained+hidden+unlocked.
        check(true, LockRestorePolicy.shouldRetryReveal(true, true, true, 0),
                "failed reveal retries");
        check(false, LockRestorePolicy.shouldRetryReveal(true, true, true,
                LockRestorePolicy.MAX_RECONCILE_ATTEMPTS),
                "reveal retry is bounded");
        check(false, LockRestorePolicy.shouldRetryReveal(false, true, true, 0),
                "no reveal retry while locked");
        check(false, LockRestorePolicy.shouldRetryReveal(true, false, true, 0),
                "no reveal retry when not retained");
        check(true, LockRestorePolicy.retryAllowed(0), "watchdog retries");
        check(false, LockRestorePolicy.retryAllowed(
                LockRestorePolicy.MAX_RECONCILE_ATTEMPTS),
                "watchdog retry bounded");
        // Pill restore never fights an in-flight swap fade.
        check(true, LockRestorePolicy.shouldRestorePill(0f, false),
                "pill restores after unlock");
        check(false, LockRestorePolicy.shouldRestorePill(0f, true),
                "pill fade owned by swap");
        check(false, LockRestorePolicy.shouldRestorePill(1f, false),
                "visible pill untouched");
        // v1.0.52 force-chrome: clean unlock still reasserts, but
        // never over keyguard / retained / busy chrome.
        check(true, LockRestorePolicy.shouldForceChrome(
                true, true, true, false, false, false, false),
                "clean unlock force-reasserts chrome");
        check(false, LockRestorePolicy.shouldForceChrome(
                false, true, true, false, false, false, false),
                "no force over real keyguard");
        check(false, LockRestorePolicy.shouldForceChrome(
                true, true, true, true, false, false, false),
                "no force while retained");
        check(false, LockRestorePolicy.shouldForceChrome(
                true, true, true, false, false, false, true),
                "no force while swap owns chrome");
        check(false, LockRestorePolicy.shouldForceChrome(
                true, false, true, false, false, false, false),
                "no force screen off");
        // Stuck signature: each abnormality alone counts.
        check(false, LockRestorePolicy.stuckDetected(
                false, 1f, 1f, 1f, true, true), "healthy not stuck");
        check(true, LockRestorePolicy.stuckDetected(
                true, 1f, 1f, 1f, true, true), "not-touchable stuck");
        check(true, LockRestorePolicy.stuckDetected(
                false, 0f, 1f, 1f, true, true), "faded window stuck");
        check(true, LockRestorePolicy.stuckDetected(
                false, 1f, 1f, 0f, true, true), "invisible pill stuck");
        check(true, LockRestorePolicy.stuckDetected(
                false, 1f, 1f, 1f, true, false), "gone pill stuck");
        check(true, LockRestorePolicy.stuckDetected(
                false, 1f, 1f, 1f, false, true), "hidden root stuck");
        System.out.println("LockRestorePolicy: " + checks + " checks passed");
    }
}
