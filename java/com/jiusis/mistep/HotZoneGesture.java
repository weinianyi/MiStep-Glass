package com.jiusis.mistep;

import android.content.Context;
import android.graphics.Point;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.WindowManager;
import java.lang.reflect.Proxy;
import de.robv.android.xposed.XposedHelpers;

/** Spy channel: taps pass through; bottom horizontal intent retains the stream until acceptance. */
public final class HotZoneGesture {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static HotZoneGesture instance;
    private static int selectedEntryGesture = WorkspaceOptions.STATUS_BAR_INWARD;
    private final Context context;
    private final Runnable trigger;
    private final CornerSwipe swipe = new CornerSwipe();
    // v1.0.41: same inward corner swipe while active exits (toggle),
    // including with the top window open: direct exit, no face flip.
    private final CornerSwipe statusExit = new CornerSwipe();
    private final BottomCenterSwipe bottomSwipe = new BottomCenterSwipe();
    private final BottomExitSwipe bottomExit = new BottomExitSwipe();
    private final PillTapGesture pillTap = new PillTapGesture();
    private boolean pillDragForward;
    private long pillDragDownTime = -1;
    private final Runnable pillLongCheck = () -> {
        if (pillTap.active()) {
            // From here the stream drags the grabbed bottom tool;
            // forward MOVE/UP instead of cancelling at 32dp.
            pillDragForward = true;
            pillDragDownTime = pillTap.downTime();
            MiStepHost.onSpyPillLong(pillTap.downX(), pillTap.downY(),
                    pillTap.downTime());
        }
    };
    private final TopTaskSwipe topSwipe = new TopTaskSwipe();
    private final TopEdgeBackSwipe topBack = new TopEdgeBackSwipe();
    private final CloseBadgeGesture topClosePress = new CloseBadgeGesture();
    private Object topCloseToken;
    private final Runnable topCloseCheck = this::checkTopClosePress;
    private boolean topHorizontal;
    private Object topTaskAtDown;
    private Object monitor, receiver;
    private WorkspaceSettingsClient entrySettings;
    private boolean enabled;
    private long generation;
    private long entryContext;
    private int admittedEntryGesture;
    private boolean bottomPilfered;
    private boolean bottomUnbatched;
    private Object batchingReceiver;
    private int bottomIntentPx, bottomVerticalPx;
    private long bottomDownTime, lastBottomOpened = -1;
    private final Runnable bottomHoldCheck = this::checkBottomHold;
    private boolean bottomExitPilfered;
    private static volatile long lastBottomIntentAt;
    private static volatile long lastBottomHoldAt;
    /** Homekey right after our hold fired is the same gesture's tail;
     *  it must not bounce recents back to the main desktop. */
    static boolean bottomHoldRecent() {
        return SystemClock.uptimeMillis() - lastBottomHoldAt < 2500L;
    }
    /** System homekey arriving right after our bottom intent is the same
     *  swipe the native monitor stole; it must not suspend the workspace. */
    static boolean bottomIntentRecent() {
        return SystemClock.uptimeMillis() - lastBottomIntentAt < 2500L;
    }

