package com.jiusis.mistep;

import android.graphics.Insets;
import android.graphics.Rect;
import android.view.WindowInsets;
import java.util.function.Consumer;
import de.robv.android.xposed.XposedHelpers;

/**
 * Full-width keyboard support for the "输入法不跟随缩放" switch.
 *
 * Idea borrowed from OneStepLite's approach (non-commercial licence,
 * no code copied): returning FALSE from shouldMagnify alone is not
 * enough. While the IME stays parented to the focused app, its
 * surface inherits the app leash crop, so the keyboard renders at
 * native size but is clipped to the main window. The keyboard only
 * becomes truly full width when three things happen together:
 *   1. the IME is detached from the app and parented to the
 *      display-level placeholder surface,
 *   2. its layer is a plain display layer instead of a relative
 *      layer anchored to the (magnified) focused app,
 *   3. the bottom inset reported to the focused app is converted
 *      from physical pixels into the app's magnified layout space,
 *      otherwise the input field hides behind the keyboard.
 */
final class MiStepFullWidthIme {
    private MiStepFullWidthIme() {}

    /** True when the full-width keyboard should use the display parent. */
    static boolean usesDisplayParent(Object display) {
        if (!InputMagnificationPolicy.imeNoScale || display == null
                || !MiStepTopRotation.phone(display)) return false;
        try {
            Object config = XposedHelpers.callMethod(display, "getConfiguration");
            if (XposedHelpers.getIntField(config, "orientation") != 1) return false;
            Object window = inputWindow(display);
            if (window == null
                    || XposedHelpers.callMethod(window, "getDisplayContent") != display)
                return false;
            Object activity = XposedHelpers.getObjectField(window, "mActivityRecord");
            return activity != null
                    && Integer.valueOf(1).equals(
                            XposedHelpers.callMethod(window, "getWindowingMode"))
                    && !Boolean.TRUE.equals(XposedHelpers.callMethod(
                            activity, "hasFixedRotationTransform"));
        } catch (Throwable unavailable) {
            return false;
        }
    }

    static Object inputWindow(Object display) {
        Object target = XposedHelpers.callMethod(display, "getImeInputTarget");
        return target == null ? null
                : XposedHelpers.callMethod(target, "getWindowState");
    }

    /** Display-level placeholder surface for computeImeParent, or null. */
    static Object placeholderSurface(Object display) {
        try {
            Object placeholder = XposedHelpers.getObjectField(display, "mImePlaceholder");
            if (placeholder instanceof android.view.SurfaceControl surface
                    && surface.isValid()) return surface;
        } catch (Throwable ignored) {
            // ROMs without a placeholder keep the native parent.
        }
        return null;
    }

    /**
     * Give the IME container a plain display layer. A relative layer
     * anchored to the focused app would drop the keyboard back under
     * the workspace host. Returns true when the native relative-layer
     * assignment should be skipped.
     */
    static boolean usePlainDisplayLayer(Object display, Object transaction) {
        if (!usesDisplayParent(display)) return false;
        try {
            if (MiStepImeWindow.current(display) == null) return false;
            Object container = imeContainer(display);
            if (container == null || Boolean.TRUE.equals(
                    XposedHelpers.callMethod(container, "isOrganized"))) return false;
            Object surface = XposedHelpers.callMethod(container, "getSurfaceControl");
            if (surface == null || !Boolean.TRUE.equals(
                    XposedHelpers.callMethod(surface, "isValid"))) return false;
            XposedHelpers.callMethod(transaction, "setLayer", surface, 0);
            XposedHelpers.setObjectField(container, "mLastRelativeToLayer", null);
            XposedHelpers.setIntField(container, "mLastLayer", 0);
            return true;
        } catch (Throwable unavailable) {
            return false;
        }
    }

