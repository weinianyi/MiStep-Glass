package com.jiusis.mistep.core;

/**
 * Pure decisions for the MiStepHost core rewrite (audit 2026-12-20,
 * core B). No Android types: every rule here is unit-testable on a
 * plain JVM, and MiStepHost only supplies the observed facts.
 *
 * Covered: P1-2 identity re-checks + central WCT gate, slot-op epoch
 * validity, push/pull width-factor geometry (stretch only, dpi and
 * height untouched), motion-zoom dedupe, and the split heartbeat
 * schedule (lease renewal vs full repair pass vs exited backoff).
 */
public final class HostCorePolicy {
    private HostCorePolicy() {}

    // ---------------------------------------------------------- identity

    /** Activity type of an ordinary app root task. */
    public static final int TYPE_STANDARD = 1;
    /** Activity type of the Home (launcher) root task. */
    public static final int TYPE_HOME = 2;

    /**
     * A package is Home when it is the resolved default HOME package
     * or the long-standing MIUI launcher. The resolved package wins
     * for third-party launchers; the MIUI name stays as a fallback
     * for the brief window before resolution succeeds.
     */
    public static boolean isHomePackage(String pkg, String resolvedHomePkg) {
        if (pkg == null) return false;
        return pkg.equals(resolvedHomePkg) || "com.miui.home".equals(pkg);
    }

    /**
     * Canonical identity match for a live task: id and token must
     * match exactly, and when both sides know a package it must be
     * the same package. A null package on either side is "unknown",
     * never a mismatch by itself.
     */
    public static boolean identityMatches(int expectedId, Object expectedToken,
            String expectedPkg, int actualId, Object actualToken,
            String actualPkg) {
        if (expectedToken == null || actualToken == null) return false;
        if (expectedId != actualId) return false;
        if (!expectedToken.equals(actualToken)) return false;
        return expectedPkg == null || actualPkg == null
                || expectedPkg.equals(actualPkg);
    }

    /**
     * P1-2 prepareOpenAnimation re-check. The slot either already
     * owns this exact task (id/token/pkg all match) or is launching
     * it (unbound, but the launching package must be the task's
     * package). The task itself must be an ordinary standard root
     * in fullscreen or multi-window mode, never Home. Anything else
     * is refused: no bounds/density write may land on a task whose
     * identity was only guessed from the controller object.
     */
    public static boolean mayWriteOpenBounds(
            boolean slotBound, int slotTaskId, Object slotToken,
            String slotPkg, boolean slotLaunching,
            int infoTaskId, Object infoToken, String infoPkg,
            int infoActivityType, int infoWindowingMode,
            boolean infoHasParent, int infoDisplayId,
            String resolvedHomePkg) {
        if (infoToken == null || infoHasParent || infoDisplayId != 0) return false;
        if (infoActivityType != TYPE_STANDARD) return false;
        if (infoWindowingMode != 1 && infoWindowingMode != 6) return false;
        if (infoPkg == null || isHomePackage(infoPkg, resolvedHomePkg)) return false;
        if (slotBound) {
            return identityMatches(slotTaskId, slotToken, slotPkg,
                    infoTaskId, infoToken, infoPkg);
        }
        return slotLaunching && infoPkg.equals(slotPkg);
    }

    /**
     * P1-2 side-mode repair re-check, against the canonical root
     * info (not the cached slot state): same task, ordinary
     * standard root, fullscreen or multi-window, never Home.
     */
    public static boolean mayRepairSideMode(
            int slotTaskId, Object slotToken, String slotPkg,
            boolean corePresent, int coreTaskId, Object coreToken,
            String corePkg, int coreActivityType, int coreWindowingMode,
            boolean coreHasParent, int coreDisplayId,
            String resolvedHomePkg) {
        if (!corePresent || coreHasParent || coreDisplayId != 0) return false;
        if (coreActivityType != TYPE_STANDARD) return false;
        if (coreWindowingMode != 1 && coreWindowingMode != 6) return false;
        if (corePkg == null || isHomePackage(corePkg, resolvedHomePkg)) return false;
        return identityMatches(slotTaskId, slotToken, slotPkg,
                coreTaskId, coreToken, corePkg);
    }

