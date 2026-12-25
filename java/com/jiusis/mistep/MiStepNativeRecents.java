package com.jiusis.mistep;

import java.lang.ref.WeakReference;
import java.util.function.BooleanSupplier;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/** Request native overview through SystemUI's existing CommandQueue. */
final class MiStepNativeRecents {
    private static WeakReference<Object> queue = new WeakReference<>(null);
    private static boolean installed;
    private MiStepNativeRecents() {}

    static void install(ClassLoader loader) {
        if (installed) return;
        try {
            Class<?> type = XposedHelpers.findClass(
                    "com.android.systemui.statusbar.CommandQueue", loader);
            if (!ShellCompat.hasMethod(type, "showRecentApps", 1))
                throw new IllegalStateException("native showRecentApps unavailable");
            XposedBridge.hookAllConstructors(type, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!param.hasThrowable()) queue = new WeakReference<>(param.thisObject);
                }
            });
            // Diagnostic: does the native swipe-hold recents entry reach
            // SystemUI CommandQueue at all on HyperOS, or is it rerouted
            // inside MiuiHome? Log only; behavior unchanged.
            for (String name : new String[]{"showRecentApps", "toggleRecentApps"}) {
                try {
                    XposedBridge.hookAllMethods(type, name, new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam param) {
                            XposedBridge.log("[MiStep] native recents entry " + name
                                    + " args=" + java.util.Arrays.toString(param.args));
                        }
                    });
                } catch (Throwable ignored) {}
            }
            installed = true;
        } catch (Throwable error) {
            XposedBridge.log("[MiStep] native overview bridge unavailable: " + error);
        }
    }

    private static long lastShowAt;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static boolean show() { return show(null); }

    /**
     * v1.0.27 (device diagnostics 2026-12-13): CommandQueue
     * showRecentApps(false) was called 20x with requested=true yet no
     * overview ever appeared and the home task stayed invisible: on
     * HyperOS that entry is a no-op (MiuiHome only implements the
     * toggle/overview-toggle path). Escalate entries with visibility
     * confirmation: CommandQueue.toggleRecentApps, then
     * IStatusBarService.toggleRecentApps, then showRecentApps(true).
     * Dedupe repeats (hold fired 40x vs 24 armed) so a toggle cannot
     * close the overview it just opened.
     */
    static boolean show(BooleanSupplier overviewVisible) {
        long now = SystemClock.uptimeMillis();
        if (now - lastShowAt < 2000) {
            XposedBridge.log("[MiStep] recents show deduped");
            return true;
        }
        lastShowAt = now;
        boolean ok = tryEntry(0);
        if (ok && overviewVisible != null) scheduleCheck(1, overviewVisible);
        return ok;
    }

    private static void scheduleCheck(int nextEntry, BooleanSupplier visible) {
        MAIN.postDelayed(() -> {
            boolean seen = false;
            try { seen = visible.getAsBoolean(); } catch (Throwable ignored) {}
            XposedBridge.log("[MiStep] recents visibility check entry=" + (nextEntry - 1)
                    + " visible=" + seen);
            if (!seen && nextEntry <= 2) {
                if (tryEntry(nextEntry)) scheduleCheck(nextEntry + 1, visible);
            }
        }, 700);
    }

    private static boolean tryEntry(int entry) {
        try {
            Object current = queue.get();
            if (entry == 0 && current != null) {
                XposedHelpers.callMethod(current, "toggleRecentApps");
                XposedBridge.log("[MiStep] recents via CommandQueue.toggleRecentApps");
                return true;
            }
            if (entry == 2 && current != null) {
                XposedHelpers.callMethod(current, "showRecentApps", true);
                XposedBridge.log("[MiStep] recents via CommandQueue.showRecentApps(true)");
                return true;
            }
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Object binder = XposedHelpers.callStaticMethod(sm, "getService", "statusbar");
            Class<?> stub = Class.forName("com.android.internal.statusbar.IStatusBarService$Stub");
            Object service = XposedHelpers.callStaticMethod(stub, "asInterface", binder);
            XposedHelpers.callMethod(service, "toggleRecentApps");
            XposedBridge.log("[MiStep] recents via IStatusBarService.toggleRecentApps entry=" + entry);
            return true;
        } catch (Throwable error) {
            XposedBridge.log("[MiStep] recents entry " + entry + " failed: " + error);
            return entry < 2 && tryEntry(entry + 1);
        }
    }
}
