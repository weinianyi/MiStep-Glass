package com.jiusis.mistep;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutManager;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.IntConsumer;

/**
 * Quick-open entries (v1.0.65): QS tile + desktop shortcut tap straight
 * into the workspace, for users who find the entry gesture hard.
 *
 * Both entries live in the module app process; the workspace itself is
 * hosted by the SystemUI injection. The bridge is a broadcast guarded
 * by a signature-level permission only this app (same signing key) can
 * hold, so other apps cannot forge an open request. The SystemUI side
 * reuses the exact gesture trigger (toggleOrStart via HostEntry) and
 * ignores the request while the workspace is already active.
 *
 * The transparent OpenWorkspaceActivity is the single tap target for
 * tile, pinned shortcut and the static long-press shortcut. It checks
 * a per-install token (pinned/tile intents carry it; the static
 * shortcut cannot embed a secret, so it is accepted only with the
 * shortcut-enabled switch on) plus the user's enable switches, then
 * broadcasts and finishes immediately without flashing any UI.
 */
final class QuickOpen {
    static final String ACTION_OPEN = "com.jiusis.mistep.OPEN_WORKSPACE";
    static final String ACTION_TILE_SET = "com.jiusis.mistep.TILE_SET";
    static final String EXTRA_TILE_ENABLED = "tile_enabled";
    /** QS spec for our tile: plain custom(...) is the small one-foot tile. */
    static final String TILE_SPEC =
            "custom(com.jiusis.mistep/.WorkspaceTileService)";
    static final String PERMISSION = "com.jiusis.mistep.permission.OPEN_WORKSPACE";
    static final String EXTRA_TOKEN = "quick_open_token";
    static final String EXTRA_SOURCE = "quick_open_source";
    static final String SOURCE_TILE = "tile";
    static final String SOURCE_SHORTCUT = "shortcut";
    static final String SOURCE_STATIC = "static";
    static final String SOURCE_LAUNCHER = "launcher";
    static final String SHORTCUT_ID = "open_workspace";

    private static final String PREFS = "quick_open";
    private static final String KEY_TILE = "tile_enabled";
    private static final String KEY_SHORTCUT = "shortcut_enabled";
    private static final String KEY_TOKEN = "token";

    private QuickOpen() {}

    // ---- pure policy (host-tested) ----
    static final int DECIDE_OPEN = 0, DECIDE_DISABLED = 1, DECIDE_BAD_TOKEN = 2;

    /** Tile taps require the tile switch; shortcut taps the shortcut switch. */
    static int decide(String source, boolean tileEnabled, boolean shortcutEnabled,
                      boolean tokenOk) {
        if (SOURCE_TILE.equals(source)) {
            if (!tileEnabled) return DECIDE_DISABLED;
            return tokenOk ? DECIDE_OPEN : DECIDE_BAD_TOKEN;
        }
        if (SOURCE_SHORTCUT.equals(source)) {
            if (!shortcutEnabled) return DECIDE_DISABLED;
            return tokenOk ? DECIDE_OPEN : DECIDE_BAD_TOKEN;
        }
        // Static long-press shortcut: no secret can be embedded in the
        // APK, so the enable switch is the gate.
        if (SOURCE_STATIC.equals(source))
            return shortcutEnabled ? DECIDE_OPEN : DECIDE_DISABLED;
        // App icon tap (launcher MAIN): enter the workspace while
        // the desktop-icon switch is on (its default). Switch off
        // hides the alias, so a launcher-shaped intent then can
        // only be forged by another app; settings stay reachable
        // via system Settings entry / tile / gesture.
        if (SOURCE_LAUNCHER.equals(source))
            return shortcutEnabled ? DECIDE_OPEN : DECIDE_DISABLED;
        return DECIDE_BAD_TOKEN;
    }

    /** Already in the workspace: opening again is a no-op, never a toggle-off. */
    static boolean shouldTrigger(boolean workspaceActive) {
        return !workspaceActive;
    }

    // ---- persisted switches ----
    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean tileEnabled(Context context) {
        return prefs(context).getBoolean(KEY_TILE, false);
    }

    /**
     * Desktop-icon switch. Default ON: a fresh install (or an upgrade
     * where the switch was never touched) keeps its desktop icon; only
     * an explicit off hides it.
     */
    static boolean shortcutEnabled(Context context) {
        return prefs(context).getBoolean(KEY_SHORTCUT, true);
    }

    /** Pure policy: switch on -> launcher alias enabled (icon shown). */
    static int launcherComponentState(boolean switchOn) {
        return switchOn ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
    }

    /**
     * Apply the switch value to the launcher alias. Called when the
     * settings page opens so an upgrade syncs once to the stored
     * value (explicit off hides, untouched default shows).
     */
    static void syncDesktopIcon(Context context) {
        try {
            context.getPackageManager().setComponentEnabledSetting(
                    new ComponentName(context.getPackageName(),
                            "com.jiusis.mistep.LauncherAlias"),
                    launcherComponentState(shortcutEnabled(context)),
                    PackageManager.DONT_KILL_APP);
        } catch (RuntimeException ignored) {}
    }

