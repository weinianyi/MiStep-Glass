package com.jiusis.mistep;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Gate entry (second xposed_init line, gate D): logs the
 * build-injected versionCode - the only version marker this entry
 * prints, so it can never drift from the package - and the
 * reflection self-check summary. Read-only: installs no hooks,
 * changes no behaviour, and swallows every failure so it can never
 * take a host process down with it.
 */
public class GateEntry implements IXposedHookLoadPackage {
    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            XposedBridge.log("MiStepProbe: gate attached pkg=" + lpparam.packageName
                    + " build=" + BuildInfo.VERSION_CODE);
            XposedBridge.log(ReflectionProbe.probe(
                    lpparam.packageName, lpparam.classLoader));
        } catch (Throwable ignored) {
            // Diagnostics must never break the host process.
        }
    }
}
