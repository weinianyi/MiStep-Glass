package com.jiusis.mistep;

/** v1.0.69 external Activity (call/bubble) arrival gate. */
public final class IncomingActivityPolicyTest {
    private static int checks;
    private static void check(boolean v, String n) {
        if (!v) throw new AssertionError(n);
        checks++;
    }

    public static void main(String[] args) {
        // Active workspace, focused side task, new topActivity: promote.
        check(IncomingActivityPolicy.decide(true, false, true, true, true, 6, true, true, false)
                == IncomingActivityPolicy.PROMOTE_TO_MAIN, "active external arrival promotes");
        // Exited with retained task: release it to fullscreen.
        check(IncomingActivityPolicy.decide(false, true, true, true, true, 6, true, true, false)
                == IncomingActivityPolicy.RELEASE_RETAINED, "retained external arrival releases");
        // Passive side task (unfocused) internal change: no-op.
        check(IncomingActivityPolicy.decide(true, false, true, true, false, 6, true, true, false)
                == IncomingActivityPolicy.NONE, "unfocused change ignored");
        // Same topActivity re-report: no-op.
        check(IncomingActivityPolicy.decide(true, false, true, true, true, 6, false, true, false)
                == IncomingActivityPolicy.NONE, "same top ignored");
        // First bind (no previous top): no-op, avoids entry false trigger.
        check(IncomingActivityPolicy.decide(true, false, true, true, true, 6, true, false, false)
                == IncomingActivityPolicy.NONE, "first bind ignored");
        // Fullscreen already: native paths own it.
        check(IncomingActivityPolicy.decide(true, false, true, true, true, 1, true, true, false)
                == IncomingActivityPolicy.NONE, "mode1 ignored");
        // Busy transfer/promotion: never fight the state machine.
        check(IncomingActivityPolicy.decide(true, false, true, true, true, 6, true, true, true)
                == IncomingActivityPolicy.NONE, "busy ignored");
        // Still cell is hidden (visible=false) yet external arrival promotes.
        check(IncomingActivityPolicy.decide(true, false, true, false, true, 6, true, true, false, true)
                == IncomingActivityPolicy.PROMOTE_TO_MAIN, "still external arrival promotes");
        check(IncomingActivityPolicy.decide(true, false, true, false, false, 6, true, true, false, true)
                == IncomingActivityPolicy.NONE, "still unfocused change ignored");
        System.out.println("IncomingActivityPolicy: " + checks + " checks passed");
    }
}