    static void setTileEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_TILE, enabled).apply();
        // Disabling the tile service component makes the system drop
        // the tile from the QS panel (the only way an app can remove
        // its own tile); re-enabling restores it for silent re-add.
        try {
            context.getPackageManager().setComponentEnabledSetting(
                    new ComponentName(context, WorkspaceTileService.class),
                    enabled ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                            : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP);
        } catch (RuntimeException ignored) {}
        if (enabled) {
            try {
                android.service.quicksettings.TileService.requestListeningState(context,
                        new ComponentName(context, WorkspaceTileService.class));
            } catch (RuntimeException ignored) {}
        }
    }

    static void setShortcutEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_SHORTCUT, enabled).apply();
        // Off hides the desktop (launcher) icon itself via the alias
        // component state: no trip to the desktop, not an uninstall.
        // The app stays reachable from system Settings / tile / gesture.
        syncDesktopIcon(context);
        // Legacy pinned shortcuts from earlier versions grey out too.
        try {
            ShortcutManager manager = context.getSystemService(ShortcutManager.class);
            if (manager == null) return;
            if (enabled) manager.enableShortcuts(Collections.singletonList(SHORTCUT_ID));
            else manager.disableShortcuts(Collections.singletonList(SHORTCUT_ID),
                    "快捷方式已关闭，可长按删除此图标");
        } catch (RuntimeException ignored) {}
    }

    static String token(Context context) {
        SharedPreferences p = prefs(context);
        String token = p.getString(KEY_TOKEN, null);
        if (token == null || token.isEmpty()) {
            token = UUID.randomUUID().toString();
            p.edit().putString(KEY_TOKEN, token).apply();
        }
        return token;
    }

    static boolean tokenMatches(Context context, String presented) {
        return presented != null && java.security.MessageDigest.isEqual(
                presented.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                token(context).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /**
     * Source is derived from the intent shape, not trusted from an
     * extra alone: a launcher tap is ACTION_MAIN (the alias filter),
     * and an explicit extra claiming "launcher" on any other action
     * is a forgery. Static-shortcut intents keep their extra (the
     * shortcut XML cannot embed the token; switch + rate limit gate
     * that path instead).
     */
    static String resolveSource(String action, String extra) {
        if (Intent.ACTION_MAIN.equals(action)) return SOURCE_LAUNCHER;
        if (SOURCE_LAUNCHER.equals(extra)) return null;
        return extra;
    }

    // Static/launcher paths carry no token, so any app can replay
    // them; cap accepted opens to one per second (persisted, so a
    // process restart does not reset the window). Token-bearing
    // tile/shortcut taps are exempt. A human double-tap inside the
    // window is a no-op anyway: the workspace is already opening.
    private static final String KEY_LAST_OPEN = "last_unauth_open_ms";
    static final long UNAUTH_OPEN_MIN_INTERVAL_MS = 1000L;

    static boolean tryAcquireUnauthenticatedOpen(Context context, String source) {
        if (!SOURCE_STATIC.equals(source) && !SOURCE_LAUNCHER.equals(source))
            return true;
        SharedPreferences p = prefs(context);
        long now = System.currentTimeMillis();
        long last = p.getLong(KEY_LAST_OPEN, 0L);
        if (now - last < UNAUTH_OPEN_MIN_INTERVAL_MS) return false;
        p.edit().putLong(KEY_LAST_OPEN, now).apply();
        return true;
    }

    // ---- tap target ----
    static Intent openIntent(Context context, String source) {
        Intent intent = new Intent(context, OpenWorkspaceActivity.class);
        intent.setAction(ACTION_OPEN);
        intent.putExtra(EXTRA_SOURCE, source);
        if (!SOURCE_STATIC.equals(source))
            intent.putExtra(EXTRA_TOKEN, token(context));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        return intent;
    }

    static PendingIntent openPendingIntent(Context context, String source) {
        return PendingIntent.getActivity(context, source.hashCode(),
                openIntent(context, source),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Fire the guarded broadcast the SystemUI injection listens for. */
    static void requestOpen(Context context) {
        Intent intent = new Intent(ACTION_OPEN).setPackage("com.android.systemui");
        context.sendBroadcast(intent);
    }

    // ---- silent tile add/remove (settings subpage) ----
    /**
     * Pure policy for the sysui_qs_tiles list. Enabling appends our
     * small-tile spec (or normalizes an existing variant in place so
     * the user's ordering survives); disabling removes every variant.
     * Returns null when there is no list to edit (caller must not
     * invent one and wipe the system defaults).
     */
    static String tileListWith(String current, boolean enabled) {
        if (current == null || current.trim().isEmpty()) return null;
        List<String> specs = new ArrayList<>();
        for (String part : current.split(",")) {
            String spec = part.trim();
            if (!spec.isEmpty()) specs.add(spec);
        }
        boolean found = false;
        for (int i = specs.size() - 1; i >= 0; i--) {
            if (specs.get(i).contains("WorkspaceTileService")) {
                if (enabled && !found) {
                    specs.set(i, TILE_SPEC);
                    found = true;
                } else {
                    specs.remove(i);
                }
            }
        }
        if (enabled && !found) specs.add(TILE_SPEC);
        return String.join(",", specs);
    }

    /**
     * Ask the SystemUI injection to add/remove the tile silently by
     * editing sysui_qs_tiles itself (HyperOS control center reads the
     * same list). No system confirmation dialog, no size picker: the
     * plain custom spec is the small one-foot tile. Result 1 = done,
     * 0 = SystemUI side unavailable/failed (caller says so honestly).
     */
    static void requestSilentTile(Context context, boolean enabled, IntConsumer result) {
        Intent intent = new Intent(ACTION_TILE_SET).setPackage("com.android.systemui");
        intent.putExtra(EXTRA_TILE_ENABLED, enabled);
        BroadcastReceiver done = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                result.accept(getResultCode() == 1 ? 1 : 0);
            }
        };
        try {
            context.sendOrderedBroadcast(intent, PERMISSION, done,
                    new Handler(Looper.getMainLooper()), 0, null, null);
        } catch (RuntimeException e) {
            result.accept(0);
        }
    }
}
