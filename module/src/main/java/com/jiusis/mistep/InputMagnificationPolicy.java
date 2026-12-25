package com.jiusis.mistep;

final class InputMagnificationPolicy {
    private static final int PRIVATE_FLAG_EXCLUDE_FROM_MAGNIFICATION = 0x08000000;
    /** v1.0.41 设置「输入法不跟随缩放」: set in system_server via the
     *  zoom-bridge broadcast from SystemUI (options observer). Default
     *  off = existing behaviour (IME windows 2011/2012 magnify with the
     *  main window). On = IME keeps native full-screen size. */
    static volatile boolean imeNoScale;
    /** Ball mode flag (kept for the zoom bridge). 1000434 user:
     *  white bar back to our own -- the nav bar magnifies into
     *  the main window again, not the physical system strip. */
    static volatile boolean ballMode;
    static final String ACTION_IME_NO_SCALE = "com.jiusis.mistep.IME_NO_SCALE";

    private InputMagnificationPolicy() {}

    /** True when the IME must be explicitly kept OUT of magnification.
     *  The shouldMagnify hook only forcing TRUE is not enough: the
     *  native result for IME windows can already be true, so the
     *  no-scale switch must actively return FALSE or the keyboard
     *  stays magnified and clipped to the main window. */
    static boolean shouldExcludeIme(int windowType) {
        return imeNoScale && (windowType == 2011 || windowType == 2012);
    }

    /** While the full-width keyboard is up, the navigation bar must
     *  stay native too: magnified to the main window it draws its
     *  gesture bar and lock icon over the keyboard's bottom rows
     *  (the stray white bar / lock smudge, v1.0.53 report). */
    static boolean shouldExcludeNavBarForIme(int windowType, boolean imeVisible) {
        return windowType == 2019 && imeNoScale && imeVisible;
    }

    static boolean shouldForceMagnification(int windowType, int privateFlags) {
        if (windowType == 2024 || windowType == 2027 || windowType == 2039) return false;
        if (windowType == 2011 || windowType == 2012)
            return !imeNoScale;
        if (windowType == 2019) return true;
        return (privateFlags & PRIVATE_FLAG_EXCLUDE_FROM_MAGNIFICATION) != 0;
    }

    static boolean shouldForceMagnification(int windowType, int privateFlags,
            boolean imeNoScaleFlag) {
        boolean previous = imeNoScale;
        imeNoScale = imeNoScaleFlag;
        try {
            return shouldForceMagnification(windowType, privateFlags);
        } finally {
            imeNoScale = previous;
        }
    }

    static boolean shouldForceMagnification(int windowType, int privateFlags,
            String packageName, CharSequence title) {
        if (shouldExcludeFromMagnification(windowType, packageName, title)) return false;
        // OS4's real permission capsule, dot, RemoteViews and touch area share
        // this window. Admit the whole native window, without changing its state.
        if (windowType == 2017 && "com.android.systemui".equals(packageName)
                && title != null && "FlaresView".contentEquals(title)) return true;
        // The independent pin icon window must share WM's visual and input
        // transform. Other 2027 gesture windows keep their native policy.
        if (windowType == 2027 && "com.android.systemui".equals(packageName)
                && title != null && "MiuiBubbles".contentEquals(title)) return true;
        return shouldForceMagnification(windowType, privateFlags);
    }

    /** Shade window identity (2040 NotificationShade).
     *  1000473 excluded it from magnification so the pull-down
     *  panel went native full-width; the user rejected that
     *  (2026-12-23: 不要变系统的，只在主窗显示，根据设置里
     *  调的圆角度显示圆角). The shade therefore magnifies
     *  into the main rect like every SystemUI window again,
     *  and HostEntry clips its surface with the user-set main
     *  radius. Control center on this ROM shares the shade
     *  window, so it follows the same rule; a separate CC
     *  window would keep native policy until identified. */
    static boolean isShadeWindow(int windowType,
            String packageName, CharSequence title) {
        return windowType == 2040
                && "com.android.systemui".equals(packageName)
                && title != null
                && "NotificationShade".contentEquals(title);
    }

    /** 1000475: is a physical point on the visible keyboard?
     *  The IME window frame can be the full display (content only
     *  at the bottom); clamp its height to 0.78x width, the same
     *  sanitising the host touch region uses, so taps on visible
     *  workspace above the keys still select focus normally. */
    static boolean imeContainsPoint(int left, int top, int right,
            int bottom, float x, float y) {
        int width = right - left;
        if (width <= 0 || bottom <= top) return false;
        int maxH = Math.round(width * 0.78f);
        int clampedTop = bottom - top > maxH ? bottom - maxH : top;
        return x >= left && x < right && y >= clampedTop && y < bottom;
    }

    static boolean shouldExcludeFromMagnification(int windowType,
            String packageName, CharSequence title) {
        if (!"com.android.systemui".equals(packageName) || title == null) return false;
        if (windowType == 2018)
            return "gxzw_icon".contentEquals(title) || "gxzw_touch".contentEquals(title);
        if (windowType == 2015) return "gxzw_anim".contentEquals(title);
        if (windowType == 2009) return "MiStepNativeBiometricPrompt".contentEquals(title);
        return windowType == 2021 && "hbm_overlay".contentEquals(title);
    }
}