    /**
     * True when this container is the IME container, an IME window
     * (2011/2012, incl. the symbol/punctuation panel window), or a
     * descendant of either. While the full-width keyboard is active
     * no magnification spec may land on that subtree: a spec applied
     * when the IME relayouts (punctuation page resize) shrinks the
     * keyboard to the main-window width, and the stale transform
     * tears the keyboard area in screenshots/recordings.
     */
    static boolean isImeSubtree(Object container, Object display) {
        // Gate on the switch only, not usesDisplayParent: during an
        // IME relayout (punctuation page) the input target can be
        // transiently unreadable, and that is exactly when a spec
        // must not land on the keyboard.
        if (!InputMagnificationPolicy.imeNoScale || display == null) return false;
        try {
            // A container owning a task is an app window, never IME:
            // blocking its spec leaves an unscaled ghost copy of the
            // main window behind the scaled one (v1.0.52 report).
            try {
                if (XposedHelpers.callMethod(container, "getTask") != null)
                    return false;
            } catch (Throwable notTaskLike) { }
            Object ime = imeContainer(display);
            // Descendant-or-self of the IME container only. Walking
            // ancestors and matching any 2011/2012 window above the
            // node could catch unrelated subtrees.
            for (Object node = container; node != null && node != display;
                    node = XposedHelpers.callMethod(node, "getParent")) {
                if (ime != null && node == ime) return true;
                if (node == container) {
                    String name = node.getClass().getSimpleName();
                    if (name.equals("ImeWindowsContainer")
                            || name.equals("ImeContainer")) return true;
                    try {
                        Object attrs = XposedHelpers.getObjectField(
                                node, "mAttrs");
                        int type = XposedHelpers.getIntField(attrs, "type");
                        if (type == 2011 || type == 2012) return true;
                    } catch (Throwable notAWindow) { }
                }
            }
        } catch (Throwable unavailable) {
            return false;
        }
        return false;
    }

    /** True when the IME window is actually showing on this display. */
    static boolean imeVisible(Object display) {
        try {
            Object window = MiStepImeWindow.current(display);
            if (window == null) return false;
            Object frame = XposedHelpers.callMethod(window, "getFrame");
            return frame instanceof Rect && !((Rect) frame).isEmpty()
                    && !Boolean.FALSE.equals(
                            XposedHelpers.callMethod(window, "isVisible"));
        } catch (Throwable unavailable) {
            return false;
        }
    }

    /** 1000475: physical point on the visible keyboard surface.
     *  The full-width keyboard spans the side column, so a key tap
     *  over a stage-2 direct cell is geometrically inside that
     *  cell; focus selection must not treat it as a cell tap. */
    static boolean imeContains(Object display, float x, float y) {
        try {
            if (display == null || !imeVisible(display)) return false;
            Object window = MiStepImeWindow.current(display);
            if (window == null) return false;
            Object frame = XposedHelpers.callMethod(window, "getFrame");
            if (!(frame instanceof Rect) || ((Rect) frame).isEmpty())
                return false;
            Rect r = (Rect) frame;
            // 1000481 B5: prefer the window's visible frame
            // (real key area) over the 0.78-width clamp guess;
            // the clamp stays only as fallback when the ROM
            // exposes no visible frame.
            Rect visibleFrame = visibleFrameOf(window);
            if (visibleFrame != null && !visibleFrame.isEmpty()
                    && visibleFrame.height() < r.height())
                return x >= visibleFrame.left && x < visibleFrame.right
                        && y >= visibleFrame.top
                        && y < visibleFrame.bottom;
            return InputMagnificationPolicy.imeContainsPoint(
                    r.left, r.top, r.right, r.bottom, x, y);
        } catch (Throwable unavailable) {
            return false;
        }
    }

    static Rect visibleFrameOf(Object window) {
        try {
            Object v = XposedHelpers.callMethod(window, "getVisibleFrame");
            if (v instanceof Rect) return new Rect((Rect) v);
        } catch (Throwable ignored) {}
        try {
            Rect out = new Rect();
            XposedHelpers.callMethod(window, "getVisibleFrame", out);
            if (!out.isEmpty()) return out;
        } catch (Throwable ignored) {}
        try {
            Object v = XposedHelpers.getObjectField(window, "mVisibleFrame");
            if (v instanceof Rect) return new Rect((Rect) v);
        } catch (Throwable ignored) {}
        return null;
    }

    /** True when this node itself is the navigation-bar window. */
    /** The notification shade window itself (2040). Identity
     *  only: since 1000474 it magnifies into the main rect
     *  again (user rejected the native full-width panel) and
     *  HostEntry clips it with the user-set main radius. */
    static boolean isShadeWindow(Object container) {
        try {
            if (XposedHelpers.callMethod(container, "getTask") != null)
                return false;
        } catch (Throwable notTaskLike) { }
        try {
            Object attrs = XposedHelpers.getObjectField(container, "mAttrs");
            return InputMagnificationPolicy.isShadeWindow(
                    XposedHelpers.getIntField(attrs, "type"),
                    (String) XposedHelpers.getObjectField(attrs, "packageName"),
                    (CharSequence) XposedHelpers.callMethod(attrs, "getTitle"));
        } catch (Throwable notAWindow) {
            return false;
        }
    }

