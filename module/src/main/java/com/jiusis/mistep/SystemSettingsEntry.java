package com.jiusis.mistep;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.ImageView;
import android.widget.Toast;
import java.util.List;
import de.robv.android.xposed.XC_MethodHook;

import de.robv.android.xposed.XposedHelpers;

/** One native homepage row. Settings owns its adapter, theme and navigation. */
final class SystemSettingsEntry {
    private static final long ID = 0x6d737465L;
    private static boolean reported;
    private static Drawable.ConstantState iconState;
    // Original icon geometry per recycled holder view, captured before
    // our first resize. RecyclerView reuses holders across rows, so a
    // non-MiStep row bound into a holder that once showed our 44dp box
    // must get its native layout params / scale type back (the
    // "privacy row icon grew" report); without the else-restore the
    // pollution sticks to whichever row inherits the holder.
    private static final java.util.Map<ImageView, Object[]> ORIGINALS =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private static void captureOriginal(ImageView view) {
        if (ORIGINALS.containsKey(view)) return;
        android.view.ViewGroup.LayoutParams lp = view.getLayoutParams();
        ORIGINALS.put(view, new Object[]{
                lp == null ? null : lp.width,
                lp == null ? null : lp.height,
                view.getScaleType(), view.getAdjustViewBounds()});
    }

    private static void restoreOriginal(ImageView view) {
        Object[] original = ORIGINALS.get(view);
        if (original == null) return;
        android.view.ViewGroup.LayoutParams lp = view.getLayoutParams();
        if (lp != null && original[0] != null) {
            lp.width = (Integer) original[0];
            lp.height = (Integer) original[1];
            view.setLayoutParams(lp);
        }
        view.setScaleType((ImageView.ScaleType) original[2]);
        view.setAdjustViewBounds((Boolean) original[3]);
    }

    static void install(ClassLoader loader) {
        try {
            Class<?> settings = XposedHelpers.findClass("com.android.settings.MiuiSettings", loader);
            Class<?> header = XposedHelpers.findClass(
                    "com.android.settingslib.miuisettings.preference.PreferenceActivity$Header", loader);
            installIcon(loader, header);
            XposedHelpers.findAndHookMethod(settings, "updateHeaderList", List.class, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.hasThrowable() || !(param.thisObject instanceof Activity)) return;
                    try {
                        @SuppressWarnings("unchecked") List<Object> rows = (List<Object>) param.args[0];
                        if (rows == null) return;
                        for (Object row : rows)
                            if (XposedHelpers.getLongField(row, "id") == ID) return;
                        Activity activity = (Activity) param.thisObject;
                        Object entry = XposedHelpers.newInstance(header);
                        XposedHelpers.setLongField(entry, "id", ID);
                        XposedHelpers.setObjectField(entry, "key", "mistep_settings");
                        XposedHelpers.setObjectField(entry, "title", "MiStep-Glass");
                        XposedHelpers.setObjectField(entry, "summary", "按钮显示、主副交换与运行日志");
                        XposedHelpers.setObjectField(entry, "intent", intent());
                        int icon = activity.getResources().getIdentifier(
                                "ic_my_device", "drawable", "com.android.settings");
                        XposedHelpers.setIntField(entry, "iconRes", icon);
                        // A separate native card immediately after the device card.
                        XposedHelpers.setIntField(entry, "groupId", (int) ID);
                        int device = activity.getResources().getIdentifier("my_device", "id", "com.android.settings");
                        int position = rows.size();
                        for (int i = 0; i < rows.size(); i++) {
                            if (device != 0 && XposedHelpers.getLongField(rows.get(i), "id") == device) {
                                position = i + 1;
                                break;
                            }
                        }
                        rows.add(position, entry);
                        if (!reported) {
                            reported = true;
                            MiStepLog.i("native system Settings entry inserted");
                        }
                    } catch (Throwable error) {
                        MiStepLog.i("Settings entry unavailable: " + error);
                    }
                }
            });
            XposedHelpers.findAndHookMethod(settings, "onHeaderClick", header, int.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args[0] == null || XposedHelpers.getLongField(param.args[0], "id") != ID) return;
                    Activity activity = (Activity) param.thisObject;
                    try {
                        activity.startActivity(intent());
                    } catch (RuntimeException error) {
                        Toast.makeText(activity, "无法打开 MiStep-Glass 设置，请确认模块已安装", Toast.LENGTH_SHORT).show();
                        MiStepLog.i("Settings entry launch failed: " + error);
                    }
                    param.setResult(null);
                }
            });
            MiStepLog.i("native system Settings entry hooks installed");
        } catch (Throwable error) {
            MiStepLog.i("system Settings entry hooks unavailable: " + error);
        }
    }

    private static void installIcon(ClassLoader loader, Class<?> header) {
        try {
            Class<?> adapter = XposedHelpers.findClass("com.android.settings.MiuiSettings$HeaderAdapter", loader);
            Class<?> holder = XposedHelpers.findClass("com.android.settings.MiuiSettings$HeaderViewHolder", loader);
            XposedHelpers.findAndHookMethod(adapter, "setIcon", holder, header, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.hasThrowable() || param.args[0] == null || param.args[1] == null) return;
                    try {
                        ImageView view = (ImageView) XposedHelpers.getObjectField(param.args[0], "icon");
                        if (view == null) return;
                        // Native setIcon already ran: drawable/visibility
                        // are fresh for this row either way. Only the
                        // geometry we mutate needs the two-way treatment.
                        captureOriginal(view);
                        if (XposedHelpers.getLongField(param.args[1], "id") != ID) {
                            restoreOriginal(view);
                            return;
                        }
                        if (iconState == null) {
                            Resources resources = view.getContext().getPackageManager()
                                    .getResourcesForApplication("com.jiusis.mistep");
                            int id = resources.getIdentifier("ic_settings_mistep", "drawable", "com.jiusis.mistep");
                            iconState = resources.getDrawable(id, null).getConstantState();
                        }
                        if (iconState != null) {
                            view.setImageDrawable(iconState.newDrawable(view.getResources()));
                            // Cap at the same ~44dp box as native rows
                            // (WLAN etc.); the raw PNG intrinsic size
                            // otherwise overflows the card and covers text.
                            float density = view.getResources().getDisplayMetrics().density;
                            int box = Math.round(44 * density);
                            android.view.ViewGroup.LayoutParams lp = view.getLayoutParams();
                            if (lp != null) { lp.width = box; lp.height = box; view.setLayoutParams(lp); }
                            view.setScaleType(ImageView.ScaleType.FIT_CENTER);
                            view.setAdjustViewBounds(true);
                            view.setVisibility(View.VISIBLE);
                        }
                    } catch (Throwable error) {
                        MiStepLog.i("Settings entry icon unavailable: " + error);
                    }
                }
            });
        } catch (Throwable error) {
            MiStepLog.i("Settings entry icon hook unavailable: " + error);
        }
    }

    private static Intent intent() {
        return new Intent().setClassName("com.jiusis.mistep", "com.jiusis.mistep.SettingsActivity");
    }
}
