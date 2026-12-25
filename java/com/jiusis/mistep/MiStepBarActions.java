package com.jiusis.mistep;

import android.app.NotificationManager;
import android.app.UiModeManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.LauncherApps;
import android.content.pm.ShortcutInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.provider.AlarmClock;
import android.provider.Settings;
import android.view.KeyEvent;
import android.widget.Toast;
import java.util.List;
import de.robv.android.xposed.XposedHelpers;

/**
 * Bottom-bar tool actions for the v1.0.41 library. Everything here is
 * best-effort with a visible fallback: a tool that cannot act on this
 * ROM says so instead of failing silently. Runs in SystemUI.
 */
final class MiStepBarActions {
    private MiStepBarActions() {}

    interface Host {
        void onSwapSide();
        void onNavHome();
        void onNavRecents();
        void onLaunchPackage(String pkg);
    }

    static void run(Context context, String toolId, Host host) {
        try {
            switch (toolId == null ? "" : toolId) {
                case "swap_side": host.onSwapSide(); return;
                case "nav_home": host.onNavHome(); return;
                case "nav_recents": host.onNavRecents(); return;
                case "nav_back": injectBack(context); return;
                case "note": launchInMain(context, host, "快速便签",
                        new String[]{"com.miui.notes", "com.android.notes"});
                        return;
                case "app_search": launchInMain(context, host, "应用搜索",
                        new String[]{"com.android.quicksearchbox",
                                "com.miui.voiceassist"}); return;
                case "ringer": cycleRinger(context); return;
                case "dark_mode": toggleDark(context); return;
                case "calculator": launchFirst(context, "计算器",
                        new String[]{"com.miui.calculator", "com.android.calculator2"},
                        new Intent(Intent.ACTION_MAIN)
                                .addCategory("android.intent.category.APP_CALCULATOR")); return;
                case "recorder": launchFirst(context, "录音",
                        new String[]{"com.android.soundrecorder",
                                "com.miui.voicerecorder", "com.android.deskclock"},
                        new Intent("android.provider.MediaStore.RECORD_SOUND")); return;
                case "timer": launchFirst(context, "计时器",
                        new String[]{"com.android.deskclock"},
                        new Intent(AlarmClock.ACTION_SHOW_TIMERS)); return;
                case "dnd": toggleDnd(context); return;
                case "cast": cast(context); return;
                case "lock_screen": lockScreen(context); return;
                default:
                    if (toolId != null && toolId.startsWith("app:")) {
                        host.onLaunchPackage(toolId.substring(4));
                    } else if (toolId != null && toolId.startsWith("shortcut:")) {
                        launchShortcut(context, toolId.substring(9), host);
                    } else {
                        toast(context, "这个工具暂时用不了");
                    }
            }
        } catch (Throwable error) {
            android.util.Log.w("MiStepProbe", "bar tool failed " + toolId, error);
            toast(context, BarCustomPolicy.bottomLabel(toolId) + "暂时用不了");
        }
    }