    static boolean isNavBarWindow(Object container) {
        try {
            if (XposedHelpers.callMethod(container, "getTask") != null)
                return false;
        } catch (Throwable notTaskLike) { }
        try {
            Object attrs = XposedHelpers.getObjectField(container, "mAttrs");
            return XposedHelpers.getIntField(attrs, "type") == 2019;
        } catch (Throwable notAWindow) {
            return false;
        }
    }

    /**
     * Clear a stale magnification spec already sitting on this node
     * (applied before the guard, or by a native relayout that never
     * held our zoom lock). Only ever called on nodes verified as IME
     * subtree or the nav-bar window, so the recursive clear cannot
     * reach app windows. Returns true when a spec was cleared.
     */
    static boolean clearStaleSpec(Object container, Object transaction) {
        try {
            if (XposedHelpers.getObjectField(
                    container, "mLastMagnificationSpec") == null) return false;
            XposedHelpers.callMethod(container,
                    "clearMagnificationSpec", transaction);
            return true;
        } catch (Throwable unavailable) {
            return false;
        }
    }

    // Nav-bar surfaces we alpha-hid while the keyboard is up, so the
    // restore only touches surfaces we actually hid.
    private static final java.util.Set<Object> NAV_HIDDEN =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    /**
     * While the full-width keyboard is up, hide the navigation-bar
     * surface outright (alpha 0) instead of fighting its magnification:
     * native WM never magnifies IME/nav, and every spec-clearing round
     * left the gesture bar / lock icon smeared over the keyboard's
     * bottom row. Alpha only -- layout, insets and gesture input are
     * untouched, and the surface is restored the moment the keyboard
     * hides. Called from the nav window's prepareSurfaces so a native
     * relayout cannot resurrect it mid-episode.
     */
    static void applyNavBarAlpha(Object window, Object display, Object transaction,
            boolean workspaceActive) {
        if (!isNavBarWindow(window) || transaction == null) return;
        try {
            Object surface = XposedHelpers.getObjectField(window, "mSurfaceControl");
            if (surface == null || !Boolean.TRUE.equals(
                    XposedHelpers.callMethod(surface, "isValid"))) return;
            // Hide only inside the workspace. Exiting with the
            // keyboard still up must restore the bar even though
            // the keyboard remains visible on the desktop.
            boolean hide = workspaceActive
                    && InputMagnificationPolicy.imeNoScale
                    && display != null && imeVisible(display);
            synchronized (NAV_HIDDEN) {
                if (hide) {
                    XposedHelpers.callMethod(transaction, "setAlpha", surface, 0f);
                    NAV_HIDDEN.add(surface);
                } else if (NAV_HIDDEN.remove(surface)) {
                    XposedHelpers.callMethod(transaction, "setAlpha", surface, 1f);
                }
            }
        } catch (Throwable unavailable) { }
    }

    private static Object imeContainer(Object display) {
        if (ShellCompat.hasMethod(display.getClass(), "getImeContainer", 0)) {
            Object container = XposedHelpers.callMethod(display, "getImeContainer");
            if (container != null) return container;
        }
        for (String field : new String[] {"mImeWindowsContainer", "mImeContainer"}) {
            try {
                Object container = XposedHelpers.getObjectField(display, field);
                if (container != null) return container;
            } catch (NoSuchFieldError ignored) {
            }
        }
        return null;
    }

    /** Re-parent + re-apply magnification + relayer + insets, in one go. */
    static void refresh(Object display, Consumer<String> log) {
        try {
            if (MiStepImeWindow.current(display) == null) return;
            XposedHelpers.callMethod(display, "updateImeParent");
            ShellCompat.call(display, "reapplyMagnificationSpec",
                    XposedHelpers.callMethod(display, "getPendingTransaction"));
            XposedHelpers.callMethod(display, "assignWindowLayers", false);
            Object window = inputWindow(display);
            if (window != null
                    && XposedHelpers.callMethod(window, "getDisplayContent") == display)
                XposedHelpers.callMethod(window, "notifyInsetsChanged");
        } catch (Throwable error) {
            log.accept("full-width keyboard refresh unavailable: " + error);
        }
    }

