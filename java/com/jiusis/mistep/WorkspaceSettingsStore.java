package com.jiusis.mistep;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;

/** The module app owns persistence. SystemUI receives only a read-only snapshot. */
final class WorkspaceSettingsStore {
    static final Uri URI = Uri.parse("content://com.jiusis.mistep.settings/options");
    static final String READ = "read", WRITE = "write", HIDDEN = "hidden_buttons",
            SWAP = "swap_mode", ENTRY_GESTURE = "entry_gesture",
            KEEP_ON_LOCK = "keep_on_lock", SCROLL_SIDE_TASKS = "scroll_side_tasks",
            LOCK_HIGH_REFRESH = "lock_high_refresh", IME_NO_SCALE = "ime_no_scale",
            CENTER_STYLE = "center_style", BOTTOM_ORDER = "bottom_order",
            CENTER_TEXT = "center_text", CENTER_METRICS = "center_metrics",
            TOP_WIDGETS = "top_widgets",
            TOP_WIDGETS_SIDE = "top_widgets_side";
    private WorkspaceSettingsStore() {}

    private static SharedPreferences preferences(Context context) {
        return context.createDeviceProtectedStorageContext()
                .getSharedPreferences("workspace_settings", Context.MODE_PRIVATE);
    }

    static WorkspaceOptions read(Context context) {
        SharedPreferences preferences = preferences(context);
        return new WorkspaceOptions(preferences.getInt(HIDDEN, 0), preferences.getInt(SWAP, 0),
                preferences.getInt(ENTRY_GESTURE, WorkspaceOptions.STATUS_BAR_INWARD),
                preferences.getBoolean(KEEP_ON_LOCK, false),
                preferences.getBoolean(SCROLL_SIDE_TASKS, false),
                preferences.getBoolean(LOCK_HIGH_REFRESH, true),
                preferences.getBoolean(IME_NO_SCALE, false),
                preferences.getInt(CENTER_STYLE, BarCustomPolicy.CENTER_BRAND),
                preferences.getString(BOTTOM_ORDER, ""),
                preferences.getString(CENTER_TEXT, "Mi Step"),
                preferences.getString(CENTER_METRICS, BarCustomPolicy.DEFAULT_METRICS),
                preferences.getString(TOP_WIDGETS, ""),
                preferences.getString(TOP_WIDGETS_SIDE, ""));
    }

    static boolean write(Context context, WorkspaceOptions options) {
        if (options.entryGesture != read(context).entryGesture
                && !EntryGesturePolicy.canSelect(options.entryGesture,
                        EntryGestureSettings.lineHidden(context))) return false;
        boolean saved = preferences(context).edit().putInt(HIDDEN, options.hiddenButtons)
                .putInt(SWAP, options.swapMode).putInt(ENTRY_GESTURE, options.entryGesture)
                .putBoolean(KEEP_ON_LOCK, options.keepOnLock)
                .putBoolean(SCROLL_SIDE_TASKS, options.scrollSideTasks)
                .putBoolean(LOCK_HIGH_REFRESH, options.lockHighRefresh)
                .putBoolean(IME_NO_SCALE, options.imeNoScale)
                .putInt(CENTER_STYLE, options.centerStyle)
                .putString(BOTTOM_ORDER, options.bottomOrder)
                .putString(CENTER_TEXT, options.centerText)
                .putString(CENTER_METRICS, options.centerMetrics)
                .putString(TOP_WIDGETS, options.topWidgets)
                .putString(TOP_WIDGETS_SIDE, options.topWidgetsSide).commit();
        if (saved) context.getContentResolver().notifyChange(URI, null);
        return saved;
    }

    static Bundle bundle(WorkspaceOptions options) {
        Bundle result = new Bundle();
        result.putInt(HIDDEN, options.hiddenButtons); result.putInt(SWAP, options.swapMode);
        result.putInt(ENTRY_GESTURE, options.entryGesture);
        result.putBoolean(KEEP_ON_LOCK, options.keepOnLock);
        result.putBoolean(SCROLL_SIDE_TASKS, options.scrollSideTasks);
        result.putBoolean(LOCK_HIGH_REFRESH, options.lockHighRefresh);
        result.putBoolean(IME_NO_SCALE, options.imeNoScale);
        result.putInt(CENTER_STYLE, options.centerStyle);
        result.putString(BOTTOM_ORDER, options.bottomOrder);
        result.putString(CENTER_TEXT, options.centerText);
        result.putString(CENTER_METRICS, options.centerMetrics);
        result.putString(TOP_WIDGETS, options.topWidgets);
        result.putString(TOP_WIDGETS_SIDE, options.topWidgetsSide);
        return result;
    }

    /** Save from SystemUI (bar editors): same restricted provider channel
     *  as reads; the provider re-checks the caller uid. */
    static boolean writeRemote(Context context, WorkspaceOptions options) {
        try {
            Bundle reply = context.getContentResolver().call(URI, WRITE, null, bundle(options));
            return reply != null && reply.getBoolean("saved", false);
        } catch (Exception error) {
            android.util.Log.w("MiStepProbe", "workspace settings remote write failed", error);
            return false;
        }
    }

    static WorkspaceOptions decode(Bundle bundle) {
        if (bundle == null) throw new IllegalArgumentException("Settings provider returned no snapshot");
        return new WorkspaceOptions(bundle.getInt(HIDDEN, 0), bundle.getInt(SWAP, 0),
                bundle.getInt(ENTRY_GESTURE, WorkspaceOptions.STATUS_BAR_INWARD),
                bundle.getBoolean(KEEP_ON_LOCK, false), bundle.getBoolean(SCROLL_SIDE_TASKS, false),
                bundle.getBoolean(LOCK_HIGH_REFRESH, true),
                bundle.getBoolean(IME_NO_SCALE, false),
                bundle.getInt(CENTER_STYLE, BarCustomPolicy.CENTER_BRAND),
                bundle.getString(BOTTOM_ORDER, ""),
                bundle.getString(CENTER_TEXT, "Mi Step"),
                bundle.getString(CENTER_METRICS, BarCustomPolicy.DEFAULT_METRICS),
                bundle.getString(TOP_WIDGETS, ""),
                bundle.getString(TOP_WIDGETS_SIDE, ""));
    }
}

