package com.jiusis.mistep;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Startup reflection self-check (2026-12-20 audit P3-4): the module
 * reaches ~3,000 reflective call sites / 374 method names, and an OS
 * upgrade breaks them silently one by one. This probes ~30 of the
 * load-bearing class#method targets once per process at attach time
 * and logs a single summary line, so after an upgrade one log line
 * says which lines snapped. Probe only: classes are loaded with
 * initialize=false, methods are looked up by name, nothing is
 * invoked, hooked, or written. Never throws.
 */
final class ReflectionProbe {
    private ReflectionProbe() {}

    // {package, class, method} - method "" means class presence only.
    // Targets are the reflective anchors the hot paths actually use
    // (surface transactions, WCT writes, task/window identity, shell
    // task view, settings entry), grouped by host process.
    private static final String[][] TARGETS = {
        // system_server (android): window/task identity + WCT writes
        {"android", "android.view.SurfaceControl$Transaction", "setMatrix"},
        {"android", "android.view.SurfaceControl$Transaction", "setAlpha"},
        {"android", "android.view.SurfaceControl$Transaction", "setWindowCrop"},
        {"android", "android.view.SurfaceControl$Transaction", "apply"},
        {"android", "android.view.SurfaceControl", "isValid"},
        {"android", "android.window.WindowContainerTransaction", "setBounds"},
        {"android", "android.window.WindowContainerTransaction", "setWindowingMode"},
        {"android", "android.window.WindowContainerTransaction", "setHidden"},
        {"android", "android.window.WindowContainerTransaction", "reorder"},
        {"android", "android.window.WindowOrganizer", "applyTransaction"},
        {"android", "com.android.server.wm.Task", "getWindowingMode"},
        {"android", "com.android.server.wm.WindowContainer", "getParent"},
        {"android", "com.android.server.wm.WindowState", "getDisplayContent"},
        {"android", "com.android.server.wm.DisplayContent", "getDisplayId"},
        {"android", "com.android.server.wm.TaskDisplayArea", ""},
        {"android", "com.android.server.wm.WindowOrganizerController", ""},
        {"android", "android.app.ActivityTaskManager", "getService"},
        {"android", "android.os.ServiceManager", "getService"},
        // SystemUI: shell task view + transitions + control centre
        {"com.android.systemui", "com.android.wm.shell.taskview.TaskView", ""},
        {"com.android.systemui", "com.android.wm.shell.taskview.TaskViewTaskController", ""},
        {"com.android.systemui", "com.android.wm.shell.taskview.TaskViewTransitions", ""},
        {"com.android.systemui", "com.android.wm.shell.ShellTaskOrganizer$TaskListener", ""},
        {"com.android.systemui", "com.android.wm.shell.transition.Transitions$TransitionHandler", ""},
        {"com.android.systemui", "com.android.systemui.SystemUIService", ""},
        {"com.android.systemui", "com.android.systemui.plugins.qs.QSTile$BooleanState", ""},
        {"com.android.systemui", "miui.systemui.controlcenter.qs.tileview.QSTileItemIconView", ""},
        {"com.android.systemui", "android.view.SurfaceControl$Transaction", "setMatrix"},
        {"com.android.systemui", "android.window.WindowContainerTransaction", "setBounds"},
        {"com.android.systemui", "android.app.ActivityThread", "currentApplication"},
        // Settings: native module entry row
        {"com.android.settings", "com.android.settings.MiuiSettings", ""},
        {"com.android.settings", "com.android.settings.MiuiSettings$HeaderAdapter", ""},
        {"com.android.settings", "com.android.settings.MiuiSettings$HeaderViewHolder", ""},
        {"com.android.settings", "com.android.settingslib.display.BrightnessUtils", ""},
    };

    /** One summary line: ok=N/M plus the missing targets, if any. */
    static String probe(String packageName, ClassLoader loader) {
        int total = 0;
        int ok = 0;
        List<String> missing = new ArrayList<>();
        for (String[] target : TARGETS) {
            if (!target[0].equals(packageName)) continue;
            total++;
            if (present(target[1], target[2], loader)) {
                ok++;
            } else {
                missing.add(shortName(target[1])
                        + (target[2].isEmpty() ? "" : "#" + target[2]));
            }
        }
        StringBuilder line = new StringBuilder("MiStepProbe: reflection self-check pkg=")
                .append(packageName)
                .append(" ok=").append(ok).append('/').append(total);
        if (!missing.isEmpty()) line.append(" miss=").append(missing);
        return line.toString();
    }

    private static boolean present(String className, String method, ClassLoader loader) {
        try {
            Class<?> cls = Class.forName(className, false, loader);
            if (method.isEmpty()) return true;
            for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
                for (Method m : c.getDeclaredMethods()) {
                    if (method.equals(m.getName())) return true;
                }
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String shortName(String className) {
        int dot = className.lastIndexOf('.');
        return dot >= 0 ? className.substring(dot + 1) : className;
    }
}
