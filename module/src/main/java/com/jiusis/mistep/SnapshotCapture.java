package com.jiusis.mistep;

import android.graphics.Bitmap;
import android.graphics.Rect;
import de.robv.android.xposed.XposedHelpers;

/** 1000504: display capture only. The old visual
 *  bridge (never instantiated) is deleted; snapshot precache
 *  and still capture are the live users. */
final class SnapshotCapture {
    private SnapshotCapture() {}

    private static Bitmap bitmapFromCaptureResult(Object result,
            int expectedWidth, int expectedHeight) throws Throwable {
        Object hardware = XposedHelpers.callMethod(result, "getHardwareBuffer");
        try {
            if (Boolean.TRUE.equals(XposedHelpers.callMethod(result, "containsSecureLayers")))
                throw new IllegalStateException("secure scene has no preview");
            Bitmap bitmap = (Bitmap) XposedHelpers.callMethod(result, "asBitmap");
            if (bitmap == null) throw new IllegalStateException("capture has no bitmap");
            // Screenshot buffers are opaque; an undefined alpha
            // channel would make the copy draw translucent/invisible.
            bitmap.setHasAlpha(false);
            // Copy once: the overlay must not retain a hardware buffer or a whole screen.
            Bitmap copy = bitmap.copy(Bitmap.Config.ARGB_8888, false);
            bitmap.recycle();
            if (copy == null || copy.getWidth() != expectedWidth
                    || copy.getHeight() != expectedHeight) {
                if (copy != null) copy.recycle();
                throw new IllegalStateException("capture geometry changed");
            }
            return copy;
        } finally {
            if (hardware != null) XposedHelpers.callMethod(hardware, "close");
        }
    }

    /**
     * 1000494: capture with our own chrome layers excluded
     * (floating ball/capsule overlay, undo bar, badges) so a
     * snapshot never bakes the ball into the placeholder
     * (user 2026-12-23). includeSystemOverlays stays true:
     * the host root itself is a TYPE_APPLICATION_OVERLAY
     * window and the task surfaces live under it, so flipping
     * it off risks excluding the task and capturing black.
     * Exclusion is by exact SurfaceControl instead. When
     * requireExclude is set (chrome overlaps the crop) a
     * missing setExcludeLayers fails the capture rather than
     * returning a dirty frame; the caller keeps the old
     * snapshot / icon fallback and retries later.
     */
    static Bitmap captureRegion(ClassLoader cl, int width, int height, Rect crop,
            Object[] excludeLayers, boolean requireExclude) throws Throwable {
        Class<?> builder = XposedHelpers.findClass(
                "android.window.ScreenCaptureInternal$CaptureArgs$Builder", cl);
        Object args = XposedHelpers.newInstance(builder);
        XposedHelpers.callMethod(args, "setFrameScale", 1f);
        XposedHelpers.callMethod(args, "setIncludeSystemOverlays", true);
        if (excludeLayers != null && excludeLayers.length > 0) {
            try {
                // SurfaceControl[] built reflectively: the
                // element type is the platform class the
                // builder expects, whatever classloader hosts it.
                Class<?> sc;
                try { sc = Class.forName("android.view.SurfaceControl"); }
                catch (Throwable missing) { sc = excludeLayers[0].getClass(); }
                Object array = java.lang.reflect.Array.newInstance(
                        sc, excludeLayers.length);
                for (int i = 0; i < excludeLayers.length; i++)
                    java.lang.reflect.Array.set(array, i, excludeLayers[i]);
                XposedHelpers.callMethod(args, "setExcludeLayers", array);
            } catch (Throwable error) {
                if (requireExclude) throw error;
            }
        } else if (requireExclude) {
            throw new IllegalStateException(
                    "chrome overlaps crop but no exclude layer");
        }
        if(crop!=null)XposedHelpers.callMethod(args,"setSourceCrop",new Rect(crop));
        Class<?> capture = XposedHelpers.findClass("android.window.ScreenCaptureInternal", cl);
        Object listener = XposedHelpers.callStaticMethod(capture, "createSyncCaptureListener");
        Class<?> global = XposedHelpers.findClass("android.view.WindowManagerGlobal", cl);
        Object wm = XposedHelpers.callStaticMethod(global, "getWindowManagerService");
        XposedHelpers.callMethod(wm, "captureDisplay", 0,
                XposedHelpers.callMethod(args, "build"), listener);
        Object result = XposedHelpers.callMethod(listener, "getBuffer");
        if (result == null) throw new IllegalStateException("display capture unavailable");
        return bitmapFromCaptureResult(result,
                crop == null ? width : crop.width(),
                crop == null ? height : crop.height());
    }

}
