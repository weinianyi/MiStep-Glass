package com.jiusis.mistep;

/** v1.0.65 quick-open gates: switches, token, already-active no-op. */
public final class QuickOpenPolicyTest {
    private static int checks;
    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    public static void main(String[] args) {
        // Tile: needs tile switch on and a valid token.
        check(QuickOpen.decide(QuickOpen.SOURCE_TILE, true, false, true)
                == QuickOpen.DECIDE_OPEN, "tile on + token opens");
        check(QuickOpen.decide(QuickOpen.SOURCE_TILE, false, true, true)
                == QuickOpen.DECIDE_DISABLED, "tile switch off blocks even with token");
        check(QuickOpen.decide(QuickOpen.SOURCE_TILE, true, true, false)
                == QuickOpen.DECIDE_BAD_TOKEN, "tile bad token rejected");

        // Pinned shortcut: needs shortcut switch on and a valid token.
        check(QuickOpen.decide(QuickOpen.SOURCE_SHORTCUT, false, true, true)
                == QuickOpen.DECIDE_OPEN, "shortcut on + token opens");
        check(QuickOpen.decide(QuickOpen.SOURCE_SHORTCUT, true, false, true)
                == QuickOpen.DECIDE_DISABLED, "shortcut switch off blocks");
        check(QuickOpen.decide(QuickOpen.SOURCE_SHORTCUT, true, true, false)
                == QuickOpen.DECIDE_BAD_TOKEN, "shortcut bad token rejected");

        // Static long-press shortcut: switch is the gate (no embedded secret).
        check(QuickOpen.decide(QuickOpen.SOURCE_STATIC, false, true, false)
                == QuickOpen.DECIDE_OPEN, "static opens when shortcut switch on");
        check(QuickOpen.decide(QuickOpen.SOURCE_STATIC, true, false, true)
                == QuickOpen.DECIDE_DISABLED, "static blocked when shortcut switch off");

        // App icon tap (launcher MAIN): always opens, switches don't gate it.
        check(QuickOpen.decide(QuickOpen.SOURCE_LAUNCHER, false, false, false)
                == QuickOpen.DECIDE_OPEN, "launcher tap always opens");

        // Unknown/missing source never opens.
        check(QuickOpen.decide(null, true, true, true)
                == QuickOpen.DECIDE_BAD_TOKEN, "null source rejected");
        check(QuickOpen.decide("other", true, true, true)
                == QuickOpen.DECIDE_BAD_TOKEN, "unknown source rejected");

        // Already in workspace: no-op, never toggle-off.
        check(QuickOpen.shouldTrigger(false), "inactive workspace triggers open");
        check(!QuickOpen.shouldTrigger(true), "active workspace ignores quick-open");

        // Desktop icon switch: on shows launcher alias, off hides it.
        check(QuickOpen.launcherComponentState(true)
                == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                "switch on shows desktop icon");
        check(QuickOpen.launcherComponentState(false)
                == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                "switch off hides desktop icon");

        // Silent tile list editing (sysui_qs_tiles): append small spec,
        // normalize variants in place, remove on disable, never invent.
        check(("wifi,bt," + QuickOpen.TILE_SPEC).equals(
                QuickOpen.tileListWith("wifi,bt", true)), "tile appended");
        check(("wifi," + QuickOpen.TILE_SPEC + ",bt").equals(QuickOpen.tileListWith(
                "wifi,custom(com.jiusis.mistep/com.jiusis.mistep.WorkspaceTileService),bt",
                true)), "tile variant normalized in place");
        check("wifi,bt".equals(QuickOpen.tileListWith(
                "wifi," + QuickOpen.TILE_SPEC + ",bt", false)), "tile removed");
        check(QuickOpen.tileListWith(null, true) == null, "no list invented");
        check(QuickOpen.tileListWith("", false) == null, "empty list untouched");
        check(QuickOpen.TILE_SPEC.equals(
                "custom(com.jiusis.mistep/.WorkspaceTileService)"),
                "small one-foot tile spec");

        System.out.println("QuickOpenPolicy: " + checks + " checks passed");
    }
}
