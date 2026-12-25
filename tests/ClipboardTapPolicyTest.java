package com.jiusis.mistep;

/** v1.0.35: clipboard panel outside-tap close decision. */
public final class ClipboardTapPolicyTest {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    public static void main(String[] args) {
        int[] panel = {100, 600, 1100, 1000};
        int[] pill = {20, 2506, 1180, 2659};
        // Inside panel (close X / trash area): never closes here.
        check(!ClipboardTapPolicy.closesOnDown(panel, 1050, 650, pill), "x inside");
        check(!ClipboardTapPolicy.closesOnDown(panel, 900, 650, pill), "trash inside");
        check(!ClipboardTapPolicy.closesOnDown(panel, 100, 600, pill), "corner inside");
        // Outside panel: closes.
        check(ClipboardTapPolicy.closesOnDown(panel, 600, 1500, pill), "main below");
        check(ClipboardTapPolicy.closesOnDown(panel, 600, 300, pill), "top above");
        check(ClipboardTapPolicy.closesOnDown(panel, 50, 800, pill), "side left");
        check(ClipboardTapPolicy.closesOnDown(panel, 1100, 800, pill), "right edge out");
        // Pill band exempt: pill tap toggles through the pill path.
        check(!ClipboardTapPolicy.closesOnDown(panel, 400, 2582, pill), "pill exempt");
        // Tablet (no pill): outside still closes, inside does not.
        check(ClipboardTapPolicy.closesOnDown(panel, 600, 1500, null), "tablet outside");
        check(!ClipboardTapPolicy.closesOnDown(panel, 600, 800, null), "tablet inside");
        // No panel: never.
        check(!ClipboardTapPolicy.closesOnDown(null, 600, 1500, pill), "no panel");
        System.out.println("ClipboardTapPolicyTest OK");
    }
}