    private HotZoneGesture(Context context, Runnable trigger) {
        this.context = context;
        this.trigger = trigger;
    }
    public static void install(Context context, Runnable trigger) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> install(context, trigger));
            return;
        }
        if (instance != null) return;
        HotZoneGesture g = new HotZoneGesture(context, trigger);
        try {
            ClassLoader cl = context.getClassLoader();
            Class<?> compat = XposedHelpers.findClass(
                    "com.android.systemui.shared.system.InputMonitorCompat", cl);
            Class<?> listener = XposedHelpers.findClass(
                    "com.android.systemui.shared.system.InputChannelCompat$InputEventListener", cl);
            g.monitor = XposedHelpers.newInstance(compat, "MiStepGesture", 0);
            Object proxy = Proxy.newProxyInstance(listener.getClassLoader(), new Class<?>[]{listener},
                    (self, method, args) -> {
                        // Target receiver ACKs after returning. Never throw out of this callback.
                        try {
                            if ("onInputEvent".equals(method.getName()) && args != null
                                    && args.length == 1 && args[0] instanceof MotionEvent) {
                                g.onMotion((MotionEvent) args[0]);
                            } else if ("toString".equals(method.getName())) return "MiStepGestureListener";
                            else if ("hashCode".equals(method.getName())) return System.identityHashCode(self);
                            else if ("equals".equals(method.getName())) return self == args[0];
                        } catch (Throwable error) {
                            g.reset();
                            log("gesture callback stopped: " + error);
                        }
                        return null;
                    });
            g.receiver = XposedHelpers.callMethod(g.monitor, "getInputReceiver",
                    Looper.getMainLooper(), Choreographer.getInstance(), proxy);
            if (g.receiver == null) throw new IllegalStateException("no receiver");
            g.enabled = true;
            instance = g;
            g.entrySettings = new WorkspaceSettingsClient(context, MAIN,
                    options -> {
                        setEntryGesture(options.entryGesture);
                        // IME switch must reach system_server even before
                        // the workspace host exists this boot.
                        try {
                            context.sendBroadcast(new android.content.Intent(
                                    InputMagnificationPolicy.ACTION_IME_NO_SCALE)
                                    .setPackage("android")
                                    .putExtra("enabled", options.imeNoScale));
                        } catch (Throwable ignored) { }
                    });
            log("gesture spy installed; no touch overlay; tap pass-through enabled");
        } catch (Throwable error) {
            g.dispose();
            log("gesture spy unavailable: " + error);
        }
    }
    private void onMotion(MotionEvent e) {
        if (!enabled || !Integer.valueOf(0).equals(XposedHelpers.callMethod(e, "getDisplayId"))
                || !e.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return;
        // DOWN already admitted this stream. Retain horizontal intent before binder-backed
        // geometry/settings/unlock queries let the native navigation monitor win the race.
        if (e.getActionMasked() == MotionEvent.ACTION_MOVE && !bottomPilfered
                && admittedEntryGesture == WorkspaceOptions.BOTTOM_CENTER_OUTWARD
                && selectedEntryGesture == admittedEntryGesture && !MiStepHost.hostSceneActive()
                && bottomSwipe.canRetain(e.getPointerId(0), e.getPointerCount(), e.getRawX(), e.getRawY(),
                        e.getEventTime(), bottomIntentPx, bottomVerticalPx)) {
            if (!pilferPointers()) { reset(); return; }
            bottomPilfered = true;
            log("bottom entry retained before state queries; " + bottomSwipe.progress(e.getRawX(), e.getRawY(), e.getEventTime()));
        }
        // Pre-binder retain for bottom swipe (v1.0.24): native monitor
        // cancels after ~3.6dp physical; geometry queries lose the race.
        if (e.getActionMasked() == MotionEvent.ACTION_MOVE && bottomExit.active()
                && !bottomExitPilfered && MiStepHost.hostSceneActive()
                && !MiStepImeVisibility.visible()) {
            float d = context.getResources().getDisplayMetrics().density;
            int r = bottomExit.move(e.getPointerId(0), e.getPointerCount(),
                    e.getRawX(), e.getRawY(), e.getEventTime(),
                    Math.round(2f * d), Math.round(40f * d), Math.round(40f * d));
            if ((r == BottomExitSwipe.INTENT || r == BottomExitSwipe.ARMED)
                    && pilferPointers()) {
                bottomExitPilfered = true;
                lastBottomIntentAt = SystemClock.uptimeMillis();
                log("bottom home intent; pilfered pre-binder");
                if (r == BottomExitSwipe.ARMED) {
                    MAIN.removeCallbacks(bottomHoldCheck);
                    MAIN.postDelayed(bottomHoldCheck, BottomExitSwipe.HOLD_MS);
                }
            }
        }
        WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        Point size = new Point();
        wm.getDefaultDisplay().getRealSize(size);
        int rotation = wm.getDefaultDisplay().getRotation();
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) bottomDownTime = e.getEventTime();
        if (MiStepHost.hostSceneActive()) {
            if (MiStepImeVisibility.contains(e.getRawX(), e.getRawY())) {
                bottomExit.reset();
                pillTap.reset();
                return;
            }
            generation++;
            swipe.reset();
            bottomSwipe.reset();
            bottomPilfered = false;
            if (!bottomExit.active()) restoreBatching();
            if (onStatusExitMotion(e, size)) return;
            onBottomExitMotion(e);
            onPillTapMotion(e);
            onTopMotion(e,size);
            return;
        }
        statusExit.reset();
        MAIN.removeCallbacks(bottomHoldCheck);
        bottomExit.reset();
        pillTap.reset();
        cancelTopClosePress();
        if(topSwipe.accepted())endTopMotion(true);
        topSwipe.reset();
        topBack.reset();
        if (action == MotionEvent.ACTION_DOWN) {
            reset();
            if (!MiStepEntryGuard.canOpen(context)) return;
            admittedEntryGesture = effectiveEntryGesture();
            if (!allowsEntry(size, admittedEntryGesture)) {
                log("corner gesture ignored in landscape or native fullscreen");
                return;
            }
        }
        if (action == MotionEvent.ACTION_DOWN) {
            entryContext = MiStepStatusBar.cornerGestureContext();
            float density = context.getResources().getDisplayMetrics().density;
            if (admittedEntryGesture == WorkspaceOptions.BOTTOM_CENTER_OUTWARD) {
                bottomIntentPx = Math.round(2f * density);
                bottomVerticalPx = Math.round(24f * density);
                bottomSwipe.down(e.getPointerId(0), e.getPointerCount(), e.getRawX(), e.getRawY(),
                        e.getEventTime(), size.x, size.y, rotation,
                        Math.round(8f * density));
                if (bottomSwipe.active()) {
                    try {
                        setInputBatching(false);
                        bottomUnbatched = true;
                    } catch (Throwable error) {
                        log("bottom immediate input unavailable: " + error);
                        reset(); return;
                    }
                    log("bottom entry candidate; immediate input; edge=" + Math.round(8f * density));
                }
            } else {
                swipe.down(e.getPointerId(0), e.getPointerCount(), e.getRawX(), e.getRawY(),
                        e.getEventTime(), size.x, size.y, rotation,
                        Math.round(72f * density), Math.round(58f * density),
                        Math.round(24f * density));
            }
        } else if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
            if (!keepsEntry(size)) { reset(); return; }
            float density = context.getResources().getDisplayMetrics().density;
            boolean bottomCandidate = bottomSwipe.active();
            boolean acceptedSwipe = admittedEntryGesture == WorkspaceOptions.BOTTOM_CENTER_OUTWARD
                    ? bottomSwipe.move(e.getPointerId(0), e.getPointerCount(), e.getRawX(), e.getRawY(),
                            e.getEventTime(), size.x, size.y, rotation,
                            Math.round(58f * density), Math.round(24f * density))
                    : swipe.move(e.getPointerId(0), e.getPointerCount(), e.getRawX(), e.getRawY(),
                            e.getEventTime(), size.x, size.y, rotation);
            // The native bottom monitor can cancel us after about 5dp. Claim clear
            // horizontal intent first; retain the full 58dp threshold for opening.
            if (admittedEntryGesture == WorkspaceOptions.BOTTOM_CENTER_OUTWARD && !bottomPilfered
                    && (acceptedSwipe || (action == MotionEvent.ACTION_MOVE
                    && bottomSwipe.horizontalIntent(e.getRawX(), e.getRawY(), Math.round(2f * density))))) {
                if (!MiStepEntryGuard.canOpen(context) || !pilferPointers()) { reset(); return; }
                bottomPilfered = true;
                log("bottom entry retained; " + bottomSwipe.progress(e.getRawX(), e.getRawY(), e.getEventTime()));
            }
            if (bottomCandidate && !acceptedSwipe && !bottomSwipe.active()) {
                log("bottom entry rejected (pointer/geometry/time/vertical); claimed=" + bottomPilfered
                        + " " + bottomSwipe.progress(e.getRawX(), e.getRawY(), e.getEventTime()));
            }
            if (acceptedSwipe) {
                if (!MiStepEntryGuard.canOpen(context)) { reset(); return; }
                if (!bottomPilfered && !pilferPointers()) { reset(); return; }
                long accepted = generation;
                long acceptedDown = bottomDownTime;
                MAIN.postDelayed(() -> {
                    if (enabled && generation == accepted) {
                        if (admittedEntryGesture == WorkspaceOptions.BOTTOM_CENTER_OUTWARD
                                && lastBottomOpened == acceptedDown) return;
                        if (MiStepHost.hostSceneActive() || !MiStepEntryGuard.canOpen(context)) { reset(); return; }
                        Point current = new Point();
                        wm.getDefaultDisplay().getRealSize(current);
                        if (current.x != size.x || current.y != size.y
                                || wm.getDefaultDisplay().getRotation() != rotation
                                || !keepsEntry(current)) { reset(); return; }
                        generation++;
                        // 主区域跟随水平滑动方向：向右在右，向左在左。
                        boolean mainRight = admittedEntryGesture == WorkspaceOptions.BOTTOM_CENTER_OUTWARD
                                ? bottomSwipe.sign() > 0 : swipe.sign() > 0;
                        MiStepHost.setPendingMainSide(mainRight);
                        if (admittedEntryGesture == WorkspaceOptions.BOTTOM_CENTER_OUTWARD)
                            lastBottomOpened = acceptedDown;
                        log("gesture mode=" + admittedEntryGesture
                                + " -> main=" + (mainRight ? "right" : "left") + " -> open");
                        trigger.run();
                    }
                }, 65L);
                log("entry swipe mode=" + admittedEntryGesture + " accepted; pilfered once");
            }
            // A batched stream may deliver its final threshold-crossing position only on UP.
            // Feed that endpoint through the same recognizer; a tap still cannot schedule entry.
            if (action == MotionEvent.ACTION_UP) {
                if (bottomSwipe.active()) log("bottom entry released below threshold; claimed=" + bottomPilfered
                        + " " + bottomSwipe.progress(e.getRawX(), e.getRawY(), e.getEventTime()));
                swipe.reset();
                bottomSwipe.reset();
                bottomPilfered = false;
                restoreBatching();
            }
        } else if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN
                || action == MotionEvent.ACTION_POINTER_UP) {
            if (bottomSwipe.active()) log("bottom entry cancelled; action=" + action + " claimed=" + bottomPilfered
                    + " " + bottomSwipe.progress(e.getRawX(), e.getRawY(), e.getEventTime()));
            reset();
        }
    }

    /** Status-bar inward swipe while active -> exit. Returns true when
     *  the stream was claimed, so bottom/top recognizers stay out.
     *  v1.0.47: the start band shrinks from the top 72dp corners to
     *  the status-bar strip only (measured status_bar_height, capped
     *  at the old 72dp). Starting the swipe on the top window/panel
     *  below the status bar no longer exits — that overlapped top-bar
     *  horizontal swipes and top-app corner swipes. The entry swipe
     *  (workspace inactive) keeps its original 72dp corners. */
    private boolean onStatusExitMotion(MotionEvent e, Point size) {
        int action = e.getActionMasked();
        float density = context.getResources().getDisplayMetrics().density;
        if (size.x >= size.y) { statusExit.reset(); return false; }
        if (action == MotionEvent.ACTION_DOWN) {
            int bandPx = Math.min(DeviceProfile.statusBarHeightPx(context),
                    Math.round(72f * density));
            if (e.getRawY() >= bandPx) { statusExit.reset(); return false; }
            statusExit.down(e.getPointerId(0), e.getPointerCount(),
                    e.getRawX(), e.getRawY(), e.getEventTime(),
                    size.x, size.y, 0,
                    Math.round(72f * density), Math.round(58f * density),
                    Math.round(24f * density));
            if (statusExit.isCandidate())
                log("status exit candidate bandPx=" + bandPx
                        + " y=" + Math.round(e.getRawY()));
            return false;
        }
        if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
            boolean accepted = statusExit.move(e.getPointerId(0),
                    e.getPointerCount(), e.getRawX(), e.getRawY(),
                    e.getEventTime(), size.x, size.y, 0);
            if (accepted) {
                if (!pilferPointers()) return false;
                log("status inward swipe while active -> exit");
                MAIN.post(trigger);
                return true;
            }
            if (action == MotionEvent.ACTION_UP) statusExit.reset();
            return false;
        }
        if (action == MotionEvent.ACTION_CANCEL
                || action == MotionEvent.ACTION_POINTER_DOWN
                || action == MotionEvent.ACTION_POINTER_UP) {
            statusExit.reset();
        }
        return false;
    }

    public static void setEntryGesture(int mode) {
        int valid = mode == WorkspaceOptions.BOTTOM_CENTER_OUTWARD
                ? mode : WorkspaceOptions.STATUS_BAR_INWARD;
        if (instance != null) instance.context.sendBroadcast(
                new android.content.Intent("com.jiusis.mistep.BOTTOM_INPUT_OPTIONS")
                        .setPackage("android").putExtra("mode", valid));
        if (selectedEntryGesture == valid) return;
        selectedEntryGesture = valid;
        if (instance != null) instance.reset();
    }

    static void completeBottomReplay(int sign, long downTime, long eventTime) {
        HotZoneGesture g = instance;
        if (g == null || (sign != -1 && sign != 1) || downTime < 0 || eventTime < downTime
                || eventTime - downTime > 600) return;
        MAIN.post(() -> {
            long now = SystemClock.uptimeMillis();
            if (!g.enabled || now < eventTime || now - eventTime > 600
                    || g.lastBottomOpened == downTime || MiStepHost.hostSceneActive()
                    || g.effectiveEntryGesture() != WorkspaceOptions.BOTTOM_CENTER_OUTWARD
                    || !MiStepEntryGuard.canOpen(g.context)) return;
            WindowManager wm = (WindowManager) g.context.getSystemService(Context.WINDOW_SERVICE);
            Point size = new Point();
            wm.getDefaultDisplay().getRealSize(size);
            if (!g.allowsEntry(size, WorkspaceOptions.BOTTOM_CENTER_OUTWARD)) return;
            g.reset();
            g.lastBottomOpened = downTime;
            MiStepHost.setPendingMainSide(sign > 0);
            log("OS3 bottom replay -> main=" + (sign > 0 ? "right" : "left") + " -> open");
            g.trigger.run();
        });
    }

    private int effectiveEntryGesture() {
        return EntryGesturePolicy.effectiveMode(selectedEntryGesture,
                EntryGestureSettings.lineHidden(context));
    }

    private boolean allowsEntry(Point size, int mode) {
        return mode == WorkspaceOptions.BOTTOM_CENTER_OUTWARD
                ? MiStepStatusBar.allowsBottomGesture(size.x, size.y, DeviceProfile.isTablet(context))
                : MiStepStatusBar.allowsCornerGesture(size.x, size.y, DeviceProfile.isTablet(context));
    }

    private boolean keepsEntry(Point size) {
        if (effectiveEntryGesture() != admittedEntryGesture) return false;
        return admittedEntryGesture == WorkspaceOptions.BOTTOM_CENTER_OUTWARD
                ? allowsEntry(size, admittedEntryGesture)
                : MiStepStatusBar.keepsCornerGesture(entryContext);
    }
    /**
     * Bottom swipe-up while the workspace is active (v1.0.20, user-decided):
     * quick swipe + release returns the main window to the desktop and
     * stays in the workspace; swipe + hold (~350ms still) opens native
     * recents. Desktop main behaves the same. Pilfer at the threshold so
     * the app/pill buttons never see the swipe as a tap or scroll, and
     * the launcher home monitor cannot also claim it.
     */
    private void onBottomExitMotion(MotionEvent e) {
        int action = e.getActionMasked();
        float density = context.getResources().getDisplayMetrics().density;
        if (action == MotionEvent.ACTION_DOWN) {
            MAIN.removeCallbacks(bottomHoldCheck);
            bottomExitPilfered = false;
            int[] zone = MiStepHost.inBottomPill(e.getRawX(), e.getRawY())
                    ? new int[]{0, -1, 0} : MiStepHost.bottomExitZone();
            bottomExit.down(e.getPointerId(0), e.getPointerCount(),
                    e.getRawX(), e.getRawY(), e.getEventTime(),
                    zone[0], zone[1], zone[2]);
            if (bottomExit.active()) {
                lastBottomIntentAt = SystemClock.uptimeMillis();
                // Unbatched: the native monitor acts within a frame; a
                // vsync-batched MOVE arrives after it already pilfered.
                try { setInputBatching(false); bottomUnbatched = true; }
                catch (Throwable error) {
                    log("bottom exit immediate input unavailable: " + error);
                }
                log("bottom home candidate; zone=" + zone[0] + "," + zone[1]
                        + "-" + zone[2]);
            }
        } else if (action == MotionEvent.ACTION_MOVE) {
            int result = bottomExit.move(e.getPointerId(0), e.getPointerCount(),
                    e.getRawX(), e.getRawY(), e.getEventTime(),
                    Math.round(2f * density), Math.round(40f * density),
                    Math.round(40f * density));
            if (result == BottomExitSwipe.INTENT || result == BottomExitSwipe.ARMED) {
                lastBottomIntentAt = SystemClock.uptimeMillis();
                if (!bottomExitPilfered && !pilferPointers()) {
                    log("bottom home swipe seen but pilfer failed; ignored");
                    bottomExit.reset();
                    restoreBatching();
                    return;
                }
                bottomExitPilfered = true;
                if (result == BottomExitSwipe.INTENT)
                    log("bottom home intent; pilfered early");
            }
            if (result == BottomExitSwipe.ARMED) {
                log("bottom home swipe armed; hold timer started");
                MAIN.removeCallbacks(bottomHoldCheck);
                MAIN.postDelayed(bottomHoldCheck, BottomExitSwipe.HOLD_MS);
            }
        } else if (action == MotionEvent.ACTION_UP) {
            MAIN.removeCallbacks(bottomHoldCheck);
            restoreBatching();
            boolean quickHome = bottomExit.releaseHome();
            log("bottom swipe-up released; quickHome=" + quickHome
                    + " pilfered=" + bottomExitPilfered);
            if (quickHome) MiStepHost.requestMainHome();
        } else if (action == MotionEvent.ACTION_CANCEL
                || action == MotionEvent.ACTION_POINTER_DOWN
                || action == MotionEvent.ACTION_POINTER_UP) {
            MAIN.removeCallbacks(bottomHoldCheck);
            restoreBatching();
            if (bottomExit.active()) {
                // Stolen by native monitor = same swipe evidence.
                lastBottomIntentAt = SystemClock.uptimeMillis();
                log("bottom home swipe cancelled by system; armed="
                        + bottomExit.armed());
            }
            bottomExit.reset();
        }
    }

    /**
     * Bottom pill tap via the spy (v1.0.33): the pill icon centre sits
     * in the former gesture-bar strip, where the native NavStub /
     * mandatory gesture area can swallow the host window's DOWN or
     * pilfer the stream — taps above the icons arrive, taps on the
     * icons do not, so keys feel shifted up. Bottom mandatory
     * gestures cannot be excluded (exclusion rects are left/right
     * only), but this input monitor sees the full stream: recognize
     * a clean tap in the pill band and forward it; the host dedupes
     * by downTime against taps it executed itself. Swipe-up intent
     * drifts past the limit and cancels, so home/hold-recents and
     * the bottom spy keep their gestures.
     */
    private void onPillTapMotion(MotionEvent e) {
        int action = e.getActionMasked();
        float density = context.getResources().getDisplayMetrics().density;
        int limit = Math.round(32f * density);
        // v1.0.47: keyboard up -> pill band is behind it; never arm a
        // spy tap/long there (band is already null then, this also
        // covers the visibility flip racing this DOWN).
        if (action == MotionEvent.ACTION_DOWN
                && MiStepImeVisibility.visible()) {
            pillTap.reset();
            MAIN.removeCallbacks(pillLongCheck);
            return;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            pillDragForward = false;
            int[] band = MiStepHost.pillTapBandForSpy();
            if (pillTap.down(e.getPointerId(0), e.getPointerCount(),
                    e.getRawX(), e.getRawY(), e.getDownTime(), band)
                    == PillTapGesture.DOWN_IN_BAND) {
                MiStepHost.onSpyPillDown(e.getRawX(), e.getDownTime());
                MAIN.removeCallbacks(pillLongCheck);
                MAIN.postDelayed(pillLongCheck, 400L);
                log("pill spy down x=" + Math.round(e.getRawX())
                        + " y=" + Math.round(e.getRawY()));
            }
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (pillDragForward) {
                MiStepHost.onSpyPillDragMotion(action, e.getRawX(),
                        e.getRawY(), pillDragDownTime);
                return;
            }
            if (pillTap.move(e.getPointerId(0), e.getPointerCount(),
                    e.getRawX(), e.getRawY(), limit)
                    == PillTapGesture.CANCELLED) {
                MAIN.removeCallbacks(pillLongCheck);
                MiStepHost.onSpyPillCancel(pillTap.downX());
            }
        } else if (action == MotionEvent.ACTION_UP) {
            if (pillDragForward) {
                pillDragForward = false;
                MAIN.removeCallbacks(pillLongCheck);
                pillTap.reset();
                MiStepHost.onSpyPillDragMotion(action, e.getRawX(),
                        e.getRawY(), pillDragDownTime);
                return;
            }
            MAIN.removeCallbacks(pillLongCheck);
            long downTime = pillTap.downTime();
            float downX = pillTap.downX();
            int result = pillTap.up(e.getPointerId(0), e.getPointerCount(),
                    e.getRawX(), e.getRawY(), e.getEventTime(),
                    MiStepHost.pillTapBandForSpy(), limit, 800L);
            if (result == PillTapGesture.TAP)
                MiStepHost.onSpyPillTap(e.getRawX(), e.getRawY(), downTime);
            else if (result == PillTapGesture.CANCELLED)
                MiStepHost.onSpyPillCancel(downX);
        } else if (action == MotionEvent.ACTION_CANCEL
                || action == MotionEvent.ACTION_POINTER_DOWN
                || action == MotionEvent.ACTION_POINTER_UP) {
            MAIN.removeCallbacks(pillLongCheck);
            if (pillDragForward) {
                pillDragForward = false;
                pillTap.reset();
                MiStepHost.onSpyPillDragMotion(
                        MotionEvent.ACTION_CANCEL, e.getRawX(),
                        e.getRawY(), pillDragDownTime);
                return;
            }
            float downX = pillTap.downX();
            if (pillTap.cancel() == PillTapGesture.CANCELLED) {
                MiStepHost.onSpyPillCancel(downX);
                log("pill spy tap cancelled action=" + action);
            }
        }
    }

    private void checkBottomHold() {
        if (!enabled || !bottomExit.armed()) {
            log("bottom hold check dropped; armed=" + bottomExit.armed());
            return;
        }
        float density = context.getResources().getDisplayMetrics().density;
        if (bottomExit.holdReady(SystemClock.uptimeMillis(),
                Math.round(24f * density))) {
            lastBottomHoldAt = SystemClock.uptimeMillis();
            log("bottom swipe-up hold -> native recents");
            MiStepHost.requestRecents();
        } else {
            // Finger still moving; recheck shortly for stillness.
            log("bottom hold deferred; finger not still yet");
            MAIN.postDelayed(bottomHoldCheck, 120L);
        }
    }
    /**
     * Top window long press (v1.0.21): single finger held still ~450ms
     * inside the occupied top window pops the close badge. The top task
     * surface receives touches directly, so the spy recognizes it; on
     * firing we pilfer so the app gets a cancel instead of completing
     * its own long press. Drift / second finger / release cancels, so
     * two-finger roll, horizontal dismiss and edge back are untouched.
     */
    private void onTopCloseMotion(MotionEvent e) {
        int action = e.getActionMasked();
        // v1.0.31: after the top long press fired (pilfered), forward
        // motion to the host drag-swap; still = badge, move = drag.
        if (MiStepHost.topDragArmed()
                && action != MotionEvent.ACTION_DOWN) {
            MiStepHost.onTopDragMotion(action, e.getRawX(), e.getRawY());
            if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL
                    || action == MotionEvent.ACTION_POINTER_DOWN)
                cancelTopClosePress();
            return;
        }
        float density = context.getResources().getDisplayMetrics().density;
        if (action == MotionEvent.ACTION_DOWN) {
            cancelTopClosePress();
            int[] bounds = MiStepHost.topCloseBadgeBounds();
            if (bounds == null || e.getPointerCount() != 1
                    || e.getRawX() < bounds[0] || e.getRawX() > bounds[2]
                    || e.getRawY() < bounds[1] || e.getRawY() > bounds[3]) return;
            topCloseToken = MiStepHost.topDismissToken();
            if (topCloseToken == null) return;
            topClosePress.down(e.getPointerId(0), e.getPointerCount(),
                    e.getRawX(), e.getRawY(), e.getEventTime());
            if (topClosePress.active())
                MAIN.postDelayed(topCloseCheck, CloseBadgeGesture.LONG_PRESS_MS);
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (topClosePress.active() && !topClosePress.move(e.getPointerId(0),
                    e.getPointerCount(), e.getRawX(), e.getRawY(),
                    Math.round(12f * density))) cancelTopClosePress();
        } else if (action == MotionEvent.ACTION_UP
                || action == MotionEvent.ACTION_CANCEL
                || action == MotionEvent.ACTION_POINTER_DOWN
                || action == MotionEvent.ACTION_POINTER_UP) {
            cancelTopClosePress();
        }
    }

    private void checkTopClosePress() {
        if (!enabled || !topClosePress.ready(SystemClock.uptimeMillis())) {
            cancelTopClosePress();
            return;
        }
        Object token = topCloseToken;
        float downX = topClosePress.downX();
        float downY = topClosePress.downY();
        cancelTopClosePress();
        if (token == null || !pilferPointers()) {
            log("top long press seen but pilfer failed; badge skipped");
            return;
        }
        log("top long press -> close badge");
        MiStepHost.requestTopCloseBadge(token, downX, downY);
    }

    private void cancelTopClosePress() {
        MAIN.removeCallbacks(topCloseCheck);
        topClosePress.reset();
        topCloseToken = null;
    }

    private void onTopMotion(MotionEvent e,Point size) {
        onTopCloseMotion(e);
        // Long-press drag owns this stream: skip the per-MOVE top
        // swipe/back/token queries on the SystemUI main thread and
        // keep the two-finger recognizers out of the drag.
        if (MiStepHost.topDragArmed()) return;
        int[] bounds=MiStepHost.topGestureBounds();
        if(bounds==null) {
            if(e.getActionMasked()==MotionEvent.ACTION_DOWN && e.getRawY()<size.y/3)
                log("top gesture blocked: "+MiStepHost.topGestureBlockReason());
            if(topSwipe.accepted())endTopMotion(true);
            topSwipe.reset();topBack.reset();return;
        }
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN)topTaskAtDown=MiStepHost.topDismissToken();
        int count=e.getPointerCount();
        Object owner = MiStepHost.topDismissToken();
        int back = topBack.event(e.getActionMasked(), count, e.getPointerId(0),
                e.getRawX()-bounds[0], e.getRawY()-bounds[1], e.getEventTime(),
                bounds[2]-bounds[0], bounds[3]-bounds[1],
                context.getResources().getDisplayMetrics().density,
                MiStepHost.topGestureDirection(), owner);
        if (back == TopEdgeBackSwipe.CLAIM && !pilferPointers()) topBack.reset();
        if (back == TopEdgeBackSwipe.BACK && topTaskAtDown!=null
                && java.util.Objects.equals(topTaskAtDown,owner)) MiStepHost.requestTopBack(topTaskAtDown);
        if (topBack.claimed() || back == TopEdgeBackSwipe.BACK) { topSwipe.reset(); return; }
        int result=topSwipe.event(e.getActionMasked(),count,e.getPointerId(0),count>1?e.getPointerId(1):-1,
                e.getRawX()-bounds[0],e.getRawY()-bounds[1],
                count>1?e.getRawX(1)-bounds[0]:0,count>1?e.getRawY(1)-bounds[1]:0,
                e.getEventTime(),bounds[2]-bounds[0],bounds[3]-bounds[1],
                context.getResources().getDisplayMetrics().density,topTaskAtDown!=null,
                MiStepHost.topGestureDirection());
        if(result==TopTaskSwipe.ACCEPT) {
            topHorizontal=topSwipe.horizontal();
            if(topHorizontal && !java.util.Objects.equals(topTaskAtDown,MiStepHost.topDismissToken())) {
                topSwipe.reset();return;
            }
            if(!pilferPointers() || !(topHorizontal
                    ?MiStepHost.beginTopDismiss(topSwipe.displacement,topTaskAtDown):MiStepHost.beginTopGesture())) {
                topSwipe.reset();return;
            }
            moveTopMotion(topSwipe.displacement,e.getEventTime());
            log(topHorizontal?"upper two-finger horizontal handoff accepted":"upper two-finger drag accepted");
        } else if(result==TopTaskSwipe.DRAG) {
            moveTopMotion(topSwipe.displacement,e.getEventTime());
        } else if(result==TopTaskSwipe.FINISH || result==TopTaskSwipe.CANCEL) {
            endTopMotion(result==TopTaskSwipe.CANCEL);
        }
    }

    private void moveTopMotion(float displacement,long time) {
        if(topHorizontal)MiStepHost.moveTopDismiss(displacement);
        else MiStepHost.moveTopGesture(displacement,time);
    }

    private void endTopMotion(boolean cancelled) {
        if(topHorizontal)MiStepHost.endTopDismiss(cancelled);
        else MiStepHost.endTopGesture(cancelled);
        topHorizontal=false;topTaskAtDown=null;
    }

    private boolean pilferPointers() {
        try {
            Object platform = XposedHelpers.getObjectField(monitor, "mInputMonitor");
            XposedHelpers.callMethod(platform, "pilferPointers");
            return true;
        } catch (Throwable error) {
            log("pilfer failed; no trigger: " + error);
            return false;
        }
    }

    private void reset() {
        generation++;
        swipe.reset();
        bottomSwipe.reset();
        MAIN.removeCallbacks(bottomHoldCheck);
        bottomExit.reset();
        pillTap.reset();
        cancelTopClosePress();
        bottomPilfered = false;
        restoreBatching();
        if(topSwipe.accepted())endTopMotion(true);
        topSwipe.reset();
        topBack.reset();
    }
    public static boolean isAttached() {
        return instance != null && instance.enabled && instance.receiver != null;
    }
    public static void raiseAll(Context context) {
        if (instance != null) { instance.reset(); instance.enabled = true; }
    }
    public static void suspend() {
        if (instance != null) { instance.enabled = false; instance.reset(); }
    }
    private void dispose() {
        enabled = false;
        reset();
        if (receiver != null) {
            try { XposedHelpers.callMethod(receiver, "dispose"); }
            catch (Throwable e) { log("receiver dispose: " + e); }
            finally { receiver = null; }
        }
        if (monitor != null) {
            try { XposedHelpers.callMethod(monitor, "dispose"); }
            catch (Throwable e) { log("monitor dispose: " + e); }
            finally { monitor = null; }
        }
    }
    private void restoreBatching() {
        if (!bottomUnbatched) return;
        bottomUnbatched = false;
        try { setInputBatching(true); }
        catch (Throwable error) { log("restore input batching unavailable: " + error); }
    }
    private void setInputBatching(boolean enabled) {
        if (batchingReceiver == null) {
            try {
                receiver.getClass().getMethod("setBatchingEnabled", boolean.class);
                batchingReceiver = receiver;
            } catch (NoSuchMethodException oldWrapper) {
                batchingReceiver = XposedHelpers.getObjectField(receiver, "mReceiver");
            }
        }
        XposedHelpers.callMethod(batchingReceiver, "setBatchingEnabled", enabled);
    }
    private static void log(String message) {
        try { RuntimeDiagnosticEvents.fromHostLog(message); } catch (Throwable ignored) {}
        android.util.Log.i("MiStepProbe", message);
        try { de.robv.android.xposed.XposedBridge.log("MiStepProbe: " + message); }
        catch (Throwable ignored) {}
    }
}