    // ------------------------------------------------------ central gate

    /**
     * One WCT change entry, reduced to the fields the gate cares
     * about. {@code windowingMode} is 0 when unset/inherit (the
     * framework default, indistinguishable from an explicit
     * inherit write, so inherit alone is never gated).
     */
    public static final class WctChange {
        public final boolean boundsSet;
        public final boolean appBoundsSet;
        public final int windowingMode;
        public final int densityDpi;
        public final boolean screenSizeDpSet;
        public final boolean smallestWidthDpSet;
        public final boolean hiddenSetTrue;

        public WctChange(boolean boundsSet, boolean appBoundsSet,
                int windowingMode, int densityDpi,
                boolean screenSizeDpSet, boolean smallestWidthDpSet,
                boolean hiddenSetTrue) {
            this.boundsSet = boundsSet;
            this.appBoundsSet = appBoundsSet;
            this.windowingMode = windowingMode;
            this.densityDpi = densityDpi;
            this.screenSizeDpSet = screenSizeDpSet;
            this.smallestWidthDpSet = smallestWidthDpSet;
            this.hiddenSetTrue = hiddenSetTrue;
        }

        /** Geometry/density/hide writes: the ones that can break Home. */
        public boolean gated() {
            return boundsSet || appBoundsSet || windowingMode > 0
                    || densityDpi != 0 || screenSizeDpSet
                    || smallestWidthDpSet || hiddenSetTrue;
        }
    }

    /**
     * Central-exit invariant: a gated write may never target Home
     * (activity type HOME, or a Home package at any type). Unknown
     * identity (task not in the root list yet, e.g. still launching)
     * is allowed: Home is always a root, so unknown is never Home.
     * Non-gated writes (reorder, focus, translucency, unhide) pass
     * for every target, Home included.
     */
    public static boolean wctChangeAllowed(WctChange change,
            boolean identityKnown, int activityType, String pkg,
            String resolvedHomePkg) {
        if (change == null || !change.gated()) return true;
        if (!identityKnown) return false; // 1000448 fail closed
        if (activityType == TYPE_HOME) return false;
        return !isHomePackage(pkg, resolvedHomePkg);
    }

    // ------------------------------------------------------------- epoch

    /**
     * An async slot operation may only commit while its captured
     * slot-op epoch and scene epoch are both still current. Any
     * intervening close-page / drag / lock clear / scene change
     * bumps an epoch and the stale callback must roll back instead
     * of touching whatever binding landed in the slot meanwhile.
     */
    public static boolean epochCurrent(long capturedSlotOpEpoch,
            long currentSlotOpEpoch, long capturedSceneEpoch,
            long currentSceneEpoch) {
        return capturedSlotOpEpoch == currentSlotOpEpoch
                && capturedSceneEpoch == currentSceneEpoch;
    }

    // ------------------------------------------------------ push / pull

    /**
     * Horizontal stretch factor for side push/pull. Semantics fixed
     * 2026-12-19: width only, height and dpi never change.
     *
     * At rest (collapse 0) the factor is exactly 1. As the side
     * column collapses, the stretched main width grows by the frame
     * width gained plus the fitted-to-frame seam, pro-rated by the
     * collapse fraction, so at full collapse the stretched picture
     * fills the widened frame exactly instead of leaving the old
     * fitted seam as a wallpaper strip on one side. The factor is
     * clamped to [1, 1.6] as before.
     */
    public static float widthFactor(int frameWidth, int expandedFrameWidth,
            int fittedDispWidth, float collapseFrac) {
        if (fittedDispWidth <= 0 || collapseFrac <= 0.001f) return 1f;
        int gained = frameWidth - expandedFrameWidth;
        if (gained <= 0) return 1f;
        int seam = Math.max(0, expandedFrameWidth - fittedDispWidth);
        float frac = Math.max(0f, Math.min(1f, collapseFrac));
        float stretched = fittedDispWidth + gained + seam * frac;
        float wf = stretched / (float) fittedDispWidth;
        return Math.max(1f, Math.min(1.6f, wf));
    }

