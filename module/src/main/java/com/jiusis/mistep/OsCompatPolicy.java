package com.jiusis.mistep;

/** 1000461 user: adapt HyperOS OS1..OS4 in one build.
 *  Generation comes from ro.mi.os.version.name (OS1.0..OS4.0)
 *  when present, else from the Android SDK level each HyperOS
 *  generation shipped on (OS1=34, OS2=35, OS3=36, OS4=37).
 *  The module compiles against the Android 14 (SDK 34) jar and
 *  minSdk is 34, so OS1 installs; newer hidden APIs are only
 *  reached reflectively behind SDK gates (e.g. background
 *  activity start mode at API 36) or try/catch fallbacks
 *  (ShellCompat OS2/OS3/OS4 branches). Pure math for selfcheck. */
final class OsCompatPolicy {
    private OsCompatPolicy() {}

    static int generation(int sdkInt, String osVersionName) {
        int fromProp = parseGeneration(osVersionName);
        if (fromProp > 0) return fromProp;
        if (sdkInt >= 37) return 4;
        if (sdkInt == 36) return 3;
        if (sdkInt == 35) return 2;
        if (sdkInt == 34) return 1;
        return 0;
    }

    /** "OS3.0.301.0" / "OS2.0" / "V816" (MIUI-era) -> 3 / 2 / 0. */
    static int parseGeneration(String name) {
        if (name == null) return 0;
        String s = name.trim().toUpperCase(java.util.Locale.ROOT);
        if (!s.startsWith("OS") || s.length() < 3) return 0;
        char c = s.charAt(2);
        return c >= '1' && c <= '4' ? c - '0' : 0;
    }

    static boolean supported(int generation) {
        return generation >= 1 && generation <= 4;
    }

    static String label(int generation) {
        return supported(generation) ? "OS" + generation : "unknown";
    }
}
