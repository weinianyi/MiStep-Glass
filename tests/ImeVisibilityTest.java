package com.jiusis.mistep;

import android.graphics.Rect;

/**
 * Regression tests for the keyboard-visibility signal (v1.0.48 batch:
 * keyboard taps leaked to the pill band AND pill long-press/drag died,
 * both from one unreliable switch). Broadcast slot and host-insets
 * slot are single-writer and OR-ed; sequenced broadcasts reject
 * reordering; closing the keyboard must always restore the pill band.
 * Static state is exercised in one monotonic sequence.
 */
public final class ImeVisibilityTest {
    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
    }

    public static void main(String[] args) {
        int[] flips = {0};
        MiStepImeVisibility.setListener(() -> flips[0]++);
        Rect kb = new Rect(0, 1700, 1200, 2670);

        check(!MiStepImeVisibility.visible(), "starts hidden");

        // Insets fallback alone raises and clears its own slot.
        MiStepImeVisibility.updateInsets(true, kb, 1000L);
        check(MiStepImeVisibility.visible(), "insets up -> visible");
        check(MiStepImeVisibility.contains(600, 2000), "contains keyboard point");
        check(!MiStepImeVisibility.contains(600, 1000), "excludes above keyboard");
        MiStepImeVisibility.updateInsets(false, null, 1100L);
        check(!MiStepImeVisibility.visible(), "insets down -> hidden (drag recovers)");

        // Broadcast raises; a reordered older "down" must not clear it.
        MiStepImeVisibility.updateBroadcast(true, kb, 1L, 2000L, "test");
        check(MiStepImeVisibility.visible(), "broadcast up -> visible");
        MiStepImeVisibility.updateBroadcast(false, null, 1L, 1900L, "test");
        check(MiStepImeVisibility.visible(), "stale broadcast down rejected");
        MiStepImeVisibility.updateBroadcast(false, null, 0L, 0L, "test");
        check(MiStepImeVisibility.visible(), "unsequenced down rejected after sequenced");
        MiStepImeVisibility.updateBroadcast(false, null, 2L, 2100L, "test");
        check(!MiStepImeVisibility.visible(), "newer broadcast down -> hidden");

        // Both slots up: either one clearing alone keeps the carve.
        MiStepImeVisibility.updateInsets(true, kb, 3000L);
        MiStepImeVisibility.updateBroadcast(true, kb, 3L, 3100L, "test");
        MiStepImeVisibility.updateInsets(false, null, 3200L);
        check(MiStepImeVisibility.visible(), "broadcast still holds after insets down");

        // Sequenced broadcast down newer than the insets report drops a
        // stale insets "up" (missed dispatch while host hidden): the
        // pill band must recover for long-press/drag.
        MiStepImeVisibility.updateInsets(true, kb, 3300L);
        MiStepImeVisibility.updateBroadcast(false, null, 4L, 3400L, "test");
        check(!MiStepImeVisibility.visible(), "broadcast down clears stale insets up");

        // Insets up observed after that broadcast still works as fallback.
        MiStepImeVisibility.updateInsets(true, kb, 3500L);
        check(MiStepImeVisibility.visible(), "fresh insets up -> visible");
        MiStepImeVisibility.updateInsets(false, null, 3600L);
        check(!MiStepImeVisibility.visible(), "final down -> hidden");

        // Rect is the union while both slots report up.
        MiStepImeVisibility.updateBroadcast(true, new Rect(0, 1800, 1200, 2670),
                5L, 4000L, "test");
        MiStepImeVisibility.updateInsets(true, kb, 4100L);
        Rect union = MiStepImeVisibility.rect();
        check(union.top == 1700 && union.bottom == 2670, "rect union of both slots");
        MiStepImeVisibility.updateBroadcast(false, null, 6L, 4200L, "test");
        check(!MiStepImeVisibility.visible(), "ends hidden");

        check(flips[0] > 0, "listener fired on flips");
        System.out.println("ImeVisibilityTest OK flips=" + flips[0]);
    }
}
