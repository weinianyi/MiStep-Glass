package com.jiusis.mistep;

import android.content.Context;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

/**
 * hide_gesture_line, cached behind a ContentObserver. The gesture
 * spy used to query Settings.Global on every MOVE (keepsEntry ->
 * effectiveEntryGesture), in every app, workspace open or not.
 * First call reads once and arms the observer; later calls are a
 * volatile read, and a settings change refreshes the cache.
 */
final class EntryGestureSettings {
    static final String HIDE_GESTURE_LINE = "hide_gesture_line";
    private static volatile Boolean cached;
    private static volatile boolean observing;
    private EntryGestureSettings() {}

    static boolean lineHidden(Context context) {
        Boolean value = cached;
        if (value != null) return value;
        synchronized (EntryGestureSettings.class) {
            if (cached != null) return cached;
            boolean read = read(context);
            cached = read;
            if (!observing && context != null) {
                try {
                    Context app = context.getApplicationContext();
                    app.getContentResolver().registerContentObserver(
                            Settings.Global.getUriFor(HIDE_GESTURE_LINE), false,
                            new ContentObserver(new Handler(Looper.getMainLooper())) {
                                @Override public void onChange(boolean selfChange) {
                                    cached = read(app);
                                }
                            });
                    observing = true;
                } catch (RuntimeException unavailable) {
                    // Cache still serves; a change is picked up on
                    // process restart, as with any observer failure.
                }
            }
            return read;
        }
    }

    private static boolean read(Context context) {
        try {
            return Settings.Global.getInt(context.getContentResolver(), HIDE_GESTURE_LINE, 0) == 1;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }
}
