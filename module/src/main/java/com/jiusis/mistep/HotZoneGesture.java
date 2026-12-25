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
    // Step/pill long press belongs to us (user, 2026-12-18): the
    // system assistant (XiaoAi) long-press on the bottom strip used
    // to pilfer this stream first, cancelling our 400ms check and
    // opening XiaoAi instead of the centre style menu / editor.
    // A finger still in the pill band at 150ms is a press, not a
    // swipe (upward intent pilfers at 2dp long before), so claim
    // the stream then -- well before any assistant long-press
    // timeout. Taps still execute via the spy UP path, and a later
    // upward move still runs our bottom-exit recognizer on the
    // stream we now own.
    private final Runnable pillStillClaim = () -> {
        // Slow swipe starting on the pill: upward travel already
        // present means swipe, not press -- do not claim/hijack it.
        if (pillTap.active() && !bottomExit.armed() && !bottomExit.intentSent()
                && bottomExit.upwardPx() < 12f && !pillDragForward) {
            if (pilferPointers())
                log("pill press claimed at stillness; assistant long-press blocked x="
                        + Math.round(pillTap.downX()));
        }
    };
    private final Runnable pillLongCheck = () -> {
        if (pillTap.active() && !bottomExit.armed() && !bottomExit.intentSent()
                && bottomExit.upwardPx() < 12f) {
            // Second insurance if the stillness claim was missed.
            // Pilfer failure = stream not ours; do not fake the long
            // press (assistant/system may own it).
            if (!pilferPointers()) {
                log("pill long press pilfer failed; skipped");
                return;
            }
            // From here the stream drags the grabbed bottom tool;
            // forward MOVE/UP instead of cancelling at 32dp.
            pillDragForward = true;
            pillDragDownTime = pillTap.downTime();
            clearBottomExitState(true);
            MiStepHost.onSpyPillLong(pillTap.downX(), pillTap.downY(),
                    pillTap.downTime());
        }
    };
    // Bottom-bar sides (outside visual pill): long press there fell
    // to XiaoAi. A still finger in the pill y-band claims the stream
    // at 150ms (no tap/long action of ours); upward intent cancels.
    private float sidePressX = -1f, sidePressY = -1f;
    private final Runnable sideStillClaim = () -> {
        if (sidePressX >= 0 && !bottomExit.armed() && !bottomExit.intentSent()
                && bottomExit.upwardPx() < 12f && pilferPointers())
            log("bottom side press claimed; assistant long-press blocked x="
                    + Math.round(sidePressX));
    };
    private final TopTaskSwipe topSwipe = new TopTaskSwipe();
    private final TopEdgeBackSwipe topBack = new TopEdgeBackSwipe();
    private final CloseBadgeGesture topClosePress = new CloseBadgeGesture();
    private Object topCloseToken;
    private int directCloseSlot = -1; // 1000464 stage-2 direct window
    private final Runnable topCloseCheck = this::checkTopClosePress;
    private boolean topHorizontal;
    private Object topTaskAtDown;
    private Object monitor, receiver;
    private final Point cachedSize = new Point();
    private int cachedRotation;
    private float cachedDensity;
    // Stream admission for the spy early-exit: a MOVE/UP with no
    // preceding DOWN (or a DOWN already judged outside every entry
    // region) cannot arm any recognizer, so it must not pay for
    // window/host/settings queries in whatever app is foreground.
    private boolean streamDownSeen;
    private boolean streamIgnored;

    private float density() {
        float value = cachedDensity;
        if (value <= 0f) {
            value = context.getResources().getDisplayMetrics().density;
            cachedDensity = value;
        }
        return value;
    }

    private boolean anyCandidate() {
        return swipe.isCandidate() || statusExit.isCandidate()
                || bottomSwipe.active() || bottomExit.active()
                || pillTap.active() || pillDragForward
                || topSwipe.accepted() || topBack.claimed()
                || topClosePress.active() || bottomPilfered
                || bottomExitPilfered || sidePressX >= 0;
    }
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
    private boolean bottomNativeRelease;
    private boolean bottomNativeClaimed;
    private boolean bottomRedraw;
    private int bottomRegion = SwipeRegionPolicy.REGION_NONE;
    private boolean bottomSystemEligible;
    private long bottomHoldDeadline;
    /**
     * Single verdict for upward INTENT/ARMED, shared by the
     * pre-binder retain, the binder MOVE path and a threshold
     * crossed only on UP. The pre-binder path used to pilfer
     * without the blocked check and, on pilfer failure, left the
     * candidate armed with no hold timer (the duplicate MOVE then
     * returned NONE, so the failure was never cleaned). Returns
     * false when the gesture was cleared and must not proceed.
     */
    private boolean claimBottomIntent(int result, String where) {
        if (result != BottomExitSwipe.INTENT
                && result != BottomExitSwipe.ARMED) return true;
        // Eligibility recheck at intent: editor/page popup/drag
        // may have opened after DOWN armed the candidate.
        if (MiStepHost.bottomSwipeBlocked()) {
            log("bottom swipe blocked at intent (editor/popup/drag) where=" + where);
            clearBottomExitState(true);
            return false;
        }
        lastBottomIntentAt = SystemClock.uptimeMillis();
        if (bottomNativeRelease) {
            lastNativeReleaseAt = SystemClock.uptimeMillis();
            log("bottom home " + (result == BottomExitSwipe.ARMED ? "armed" : "intent")
                    + "; native release immediate (no pilfer, no wait) where=" + where);
            return true;
        }
        if (!bottomExitPilfered && !pilferPointers()) {
            // Pilfer is racy by design (AOSP): if it loses,
            // system/app owns the stream. Clean every flag so
            // the next swipe starts fresh; do not fake home.
            log("bottom home swipe seen but pilfer failed; ignored where=" + where);
            clearBottomExitState(true);
            return false;
        }
        bottomExitPilfered = true;
        if (result == BottomExitSwipe.INTENT)
            log("bottom home intent; pilfered where=" + where);
        return true;
    }
    private void armBottomHoldTimer() {
        MAIN.removeCallbacks(bottomHoldCheck);
        bottomHoldDeadline = SystemClock.uptimeMillis() + 1500L;
        MAIN.postDelayed(bottomHoldCheck, BottomExitSwipe.HOLD_MS);
    }
    private void clearBottomExitState(boolean cancelRedraw) {
        MAIN.removeCallbacks(bottomHoldCheck);
        if (cancelRedraw && bottomRedraw) MiStepHost.onMainSwipeCancel();
        bottomExit.reset(); bottomExitPilfered=false; bottomNativeRelease=false;
        bottomNativeClaimed=false; bottomRedraw=false;
        bottomRegion=SwipeRegionPolicy.REGION_NONE; bottomSystemEligible=false;
        bottomHoldDeadline=0; restoreBatching();
    }
    private static volatile long lastNativeReleaseAt;
    static boolean nativeReleaseRecent() {
        return SystemClock.uptimeMillis() - lastNativeReleaseAt < 3000L;
    }
    private static volatile long lastBottomIntentAt;
    private static volatile long lastBottomHoldAt;
    /** Homekey right after our hold fired is the same gesture's tail;
     *  it must not bounce recents back to the main desktop. */
    static boolean bottomHoldRecent() {
        return SystemClock.uptimeMillis() - lastBottomHoldAt < 2500L;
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
                                    .putExtra("enabled", options.imeNoScale)
                                    .putExtra("sideDock", true)
                                    // 1000491: radii must ride every
                                    // broadcast; missing extras used
                                    // to reset android-process user
                                    // radii to defaults 70/70/58,
                                    // stealing a square setting.
                                    .putExtra("topRadius", options.topRadius)
                                    .putExtra("mainRadius", options.mainRadius)
                                    .putExtra("cellRadius", options.cellRadius)
                                    .putExtra("antiClip", options.antiClip));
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
        int streamAction = e.getActionMasked();
        if (streamAction == MotionEvent.ACTION_DOWN) {
            streamDownSeen = true;
            streamIgnored = false;
            cachedDensity = context.getResources().getDisplayMetrics().density;
        } else {
            if (!streamDownSeen && !anyCandidate()) return;
            if (streamIgnored && !anyCandidate()) {
                if (streamAction == MotionEvent.ACTION_UP
                        || streamAction == MotionEvent.ACTION_CANCEL) {
                    streamDownSeen = false;
                    streamIgnored = false;
                }
                return;
            }
            if (streamAction == MotionEvent.ACTION_UP
                    || streamAction == MotionEvent.ACTION_CANCEL)
                streamDownSeen = false;
        }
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
                && !bottomExitPilfered && !bottomNativeRelease && MiStepHost.hostSceneActive()
                && !MiStepImeVisibility.visible()) {
            float d = density();
            int r = bottomExit.move(e.getPointerId(0), e.getPointerCount(),
                    e.getRawX(), e.getRawY(), e.getEventTime(),
                    Math.round((bottomRegion == SwipeRegionPolicy.REGION_PILL ? 8f : 2f) * d), Math.round(40f * d), Math.round(40f * d));
            if ((r == BottomExitSwipe.INTENT || r == BottomExitSwipe.ARMED)
                    && claimBottomIntent(r, "pre-binder")) {
                if (r == BottomExitSwipe.ARMED) armBottomHoldTimer();
                if (bottomRedraw)
                    MiStepHost.onMainSwipeProgress(bottomExit.upwardPx());
            }
        }
        WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        int action = e.getActionMasked();
        // Display geometry cannot change mid-stream; querying it on
        // every MOVE only adds SystemUI main-thread latency to the
        // swipe (slow-half-beat report 2026-12-18).
        if (action == MotionEvent.ACTION_DOWN || cachedSize.x <= 0) {
            wm.getDefaultDisplay().getRealSize(cachedSize);
            cachedRotation = wm.getDefaultDisplay().getRotation();
        }
        Point size = cachedSize;
        int rotation = cachedRotation;
        if (action == MotionEvent.ACTION_DOWN) bottomDownTime = e.getEventTime();
        if (MiStepHost.hostSceneActive()) {
            // Keyboard area blocks only a DOWN starting there; a swipe
            // already in flight crossing into it keeps home/recents
            // semantics (visual drops in onBottomExitMotion).
            float imeDensity = density();
            boolean bottomStrip = e.getRawY()
                    >= size.y - 30f * imeDensity;
            if (action == MotionEvent.ACTION_DOWN && !bottomStrip
                    && MiStepImeVisibility.contains(e.getRawX(), e.getRawY())) {
                clearBottomExitState(true);
                MAIN.removeCallbacks(pillLongCheck);
                pillDragForward = false; pillDragDownTime = -1;
                pillTap.reset();
                return;
            }
            // 1000435: passive outside-tap notice so an awake
            // ball sticks to the edge immediately (no pilfer).
            if (action == MotionEvent.ACTION_DOWN)
                MiStepHost.onSpyOutsideDown(e.getRawX(), e.getRawY());
            generation++;
            swipe.reset();
            bottomSwipe.reset();
            bottomPilfered = false;
            if (!bottomExit.active()) restoreBatching();
            if (onStatusExitMotion(e, size)) return;
            onBottomExitMotion(e, size);
            onPillTapMotion(e);
            // Bottom candidate owns this stream; top recognizers only
            // add per-MOVE main-thread queries. Top drag keeps priority.
            if (!bottomExit.active() || MiStepHost.directDragArmed())
                onTopMotion(e,size);
            return;
        }
        statusExit.reset();
        clearBottomExitState(true);
        pillTap.reset();
        cancelTopClosePress();
        if(topSwipe.accepted())endTopMotion(true);
        topSwipe.reset();
        topBack.reset();
        if (action == MotionEvent.ACTION_DOWN) {
            reset();
            admittedEntryGesture = effectiveEntryGesture();
            // DOWN-region filter before the guard/geometry queries:
            // a corner entry can only start in the top 72dp corners,
            // a bottom entry only in the bottom 8dp strip. Any other
            // DOWN (the vast majority, in any app) ignores the whole
            // stream instead of accompanying every MOVE.
            float regionDensity = density();
            boolean inRegion = admittedEntryGesture
                    == WorkspaceOptions.BOTTOM_CENTER_OUTWARD
                    ? e.getRawY() >= size.y - 8f * regionDensity
                    : e.getRawY() < 72f * regionDensity
                            && (e.getRawX() < 72f * regionDensity
                                    || e.getRawX() >= size.x - 72f * regionDensity);
            if (!inRegion) {
                streamIgnored = true;
                return;
            }
            if (!MiStepEntryGuard.canOpen(context)) {
                streamIgnored = true;
                return;
            }
            if (!allowsEntry(size, admittedEntryGesture)) {
                streamIgnored = true;
                log("corner gesture ignored in landscape or native fullscreen");
                return;
            }
        }
        if (action == MotionEvent.ACTION_DOWN) {
            entryContext = MiStepStatusBar.cornerGestureContext();
            float density = density();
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
            float density = density();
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
        float density = density();
        if (size.x >= size.y) { statusExit.reset(); return false; }
        if (action == MotionEvent.ACTION_DOWN) {
            if (MiStepHost.dockedCornerGrabContains(e.getRawX(), e.getRawY())) {
                statusExit.reset(); return false;
            }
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
            if (accepted && MiStepHost.dockedCornerGrabContains(
                    statusExit.downX(), statusExit.downY())) {
                statusExit.reset(); return false;
            }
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
    private void onBottomExitMotion(MotionEvent e, Point size) {
        int action = e.getActionMasked();
        float density = density();
        if (action == MotionEvent.ACTION_DOWN) {
            // Double insurance: a lost UP/CANCEL must not poison the
            // next swipe (stale redraw/hold/pilfer state).
            clearBottomExitState(true);
            // Pill exemption only above the system strip; a start in
            // the physical-bottom system strip stays a candidate so
            // homekey sync knows it, but is never pilfered.
            boolean inPill = MiStepHost.inBottomPill(e.getRawX(), e.getRawY());
            // Pill starts are swipe candidates too (tap/long-press
            // still win by staying still; upward intent pilfers).
            int[] zone = MiStepHost.bottomExitZone();
            bottomExit.down(e.getPointerId(0), e.getPointerCount(),
                    e.getRawX(), e.getRawY(), e.getEventTime(),
                    zone[0], zone[1], zone[2]);
            // Immediate verdict at DOWN (2026-12-18 slow-half-beat
            // fix): start inside the expanded gesture region -> release
            // to the system right now, no 120ms claim-window wait;
            // start outside it (or empty-main / keyboard / pill, zone
            // already -1 there) -> pilfer at upward intent below.
            // The old claim check stole the stream 120ms after intent
            // (re-posted at arm), freezing the native animation, and
            // the release path then waited out a 700ms poll: finger
            // moved, nothing followed, desktop popped after release.
            // Two regions: SYSTEM physical-bottom strip untouched
            // (native animation, user-verified); MAIN white-bar strip
            // is ours (pilfer + inner-card redraw, shell fixed);
            // PILL tap/long only (zone already -1 there).
            bottomRegion = bottomExit.active()
                    ? SwipeRegionPolicy.classify(e.getRawX(), e.getRawY(),
                            zone[0], zone[2], size.y, density, inPill, zone[1],
                            zone.length > 4 ? zone[3] : zone[0],
                            zone.length > 4 ? zone[4] : zone[2])
                    : SwipeRegionPolicy.REGION_NONE;
            if (bottomRegion == SwipeRegionPolicy.REGION_NONE
                    && bottomExit.active()) {
                // Side-window bottom start: inside the union zone
                // but outside main x and above the pill y-band.
                // Never arm home/recents from the side column.
                bottomExit.reset();
                log("bottom candidate disarmed; side bottom x="
                        + Math.round(e.getRawX()) + " y=" + Math.round(e.getRawY()));
            }
            // 1000431 ball-mode passive observer: whole main strip
            // is native-release (observe only, never pilfer/redraw).
            boolean ballObserver = zone.length > 5 && zone[5] == 1;
            bottomNativeRelease = ballObserver
                    || bottomRegion == SwipeRegionPolicy.REGION_SYSTEM;
            bottomSystemEligible = bottomNativeRelease
                    && MiStepHost.nativeSwipeReleaseEligible();
            bottomRedraw = !ballObserver
                    && (bottomRegion == SwipeRegionPolicy.REGION_MAIN
                    || bottomRegion == SwipeRegionPolicy.REGION_PILL)
                    && MiStepHost.mainSwipeRedrawEligible();
            if (bottomRedraw) MiStepHost.onMainSwipeDown();
            if (bottomExit.active()) {
                lastBottomIntentAt = SystemClock.uptimeMillis();
                // Unbatched: the native monitor acts within a frame; a
                // vsync-batched MOVE arrives after it already pilfered.
                try { setInputBatching(false); bottomUnbatched = true; }
                catch (Throwable error) {
                    log("bottom exit immediate input unavailable: " + error);
                }
                log("bottom home candidate; zone=" + zone[0] + "," + zone[1]
                        + "-" + zone[2] + " downY=" + Math.round(e.getRawY())
                        + " nativeRelease=" + bottomNativeRelease
                        + " redraw=" + bottomRedraw
                        + " region=" + SwipeRegionPolicy.regionName(bottomRegion));
            }
        } else if (action == MotionEvent.ACTION_MOVE) {
            // Keyboard up no longer cancels the swipe visual
            // (2026-12-19): swipe-up from the bottom strip shrinks
            // the app linearly even with the IME showing.
            int result = bottomExit.move(e.getPointerId(0), e.getPointerCount(),
                    e.getRawX(), e.getRawY(), e.getEventTime(),
                    Math.round((bottomRegion == SwipeRegionPolicy.REGION_PILL ? 8f : 2f) * density), Math.round(40f * density),
                    Math.round(40f * density));
            if (!claimBottomIntent(result, "move")) return;
            if (bottomRedraw && bottomExitPilfered && bottomExit.active()
                    && !bottomExit.holdFired()) {
                MiStepHost.onMainSwipeProgress(bottomExit.upwardPx());
            } else if (bottomRedraw && !bottomExit.active()) {
                bottomRedraw = false;
                MiStepHost.onMainSwipeCancel();
            }
            if (result == BottomExitSwipe.ARMED) {
                // Hold timer in both modes: native mode relies on the
                // system claiming (CANCEL clears this); if it never
                // claims, checkBottomHold pilfers and opens recents
                // itself instead of leaving the hold dead.
                log("bottom home swipe armed; hold timer started"
                        + " nativeRelease=" + bottomNativeRelease);
                armBottomHoldTimer();
            }
        } else if (action == MotionEvent.ACTION_UP) {
            MAIN.removeCallbacks(bottomHoldCheck);
            restoreBatching();
            boolean holdFired = bottomExit.holdFired();
            // Final position may arrive only on UP: feed it first so
            // a fast swipe arms, then judge release at UP coords.
            if (!holdFired) {
                int upResult = bottomExit.move(e.getPointerId(0),
                        e.getPointerCount(), e.getRawX(), e.getRawY(),
                        e.getEventTime(),
                        Math.round((bottomRegion == SwipeRegionPolicy.REGION_PILL ? 8f : 2f) * density),
                        Math.round(40f * density),
                        Math.round(40f * density));
                // Fast flick whose final position arrives only on
                // UP: pilfer before judging home, else the app also
                // completes its tap/scroll on the same stream.
                if (!claimBottomIntent(upResult, "up")) return;
            }
            boolean quickHome = bottomExit.releaseHomeAt(
                    e.getRawX(), e.getRawY());
            log("bottom swipe-up released; quickHome=" + quickHome
                    + " pilfered=" + bottomExitPilfered
                    + " nativeRelease=" + bottomNativeRelease
                    + " nativeClaimed=" + bottomNativeClaimed);
            if (quickHome && bottomNativeRelease && !bottomNativeClaimed) {
                // System never claimed this stream (no CANCEL, no
                // homekey): no native animation is running, so go
                // home immediately instead of polling up to 700ms
                // for a landing that cannot happen.
                lastNativeReleaseAt = SystemClock.uptimeMillis();
                log("native release unclaimed at up; immediate main home");
                MiStepHost.requestMainHome();
            } else if (quickHome && bottomNativeRelease) {
                lastNativeReleaseAt = SystemClock.uptimeMillis();
                MiStepHost.onNativeSwipeReleased();
            } else if (quickHome && bottomRedraw) {
                bottomRedraw = false;
                MiStepHost.onMainSwipeHome();
            } else if (quickHome) MiStepHost.requestMainHome();
            else if (bottomRedraw && !holdFired) {
                bottomRedraw = false;
                MiStepHost.onMainSwipeCancel();
            }
            clearBottomExitState(true);
        } else if (action == MotionEvent.ACTION_CANCEL
                || action == MotionEvent.ACTION_POINTER_DOWN
                || action == MotionEvent.ACTION_POINTER_UP) {
            MAIN.removeCallbacks(bottomHoldCheck);
            bottomNativeClaimed = action == MotionEvent.ACTION_CANCEL;
            restoreBatching();
            if (bottomExit.active()) {
                // Only a CANCEL after intent/armed is native-claim
                // evidence. Any other cancel (tap stolen, second
                // finger) must not fall back to home.
                boolean claimed = action == MotionEvent.ACTION_CANCEL
                        && (bottomExit.armed() || bottomExit.intentSent());
                if (claimed) lastBottomIntentAt = SystemClock.uptimeMillis();
                log("bottom home swipe cancelled; armed="
                        + bottomExit.armed() + " claimed=" + claimed
                        + " nativeRelease=" + bottomNativeRelease);
                if (bottomNativeRelease && claimed) {
                    lastNativeReleaseAt = SystemClock.uptimeMillis();
                    MiStepHost.onNativeSwipeReleased();
                } else if (bottomRedraw && !bottomExit.holdFired()) {
                    MiStepHost.onMainSwipeCancel();
                }
            }
            clearBottomExitState(true);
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
        float density = density();
        int limit = Math.round(32f * density);
        // v1.0.47: keyboard up -> pill band is behind it; never arm a
        // spy tap/long there (band is already null then, this also
        // covers the visibility flip racing this DOWN).
        if (action == MotionEvent.ACTION_DOWN
                && MiStepImeVisibility.contains(e.getRawX(), e.getRawY())) {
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
                MAIN.removeCallbacks(pillStillClaim);
                MAIN.postDelayed(pillStillClaim, 150L);
                MAIN.postDelayed(pillLongCheck, 400L);
                log("pill spy down x=" + Math.round(e.getRawX())
                        + " y=" + Math.round(e.getRawY()));
            } else if (band != null && e.getPointerCount() == 1
                    && e.getRawY() >= band[1] && e.getRawY() <= band[3]) {
                sidePressX = e.getRawX(); sidePressY = e.getRawY();
                MAIN.removeCallbacks(sideStillClaim);
                MAIN.postDelayed(sideStillClaim, 150L);
            }
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (sidePressX >= 0 && (Math.abs(e.getRawX() - sidePressX) > limit
                    || sidePressY - e.getRawY() > 12f)) {
                sidePressX = -1f;
                MAIN.removeCallbacks(sideStillClaim);
            }
            if (pillDragForward) {
                MiStepHost.onSpyPillDragMotion(action, e.getRawX(),
                        e.getRawY(), pillDragDownTime);
                return;
            }
            if (pillTap.move(e.getPointerId(0), e.getPointerCount(),
                    e.getRawX(), e.getRawY(), limit)
                    == PillTapGesture.CANCELLED) {
                MAIN.removeCallbacks(pillLongCheck);
                MAIN.removeCallbacks(pillStillClaim);
                MiStepHost.onSpyPillCancel(pillTap.downX());
            }
        } else if (action == MotionEvent.ACTION_UP) {
            sidePressX = -1f; MAIN.removeCallbacks(sideStillClaim);
            if (pillDragForward) {
                pillDragForward = false;
                MAIN.removeCallbacks(pillLongCheck);
                pillTap.reset();
                MiStepHost.onSpyPillDragMotion(action, e.getRawX(),
                        e.getRawY(), pillDragDownTime);
                return;
            }
            MAIN.removeCallbacks(pillLongCheck);
            MAIN.removeCallbacks(pillStillClaim);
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
            sidePressX = -1f; MAIN.removeCallbacks(sideStillClaim);
            MAIN.removeCallbacks(pillLongCheck);
            MAIN.removeCallbacks(pillStillClaim);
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
            clearBottomExitState(true);
            return;
        }
        boolean holdDeadlineHit = bottomHoldDeadline > 0
                && SystemClock.uptimeMillis() >= bottomHoldDeadline;
        float density = density();
        if (bottomExit.holdPeek(SystemClock.uptimeMillis())) {
            lastBottomHoldAt = SystemClock.uptimeMillis();
            if (bottomNativeRelease && !bottomNativeClaimed
                    && bottomSystemEligible && !holdDeadlineHit) {
                // System region untouched while it may still claim;
                // recheck at deadline instead of dying silently.
                log("system region hold; left to system, deadline recheck");
                MAIN.postDelayed(bottomHoldCheck, 50L);
                return; // peek did not consume; hold stays alive
            } else if (bottomNativeRelease && !bottomNativeClaimed) {
                // Empty-main system strip unclaimed: fallback recents
                // so hold is not dead; quick release stays desktop.
                boolean pilfered = pilferPointers();
                bottomNativeRelease = false;
                bottomExitPilfered = pilfered;
                log("system region empty-main hold fallback recents pilfer="
                        + pilfered);
                if (!pilfered) {
                    // Stream not ours: do not fake recents success.
                    clearBottomExitState(true);
                    return;
                }
            } else {
                log("bottom swipe-up hold -> native recents");
            }
            bottomExit.consumeHold();
            if (bottomRedraw) {
                bottomRedraw = false;
                MiStepHost.onMainSwipeRecents();
            } else MiStepHost.requestRecents();
            clearBottomExitState(false);
        } else if (holdDeadlineHit && bottomNativeRelease
                && bottomSystemEligible && !bottomNativeClaimed) {
            // SYSTEM region, system never claimed and finger still
            // moving past deadline: drag, not hold; stop deferring.
            log("bottom hold deadline; drag not hold, no more defer");
        } else {
            // Ours region: keep checking while finger stays down --
            // creep-then-stop after the old deadline still holds.
            // Release/CANCEL removes this callback, so no tail.
            // Finger still moving; recheck shortly for stillness.
            MAIN.postDelayed(bottomHoldCheck, 50L);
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
        if (MiStepHost.directDragArmed()
                && action != MotionEvent.ACTION_DOWN) {
            MiStepHost.onDirectDragMotion(action, e.getRawX(), e.getRawY());
            if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL
                    || action == MotionEvent.ACTION_POINTER_DOWN)
                cancelTopClosePress();
            return;
        }
        float density = density();
        if (action == MotionEvent.ACTION_DOWN) {
            cancelTopClosePress();
            if (e.getPointerCount() != 1) return;
            // Stage-2 direct windows operate alone
            // first; otherwise the classic occupied top window.
            int[] direct = MiStepHost.directWindowAt(
                    e.getRawX(), e.getRawY());
            if (direct != null) {
                directCloseSlot = direct[4];
                topCloseToken = MiStepHost.directWindowToken(
                        directCloseSlot, e.getRawX(), e.getRawY());
                if (topCloseToken == null) { directCloseSlot = -1; return; }
            } else {
                int[] bounds = MiStepHost.topCloseBadgeBounds();
                if (bounds == null
                        || e.getRawX() < bounds[0] || e.getRawX() > bounds[2]
                        || e.getRawY() < bounds[1] || e.getRawY() > bounds[3]) return;
                topCloseToken = MiStepHost.topDismissToken();
                if (topCloseToken == null) return;
            }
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
        int slot = directCloseSlot;
        float downX = topClosePress.downX();
        float downY = topClosePress.downY();
        cancelTopClosePress();
        if (token == null || !pilferPointers()) {
            log("top long press seen but pilfer failed; badge skipped");
            return;
        }
        log("top long press -> close badge slot=" + slot);
        if (slot >= 0)
            MiStepHost.requestDirectCloseBadge(slot, token, downX, downY);
        else
            MiStepHost.requestTopCloseBadge(token, downX, downY);
    }

    private void cancelTopClosePress() {
        MAIN.removeCallbacks(topCloseCheck);
        topClosePress.reset();
        topCloseToken = null;
        directCloseSlot = -1;
    }

    private void onTopMotion(MotionEvent e,Point size) {
        // 1000464: focus follows touched direct window (passive).
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN
                && e.getPointerCount() == 1)
            MiStepHost.onDirectWindowDown(e.getRawX(), e.getRawY());
        onTopCloseMotion(e);
        // Long-press drag owns this stream: skip the per-MOVE top
        // swipe/back/token queries on the SystemUI main thread and
        // keep the two-finger recognizers out of the drag.
        if (MiStepHost.directDragArmed()) return;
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
                density(),
                MiStepHost.topGestureDirection(), owner);
        if (back == TopEdgeBackSwipe.CLAIM && !pilferPointers()) topBack.reset();
        if (back == TopEdgeBackSwipe.BACK && topTaskAtDown!=null
                && java.util.Objects.equals(topTaskAtDown,owner)) MiStepHost.requestTopBack(topTaskAtDown);
        if (topBack.claimed() || back == TopEdgeBackSwipe.BACK) { topSwipe.reset(); return; }
        int result=topSwipe.event(e.getActionMasked(),count,e.getPointerId(0),count>1?e.getPointerId(1):-1,
                e.getRawX()-bounds[0],e.getRawY()-bounds[1],
                count>1?e.getRawX(1)-bounds[0]:0,count>1?e.getRawY(1)-bounds[1]:0,
                e.getEventTime(),bounds[2]-bounds[0],bounds[3]-bounds[1],
                density(),topTaskAtDown!=null,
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
            if (monitor == null) return false;
            Object platform = XposedHelpers.getObjectField(monitor, "mInputMonitor");
            if (platform == null) return false;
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
        clearBottomExitState(true);
        pillDragForward = false;
        pillDragDownTime = -1;
        MAIN.removeCallbacks(pillLongCheck);
        statusExit.reset();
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
        try { setInputBatching(true); bottomUnbatched = false; }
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
        // Single sink: queue only, writer thread does the IO.
        MiStepLog.i(message);
    }
}