    // ---- inset conversion: physical keyboard -> app layout space ----

    /**
     * The main window is magnified by {@code scale} and shifted down
     * by {@code offsetY}, so a physical bottom inset overlaps the app
     * by more than its raw height once expressed in app coordinates.
     */
    static int logicalBottomInset(int inset, int height, float scale, float offsetY) {
        if (inset <= 0 || height <= 0 || !(scale > 0f && scale < 1f)
                || !Float.isFinite(offsetY)) return inset;
        float bottomGap = height - (offsetY + height * scale);
        int overlap = (int) Math.ceil((inset - bottomGap) / scale);
        return Math.max(inset, Math.min(height, overlap));
    }

    private static Rect targetScreen(Object window, Object display, float scale) {
        if (display == null || !(scale > 0f && scale < 1f)
                || !usesDisplayParent(display) || inputWindow(display) != window)
            return null;
        Object task = XposedHelpers.callMethod(window, "getTask");
        if (task == null) return null;
        Rect screen = (Rect) XposedHelpers.callMethod(display, "getBounds");
        return screen.equals(XposedHelpers.callMethod(task, "getBounds")) ? screen : null;
    }

    /** Adjusted copy of the IME insets source, or null when unchanged. */
    static Object adjustedSource(Object window, Object display, Object state,
            float scale, float offsetY) {
        Rect screen = targetScreen(window, display, scale);
        if (screen == null || state == null) return null;
        int count = (int) XposedHelpers.callMethod(state, "sourceSize");
        for (int i = 0; i < count; i++) {
            Object source = XposedHelpers.callMethod(state, "sourceAt", i);
            if (!Integer.valueOf(WindowInsets.Type.ime()).equals(
                    XposedHelpers.callMethod(source, "getType"))
                    || !Boolean.TRUE.equals(
                            XposedHelpers.callMethod(source, "isVisible"))) continue;
            Rect frame = (Rect) XposedHelpers.callMethod(source, "getFrame");
            Rect visible = null;
            try {
                visible = (Rect) XposedHelpers.callMethod(source, "getVisibleFrame");
            } catch (NoSuchMethodError ignored) {
            }
            int top = adjustedTop(frame, screen.height(), scale, offsetY);
            int visibleTop = adjustedTop(visible, screen.height(), scale, offsetY);
            if (top == frame.top && (visible == null || visibleTop == visible.top))
                continue;
            Object copy = XposedHelpers.newInstance(source.getClass(), source);
            if (top != frame.top) XposedHelpers.callMethod(copy, "setFrame",
                    frame.left, top, frame.right, frame.bottom);
            if (visible != null && visibleTop != visible.top)
                XposedHelpers.callMethod(copy, "setVisibleFrame",
                        new Rect(visible.left, visibleTop, visible.right, visible.bottom));
            return copy;
        }
        return null;
    }

    private static int adjustedTop(Rect frame, int height, float scale, float offsetY) {
        if (frame == null || frame.isEmpty() || frame.top <= 0)
            return frame == null ? 0 : frame.top;
        int inset = logicalBottomInset(frame.height(), height, scale, offsetY);
        return Math.max(0, frame.bottom - inset);
    }

    /** Adjust the IME insets hint inside fillInsetsSourceControls output. */
    static void adjustControls(Object window, Object display, Object output,
            float scale, float offsetY) {
        Rect screen = targetScreen(window, display, scale);
        if (screen == null || output == null) return;
        Object[] controls = (Object[]) XposedHelpers.callMethod(output, "get");
        if (controls == null) return;
        for (int i = 0; i < controls.length; i++) {
            Object control = controls[i];
            if (control == null || !Integer.valueOf(WindowInsets.Type.ime()).equals(
                    XposedHelpers.callMethod(control, "getType"))) continue;
            Insets hint = (Insets) XposedHelpers.callMethod(control, "getInsetsHint");
            if (hint == null) continue;
            int bottom = logicalBottomInset(hint.bottom, screen.height(), scale, offsetY);
            if (bottom <= hint.bottom) continue;
            Object copy = XposedHelpers.newInstance(control.getClass(), control);
            XposedHelpers.setObjectField(copy, "mInsetsHint",
                    Insets.of(hint.left, hint.top, hint.right, bottom));
            Object[] adjusted = controls.clone();
            adjusted[i] = copy;
            XposedHelpers.callMethod(output, "set", adjusted, false);
            return;
        }
    }
}
