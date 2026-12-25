package com.jiusis.mistep.core;

/**
 * Pure identity decisions for the P1-1/P1-2 guards. No Android types:
 * callers extract (activityType, package, mode, registry match) from
 * the live task/window and ask here, so the rules are unit-testable on
 * a plain JVM and identical in system_server and SystemUI.
 *
 * Activity types mirror android.app.WindowConfiguration:
 * STANDARD=1, HOME=2. Windowing mode FULLSCREEN=1.
 */
public final class TaskIdentityPolicy {

    public static final int ACTIVITY_TYPE_STANDARD = 1;
    public static final int ACTIVITY_TYPE_HOME = 2;
    public static final int WINDOWING_MODE_FULLSCREEN = 1;

    /** MIUI's launcher is Home even when a third-party launcher is default. */
    public static final String MIUI_HOME_PACKAGE = "com.miui.home";

    private TaskIdentityPolicy() {}

    /**
     * Home if the activity type says so, or the package is the resolved
     * default HOME package, or MIUI Home. A null package with a
     * non-Home type is not proven Home here; callers that need proof of
     * an ordinary app must use {@link #isOrdinaryApp} instead.
     */
    public static boolean isHome(int activityType, String packageName,
            String resolvedHomePackage) {
        if (activityType == ACTIVITY_TYPE_HOME) return true;
        return packageName != null
                && (packageName.equals(resolvedHomePackage)
                        || MIUI_HOME_PACKAGE.equals(packageName));
    }

    /** Proven ordinary app: standard type, named package, not Home. */
    public static boolean isOrdinaryApp(int activityType, String packageName,
            String resolvedHomePackage) {
        return activityType == ACTIVITY_TYPE_STANDARD
                && packageName != null && !packageName.isEmpty()
                && !isHome(activityType, packageName, resolvedHomePackage);
    }

    /**
     * P1-1 stretch/input guard: every condition must hold. Mode alone
     * never suffices (an empty main window leaves Home in mode 1), and
     * the registry alone never suffices (it can lag a role change).
     */
    public static boolean canStretchMain(int windowingMode, int activityType,
            String packageName, String resolvedHomePackage, boolean registeredMain) {
        return registeredMain
                && windowingMode == WINDOWING_MODE_FULLSCREEN
                && isOrdinaryApp(activityType, packageName, resolvedHomePackage);
    }

    /**
     * 1000427: stretch/input for the EXACT registered main task.
     * Registration is the Host's confirmed main binding (token+id+
     * user+display, live owner), published also when the desktop
     * itself is the main window the user is push/pulling. That is
     * intentional and reversible (surface matrix only, no bounds/
     * dpi/mode write; WCT capture gate still blocks Home). The
     * empty-main accident P1-1 guarded against has no registration
     * naming Home as main while another app should stretch, and a
     * stale registration fails the exact-match check in the caller.
     */
    public static boolean canStretchRegisteredMain(int windowingMode,
            boolean registeredMain) {
        // 2026-12-20: side push stopped by user; stretch nobody.
        return false;
    }

    /** Central-exit gate verdicts for WindowContainerTransaction writes. */
    public enum WctDecision { ALLOW, BLOCK_HOME, BLOCK_UNKNOWN_IDENTITY }

    /**
     * "Capture" writes take a task over: non-empty bounds, a non-zero
     * (non-inherit) windowing mode, a non-zero density override, or
     * hiding the task. Their inverses are restoration and must always
     * pass, including for Home, so a wrongly captured task can always
     * be handed back.
     */
    public static boolean isCaptureWrite(String operation, long numericValue,
            boolean boundsEmpty, boolean booleanValue) {
        if (operation == null) return false;
        switch (operation) {
            case "setBounds":
            case "setAppBounds":
                return !boundsEmpty;
            case "setWindowingMode":
            case "setDensityDpi":
            case "setScreenSizeDp":
            case "setSmallestScreenWidthDp":
                return numericValue != 0;
            case "setHidden":
            case "setAlwaysOnTop":
            case "setForceTranslucent":
                return booleanValue;
            case "setFocusable":
                return !booleanValue;
            default:
                return false;
        }
    }

    /**
     * P1-2 central gate: a capture write may only land on a task proven
     * to be an ordinary app. Home is blocked by identity; an identity
     * that cannot be resolved at all is blocked too (fail closed), so
     * no caller has to remember the guard for the write to be safe.
     * Non-capture writes are not gated here.
     */
    public static WctDecision wctDecision(boolean captureWrite, boolean identityKnown,
            int activityType, String packageName, String resolvedHomePackage) {
        if (!captureWrite) return WctDecision.ALLOW;
        if (!identityKnown) return WctDecision.BLOCK_UNKNOWN_IDENTITY;
        if (isHome(activityType, packageName, resolvedHomePackage))
            return WctDecision.BLOCK_HOME;
        // A standard activity type already proves non-Home; the package
        // may legitimately be absent (trampoline base), so it is only
        // used above as a Home cross-check, not required here.
        if (activityType == ACTIVITY_TYPE_STANDARD) return WctDecision.ALLOW;
        return WctDecision.BLOCK_UNKNOWN_IDENTITY;
    }
}