    private static void toast(Context context, String text) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show();
    }

    /** Notes/search have no reliable launcher entry on HyperOS
     *  (search has none), so a plain startActivity from SystemUI
     *  silently went nowhere. Route through the host main-window
     *  launch, which promotes an existing side task or starts the
     *  package the same way the app rail does. */
    private static void launchInMain(Context context, Host host,
            String label, String[] packages) {
        for (String pkg : packages) {
            try {
                context.getPackageManager().getPackageInfo(pkg, 0);
                android.util.Log.i("MiStepProbe",
                        "bar tool launch in main " + label + " " + pkg);
                host.onLaunchPackage(pkg);
                return;
            } catch (Throwable missing) { }
        }
        toast(context, "没找到" + label + "应用");
    }

    private static void launchFirst(Context context, String label,
            String[] packages, Intent fallback) {
        for (String pkg : packages) {
            Intent launch = context.getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                context.startActivity(launch);
                return;
            }
        }
        if (fallback != null) {
            fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (fallback.resolveActivity(context.getPackageManager()) != null) {
                context.startActivity(fallback);
                return;
            }
        }
        toast(context, "没找到" + label + "应用");
    }

    private static void injectBack(Context context) {
        // SystemUI holds INJECT_EVENTS on HyperOS; if a ROM refuses,
        // say so rather than pretending the press landed.
        long now = SystemClock.uptimeMillis();
        Object input = context.getSystemService(Context.INPUT_SERVICE);
        boolean down = Boolean.TRUE.equals(XposedHelpers.callMethod(input,
                "injectInputEvent",
                new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0), 0));
        boolean up = Boolean.TRUE.equals(XposedHelpers.callMethod(input,
                "injectInputEvent",
                new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0), 0));
        if (!down || !up) toast(context, "返回键注入被系统拒绝");
    }

    private static void cycleRinger(Context context) {
        AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audio == null) { toast(context, "静音/振动暂时用不了"); return; }
        int mode = audio.getRingerMode();
        int next = mode == AudioManager.RINGER_MODE_NORMAL
                ? AudioManager.RINGER_MODE_VIBRATE
                : mode == AudioManager.RINGER_MODE_VIBRATE
                ? AudioManager.RINGER_MODE_SILENT : AudioManager.RINGER_MODE_NORMAL;
        try {
            audio.setRingerMode(next);
        } catch (Throwable refused) {
            // Silent may need DND policy access; vibration still works.
            if (next == AudioManager.RINGER_MODE_SILENT)
                audio.setRingerMode(AudioManager.RINGER_MODE_VIBRATE);
            else throw refused;
        }
        int applied = audio.getRingerMode();
        toast(context, applied == AudioManager.RINGER_MODE_NORMAL ? "响铃"
                : applied == AudioManager.RINGER_MODE_VIBRATE ? "振动" : "静音");
    }

    private static void toggleDark(Context context) {
        UiModeManager ui = (UiModeManager) context.getSystemService(Context.UI_MODE_SERVICE);
        boolean dark = ui != null
                && ui.getNightMode() == UiModeManager.MODE_NIGHT_YES;
        boolean applied = false;
        try {
            if (ui != null) {
                ui.setNightMode(dark ? UiModeManager.MODE_NIGHT_NO
                        : UiModeManager.MODE_NIGHT_YES);
                applied = ui.getNightMode()
                        == (dark ? UiModeManager.MODE_NIGHT_NO : UiModeManager.MODE_NIGHT_YES);
            }
        } catch (Throwable ignored) { }
        if (!applied) {
            // Fallback: open display settings, honestly labelled.
            toast(context, "系统没接受直接切换，已打开显示设置");
            Intent settings = new Intent(Settings.ACTION_DISPLAY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(settings);
        }
    }

    private static void toggleDnd(Context context) {
        NotificationManager nm = (NotificationManager)
                context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || !nm.isNotificationPolicyAccessGranted()) {
            toast(context, "勿扰需要通知策略权限，已打开设置");
            context.startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return;
        }
        int filter = nm.getCurrentInterruptionFilter();
        boolean on = filter != NotificationManager.INTERRUPTION_FILTER_ALL;
        nm.setInterruptionFilter(on ? NotificationManager.INTERRUPTION_FILTER_ALL
                : NotificationManager.INTERRUPTION_FILTER_PRIORITY);
        toast(context, on ? "勿扰已关" : "勿扰已开");
    }

    private static void cast(Context context) {
        try {
            MiStepSystemActions.clickTileSpec(context, "cast", "投屏");
            return;
        } catch (Throwable ignored) { }
        try {
            context.startActivity(new Intent(Settings.ACTION_CAST_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable unavailable) {
            toast(context, "投屏设置打不开");
        }
    }

    private static void lockScreen(Context context) {
        Object power = context.getSystemService(Context.POWER_SERVICE);
        // goToSleep is hidden API; SystemUI may call it. Reflection
        // keeps the build on the public SDK.
        XposedHelpers.callMethod(power, "goToSleep", SystemClock.uptimeMillis());
    }

    private static void launchShortcut(Context context, String encoded, Host host) {
        // Stored form: pkg/shortcutId (both URL-encoded at save time is
        // unnecessary: package and ids contain no '/').
        int slash = encoded.indexOf('/');
        if (slash <= 0) { toast(context, "快捷方式已失效"); return; }
        String pkg = encoded.substring(0, slash);
        String id = encoded.substring(slash + 1);
        LauncherApps launcher = (LauncherApps)
                context.getSystemService(Context.LAUNCHER_APPS_SERVICE);
        if (launcher != null && Build.VERSION.SDK_INT >= 25) {
            try {
                launcher.startShortcut(pkg, id, null, null, Process.myUserHandle());
                return;
            } catch (Throwable refused) {
                android.util.Log.w("MiStepProbe", "shortcut launch refused", refused);
            }
        }
        // Degrade to opening the app itself, and say so.
        toast(context, "快捷方式直达被拒绝，改为打开应用");
        host.onLaunchPackage(pkg);
    }

    /** Deep shortcuts of one package for the custom-shortcut picker;
     *  empty when the ROM/launcher refuses (picker then degrades). */
    static List<ShortcutInfo> shortcutsOf(Context context, String pkg) {
        try {
            LauncherApps launcher = (LauncherApps)
                    context.getSystemService(Context.LAUNCHER_APPS_SERVICE);
            if (launcher == null || Build.VERSION.SDK_INT < 25)
                return java.util.Collections.emptyList();
            LauncherApps.ShortcutQuery query = new LauncherApps.ShortcutQuery()
                    .setPackage(pkg)
                    .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC
                            | LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
                            | LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED);
            List<ShortcutInfo> found = launcher.getShortcuts(query, Process.myUserHandle());
            return found == null ? java.util.Collections.emptyList() : found;
        } catch (Throwable refused) {
            return java.util.Collections.emptyList();
        }
    }

    static ComponentName componentOf(String flat) {
        return flat == null ? null : ComponentName.unflattenFromString(flat);
    }
}
