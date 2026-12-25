package com.jiusis.mistep;

/** Generic full-display backdrop geometry: runtime display size only,
 *  no per-device compensation. Any resolution/aspect/density: the host
 *  window and the global backdrop span the whole physical display, so
 *  margins/gaps always show wallpaper (or the opaque fallback tint),
 *  never the black surface behind a short/inset window. */
final class WorkspaceBackdropPolicy {
    private WorkspaceBackdropPolicy() {}

    /** Explicit host window size (never MATCH_PARENT, which insets can
     *  shrink on some ROMs/foldables, leaving black side bars). */
    static int[] hostWindowSize(int displayW, int displayH) {
        return new int[]{Math.max(1, displayW), Math.max(1, displayH)};
    }

    /** Global backdrop bounds in host coordinates: full display. */
    static int[] backdropBounds(int displayW, int displayH) {
        return new int[]{0, 0, Math.max(1, displayW), Math.max(1, displayH)};
    }

    static boolean coversFullDisplay(int[] bounds, int displayW, int displayH) {
        return bounds != null && bounds[0] <= 0 && bounds[1] <= 0
                && bounds[2] >= displayW && bounds[3] >= displayH;
    }

    /** Every render margin/gap rect must lie inside the backdrop. */
    static boolean contains(int[] outer, int[] inner) {
        return outer != null && inner != null
                && inner[0] >= outer[0] && inner[1] >= outer[1]
                && inner[2] <= outer[2] && inner[3] <= outer[3];
    }
}