    /**
     * Backdrop hole width in logical (pre-zoom) pixels: the hole
     * must cover the stretched main picture, so it scales with the
     * width factor. Height is never stretched.
     */
    public static float backdropHoleLogicalWidth(int screenW, float wf) {
        return screenW * Math.max(1f, wf);
    }

    /**
     * Motion-zoom dedupe: a follow-finger broadcast may be skipped
     * only when scale, both offsets AND the width factor are all
     * within a sub-pixel step of the last broadcast. Omitting the
     * width factor froze the stretch on the main-on-left layout
     * (offset unchanged while wf grew) until settle snapped it.
     */
    public static boolean motionZoomUnchanged(
            float scale, float offsetY, float offsetX, float widthFactor,
            float lastScale, float lastOffsetY, float lastOffsetX,
            float lastWidthFactor) {
        return motionZoomUnchanged(scale, offsetY, offsetX, widthFactor,
                lastScale, lastOffsetY, lastOffsetX, lastWidthFactor,
                false);
    }

    /**
     * 1000477 opt4: quantised variant. Each broadcast makes
     * system_server reapply magnification over the whole display
     * tree; steps under ~2px of main-edge travel are invisible
     * mid-gesture and settle reasserts the exact spec, so they
     * may be skipped. Scale/widthFactor 0.0016 is ~1.7px on a
     * 1080-wide panel.
     */
    public static boolean motionZoomUnchanged(
            float scale, float offsetY, float offsetX, float widthFactor,
            float lastScale, float lastOffsetY, float lastOffsetX,
            float lastWidthFactor, boolean quantize) {
        float scaleStep = quantize ? 0.0016f : 0.0008f;
        float offsetStep = quantize ? 2f : 1f;
        return Math.abs(scale - lastScale) < scaleStep
                && Math.abs(offsetY - lastOffsetY) < offsetStep
                && Math.abs(offsetX - lastOffsetX) < offsetStep
                && Math.abs(widthFactor - lastWidthFactor) < scaleStep;
    }

    // --------------------------------------------------------- heartbeat

    /** Lease renewal cadence: still-audio ban (16s) and zoom (15s). */
    public static final long LEASE_MS = 4000L;
    /** Full repair pass cadence while the workspace is active. */
    public static final long FULL_PASS_MS = 30000L;
    /** Exited/locked with nothing to renew: slow backoff poll. */
    public static final long IDLE_BACKOFF_MS = 60000L;

    /**
     * Next heartbeat delay. Exited/locked: renew the still lease at
     * lease cadence only while still records exist, otherwise back
     * off to a minute (nothing to renew, nothing to repair).
     * Active: lease cadence, so zoom/still renewals stay inside
     * their leases; the expensive repair work is split out by
     * {@link #fullPassDue} instead of running every tick.
     */
    public static long heartbeatDelayMs(boolean active, boolean hasStill) {
        if (active) return LEASE_MS;
        return hasStill ? LEASE_MS : IDLE_BACKOFF_MS;
    }

    /**
     * The full repair pass (surface reasserts, corner radius, touch
     * region, refresh-rate probe) runs at most once per
     * {@link #FULL_PASS_MS} while active, and never while exited.
     * Steady-state ticks between full passes perform zero surface
     * transactions: only lease renewals, which are themselves
     * deduped by their own channels.
     */
    public static boolean fullPassDue(boolean active, long nowMs,
            long lastFullPassMs) {
        if (!active) return false;
        return lastFullPassMs <= 0L || nowMs - lastFullPassMs >= FULL_PASS_MS;
    }

    // ---------------------------------------------------------- recovery

    /**
     * Recovery handback writes its inherit/bounds transaction at
     * most once per candidate. Later scan rounds only wait for the
     * handoff to confirm; rewriting inherit every round is the
     * repeated-write pattern that fought the desktop for control.
     * A refused write does not count: it may be retried.
     */
    public static boolean recoveryWriteAllowed(boolean alreadyWritten,
            boolean coreIsMultiWindow, int attempt) {
        if (alreadyWritten) return false;
        return attempt == 0 || coreIsMultiWindow;
    }
}
