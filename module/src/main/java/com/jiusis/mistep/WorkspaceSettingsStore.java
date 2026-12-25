package com.jiusis.mistep;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;

/** The module app owns persistence. SystemUI receives only a read-only snapshot. */
final class WorkspaceSettingsStore {
    static final Uri URI = Uri.parse("content://com.jiusis.mistep.settings/options");
    static final String READ = "read", WRITE = "write", WRITE_FIELDS = "write_fields",
            PICK_TOKEN = "pick_token", HIDDEN = "hidden_buttons",
            SWAP = "swap_mode", ENTRY_GESTURE = "entry_gesture",
            KEEP_ON_LOCK = "keep_on_lock", SCROLL_SIDE_TASKS = "scroll_side_tasks",
            LOCK_HIGH_REFRESH = "lock_high_refresh", IME_NO_SCALE = "ime_no_scale",
            CENTER_STYLE = "center_style", BOTTOM_ORDER = "bottom_order",
            CENTER_TEXT = "center_text", CENTER_METRICS = "center_metrics",
            TOP_WIDGETS = "top_widgets",
            TOP_WIDGETS_SIDE = "top_widgets_side",
            TOP_WIDGETS_MUSIC = "top_widgets_music",
            SIDE_DOCK = "side_dock",
            BALL_STATE = "ball_state",
            CORNER_TOP = "corner_top_radius",
            CORNER_MAIN = "corner_main_radius",
            CORNER_CELL = "corner_cell_radius",
            CORNER_ANTI_CLIP = "corner_anti_clip",
            CORNER_HIDE_BORDERS = "corner_hide_borders",
            ANTI_BURN = "anti_burn",
            LYRIC_CONFIG = "lyric_config";
    private WorkspaceSettingsStore() {}

    private static SharedPreferences preferences(Context context) {
        return context.createDeviceProtectedStorageContext()
                .getSharedPreferences("workspace_settings", Context.MODE_PRIVATE);
    }

    /** 1000651 lyric config lives beside options (own key,
     *  whole-table writes never clobber it). */
    static String readLyricConfig(Context context) {
        return preferences(context).getString(LYRIC_CONFIG, "");
    }
    static boolean writeLyricConfig(Context context, String value) {
        Bundle fields = new Bundle();
        fields.putString(LYRIC_CONFIG, value == null ? "" : value);
        return writeFields(context, fields);
    }
    static String lyricConfigFromBundle(Bundle bundle) {
        return bundle == null ? "" : bundle.getString(LYRIC_CONFIG, "");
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
                preferences.getString(TOP_WIDGETS_SIDE, ""),
                preferences.getBoolean(SIDE_DOCK, true),
                preferences.getString(BALL_STATE, ""),
                preferences.getInt(CORNER_TOP, -1),
                preferences.getInt(CORNER_MAIN, -1),
                preferences.getInt(CORNER_CELL, -1),
                preferences.getBoolean(CORNER_ANTI_CLIP, true),
                preferences.getBoolean(CORNER_HIDE_BORDERS, false),
                preferences.getBoolean(ANTI_BURN, true),
                preferences.getString(TOP_WIDGETS_MUSIC, ""));
    }

    // 1000481 C2: every store write serializes on one lock;
    // field writes touch only the keys present, so a stale
    // whole-table snapshot can no longer resurrect a ball
    // the user just switched off (or vice versa).
    private static final Object WRITE_LOCK = new Object();

    static boolean writeFields(Context context, Bundle fields) {
        synchronized (WRITE_LOCK) {
            SharedPreferences.Editor editor = preferences(context).edit();
            for (String key : fields.keySet()) {
                Object value = fields.get(key);
                if (value instanceof Integer) editor.putInt(key, (Integer) value);
                else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
                else if (value instanceof String) editor.putString(key, (String) value);
            }
            boolean saved = editor.commit();
            if (saved) context.getContentResolver().notifyChange(URI, null);
            return saved;
        }
    }

    static boolean write(Context context, WorkspaceOptions options) {
        synchronized (WRITE_LOCK) {
            return writeLocked(context, options);
        }
    }

    private static boolean writeLocked(Context context, WorkspaceOptions options) {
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
                .putString(TOP_WIDGETS_SIDE, options.topWidgetsSide)
                .putString(TOP_WIDGETS_MUSIC, options.topWidgetsMusic)
                .putBoolean(SIDE_DOCK, options.sideDock)
                .putString(BALL_STATE, options.ballState)
                .putInt(CORNER_TOP, options.topRadius)
                .putInt(CORNER_MAIN, options.mainRadius)
                .putInt(CORNER_CELL, options.cellRadius)
                .putBoolean(CORNER_ANTI_CLIP, options.antiClip)
                .putBoolean(CORNER_HIDE_BORDERS, options.hideBorders)
                .putBoolean(ANTI_BURN, options.antiBurn).commit();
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
        result.putString(TOP_WIDGETS_MUSIC, options.topWidgetsMusic);
        result.putBoolean(SIDE_DOCK, options.sideDock);
        result.putString(BALL_STATE, options.ballState);
        result.putInt(CORNER_TOP, options.topRadius);
        result.putInt(CORNER_MAIN, options.mainRadius);
        result.putInt(CORNER_CELL, options.cellRadius);
        result.putBoolean(CORNER_ANTI_CLIP, options.antiClip);
        result.putBoolean(CORNER_HIDE_BORDERS, options.hideBorders);
        result.putBoolean(ANTI_BURN, options.antiBurn);
        return result;
    }

    /** Save from SystemUI (bar editors): same restricted provider channel
     *  as reads; the provider re-checks the caller uid. */
    static boolean writeRemote(Context context, WorkspaceOptions options) {
        return writeRemote(context, options, false);
    }

    /** preserveBallState: bar-editor whole-table saves must not
     *  overwrite ball_state, which saveBallState/settings own. */
    static boolean writeRemote(Context context, WorkspaceOptions options,
            boolean preserveBallState) {
        try {
            Bundle extras = bundle(options);
            if (preserveBallState) extras.putBoolean("preserve_ball_state", true);
            Bundle reply = context.getContentResolver().call(URI, WRITE, null, extras);
            return reply != null && reply.getBoolean("saved", false);
        } catch (Exception error) {
            MiStepLog.w( "workspace settings remote write failed", error);
            return false;
        }
    }

    static boolean writeRemoteBallState(Context context, String ballState) {
        try {
            Bundle fields = new Bundle();
            fields.putString(BALL_STATE, ballState);
            Bundle reply = context.getContentResolver().call(
                    URI, WRITE_FIELDS, null, fields);
            return reply != null && reply.getBoolean("saved", false);
        } catch (Exception error) {
            MiStepLog.w("workspace ball state remote write failed", error);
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
                bundle.getString(TOP_WIDGETS_SIDE, ""),
                bundle.getBoolean(SIDE_DOCK, true),
                bundle.getString(BALL_STATE, ""),
                bundle.getInt(CORNER_TOP, -1),
                bundle.getInt(CORNER_MAIN, -1),
                bundle.getInt(CORNER_CELL, -1),
                bundle.getBoolean(CORNER_ANTI_CLIP, true),
                bundle.getBoolean(CORNER_HIDE_BORDERS, false),
                bundle.getBoolean(ANTI_BURN, true),
                bundle.getString(TOP_WIDGETS_MUSIC, ""));
    }
}

