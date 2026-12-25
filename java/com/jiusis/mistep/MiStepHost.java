package com.jiusis.mistep;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Point;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Region;
import android.os.Handler;
import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;
import android.os.UserHandle;
import android.os.UserManager;
import android.hardware.display.DisplayManager;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * v1.6.1：核对原生任务/表面绑定，确认脱离后清槽，退出恢复遗留副任务。
 * 宿主不参与显示缩放，保持正常物理坐标；主区画面与触摸均让给下层系统。
 *
 * 调试广播：com.jiusis.mistep.TOGGLE / com.jiusis.mistep.DEBUG(slot,pkg,swap)。
 */
public final class MiStepHost {
    static final String LANDSCAPE_MODE_ACTION = "com.jiusis.mistep.LANDSCAPE_MODE";

    private static final String DESKTOP_ICON_LAUNCH_ACTION =
            "com.jiusis.mistep.DESKTOP_ICON_LAUNCH";

    private static final String TAG = "MiStepProbe";
    private static final int SLOT_MAIN = 0;
    private int CELL_SLOT_COUNT = 1 + MiStepLayout.CELL_COUNT;
    private static final int SLOT_TOP = 1 + MiStepLayout.MAX_CELL_COUNT;
    private static final int SLOT_COUNT = SLOT_TOP + 1;
    private FrameLayout tabletTools;
    private boolean tabletToolsOpen;
    private boolean taskCellsCovered;
    static final String TOP_TASK_STATE_ACTION = "com.jiusis.mistep.TOP_TASK_STATE";
    private static final long LAUNCH_TIMEOUT_MS = 4000L;
    private static final long SIDE_PROMOTION_TIMEOUT_MS = 3500L;

    private static volatile MiStepHost sInstance;

    private final Context ctx;
    private final Executor executor;
    private final Object factory;
    private final Object transitions;
    private final Handler main = new Handler(Looper.getMainLooper());

    private volatile Slot[] slots = new Slot[SLOT_COUNT];
    private final java.util.ArrayList<Slot> sideOrder = new java.util.ArrayList<>();
    private boolean sideScrolling, sideArmed, sideCaptured;
    private Object pendingSideView;
    private float sideDownX, sideDownY, sideLastPosition, sideOffset, savedSideOffset;
    private final java.util.ArrayList<Slot> sideAttached = new java.util.ArrayList<>();
    private android.animation.ValueAnimator sideScrollAnimator;
    private VsyncAnim.Handle sidePageAnim;
    private android.view.VelocityTracker sideVelocity;
    private android.widget.OverScroller sideFling;
    private Runnable sideFlingFrame;
    private boolean sideCompacting, sideDesktopRevealing;
    // v1.0.42 side paging: max 6 pages, added only via dots popup (+).
    private int sidePageCount = 1, desiredSideRows, pendingSidePage = -1;
    private int pendingSideDirection;
    private boolean pageGestureArmed, pageGestureFired;
    private View pageDots;
    private FrameLayout pageClosePopup;
    private boolean closingSidePage, pagePopupOpen, reopenPagePopup;
    private float pageGestureStartX, pageGestureStartY;
    // v1.0.46 finger-follow page drag (two-finger side swipe + dots).
    private boolean pageDragActive;
    private int pageDragStartPage;
    private float pageDragStartOffset, pageDragStartX, pageDragLastX;
    private float pageDragVelocity;
    private long pageDragLastTime;
    private float pageDragDiagOffset = Float.NaN;
    private long sideRevealGeneration;
    private final java.util.IdentityHashMap<Slot, Float> sideCompactionShift = new java.util.IdentityHashMap<>();
    private float sideCompactionProgress;
    private Object sideViewport;
    private final Rect sideViewportCrop = new Rect();
    // Exit ghost: exact surfaces swept on exit, retained so delayed
    // re-sweeps re-hide and log parent/backing/stroke/viewport even
    // after slot fields clear or backing/stroke are destroyed
    // (previously delayed logs silently lacked them). v1.0.62: each
    // row binds its taskId/token; releasing that task removes its
    // task-bound rows (failure restores them) so a desktop launch
    // inside the 700ms..20s sweep window no longer opens black.
    private final java.util.ArrayList<MiStepExitSweep.Row> exitSweepSnapshot =
            new java.util.ArrayList<>();
    private long exitSweepEpoch = -1;
    // Serial retained/native-fullscreen releases: transferBusy queues
    // instead of dropping (v1.0.62).
    private final MiStepExitSweep.ReleaseQueue<Slot> pendingRetainedReleases =
            new MiStepExitSweep.ReleaseQueue<>();
    private MiStepExitSweep.ReleaseQueue.Entry<Slot> retainedReleaseInFlight;
    private boolean retainedReleaseDrainScheduled;
    private Slot pendingTopReleaseSlot;
    private int pendingTopReleaseTaskId = -1;
    private Object pendingTopReleaseToken;
    private int pendingTopReleaseAttempts;
    private boolean pendingTopReleaseScheduled;
    private FrameLayout sideInputViewport;

    private volatile MiStepLayout layout;
    private FrameLayout root;
    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private DisplayManager displayManager;
    private DisplayManager.DisplayListener displayListener;
    private volatile int displayRotation = -1;
    private boolean geometryRefreshQueued;
    private int geometryRefreshDeferrals;
    private boolean geometryRefreshAfterLive;
    private int lpY = 0;
    private boolean zoomed;
    private String lastBroadcastZoom;
    private volatile int screenW = 1080;
    private volatile int screenH = 2460;
    private volatile int screenDensityDpi = 420;
    private final Object taskUsersLock = new Object();
    private final Object taskWindowStatesLock = new Object();
    private final java.util.Map<Integer, TaskWindowState> taskWindowStates =
            new java.util.HashMap<>();
    private volatile java.util.Set<Integer> taskUserIds;
    private volatile long taskUserIdsReadAt;
    private volatile String taskUserIdsReadError;
    private volatile boolean screenOn = true;
    private Slot launchCurrentSlot;
    private Promotion promotion;
    private SwapPreview swapPreview;
    private Object swapPreviewStatusOwner;
    private final MiStepStatusBar statusBar;
    private volatile HomeTaskReturn coveredHome;
    private CellMovePreview cellMovePreview;
    private Bitmap mainBackdrop;
    private View topStripBacking;
    private View quickRailDock;
    /** Global blurred-wallpaper backdrop (main task hole punched out). */
    private View globalBacking;
    /** Bottom floating toolbar pill (phone render). */
    private FrameLayout toolbarPill;
    // v1.0.52: toolbar pill fade factor, same 280ms settle rhythm
    // as the swap end fade; layout/workspace alpha writes multiply
    // by it so the pill never pops back mid-swap.
    private float toolbarPillFade = 1f;
    private VsyncAnim.Handle toolbarPillAnimator;
    /** v1.0.30 pill touch-extension tap candidate (outside visual pill). */
    private boolean pillTapArmed;
    /** v1.0.47: pill-band stream swallowed whole while the keyboard is
     *  up (stale touch region race); never fires a pill button and
     *  never falls through to the task underneath. */
    private boolean pillImeSwallow;
    private float pillTapDownX, pillTapDownY;
    private long pillTapDownTime;
    /** downTime of the last pill tap the host itself executed (spy dedupe). */
    private long pillTapHandledDownTime = -1;
    /** Bottom pill long-press (editor / centre menu): the pill stream
     *  is intercepted here and by the spy, so the buttons' own
     *  OnLongClickListener never fires; dispatch it explicitly. */
    private long pillLongFiredDownTime = -1;
    /** downTime whose bottom-drag end already ran (host/spy dedupe). */
    private long pillDragEndedDownTime = -1;
    private long lastClipboardTapMs;
    /** v1.0.35: gesture that closed the clipboard by tapping outside it. */
    private boolean clipboardOutsideGesture;
    /** White hairline frames around main/cells/top live tasks. */
    private final View[] frameViews = new View[SLOT_COUNT];
    private View mainGapBacking;
    private Bitmap wallpaperBackdrop;
    private boolean wallpaperBackdropRequested;
    // A1 dirty check for applyWallpaperBackdrops: identity refs for the
    // two critical inputs plus a hash of every other input it reads.
    // Steady heartbeat passes skip the full drawable rebuild; any
    // wallpaper/geometry/alpha/scene change misses and rebuilds.
    private Bitmap wallpaperBackdropAppliedBitmap;
    private MiStepLayout wallpaperBackdropAppliedLayout;
    private long wallpaperBackdropAppliedKey;
    private boolean wallpaperBackdropApplied;
    private BroadcastReceiver wallpaperReceiver;
    private BroadcastReceiver desktopIconReceiver;
    private BroadcastReceiver liveZoomReceiver;
    private LiveZoomRequest pendingLiveZoom;
    private MiStepUnlockHandoff unlockHandoff;
    private final FinishTransactions<Long> keyguardTransactions = new FinishTransactions<>(16);
    private boolean mainBackdropRequested;
    /** mirror 承载时主区显示的桌面/上一主区快照（避免隐藏任务后主区全黑）。 */
    private View carrierBackdrop;
    private int carrierSlotIndex = -1;
    private MiStepTopBar topBar;
    private final Runnable pillLongCheck = () -> {
        if (!pillTapArmed || topBar == null
                || MiStepImeVisibility.visible()) return;
        pillLongFiredDownTime = pillTapDownTime;
        pillTapHandledDownTime = pillTapDownTime;
        String label = topBar.performPillLongAt(pillTapDownX, pillTapDownY);
        log("pill long x=" + Math.round(pillTapDownX) + " label=" + label);
    };
    private volatile WorkspaceOptions workspaceOptions = WorkspaceOptions.DEFAULT;
    private float appliedRefreshRate, attemptedRefreshRate = -1f;
    private WorkspaceSettingsClient workspaceSettings;
    private FrameLayout topLiveClip;
    private MiStepTopTaskPane topTaskPane;
    private MiStepTopRoll topRoll;
    private final TopTaskState topTaskState = new TopTaskState();
    private final java.util.Map<TopTaskState.Key, Boolean> topDirections = new java.util.HashMap<>();
    private Slot topOriginalSlot;
    private TopCandidate tabletCoveredMain;
    private TopTaskState.Key tabletReturnedTop;
    private boolean topFromMain, topFace;
    private boolean topSelectionPending;
    private long topFaceGeneration;
    private MiStepTopTaskTransition topTransition;

    private static final class TopCandidate {
        final LiveTask task;
        final TopTaskState.Key key;
        final Slot source;
        final boolean landscape;
        TopCandidate(LiveTask task, TopTaskState.Key key, Slot source, boolean landscape) {
            this.task=task; this.key=key; this.source=source; this.landscape=landscape;
        }
    }
    private View sideBacking;
    /** 侧栏按格分段的不透明底板；承载格需要把它藏起来让下面的真实任务画面透出来。 */
    private final View[] sideBackingViews = new View[SLOT_COUNT];
    private boolean mainOnRight;
    private View dragGhost;
    private boolean dragMoved;
    private float dragStartRawX;
    private float dragStartRawY;
    private Slot dragTarget;
    private volatile boolean keyguardLocked;
    private volatile boolean retainedForLock;
    private boolean retainedWindowPrepared;
    private long retainedWindowGeneration;
    private volatile boolean keyguardWindowHidden;
    private boolean keyguardWindowNotTouchable;
    private float keyguardWindowAlpha;
    private int keyguardResumeIndex = -1;
    // v1.0.51: unlock reconcile watchdog. Whichever unlock path arrives
    // first (handoff / USER_PRESENT / SCREEN_ON / native wake) used to
    // swallow the others, leaving retained/locked/NOT_TOUCHABLE/pill
    // residue: visible workspace, dead touches, missing bottom bar.
    private long unlockReconcileGeneration;
    private int unlockReconcileAttempts;
    private volatile boolean retainedOnExit;
    private long retainedExitSourceEpoch = -1;
    private String pendingSuspendReason;
    private static final int ACTIVE = 0, SUSPENDING = 1, SUSPENDED = 2, RESUMING = 3;
    private volatile int scene = ACTIVE;
    private long sceneEpoch;
    private boolean suspendRequested;
    private final MiStepNavigationPolicy.EmptyMainGesture emptyMainGesture =
            new MiStepNavigationPolicy.EmptyMainGesture();
    private boolean landscapeSuspended;
    private boolean transferBusy;
    private boolean overlayRefreshScheduled;
    private static boolean boundsHooksReady;
    private static boolean legacyTaskInfoCallbacks;
    private static boolean surfaceHooksReady;
    private Object surfaceObserver;
    private volatile boolean traceNextSwap;
    private volatile MiStepSwapTrace swapTrace;
    private boolean compactPending;
    private MiStepCellMotion cellMotion;
    private MiStepSideDismiss sideDismiss;
    private Slot sideDismissSlot;
    private float topDismissDx, topDismissDirection;
    // v1.0.21 close badge: long-press an occupied side cell / top window
    // pops a ✕ badge in its own overlay window (above the ZOrderOnTop
    // top task surface); tapping it truly removes the task.
    private final CloseBadgeGesture closeBadgePress = new CloseBadgeGesture();
    private Slot closeBadgePressSlot;
    private long closeBadgePressEpoch;
    private final Runnable closeBadgePressCheck = this::fireCloseBadgePress;
    private FrameLayout closeBadgeRoot;
    private View closeBadgeView;
    private Slot closeBadgeSlot;
    private int closeBadgeTaskId = -1;
    private long closeBadgeEpoch;
    private Object closeBadgeToken;
    private boolean closeBadgeClosing;
    private final Runnable closeBadgeTimeout = this::onCloseBadgeTimeout;
    // v1.0.39 still (静止): long-press dual badges (left ❚❚/▶, right ✕).
    // State follows the task token, never the cell, so side<->top drag
    // swaps, top face flips and left/right layout swaps keep it.
    private FrameLayout stillBadgeRoot;
    private View stillBadgeView;
    private final java.util.Map<Object, StillRecord> stillByToken =
            new java.util.HashMap<>();
    private Slot stillVisualSlot;
    private Object stillVisualToken;

    private static final class StillRecord {
        final int taskId;
        final String pkg;
        final String label;
        boolean wasPlaying;
        boolean pausedByUs;
        boolean transferring;
        boolean hiddenApplied;
        int uid;
        boolean audioMuteRequested;
        int audioRoute = -1;
        Bitmap snapshot;
        android.graphics.drawable.Drawable drawable;
        StillRecord(int taskId, String pkg, String label) {
            this.taskId = taskId; this.pkg = pkg; this.label = label;
        }
    }
    // v1.0.31 long-press drag swap: long-press still pops the close badge;
    // moving past the threshold after the long press starts a drag with a
    // following ghost + drop-target highlight. Release swaps with the
    // highlighted window (side cell / top window / main), releasing
    // outside any target animates back. Geometry is proportional
    // (RenderGeometry / layout bounds), no device pixels hard-coded.
    private Slot dragArmedSlot;
    private Slot dragConsumedSlot;
    private Slot dragSlot;
    private float dragDownX, dragDownY;
    // Drag-swap ghost is separate from the window-drag swapGhost: the
    // two features must never remove each other's view or leak one.
    private View dragSwapGhost;
    private View swapGhost; // window-drag (collect main) ghost only
    private View swapHighlight;
    private int dragTargetKind; // DragSwapPolicy kind of the highlighted target
    private Slot dragTargetSlot;
    private int[] dragHighlightRect;
    // Identity captured at arm time; any change cancels the drag
    // instead of swapping whatever task later lands in the slot.
    private long dragArmedAt;
    private long dragSceneEpoch;
    private long dragTaskEpoch;
    private int dragTaskId = -1;
    private Object dragTaskToken;
    private long dragStartedAt;
    private final Runnable dragWatchdog = () -> {
        if (dragSlot != null && DragSwapPolicy.expired(dragStartedAt,
                SystemClock.uptimeMillis(), DragSwapPolicy.DRAG_TIMEOUT_MS)) {
            log("drag swap watchdog: no UP/CANCEL, cancelling drag slot="
                    + dragSlot.index);
            cancelDragSwap("watchdog");
        }
    };
    // Token of the in-flight drag-initiated transfer, for its watchdog.
    private Object dragTransferToken;
    private static final class CellMovePlan {
        final Slot slot;
        final Rect from;
        CellMovePlan(Slot slot, Rect from) { this.slot = slot; this.from = from; }
    }
    private volatile boolean liveSwapInputBlocked;
    private MiStepTransitionInput transitionInput;
    private View transitionInputWindow;
    private final android.os.IBinder desktopSceneOwner = new android.os.Binder();
    private volatile long desktopRegistrationSequence;
    private final FinishTransactions<RenderBinding> finishTransactions = new FinishTransactions<>(16);
    private final FinishTransactions<Long> workspaceFinishes = new FinishTransactions<>(16);

    private final java.util.Map<Object, OwnedTask> ownedTasks = new java.util.HashMap<>();

    private static final class Slot implements SlotPositions.Entry {
        int index;
        View view;
        View hint;
        Object controller;
        int taskId = -1;
        Object taskToken;
        int[] rect;
        int sideRow = -1;
        volatile boolean sideShown, sidePrepared;
        Object sideViewportParent, sideViewportSurface;
        int windowMode = -1;
        TaskWindowState windowState;
        boolean occupied;
        boolean taskVisible;
        boolean reassertPending;
        long modeGuardUntil;
        int modeRepairAttempts;
        boolean modeAdmissionPending;
        final VisibilityRepair visibilityRepair = new VisibilityRepair();
        // v0.9 缩放渲染：任务按满屏排版，靠矩阵缩到格子里
        Object scaleSurface;
        Object cellBackground;
        android.view.Surface cellBackgroundProducer;
        // Top window double-stroke as a SurfaceControl layer above the task
        // leash: the top TaskView is ZOrderOnTop, so a root View frame is
        // always composited under the task surface (v1.0.18 bringToFront
        // could never show it while occupied).
        Object topStroke;
        android.view.Surface topStrokeProducer;
        Object cellBackgroundParent;
        int cellBackgroundWidth;
        int cellBackgroundHeight;
        int cellBackgroundColor;
        // A2: last obscured-touch-region applied to view, for dedupe.
        View touchRegionView;
        long touchRegionKey;
        long touchRegionAppliedAt;
        boolean scaleOnLeash;
        int scaleTaskId = Integer.MIN_VALUE;
        float scaleApplied = -1f;
        int scaleAttempts;
        int taskUid;
        String pkg;
        // A tap swaps; an outward swipe releases this exact task to the background.
        MotionEvent bufferedDown;
        long touchTaskEpoch, touchSceneEpoch;
        boolean injecting;
        volatile boolean promoting;
        boolean launching;
        // v1.0.22: parent surface hidden until leash radius is written
        // in the same transaction that first shows it (entry wedge flash).
        boolean cellRevealGated;
        int retiredTaskId = -1;
        long taskEpoch;
        int removalCheckTask = -1;
        volatile boolean parked;
        volatile boolean frozen;
        // v1.0.39 still: snapshot cover + hidden task; mirrors stillByToken.
        volatile boolean still;
        volatile boolean closing;
        volatile boolean nativeReleasePending;
        String lastTopActivity;
        // fullscreen-only 应用的 mirror 承载：任务仍是满屏前台，画面被移出屏幕，
        // 副本镜像显示在格子里；点击格子把原任务移回主区。
        int carrierTaskId = -1;
        Object carrierLeash;
        Object carrierMirror;
        View carrierTapView;
        boolean carrier;
        PendingSidePromotion pendingSidePromotion;

        Slot(int index) {
            this.index = index;
        }

        public int position() { return index; }
        public void position(int value) { index = value; }
    }

    private static final class PendingSidePromotion {
        final Slot slot;
        final int taskId;
        final Object token;
        final long sceneEpoch;
        final long bindingEpoch;
        final long deadline;
        final String pkg;
        boolean desktopLaunch;
        int attempts;

        PendingSidePromotion(Slot slot, long sceneEpoch, boolean desktopLaunch, long deadline) {
            this.slot = slot;
            taskId = slot.taskId;
            token = slot.taskToken;
            this.sceneEpoch = sceneEpoch;
            bindingEpoch = slot.taskEpoch;
            pkg = slot.pkg;
            this.desktopLaunch = desktopLaunch;
            this.deadline = deadline;
        }
    }

    private static final class OwnedTask {
        final int id;
        final Object token;
        Object surface;
        Object recoveryController;
        int userId = -1;
        boolean recoveryCandidate;
        OwnedTask(int id, Object token) { this.id = id; this.token = token; }
    }

    private final FinishTransactions<NativeObservation> nativeObservations = new FinishTransactions<>(16);
    private volatile NativeObservation pendingNativeObservation;

    /** One commit signal or the bounded watchdog starts the same state verification. */
    private final class NativeObservation implements Runnable {
        final Object token;
        final Runnable check;
        final java.util.concurrent.atomic.AtomicBoolean consumed = new java.util.concurrent.atomic.AtomicBoolean();
        NativeObservation(Object token, Runnable check) { this.token = token; this.check = check; }
        public void run() {
            if (!consumed.compareAndSet(false, true)) return;
            main.removeCallbacks(this);
            if (pendingNativeObservation == this) pendingNativeObservation = null;
            check.run();
        }
    }

    private NativeObservation observeNativeCommit(Object token, Runnable check) {
        NativeObservation observation = new NativeObservation(token, check);
        pendingNativeObservation = observation;
        main.postDelayed(observation, 350L); // Fallback if the target omits the transition/commit callback.
        return observation;
    }

    private void cancelNativeObservation(NativeObservation observation) {
        if (observation == null) return;
        observation.consumed.set(true);
        main.removeCallbacks(observation);
        if (pendingNativeObservation == observation) pendingNativeObservation = null;
    }

    private static final class Promotion {
        final Slot slot;
        final int taskId;
        final Object token;
        final java.util.List<Object> otherSideTokens = new java.util.ArrayList<>();
        volatile boolean cancelled;
        volatile boolean handoffAttempted;
        volatile boolean handoffComplete;
        boolean background;
        boolean externalLaunch;
        boolean nativeSwap;
        boolean nativeFlip;
        boolean nativeHome;
        boolean nativeCollect;
        Runnable notificationLaunch;
        long liveZoomGuardUntil;
        MiStepLayout previousLayout;
        MiStepLayout targetLayout;
        boolean candidateRecovery;
        volatile boolean liveMainReveal;
        boolean restoreMainOpacityAfterHandoff;
        MiStepTopTaskTransition revealTransition;
        volatile boolean nativeSubmitted;
        volatile boolean cancelRequested;
        volatile boolean nativeCompleting;
        boolean liveMainFocusPrepared;
        int liveMainUserId = -1;
        PromotionFocusTransfer.Result liveMainFocusResult;
        LiveSwapVisualLease liveVisual;
        MiStepLiveBackdrop liveBackdrop;
        final java.util.List<LiveSwapVisualLease> peerVisuals = new java.util.ArrayList<>();
        final java.util.List<LivePeerBinding> livePeers = new java.util.ArrayList<>();
        OwnedTask previousMainCandidate;
        LiveTask previousMain;
        LiveTask homeBeforeCover;
        LiveTask collectionHome;
        boolean previousMainOnRight;
        boolean targetMainOnRight;
        LiveLiftPreview liveLift;
        /** 交换时主任务（previousMain）的真实 leash：桥上给它挖洞做 view 级缩小动画。 */
        Object mainLeash;
        Bitmap compactSnapshot;
        Rect compactSnapshotRect;
        long sceneEpoch;
        long bindingEpoch;

        Promotion(Slot slot, Slot[] slots) {
            this.slot = slot;
            this.taskId = slot.taskId;
            this.token = slot.taskToken;
            for (Slot other : slots) {
                // A parked/frozen or already hidden cell is not a live peer that can
                // block promotion. Requiring it visible caused spurious rollbacks
                // after the user returned from Home with a stale side binding.
                if (other != slot && (other.sideRow < 0 || other.sideShown)
                        && other.occupied && !other.parked && !other.frozen
                        && other.taskVisible && other.taskToken != null) {
                    otherSideTokens.add(other.taskToken);
                }
            }
        }
    }

    private static final class LivePeerBinding {
        final Slot slot;
        final long epoch;
        final int id;
        final Object token, controller;
        LivePeerBinding(Slot slot) {
            this.slot = slot; epoch = slot.taskEpoch; id = slot.taskId;
            token = slot.taskToken; controller = slot.controller;
        }
    }

    /** Hide only the selected cell's Host drawings; its SurfaceView stays attached. */
    private static final class LiveSwapVisualLease {
        private static final class AlphaHold {
            int count;
            float alpha;
            AlphaHold(float alpha) { this.alpha = alpha; }
        }
        private static final java.util.IdentityHashMap<View, AlphaHold> held = new java.util.IdentityHashMap<>();
        final View backing, hint;
        final float backingAlpha, hintAlpha;
        final int backingVisibility, hintVisibility;
        boolean restored;
        LiveSwapVisualLease(View backing, View hint) {
            this.backing = backing; this.hint = hint;
            backingAlpha = backing == null ? 1f : backing.getAlpha();
            hintAlpha = hint == null ? 1f : hint.getAlpha();
            backingVisibility = backing == null ? View.GONE : backing.getVisibility();
            hintVisibility = hint == null ? View.GONE : hint.getVisibility();
            acquire(backing);
            acquire(hint);
        }
        private static void acquire(View view) {
            if (view == null) return;
            AlphaHold hold = held.get(view);
            if (hold == null) { hold = new AlphaHold(view.getAlpha()); held.put(view, hold); }
            hold.count++; view.setAlpha(0f);
        }
        static void writeAlpha(View view, float alpha) {
            if (view == null) return;
            AlphaHold hold = held.get(view);
            if (hold != null) hold.alpha = alpha;
            else view.setAlpha(alpha);
        }
        private static void release(View view) {
            if (view == null) return;
            AlphaHold hold = held.get(view);
            if (hold != null && --hold.count == 0) {
                held.remove(view); view.setAlpha(hold.alpha);
            }
        }
        void restore() {
            if (restored) return;
            restored = true;
            // Nested handoffs and late fade callbacks cannot resurrect shared chrome.
            // Restore the latest requested alpha only when the last owner releases it.
            release(backing);
            release(hint);
        }
        /**
         * v1.0.52: settle redraw fades in slowly instead of popping
         * in one frame after the swap (collective flash; a still
         * cell's snapshot hint placeholder-fades the same way while
         * its live surface stays hidden). Only the last owner's
         * release fades; nested holds restore instantly as before.
         */
        void fadeRestore() {
            if (restored) return;
            restored = true;
            java.util.List<Object[]> targets = new java.util.ArrayList<>();
            for (View view : new View[]{backing, hint}) {
                if (view == null) continue;
                AlphaHold hold = held.get(view);
                if (hold == null) continue;
                if (--hold.count == 0) {
                    held.remove(view);
                    targets.add(new Object[]{view, hold.alpha});
                }
            }
            if (targets.isEmpty()) return;
            for (Object[] target : targets) ((View) target[0]).setAlpha(0f);
            VsyncAnim.start("swap-settle-fade", LiveSwapGeometry.ANIM_MS, null,
                    fraction -> {
                        float alpha = LiveSwapGeometry.settleFadeAlpha(fraction);
                        for (Object[] target : targets)
                            ((View) target[0]).setAlpha((Float) target[1] * alpha);
                    },
                    () -> {
                        for (Object[] target : targets)
                            ((View) target[0]).setAlpha((Float) target[1]);
                    }, MiStepHost::log);
        }
    }

    private static final class LiveTask {
        final int id;
        final Object token;
        final String pkg;
        LiveTask(Object info) {
            id = XposedHelpers.getIntField(info, "taskId");
            token = XposedHelpers.getObjectField(info, "token");
            ComponentName base = (ComponentName) XposedHelpers.getObjectField(info, "baseActivity");
            pkg = base == null ? null : base.getPackageName();
        }
        LiveTask(Slot slot) {
            this.id = slot.taskId;
            this.token = slot.taskToken;
            this.pkg = slot.pkg;
        }
        LiveTask(int id, Object token, String pkg) {
            this.id = id;
            this.token = token;
            this.pkg = pkg;
        }
        boolean matches(Object info) {
            return info != null && id == XposedHelpers.getIntField(info, "taskId")
                    && token != null && token.equals(XposedHelpers.getObjectField(info, "token"));
        }
    }

    private MiStepHost(Context ctx, Executor executor, Object factory, Object transitions) {
        // Keep the workspace on the physical portrait window configuration while
        // native SystemUI resources follow the main application's environment.
        Display display = ((DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE))
                .getDisplay(Display.DEFAULT_DISPLAY);
        this.ctx = ctx.createDisplayContext(display).createWindowContext(
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
        this.executor = executor;
        this.factory = factory;
        this.transitions = transitions;
        statusBar = new MiStepStatusBar(main, MiStepHost::log);
        installLogicalBoundsHooks(ctx.getClassLoader());
        installRetainedSurfaces(ctx.getClassLoader());
        for (int i = 0; i < SLOT_COUNT; i++) {
            slots[i] = new Slot(i);
        }
        reconcileStillMuted("host-start");
        workspaceSettings = new WorkspaceSettingsClient(this.ctx, main, options -> {
            workspaceOptions = options;
            if (topBar != null) topBar.applyOptions(options);
            requestCompaction();
            if (!options.keepOnLock && retainedForLock) {
                retainedForLock = false;
                suspendSession("lock-retention-disabled");
            }
            attemptedRefreshRate = -1f;
            updateRefreshRateLock();
            try {
                ctx.sendBroadcast(new Intent(
                        InputMagnificationPolicy.ACTION_IME_NO_SCALE)
                        .setPackage("android")
                        .putExtra("enabled", options.imeNoScale));
            } catch (Throwable error) {
                log("ime no-scale broadcast failed: " + error);
            }
            log("workspace settings applied hidden=" + options.hiddenButtons + " swap=" + options.swapMode
                    + " keepOnLock=" + options.keepOnLock + " scrollSideTasks=" + options.scrollSideTasks);
        });
    }

    public static void start(Context ctx, Executor executor, Object factory, Object transitions) {
        if (!MiStepEntryGuard.canOpen(ctx)) { log("host start rejected while locked"); return; }
        if (sInstance != null) {
            log("host already started");
            return;
        }
        sInstance = new MiStepHost(ctx, executor, factory, transitions);
        sInstance.startInternal();
    }

    /** 首次触发启动宿主，之后在显示／隐藏间切换。 */
    public static void toggleOrStart(Context ctx, Executor executor, Object factory, Object transitions) {
        if (!MiStepEntryGuard.canOpen(ctx)) { log("host gesture rejected while locked"); return; }
        if (sInstance == null) {
            start(ctx, executor, factory, transitions);
            return;
        }
        sInstance.toggleVisibility();
    }

    /** 调试用：确保宿主已启动，但不切换显示状态。 */
    public static void toggleOrStartIfNeeded(Context ctx, Executor executor, Object factory,
            Object transitions) {
        if (!MiStepEntryGuard.canOpen(ctx)) return;
        if (sInstance == null) {
            start(ctx, executor, factory, transitions);
        }
    }

    /** 亮屏／熄屏通知（HostEntry 的屏幕广播）。 */
    public static void onScreenState(boolean on) {
        MiStepHost h = sInstance;
        if (h == null) {
            return;
        }
        h.main.post(() -> {
            h.screenOn = on;
            h.attemptedRefreshRate = -1f;
            h.updateRefreshRateLock();
            h.publishDesktopSideTasks();
            if (!on) {
                h.unlockReconcileGeneration++;
                h.unlockReconcileAttempts = 0;
                h.logLockDiag("screen-off");
                MiStepUnlockHandoff pending = h.unlockHandoff;
                h.unlockHandoff = null;
                if (pending != null) pending.cancel();
                h.traceNextSwap = false;
                MiStepSwapTrace trace = h.swapTrace;
                if (trace != null) trace.close();
                h.closeSwapPreview();
                h.statusBar.restore();
                h.closeCellMovePreview();
                if (!h.workspaceOptions.keepOnLock || !h.retainWorkspaceForLock())
                    h.suspendSession("screen-lock");
            } else {
                h.logLockDiag("screen-on");
                if (h.retainedForLock) h.leaveKeyguardPrivacy();
                h.updateTopBarState();
                h.scheduleUnlockReconcile("screen-on");
            }
        });
    }

    public static void onUserPresent() {
        MiStepHost h = sInstance;
        if (h != null) h.main.post(() -> {
            h.logLockDiag("user-present");
            h.leaveKeyguardPrivacy();
            h.scheduleUnlockReconcile("user-present");
        });
    }

    public static void onNativeWake() {
        MiStepHost h = sInstance;
        if (h == null) return;
        Runnable restore = () -> {
            if (!h.retainedForLock) return;
            h.logLockDiag("native-wake");
            h.leaveKeyguardPrivacy();
            if (!h.retainedForLock) log("retained workspace restored from native wake");
            h.scheduleUnlockReconcile("native-wake");
        };
        if (Looper.myLooper() == h.main.getLooper()) restore.run();
        else h.main.post(restore);
    }

    static boolean handoffNativeUnlock(Runnable nativeHide) {
        MiStepHost h = sInstance;
        if (h == null || Looper.myLooper() != h.main.getLooper() || !h.retainedForLock
                || !h.keyguardWindowHidden || h.root == null || h.layout == null
                || (h.scene != ACTIVE && h.scene != RESUMING)
                || !MiStepEntryGuard.canOpen(h.ctx) || h.unlockHandoff != null) return false;
        final long epoch = h.sceneEpoch;
        h.screenOn = true;
        MiStepLayout geometry = h.layout;
        MiStepUnlockHandoff handoff = new MiStepUnlockHandoff(h.ctx, h.main,
                geometry.mainScale, geometry.mainOffsetX, geometry.mainOffsetY, ack -> {
            if (h != sInstance || epoch != h.sceneEpoch || !h.retainedForLock
                    || !h.keyguardWindowHidden || !MiStepEntryGuard.canOpen(h.ctx)) {
                h.unlockHandoff.finish(); return;
            }
            h.keyguardLocked = false;
            h.workspaceGeneration++;
            h.workspaceEntering = false;
            h.zoomAnimUntil = 0;
            h.setWorkspaceAlpha(1f);
            Object tx = null;
            try {
                tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
                XposedHelpers.callMethod(tx, "merge", ack.finishReplay);
                h.appendWorkspaceSurfaces(tx, java.util.Collections.singletonList(epoch));
                XposedHelpers.callMethod(tx, "apply");
                h.setZoomState(true);
                if (!h.setKeyguardWindowHidden(false)) throw new IllegalStateException("Host reveal failed");
                h.root.getViewTreeObserver().registerFrameCommitCallback(() -> h.main.post(() -> {
                    MiStepUnlockHandoff current = h.unlockHandoff;
                    if (current != null && current.active()) {
                        log("authenticated retained Host frame committed before native hide");
                        current.finish();
                    }
                }));
                h.root.invalidate();
            } catch (Throwable error) {
                log("retained unlock handoff stopped: " + error);
                h.unlockHandoff.finish();
            } finally { h.closeSurfaceObject(tx, "close"); }
        }, () -> {
            h.unlockHandoff = null;
            if (MiStepEntryGuard.canOpen(h.ctx)) nativeHide.run();
            // v1.0.51: handoff success/failure/timeout all end here.
            // Previously retainedForLock stayed true forever (the
            // USER_PRESENT/SCREEN_ON leaves were swallowed while the
            // handoff was active), leaving a dead workspace.
            h.logLockDiag("handoff-complete");
            if (h.retainedForLock) h.leaveKeyguardPrivacy();
            h.scheduleUnlockReconcile("handoff-complete");
        });
        h.unlockHandoff = handoff;
        log("authenticated retained unlock waiting for WMS commit and Host frame");
        handoff.start();
        return true;
    }

    public static void onSystemNavigation(String reason) {
        MiStepHost h = sInstance;
        if (h != null) h.main.post(() -> {
            if (h.retainedForLock) return;
            if ("fs_gesture".equals(reason)) {
                h.emptyMainGesture.begin(h.sceneEpoch, SystemClock.uptimeMillis(),
                        h.emptyMainHomeFocused());
                return;
            }
            if ("recentapps".equals(reason)) {
                h.emptyMainGesture.clear();
                // Native monitor stole the swipe-hold (spy got CANCEL):
                // the system intent is recents, but the workspace host
                // covers the system overview, so request it through the
                // same in-workspace path instead of swallowing it.
                // show() is idempotent if overview is already opening.
                if (h.scene == ACTIVE && !h.suspendRequested) {
                    boolean requested = MiStepNativeRecents.show();
                    log("recentapps in workspace -> recents requested=" + requested);
                }
                return;
            }
            if ("homekey".equals(reason) && h.scene == ACTIVE
                    && HotZoneGesture.bottomHoldRecent()) {
                log("homekey after bottom hold; recents retained");
                return;
            }
            if ("homekey".equals(reason) && h.scene == ACTIVE
                    && !h.suspendRequested) {
                // v1.0.23 (original had no bottom spy: native homekey
                // suspended the workspace; magnification arms the native
                // monitor at the physical bottom and amplifies its
                // displacement, so it beats any pilfer race). User logic:
                // exit only via pill button. Homekey = main desktop,
                // workspace retained, regardless of spy timing.
                if (h.emptyMainHomeFocused()) {
                    boolean requested = MiStepNativeRecents.show();
                    log("homekey empty-main -> recents in workspace=" + requested);
                } else {
                    log("homekey in workspace -> main desktop retained");
                    requestMainHome();
                }
                return;
            }
            if ("homekey".equals(reason) && h.scene == ACTIVE
                    && h.emptyMainGesture.duplicateHome(h.sceneEpoch, SystemClock.uptimeMillis())) {
                log("native overview follow-up Home retains empty workspace");
                return;
            }
            if ("homekey".equals(reason)
                    && h.emptyMainGesture.consume(h.sceneEpoch, SystemClock.uptimeMillis())
                    && h.emptyMainHomeFocused()) {
                boolean requested = MiStepNativeRecents.show();
                if (requested) h.emptyMainGesture.requested(SystemClock.uptimeMillis());
                log("empty-main upward gesture retains workspace; native overview=" + requested);
                return;
            }
            if (NativeLandscapePolicy.shouldRestoreFromHome(
                    h.landscapeSuspended, h.scene == SUSPENDED, reason)) {
                h.resumeSession();
            } else {
                h.suspendSession(reason);
            }
        });
    }

    /**
     * Physical top of the main window's bottom gesture strip, or -1 when the
     * bottom swipe-up must not arm. The system home monitor is
     * launcher-owned and stops pilfering once an app occupies the main
     * window (desktop worked, apps did not, v1.0.17), so Mi Step's own spy
     * recognizes the swipe. Empty-main desktop arms too (v1.0.20):
     * quick swipe stays on the desktop, hold opens recents inside the
     * workspace; neither exits Mi Step.
     */
    /** {left, top, right} of the main bottom strip; top=-1 = must not arm. */
    /** True when the touch starts on the bottom pill itself: pill taps
     *  must never arm the bottom swipe spy (2dp intent pilfer cancelled
     *  button clicks, v1.0.28 bottom bar functions dead). */
    static boolean inBottomPill(float x, float y) {
        MiStepHost h = sInstance;
        if (h == null || h.layout == null || h.layout.tabletLandscape) return false;
        int[] pill = h.pillScreenBounds();
        return x >= pill[0] && x <= pill[2] && y >= pill[1] && y <= pill[3];
    }

    /**
     * Visual pill rect in screen coordinates, measured from the laid-out
     * toolbarPill when available (v1.0.32): hit band, spy exemption and
     * gesture exclusion all anchor to where the icons actually are, so a
     * host-window frame/inset drift can never shift keys off the icons.
     * Falls back to the design geometry before first layout (verified
     * identical on device: frame [0,0][1200,2670], pill 2529..2635).
     */
    private int[] pillScreenBounds() {
        FrameLayout pill = toolbarPill;
        if (pill != null && pill.isLaidOut() && pill.getWidth() > 0
                && pill.getHeight() > 0) {
            int[] loc = new int[2];
            pill.getLocationOnScreen(loc);
            return new int[]{loc[0], loc[1],
                    loc[0] + pill.getWidth(), loc[1] + pill.getHeight()};
        }
        return RenderGeometry.pillBounds(screenW, screenH);
    }

    /** Pill touch band in screen coordinates (see RenderGeometry). */
    private int[] pillTouchScreenBounds() {
        return RenderGeometry.pillTouchableFrom(pillScreenBounds(), screenH);
    }

    private String pillExclusionSignature;

    /**
     * Keep the system bottom-gesture monitor from pilfering pill taps
     * (v1.0.32): the pill centre sits inside the bottom gesture area, so
     * a tap with slight upward drift could be stolen as home intent and
     * the host only saw CANCEL. Exclusion rect is the whole touch band
     * in root-local coordinates; swipe-up starting below the visual pill
     * still arms our own bottom spy (inBottomPill exempts only the
     * visual pill) and pilfers at 2dp intent, so quick-swipe-home and
     * hold-recents keep working. Refreshed with the touch region.
     */
    private void updatePillGestureExclusion() {
        if (root == null || layout == null || layout.tabletLandscape) return;
        logPillInsets();
        int[] band = pillTouchScreenBounds();
        int[] loc = new int[2];
        root.getLocationOnScreen(loc);
        Rect local = new Rect(band[0] - loc[0], band[1] - loc[1],
                band[2] - loc[0], band[3] - loc[1]);
        String signature = local.toShortString();
        if (signature.equals(pillExclusionSignature)) return;
        pillExclusionSignature = signature;
        try {
            root.setSystemGestureExclusionRects(
                    java.util.Collections.singletonList(local));
            log("pill gesture exclusion=" + signature);
        } catch (Throwable error) {
            log("pill gesture exclusion unavailable: " + error);
        }
    }

    static int[] bottomExitZone() {
        MiStepHost h = sInstance;
        if (h == null || !hostSceneActive() || h.layout == null
                || h.layout.tabletLandscape || h.suspendRequested
                || h.promotion != null || h.transferBusy
                || MiStepImeVisibility.visible())
            return new int[]{0, -1, 0};
        int[] main = h.layout.mainBounds();
        float scale = h.screenW > 0 ? (main[2] - main[0]) / (float) h.screenW : 1f;
        float density = h.ctx.getResources().getDisplayMetrics().density;
        // Same 28dp logical gesture strip as fullscreen, scaled into the
        // main window so the white bar itself is inside the zone. No
        // bottom bound: starting on the pill below the main window and
        // swiping up is the same home intent.
        int[] pill = RenderGeometry.pillBounds(h.screenW, h.screenH);
        return new int[]{Math.min(main[0], pill[0]),
                main[3] - Math.round(40f * density * scale),
                Math.max(main[2], pill[2])};
    }

    /**
     * Pill tap mapping for the whole touch band, visual pill included,
     * mapped by x to the laid-out button (mirrored order honoured).
     * v1.0.32 A2: band anchors to the measured pill rect
     * (pillScreenBounds) and is centred exactly on the icon centre
     * (RenderGeometry.pillTouchableFrom; 1200x2670: pill 2529..2636,
     * centre 2582.5, band 2506..2659, centre difference 0), containing
     * the whole visual pill so the icon centre and every point of the
     * icon range trigger; expansion beyond the pill is symmetric
     * extra tolerance only, top edge at the main window's bottom
     * (never steals it), bottom within the physical edge. Coordinate
     * space was proven clean on device (host frame full-screen,
     * identity input transform, button bounds == pill height, icon
     * drawn centred); "keys sit above the icons" means the effective
     * delivered band sat above the icon (old bottom truncation /
     * stale touchable region / system-gesture pilfer), so delivery is
     * forced on pill layout and side swaps and the applied region is
     * logged with the band and centre difference. Y never selects
     * the key (x mapping only).
     * Swipe-up starting outside the visual pill still arms the bottom
     * spy (inBottomPill exempts only the visual pill), whose 2dp
     * pilfer cancels this candidate before any click can fire;
     * quick-swipe-home and hold-recents keep working. Returns true
     * when consumed.
     */
    /**
     * v1.0.35: while the clipboard panel is open the host touchable
     * region covers the whole display (modal), so panel buttons over
     * the main window actually receive taps. A DOWN outside the panel
     * closes it and the whole gesture is swallowed so the tap does not
     * also hit the main/side task underneath. Pill-band taps are exempt:
     * they toggle the panel closed through the pill path.
     */
    private boolean handleClipboardOutsideTap(MotionEvent event) {
        int action = event.getActionMasked();
        if (clipboardOutsideGesture) {
            if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL)
                clipboardOutsideGesture = false;
            return true;
        }
        if (action != MotionEvent.ACTION_DOWN) return false;
        MiStepClipboard clipboard = MiStepClipboard.peek();
        if (clipboard == null || !clipboard.isOpen()) return false;
        Rect panel = clipboard.panelLayoutBounds();
        if (panel == null || panel.isEmpty()) return false;
        int[] rootLoc = new int[2];
        if (root != null) root.getLocationOnScreen(rootLoc);
        int[] panelLocal = {panel.left - rootLoc[0], panel.top - rootLoc[1],
                panel.right - rootLoc[0], panel.bottom - rootLoc[1]};
        int[] pillBand = null;
        if (layout != null && !layout.tabletLandscape) {
            int[] band = pillTouchScreenBounds();
            pillBand = new int[]{band[0] - rootLoc[0], band[1] - rootLoc[1],
                    band[2] - rootLoc[0], band[3] - rootLoc[1]};
        }
        if (!ClipboardTapPolicy.closesOnDown(panelLocal,
                event.getX(), event.getY(), pillBand)) return false;
        log("clipboard outside tap x=" + Math.round(event.getX())
                + " y=" + Math.round(event.getY()) + " panel=" + panel);
        clipboardOutsideGesture = true;
        clipboard.dismissAnimated("outside");
        return true;
    }

    private boolean handlePillExtensionTap(MotionEvent event) {
        int action = event.getActionMasked();
        if (pillImeSwallow) {
            if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL) {
                pillImeSwallow = false;
                return true;
            }
            if (action != MotionEvent.ACTION_DOWN) return true;
            pillImeSwallow = false; // lost UP; judge the new stream fresh
        }
        if (pillTapArmed) {
            float limit = 32f * ctx.getResources().getDisplayMetrics().density;
            // v1.0.50: long press already grabbed a bottom tool;
            // this same stream now drags it. No 32dp cancel, and
            // the release ends the drag instead of firing a tap.
            if (pillLongFiredDownTime == pillTapDownTime
                    && topBar != null && topBar.bottomDragActive()) {
                if (action == MotionEvent.ACTION_MOVE) {
                    topBar.bottomDragMotion(action, event.getRawX(),
                            event.getRawY());
                    return true;
                }
                if (action == MotionEvent.ACTION_UP
                        || action == MotionEvent.ACTION_CANCEL
                        || action == MotionEvent.ACTION_POINTER_DOWN) {
                    pillTapArmed = false;
                    main.removeCallbacks(pillLongCheck);
                    pillDragEndedDownTime = pillTapDownTime;
                    topBar.bottomDragMotion(
                            action == MotionEvent.ACTION_UP
                                    ? MotionEvent.ACTION_UP
                                    : MotionEvent.ACTION_CANCEL,
                            event.getRawX(), event.getRawY());
                    return true;
                }
                return true;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                if (Math.abs(event.getRawX() - pillTapDownX) > limit
                        || Math.abs(event.getRawY() - pillTapDownY) > limit) {
                    pillTapArmed = false;
                    main.removeCallbacks(pillLongCheck);
                    if (topBar != null) topBar.setPillPressedAt(pillTapDownX, false);
                    log("pill tap cancelled reason=movement");
                }
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                pillTapArmed = false;
                main.removeCallbacks(pillLongCheck);
                if (pillLongFiredDownTime == pillTapDownTime) return true;
                // v1.0.47: keyboard came up mid-press; the release must
                // not fire the pill button through it.
                if (MiStepImeVisibility.visible()) {
                    if (topBar != null)
                        topBar.setPillPressedAt(pillTapDownX, false);
                    log("pill tap cancelled reason=ime-visible");
                    return true;
                }
                if (topBar != null) topBar.setPillPressedAt(pillTapDownX, false);
                long held = event.getEventTime() - pillTapDownTime;
                int[] touch = pillTouchScreenBounds();
                boolean inBand = event.getRawY() >= touch[1] - limit
                        && event.getRawY() <= touch[3] + limit
                        && Math.abs(event.getRawX() - pillTapDownX) <= limit
                        && Math.abs(event.getRawY() - pillTapDownY) <= limit;
                if (held <= 800 && inBand && topBar != null) {
                    pillTapHandledDownTime = event.getDownTime();
                    String label = topBar.performPillTapAt(event.getRawX());
                    log("pill tap x=" + Math.round(event.getRawX())
                            + " y=" + Math.round(event.getRawY())
                            + " heldMs=" + held + " label=" + label);
                } else {
                    log("pill tap cancelled reason=" + (held > 800 ? "held" : "out-of-band")
                            + " heldMs=" + held);
                }
                return true;
            }
            if (action == MotionEvent.ACTION_CANCEL
                    || action == MotionEvent.ACTION_POINTER_DOWN) {
                pillTapArmed = false;
                main.removeCallbacks(pillLongCheck);
                if (topBar != null) topBar.setPillPressedAt(pillTapDownX, false);
                log("pill tap cancelled reason="
                        + (action == MotionEvent.ACTION_CANCEL ? "cancel-pilfer" : "multi-touch"));
                return true;
            }
            return true;
        }
        if (action != MotionEvent.ACTION_DOWN || layout == null
                || layout.tabletLandscape || topBar == null
                || keyguardLocked || !screenOn) return false;
        float x = event.getRawX(), y = event.getRawY();
        int[] touch = pillTouchScreenBounds();
        if (x < touch[0] || x > touch[2] || y < touch[1] || y > touch[3]) return false;
        // v1.0.47: keyboard up -> the pill band is behind it. The IME
        // frame can end above the pill (bottom gesture strip), so the
        // touch-region carve-out alone left the band deliverable and
        // taps on the keyboard fired pill buttons. Swallow the whole
        // stream here as the second line of defence (stale region /
        // keyboard-just-appeared race): no button, no fall-through.
        if (MiStepImeVisibility.visible()) {
            pillImeSwallow = true;
            log("pill touch swallowed reason=ime-visible x=" + Math.round(x)
                    + " y=" + Math.round(y));
            return true;
        }
        int[] pill = pillScreenBounds();
        int centreY = (pill[1] + pill[3]) / 2;
        log("pill touch down x=" + Math.round(x) + " y=" + Math.round(y)
                + " dyFromCentre=" + Math.round(y - centreY)
                + " zone=" + (y < pill[1] ? "above" : y > pill[3] ? "below" : "visual")
                + " band=" + touch[1] + ".." + touch[3]
                + " centreDiff2=" + ((touch[1] + touch[3]) - (pill[1] + pill[3]))
                + " mainOnRight=" + mainOnRight);
        pillTapArmed = true;
        pillTapDownX = x;
        pillTapDownY = y;
        pillTapDownTime = event.getDownTime();
        topBar.setPillPressedAt(x, true);
        main.removeCallbacks(pillLongCheck);
        main.postDelayed(pillLongCheck, 400L);
        return true;
    }

    /** Pill touch band for the gesture spy, or null when taps must not fire. */
    static int[] pillTapBandForSpy() {
        MiStepHost h = sInstance;
        if (h == null || !hostSceneActive() || h.layout == null
                || h.layout.tabletLandscape || h.topBar == null
                || h.keyguardLocked || !h.screenOn || h.suspendRequested
                || MiStepImeVisibility.visible())
            return null;
        return h.pillTouchScreenBounds();
    }

    /**
     * Spy saw a DOWN in the pill band (v1.0.33): pressed feedback even
     * when the host window never receives the stream because the icon
     * centre sits in the bottom system-gesture area.
     */
    static void onSpyPillDown(float x, long downTime) {
        MiStepHost h = sInstance;
        if (h == null) return;
        h.main.post(() -> {
            if (h.topBar != null && h.pillTapHandledDownTime != downTime
                    && !MiStepImeVisibility.visible())
                h.topBar.setPillPressedAt(x, true);
        });
    }

    static void onSpyPillCancel(float x) {
        MiStepHost h = sInstance;
        if (h == null) return;
        h.main.post(() -> {
            if (h.topBar != null && !h.pillTapArmed)
                h.topBar.setPillPressedAt(x, false);
        });
    }

    /**
     * Spy recognized a clean pill tap. The host may already have
     * executed the same stream (taps above the gesture area arrive
     * normally) or may still be about to; wait briefly and dedupe by
     * downTime so a button never fires twice, while taps whose DOWN
     * the gesture area swallowed still execute exactly once.
     */
    static void onSpyPillTap(float x, float y, long downTime) {
        MiStepHost h = sInstance;
        if (h == null) return;
        h.main.postDelayed(() -> {
            if (h.topBar != null) h.topBar.setPillPressedAt(x, false);
            if (!hostSceneActive() || h.topBar == null
                    || h.keyguardLocked || !h.screenOn
                    || MiStepImeVisibility.visible()) return;
            if (h.pillTapHandledDownTime == downTime
                    || (h.pillTapArmed && h.pillTapDownTime == downTime)) {
                log("pill spy tap deduped downTime=" + downTime);
                return;
            }
            h.pillTapHandledDownTime = downTime;
            String label = h.topBar.performPillTapAt(x);
            int[] pill = h.pillScreenBounds();
            log("pill spy tap x=" + Math.round(x) + " y=" + Math.round(y)
                    + " dyFromCentre=" + Math.round(y - (pill[1] + pill[3]) / 2f)
                    + " label=" + label);
        }, 90L);
    }

    /** Spy long-press in the pill band (host stream swallowed by the
     *  gesture area): same dispatch, deduped by downTime. */
    static void onSpyPillLong(float x, float y, long downTime) {
        MiStepHost h = sInstance;
        if (h == null) return;
        h.main.post(() -> {
            if (!hostSceneActive() || h.topBar == null
                    || h.keyguardLocked || !h.screenOn
                    || MiStepImeVisibility.visible()) return;
            if (h.pillTapHandledDownTime == downTime
                    || h.pillLongFiredDownTime == downTime) return;
            h.pillLongFiredDownTime = downTime;
            h.pillTapHandledDownTime = downTime;
            h.main.removeCallbacks(h.pillLongCheck);
            String label = h.topBar.performPillLongAt(x, y);
            log("pill spy long x=" + Math.round(x) + " label=" + label);
        });
    }

    /** Spy forwards MOVE/UP of the pill long-press stream so the
     *  grabbed bottom tool keeps dragging even when the gesture
     *  area swallowed the host stream. Ends dedupe by downTime
     *  against the host stream; moves are idempotent. */
    static void onSpyPillDragMotion(int action, float x, float y,
            long downTime) {
        MiStepHost h = sInstance;
        if (h == null) return;
        h.main.post(() -> {
            if (h.topBar == null || !h.topBar.bottomDragActive()) return;
            if (action != MotionEvent.ACTION_MOVE
                    && h.pillDragEndedDownTime == downTime) return;
            if (action != MotionEvent.ACTION_MOVE)
                h.pillDragEndedDownTime = downTime;
            h.topBar.bottomDragMotion(action, x, y);
        });
    }

    private String pillInsetSignature;

    /**
     * Log the system gesture / navigation insets against the pill
     * geometry once per change: on-device proof of how much of the
     * pill sits inside the bottom gesture area (diagnostics).
     */
    private void logPillInsets() {
        if (root == null || layout == null || layout.tabletLandscape) return;
        try {
            android.view.WindowInsets insets = root.getRootWindowInsets();
            if (insets == null) return;
            android.graphics.Insets gestures = insets.getInsets(
                    android.view.WindowInsets.Type.systemGestures());
            android.graphics.Insets mandatory = insets.getInsets(
                    android.view.WindowInsets.Type.mandatorySystemGestures());
            android.graphics.Insets nav = insets.getInsets(
                    android.view.WindowInsets.Type.navigationBars());
            android.graphics.Insets tappable = insets.getInsets(
                    android.view.WindowInsets.Type.tappableElement());
            int[] pill = pillScreenBounds();
            String signature = gestures.bottom + "/" + mandatory.bottom
                    + "/" + nav.bottom + "/" + tappable.bottom
                    + "/" + pill[1] + ".." + pill[3] + "/" + screenH;
            if (signature.equals(pillInsetSignature)) return;
            pillInsetSignature = signature;
            log("pill insets systemGesturesBottom=" + gestures.bottom
                    + " mandatoryBottom=" + mandatory.bottom
                    + " navigationBarsBottom=" + nav.bottom
                    + " tappableElementBottom=" + tappable.bottom
                    + " gestureAreaTop=" + (screenH - gestures.bottom)
                    + " pill=" + pill[1] + ".." + pill[3]
                    + " pillCentre=" + (pill[1] + pill[3]) / 2
                    + " screenH=" + screenH);
        } catch (Throwable error) {
            log("pill insets unavailable: " + error);
        }
    }

    /**
     * Bottom swipe-up in an app main window (v1.0.19, user-confirmed
     * logic): stay in the workspace and return the main window to the
     * desktop only. Exiting Mi Step is the pill exit button's job (and the
     * original exit paths); v1.0.18 wrongly exited to the system home.
     * Revealing the existing Home root in front of the app is exactly the
     * supported empty-main state; the app task stays alive behind it.
     */
    static void requestMainHome() {
        MiStepHost h = sInstance;
        if (h == null) return;
        h.main.post(() -> {
            if (h.scene != ACTIVE || h.emptyMainHomeFocused()
                    || h.promotion != null || h.transferBusy || h.suspendRequested) return;
            if (!h.executeOnShell(() -> {
                try {
                    LiveTask app = h.findMainTask();
                    if (app == null) return;
                    LiveTask home = h.existingHomeForCollection(app);
                    Object wct = Class.forName("android.window.WindowContainerTransaction")
                            .getDeclaredConstructor().newInstance();
                    XposedHelpers.callMethod(wct, "setHidden", home.token, false);
                    XposedHelpers.callMethod(wct, "reorder", home.token, true);
                    if (!h.applyWct("main-swipe-home", wct)) {
                        log("bottom swipe-up reorder Home failed; workspace retained");
                        return;
                    }
                    Object service = XposedHelpers.callStaticMethod(
                            Class.forName("android.app.ActivityTaskManager"), "getService");
                    XposedHelpers.callMethod(service, "setFocusedTask", home.id);
                    h.coveredHome = new HomeTaskReturn(app.id, app.token, home.id, home.token);
                    h.main.post(() -> {
                        h.publishDesktopSideTasks();
                        if (h.root != null) h.root.requestLayout();
                        log("bottom swipe-up -> main desktop (workspace retained) app=" + app.id);
                    });
                } catch (Throwable error) {
                    log("bottom swipe-up home failed; workspace retained: " + error);
                }
            })) log("bottom swipe-up home: no Shell queue; workspace retained");
        });
    }

    /**
     * Bottom swipe-up hold (v1.0.20, user-decided): open multitasking
     * INSIDE the workspace. This is the same native-overview path the
     * empty-main upward gesture already uses: recents coexists with the
     * workspace (input geometry follows main-window coordinates, task
     * selection routes back through the desktop launch bridge), and
     * onSystemNavigation("recentapps") never suspends the session.
     * No suspendSession here: exiting to system recents is wrong.
     */
    static void requestRecents() {
        MiStepHost h = sInstance;
        if (h == null) return;
        h.main.post(() -> {
            if (h.scene != ACTIVE || h.promotion != null || h.transferBusy
                    || h.suspendRequested) {
                log("bottom hold recents blocked; scene=" + h.scene
                        + " promotion=" + (h.promotion != null)
                        + " transferBusy=" + h.transferBusy
                        + " suspendRequested=" + h.suspendRequested);
                return;
            }
            boolean requested = MiStepNativeRecents.show(() -> {
                try {
                    for (Object info : h.rootInfos())
                        if (h.isHomeRoot(info)
                                && XposedHelpers.getBooleanField(info, "isVisible")
                                && XposedHelpers.getBooleanField(info, "isFocused"))
                            return true;
                } catch (Throwable ignored) {}
                return false;
            });
            log("bottom swipe-up hold -> recents in workspace, requested=" + requested);
        });
    }

    private boolean emptyMainHomeFocused() {
        if (scene != ACTIVE || !screenOn || keyguardLocked || suspendRequested
                || promotion != null || transferBusy || topTransition != null) return false;
        try {
            if (findMainTask() != null) return false;
            for (Object info : rootInfos()) {
                if (isHomeRoot(info) && XposedHelpers.getBooleanField(info, "isVisible")
                        && XposedHelpers.getBooleanField(info, "isFocused")) return true;
            }
        } catch (Throwable unavailable) {
            log("empty-main gesture context unavailable: " + unavailable);
        }
        return false;
    }

    /** Native fullscreen uses the existing retained-task suspend/resume lifecycle. */
    public static void onLandscapeMode(boolean fullscreen) {
        MiStepHost h = sInstance;
        if (h == null) return;
        h.main.post(() -> {
            if (h.retainedForLock) return;
            if (fullscreen) {
                if (h.scene == SUSPENDED && h.retainedOnExit) {
                    h.landscapeSuspended = false;
                    return;
                }
                h.landscapeSuspended = true;
                if (h.scene == ACTIVE) h.suspendSession("native-landscape");
            } else {
                h.landscapeSuspended = false;
                if (!(h.scene == SUSPENDED && h.retainedOnExit)) h.resumeSession();
            }
        });
    }

    /** 调试广播：向指定格启动一个包（无人值守验证用）。 */
    public static void debugLaunch(int slot, String pkg) {
        MiStepHost h = sInstance;
        if (h == null) {
            log("debugLaunch: host not started");
            return;
        }
        h.main.post(() -> h.launchWhenReady(slot, pkg, 0));
    }

    /** 调试广播：把指定副格与主区交换。 */
    public static void debugSwap(int slot) {
        MiStepHost h = sInstance;
        if (h == null) {
            log("debugSwap: host not started");
            return;
        }
        h.main.post(() -> h.swapWithMain(slot));
    }

    /**
     * Notification click (v1.0.50): if the target task lives in a side
     * cell on any page, the top window, or a still cell, promote that
     * exact task to main (original main swaps into its cell) and only
     * then deliver the original PendingIntent dispatch, so the deep
     * link page opens instead of the app home. Exited workspace and
     * non-cell apps keep the native dispatch untouched.
     */
    static boolean promoteForNotification(String pkg, int userId, Runnable dispatch) {
        MiStepHost h = sInstance;
        if (h == null || dispatch == null || pkg == null || Looper.myLooper() != h.main.getLooper()
                || !h.screenOn || h.keyguardLocked
                || !h.supportsTaskUser(userId) || h.promotion != null || h.transferBusy) return false;
        if (h.scene != ACTIVE) return false;
        if (h.isSideMotionRunning() || h.sideCaptured) h.finishSideScroll();
        if (h.promotion != null || h.transferBusy) return false;
        int currentPage = h.layout == null ? -1 : h.currentSidePage();
        java.util.ArrayList<NotificationPromotionPolicy.Candidate> candidates =
                new java.util.ArrayList<>();
        java.util.IdentityHashMap<NotificationPromotionPolicy.Candidate, Slot> owners =
                new java.util.IdentityHashMap<>();
        for (Slot slot : h.slots) {
            if (slot == null || slot.index <= SLOT_MAIN) continue;
            boolean userMatch = false;
            try {
                Object info = XposedHelpers.getObjectField(slot.controller, "mTaskInfo");
                userMatch = XposedHelpers.getIntField(info, "taskId") == slot.taskId
                        && XposedHelpers.getIntField(info, "userId") == userId;
            } catch (Throwable stale) { userMatch = false; }
            int page = slot.sideRow >= 0 && h.layout != null
                    ? SidePagePolicy.pageOfRow(slot.sideRow, h.layout.cellCount) : -1;
            NotificationPromotionPolicy.Candidate candidate =
                    new NotificationPromotionPolicy.Candidate(
                            slot.index, slot.index == SLOT_TOP, slot.occupied, slot.parked,
                            slot.frozen, slot.carrier, slot.still, slot.windowMode,
                            pkg.equals(slot.pkg), userMatch,
                            h.controllerOwns(slot, slot.taskId, slot.taskToken),
                            h.mayWriteSideSurface(slot), page, currentPage);
            candidates.add(candidate);
            owners.put(candidate, slot);
        }
        NotificationPromotionPolicy.Decision decision = NotificationPromotionPolicy.decide(
                true, h.promotion != null || h.transferBusy, candidates);
        if (decision.action == NotificationPromotionPolicy.NONE) return false;
        Slot match = owners.get(decision.candidate);
        if (match == null) return false;
        if (decision.action == NotificationPromotionPolicy.TOP) {
            if (h.topTransition != null) return false;
            log("notification promotes top task=" + match.taskId + " package=" + pkg
                    + " still=" + match.still);
            // Deliver on the release completion callback, not a fixed
            // delay; a watchdog still delivers exactly once if the
            // release path stalls or fails, so the intent is never lost.
            java.util.concurrent.atomic.AtomicBoolean sent =
                    new java.util.concurrent.atomic.AtomicBoolean();
            Runnable deliver = () -> {
                if (sent.compareAndSet(false, true)) {
                    log("notification resumes original dispatch task=" + match.taskId);
                    dispatch.run();
                }
            };
            // Swap, like a side cell (v1.0.57): capture the current
            // main app first; once the top task lands in main and
            // the deep link is delivered, claim the old main into
            // the now-empty top window instead of stranding it in
            // the background. Claim failure leaves it alive in the
            // background (logged), never removed.
            TopCandidate coveredMain = null;
            try { coveredMain = h.currentTopCandidate(); }
            catch (Throwable unavailable) {
                log("notification top swap main candidate unavailable: "
                        + unavailable);
            }
            if (coveredMain != null && coveredMain.key.taskId == match.taskId)
                coveredMain = null;
            final TopCandidate swapMain = coveredMain;
            h.releaseTopTask(true, true, () -> {
                deliver.run();
                if (swapMain == null || h.scene != ACTIVE
                        || h.slots[SLOT_TOP].occupied) {
                    if (swapMain != null)
                        log("notification top swap: old main retained in "
                                + "background task=" + swapMain.key.taskId);
                    return;
                }
                Object token = h.armDragTransferWatchdog(
                        "notification-top-swap");
                h.ensureTopFaceOpen(token,
                        () -> h.claimTopTask(swapMain, true,
                                () -> {
                                    log("notification top swap done; old "
                                            + "main into top task="
                                            + swapMain.key.taskId);
                                    h.completeDragTransfer(token);
                                },
                                () -> {
                                    log("notification top swap claim failed; "
                                            + "old main retained in background "
                                            + "task=" + swapMain.key.taskId);
                                    h.completeDragTransfer(token);
                                }),
                        () -> h.completeDragTransfer(token));
            });
            h.main.postDelayed(deliver, 2500L);
            return true;
        }
        if (decision.candidate.needsPageSwitch()) {
            // Non-current page: bring its page into the viewport first
            // (same mapping as a tap), then swap from the physical cell.
            if (!h.prepareSideRowTap(match)) return false;
            log("notification switches to page " + (decision.candidate.page + 1)
                    + " for task=" + match.taskId + " package=" + pkg);
        }
        if (match.still) h.resumeStill(match, true);
        h.swapWithMain(match.index);
        Promotion ticket = h.promotion;
        if (ticket == null || ticket.cancelled || ticket.slot != match) return false;
        ticket.notificationLaunch = dispatch;
        log("notification waits for same-task promotion task=" + ticket.taskId
                + " package=" + pkg + " slot=" + match.index + " row=" + match.sideRow);
        return true;
    }

    private void resumeNotificationLaunch(Promotion ticket) {
        Runnable dispatch = ticket.notificationLaunch;
        ticket.notificationLaunch = null;
        if (dispatch != null) {
            log("notification resumes original dispatch task=" + ticket.taskId);
            main.post(dispatch);
        }
    }

    /** Arm passive instrumentation only; it never starts a swap or turns on a POC. */
    public static void debugTraceNextSwap() {
        MiStepHost h = sInstance;
        if (h == null) { log("passive trace: host not started"); return; }
        h.main.post(() -> {
            if (h.scene != ACTIVE || !h.screenOn || h.keyguardLocked
                    || h.promotion != null || h.transferBusy) return;
            h.traceNextSwap = true;
            log("passive trace armed for next one swap; 6s/384 events; no transaction mutations");
        });
    }

    private void traceSwap(Promotion ticket) {
        if (!traceNextSwap) return;
        traceNextSwap = false;
        MiStepSwapTrace old = swapTrace;
        if (old != null) old.close();
        swapTrace = null;
        try {
            LiveTask previous = ticket.previousMain;
            swapTrace = new MiStepSwapTrace(main, new java.io.File(ctx.getFilesDir(), "mistep-swap-traces"),
                    MiStepHost::log, previous == null ? -1 : previous.id,
                    previous == null ? null : previous.token, ticket.taskId, ticket.token,
                    ticket.slot.controller, shellOrganizer(), layout.describe(),
                    closed -> { if (swapTrace == closed) swapTrace = null; });
        } catch (Throwable error) { log("passive trace unavailable: " + error); }
    }

    private void traceSwapEvent(String event) {
        MiStepSwapTrace trace = swapTrace;
        if (trace != null) trace.snapshot(event);
    }

    /** 调试广播：把主区任务 mirror 成宿主窗口里的实时画面（验证 live-surface 承载）。 */
    public static void debugMirror(int taskId, int x, int y, int w, int h, int holdMs,
            int hideMode) {
        MiStepHost host = sInstance;
        if (host == null) {
            log("debugMirror: host not started");
            return;
        }
        if (w <= 0 || h <= 0) {
            log("debugMirror: bad rect " + w + "x" + h);
            return;
        }
        host.main.post(() -> host.startMirrorPoc(taskId,
                new Rect(x, y, x + w, y + h), Math.max(1000, holdMs), hideMode));
    }

    private Object mirrorPocSurface;
    private Object mirrorPocLeash;
    private int mirrorPocHideMode;

    /** 镜像专用透明 overlay 窗口：位于宿主之上、不接收触摸，mirror 作为它的子层。 */
    private FrameLayout mirrorLayerRoot;
    private WindowManager mirrorLayerWm;
    private WindowManager.LayoutParams mirrorLayerParams;

    private void createMirrorLayer() {
        if (mirrorLayerRoot != null) return;
        try {
            mirrorLayerRoot = new FrameLayout(ctx);
            mirrorLayerRoot.setBackgroundColor(0x00000000);
            mirrorLayerWm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            mirrorLayerParams = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            mirrorLayerParams.gravity = Gravity.TOP | Gravity.START;
            mirrorLayerParams.setTitle("MiStepMirrorLayer");
            HostWindowPolicy.configure(mirrorLayerParams);
            try { mirrorLayerParams.setFitInsetsTypes(0); } catch (Throwable ignored) {}
            try {
                mirrorLayerParams.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            } catch (Throwable ignored) {}
            mirrorLayerWm.addView(mirrorLayerRoot, mirrorLayerParams);
            log("mirror layer window added");
        } catch (Throwable error) {
            log("mirror layer window failed: " + error);
            mirrorLayerRoot = null;
        }
    }

    private void setMirrorLayerVisible(boolean visible) {
        if (mirrorLayerRoot == null) return;
        try {
            if (mirrorLayerRoot.getVisibility() != (visible ? View.VISIBLE : View.GONE)) {
                mirrorLayerRoot.setVisibility(visible ? View.VISIBLE : View.GONE);
            }
        } catch (Throwable ignored) {}
    }

    /** mirror 层窗口的 SurfaceControl；失败时返回 null。 */
    private Object mirrorLayerSurface() {
        try {
            if (mirrorLayerRoot == null) return null;
            Object viewRoot = XposedHelpers.callMethod(mirrorLayerRoot, "getViewRootImpl");
            return viewRoot == null ? null
                    : XposedHelpers.callMethod(viewRoot, "getSurfaceControl");
        } catch (Throwable error) {
            log("mirror layer surface unavailable: " + error);
            return null;
        }
    }

    /**
     * POC：从 ShellTaskOrganizer.getTaskLeash(taskId) 取真实任务 leash，
     * SurfaceControl.mirrorSurface 生成实时镜像，父挂到宿主窗口层并按目标矩形缩放。
     * hideMode 1/2/3/4 分别试验 alpha/移出屏幕/空 crop/hide 隐藏原任务，
     * 目标是镜像仍然实时、而主区不再显示原任务；结束时恢复。
     */
    private void startMirrorPoc(int requestedTask, Rect dest, int holdMs, int hideMode) {
        try {
            stopMirrorPoc();
            if (requestedTask < 0) {
                LiveTask main = findMainTask();
                if (main == null) {
                    log("mirror POC: no main task");
                    android.widget.Toast.makeText(ctx, "mirror: 主区无应用",
                            android.widget.Toast.LENGTH_SHORT).show();
                    return;
                }
                requestedTask = main.id;
            }
            Object organizer = null;
            for (Slot slot : slots) {
                if (slot.controller != null) {
                    organizer = XposedHelpers.getObjectField(slot.controller, "mTaskOrganizer");
                    break;
                }
            }
            if (organizer == null) {
                log("mirror POC: no ShellTaskOrganizer on controllers");
                return;
            }
            Object leash = ShellCompat.taskLeash(organizer, requestedTask);
            if (leash == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) {
                log("mirror POC: leash unavailable task=" + requestedTask + " leash=" + leash);
                return;
            }
            if (hideMode == 5) {
                // 免 mirror 承载：把原任务 leash 直接变换进格子（原任务窗口仍是满屏，
                // 只是显示变换成格子大小/位置），验证画面与触摸能否同时成立。
                if (!applyDirectCarrier(leash, dest, true)) return;
                mirrorPocLeash = leash;
                mirrorPocHideMode = 5;
                log("direct carrier shown task=" + requestedTask + " dest=" + dest);
                main.postDelayed(this::stopMirrorPoc, holdMs);
                return;
            }
            Object parent = mirrorLayerSurface();
            if (parent == null) {
                Object viewRoot = XposedHelpers.callMethod(root, "getViewRootImpl");
                parent = viewRoot == null ? null
                        : XposedHelpers.callMethod(viewRoot, "getSurfaceControl");
            }
            if (parent == null) {
                log("mirror POC: host window SurfaceControl unavailable");
                return;
            }
            Class<?> scClass = Class.forName("android.view.SurfaceControl");
            Object mirror = XposedHelpers.callStaticMethod(scClass, "mirrorSurface", leash);
            float sx = dest.width() / (float) screenW;
            float sy = dest.height() / (float) screenH;
            Object tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            try {
                hideMirrorSource(tx, leash, hideMode);
                XposedHelpers.callMethod(tx, "reparent", mirror, parent);
                XposedHelpers.callMethod(tx, "setLayer", mirror, 1000000);
                XposedHelpers.callMethod(tx, "setPosition", mirror,
                        (float) dest.left, (float) dest.top);
                XposedHelpers.callMethod(tx, "setMatrix", mirror, sx, 0f, 0f, sy);
                XposedHelpers.callMethod(tx, "setAlpha", mirror, 1f);
                XposedHelpers.callMethod(tx, "show", mirror);
                XposedHelpers.callMethod(tx, "apply");
            } finally {
                try { XposedHelpers.callMethod(tx, "close"); } catch (Throwable ignored) {}
            }
            mirrorPocSurface = mirror;
            mirrorPocLeash = leash;
            mirrorPocHideMode = hideMode;
            log("mirror POC shown task=" + requestedTask + " dest=" + dest
                    + " scale=" + sx + "x" + sy + " hideMode=" + hideMode
                    + " leash=" + leash + " parent=" + parent);
            main.postDelayed(this::stopMirrorPoc, holdMs);
        } catch (Throwable error) {
            log("mirror POC failed: " + error);
            XposedBridge.log(error);
            stopMirrorPoc();
        }
    }

    /**
     * 试不同的“原任务隐藏”方式，目标是镜像仍然实时、而主区不再显示原任务：
     * 0=不隐藏；1=alpha 0（已证会让镜像一起变空）；2=移出屏幕；3=空 crop；4=hide。
     */
    private void hideMirrorSource(Object tx, Object leash, int mode) {
        try {
            switch (mode) {
                case 1:
                    XposedHelpers.callMethod(tx, "setAlpha", leash, 0f);
                    break;
                case 2:
                    XposedHelpers.callMethod(tx, "setPosition", leash, -4000f, -4000f);
                    break;
                case 3:
                    XposedHelpers.callMethod(tx, "setCrop", leash, new Rect(0, 0, 0, 0));
                    break;
                case 4:
                    XposedHelpers.callMethod(tx, "hide", leash);
                    break;
                default:
                    break;
            }
        } catch (Throwable error) {
            log("mirror hide mode " + mode + " failed: " + error);
        }
    }

    private void restoreMirrorSource(Object tx, Object leash, int mode) {
        try {
            switch (mode) {
                case 1:
                    XposedHelpers.callMethod(tx, "setAlpha", leash, 1f);
                    break;
                case 2:
                    XposedHelpers.callMethod(tx, "setPosition", leash, 0f, 0f);
                    break;
                case 3:
                    XposedHelpers.callMethod(tx, "setCrop",
                            new Class<?>[]{Class.forName("android.view.SurfaceControl"),
                                    android.graphics.Rect.class}, leash, null);
                    break;
                case 4:
                    XposedHelpers.callMethod(tx, "show", leash);
                    break;
                default:
                    break;
            }
        } catch (Throwable error) {
            log("mirror restore mode " + mode + " failed: " + error);
        }
    }

    /**
     * 免 mirror 承载：屏幕坐标 = 放大倍率 × 显示内容坐标 + 主区偏移，因此把格子的
     * 屏幕矩形反算成任务 leash 的位置/缩放。原任务窗口仍占满屏、输入通道不变。
     */
    private boolean applyDirectCarrier(Object leash, Rect dest, boolean logSuccess) {
        try {
            final float ratio = layout.mainScale;
            final float sx = dest.width() / (ratio * screenW);
            final float sy = dest.height() / (ratio * screenH);
            final float px = (dest.left - layout.mainOffsetX) / ratio;
            final float py = (dest.top - layout.mainOffsetY) / ratio;
            Object tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            try {
                XposedHelpers.callMethod(tx, "setPosition", leash, px, py);
                XposedHelpers.callMethod(tx, "setMatrix", leash, sx, 0f, 0f, sy);
                XposedHelpers.callMethod(tx, "apply");
            } finally {
                try { XposedHelpers.callMethod(tx, "close"); } catch (Throwable ignored) {}
            }
            if (logSuccess) {
                log("direct carrier transform ratio=" + ratio + " scale=" + sx + "x" + sy
                        + " pos=" + px + "," + py);
            }
            return true;
        } catch (Throwable error) {
            log("direct carrier failed: " + error);
            return false;
        }
    }

    private void restoreDirectCarrier(Object leash) {
        try {
            Object tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            try {
                XposedHelpers.callMethod(tx, "setPosition", leash, 0f, 0f);
                XposedHelpers.callMethod(tx, "setMatrix", leash, 1f, 0f, 0f, 1f);
                XposedHelpers.callMethod(tx, "apply");
            } finally {
                try { XposedHelpers.callMethod(tx, "close"); } catch (Throwable ignored) {}
            }
            log("direct carrier restored task to main");
        } catch (Throwable error) {
            log("direct carrier restore failed: " + error);
        }
    }

    private void stopMirrorPoc() {
        Object mirror = mirrorPocSurface;
        Object leash = mirrorPocLeash;
        int hideMode = mirrorPocHideMode;
        mirrorPocSurface = null;
        mirrorPocLeash = null;
        mirrorPocHideMode = 0;
        if (hideMode == 5) {
            if (leash != null && Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) {
                restoreDirectCarrier(leash);
            }
            return;
        }
        if (mirror == null) return;
        try {
            Object tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            try {
                if (hideMode != 0 && leash != null
                        && Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) {
                    restoreMirrorSource(tx, leash, hideMode);
                }
                XposedHelpers.callMethod(tx, "remove", mirror);
                XposedHelpers.callMethod(tx, "apply");
            } finally {
                try { XposedHelpers.callMethod(tx, "close"); } catch (Throwable ignored) {}
            }
            XposedHelpers.callMethod(mirror, "release");
            log("mirror POC removed; restoredHideMode=" + hideMode);
        } catch (Throwable error) {
            log("mirror POC cleanup failed: " + error);
        }
    }

    // ---------------------------------------------------------------- mirror 承载（fullscreen-only 应用进副格）

    private Object shellOrganizer() {
        for (Slot slot : slots) {
            if (slot.controller != null) {
                return XposedHelpers.getObjectField(slot.controller, "mTaskOrganizer");
            }
        }
        return null;
    }

    /**
     * 把 fullscreen-only 应用（相机等）放进副格：
     * 任务保持满屏前台（预览继续刷新），直接把任务 leash 变换成格子的大小/位置；
     * 主区显示桌面快照。此形态真机验证宿主仍能收到触摸（mirror 形态会被 CLONE 输入窗口挡住）。
     */
    private boolean attachMirrorCarrier(Slot slot, LiveTask task) {
        if (slot == null || task == null || scene != ACTIVE || carrierSlotIndex >= 0) return false;
        if (slot.rect == null) return false;
        try {
            Object organizer = shellOrganizer();
            Object leash = organizer == null ? null
                    : ShellCompat.taskLeash(organizer, task.id);
            if (leash == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) {
                log("carrier: no task leash for task=" + task.id);
                return false;
            }
            final Rect dest = new Rect(slot.rect[0], slot.rect[1], slot.rect[2], slot.rect[3]);
            // 不用 mirror：直接把原任务 leash 变换进格子。真机验证这种形态下宿主仍能收到
            // 触摸（mirror 形态会被 MIUI 的 CLONE 输入窗口挡住），且任务仍是前台、预览继续。
            if (!applyDirectCarrier(leash, dest, true)) {
                log("carrier: direct transform failed task=" + task.id);
                return false;
            }
            slot.carrier = true;
            slot.carrierTaskId = task.id;
            slot.carrierLeash = leash;
            slot.carrierMirror = null;
            slot.taskId = task.id;
            slot.taskToken = null;
            slot.pkg = task.pkg;
            slot.occupied = true;
            slot.parked = false;
            slot.frozen = false;
            slot.taskVisible = true;
            slot.launching = false;
            // 底板/hint 是不透明的宿主 View，会盖住下面的真实任务画面：承载格必须让位。
            View backing = slot.index < sideBackingViews.length ? sideBackingViews[slot.index] : null;
            if (backing != null) backing.setVisibility(View.GONE);
            if (slot.hint != null) slot.hint.setVisibility(View.GONE);
            // 格子的 SF 纯色底也是宿主层的子 surface，同样会挡住真实任务画面。
            removeCellBackground(slot);
            carrierSlotIndex = slot.index;
            showCarrierBackdrop(task.pkg, slot.index);
            // 承载格没有 TaskView 可点：在格子上放一个透明点击层，点它把任务放回主区。
            try {
                final View tap = new View(ctx);
                tap.setBackgroundColor(0x01000000);
                tap.setOnClickListener(v -> {
                    log("carrier tap layer clicked slot=" + slot.index);
                    restoreCarrierToMain();
                });
                root.setOnTouchListener((v, event) -> {
                    if (carrierSlotIndex >= 0 && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        log("carrier root touch down " + event.getRawX() + "," + event.getRawY());
                    }
                    return false;
                });
                FrameLayout.LayoutParams tapParams =
                        new FrameLayout.LayoutParams(dest.width(), dest.height());
                tapParams.leftMargin = dest.left;
                tapParams.topMargin = dest.top;
                root.addView(tap, tapParams);
                slot.carrierTapView = tap;
            } catch (Throwable error) {
                log("carrier tap layer failed: " + error);
            }
            root.requestLayout();
            root.invalidate();
            log("carrier attached (direct) task=" + task.id + " slot=" + slot.index
                    + " dest=" + dest + " leash=" + leash);
            android.widget.Toast.makeText(ctx, "已放入副格",
                    android.widget.Toast.LENGTH_SHORT).show();
            return true;
        } catch (Throwable error) {
            log("carrier attach failed: " + error);
            XposedBridge.log(error);
            restoreCarrierToMain();
            return false;
        }
    }

    /** 主区在承载期间没有真实任务可看，用 Home 快照占位并提示返回方式。 */
    private void showCarrierBackdrop(String pkg, int slotIndex) {
        if (carrierBackdrop != null || root == null || layout == null) return;
        try {
            FrameLayout box = new FrameLayout(ctx);
            if (mainBackdrop != null && !mainBackdrop.isRecycled()) {
                android.widget.ImageView image = new android.widget.ImageView(ctx);
                image.setImageBitmap(mainBackdrop);
                image.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
                box.addView(image, new FrameLayout.LayoutParams(-1, -1));
                View shade = new View(ctx);
                shade.setBackgroundColor(HyperOsStyle.dark(ctx) ? 0x33000000 : 0x22000000);
                box.addView(shade, new FrameLayout.LayoutParams(-1, -1));
            } else {
                box.setBackgroundColor(HyperOsStyle.page(ctx));
            }
            TextView hint = new TextView(ctx);
            hint.setText(displayLabel(pkg) + " 在 " + slotIndex + " 号窗口\n点按返回主区");
            hint.setTextColor(HyperOsStyle.textPrimary(ctx));
            hint.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f);
            hint.setTypeface(android.graphics.Typeface.create(
                    "sans-serif-medium", android.graphics.Typeface.NORMAL));
            hint.setGravity(Gravity.CENTER);
            hint.setBackground(HyperOsStyle.glassSheet(ctx, 22f));
            hint.setPadding(dp(18), dp(12), dp(18), dp(12));
            FrameLayout.LayoutParams hintParams = new FrameLayout.LayoutParams(-1, dp(82));
            hintParams.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            hintParams.leftMargin = dp(16);
            hintParams.rightMargin = dp(16);
            hintParams.bottomMargin = dp(16);
            box.addView(hint, hintParams);
            box.setOnClickListener(v -> restoreCarrierToMain());
            FrameLayout.LayoutParams params =
                    new FrameLayout.LayoutParams(layout.mainDispWidth, layout.mainDispHeight);
            params.leftMargin = layout.mainOffsetX;
            params.topMargin = layout.mainOffsetY;
            root.addView(box, params);
            carrierBackdrop = box;
            log("carrier backdrop added for " + pkg + " slot=" + slotIndex);
        } catch (Throwable error) {
            log("carrier backdrop failed: " + error);
        }
    }

    private void removeCarrierBackdrop() {
        View box = carrierBackdrop;
        carrierBackdrop = null;
        if (box != null && root != null) {
            try { root.removeView(box); } catch (Throwable ignored) {}
            root.requestLayout();
            root.invalidate();
        }
    }

    /** 心跳/系统重排后重新声明“原任务 leash 在格子里的位置/缩放”。 */
    private void reassertCarrier() {
        for (Slot slot : slots) {
            if (!slot.carrier) continue;
            Object leash = slot.carrierLeash;
            if (leash == null || slot.rect == null) continue;
            try {
                if (!Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) {
                    log("carrier leash invalid; restoring task to main");
                    restoreCarrierToMain();
                    return;
                }
                Rect dest = new Rect(slot.rect[0], slot.rect[1], slot.rect[2], slot.rect[3]);
                applyDirectCarrier(leash, dest, false);
            } catch (Throwable error) {
                log("carrier reassert failed: " + error);
            }
        }
    }

    /** 把承载中的任务移回主区（点击格子/主区、退出一步、系统返回都走这里）。 */
    private void restoreCarrierToMain() {
        boolean restored = false;
        for (Slot slot : slots) {
            if (!slot.carrier) continue;
            Object leash = slot.carrierLeash;
            try {
                if (leash != null
                        && Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) {
                    restoreDirectCarrier(leash);
                }
            } catch (Throwable error) {
                log("carrier restore failed: " + error);
            }
            slot.carrier = false;
            slot.carrierTaskId = -1;
            slot.carrierLeash = null;
            slot.carrierMirror = null;
            View tap = slot.carrierTapView;
            slot.carrierTapView = null;
            if (tap != null && root != null) {
                try { root.removeView(tap); } catch (Throwable ignored) {}
            }
            slot.occupied = false;
            slot.taskId = -1;
            slot.taskToken = null;
            slot.pkg = null;
            slot.taskVisible = false;
            View backing = slot.index < sideBackingViews.length ? sideBackingViews[slot.index] : null;
            if (backing != null) backing.setVisibility(View.VISIBLE);
            if (slot.hint != null) slot.hint.setVisibility(View.VISIBLE);
            log("carrier restored slot=" + slot.index + " task to main");
            restored = true;
        }
        carrierSlotIndex = -1;
        removeCarrierBackdrop();
        if (root != null) {
            root.setOnTouchListener(null);
        }
        if (restored && root != null) {
            root.requestLayout();
            root.invalidate();
        }
    }

    /**
     * 清掉主任务 leash 上可能残留的过渡裁切。旧版 clampOpeningTransition 把动画期的
     * crop 写进了 finish 事务，任务回到常驻后仍被裁到主区矩形（顶栏启动的应用只显示
     * 一部分）；这里在进入一步、快捷启动后、主任务变化时主动清一次。
     */
    private void clearMainTaskLeashCrop(int taskId) {
        if (taskId < 0) return;
        try {
            Object organizer = shellOrganizer();
            if (organizer == null) return;
            Object leash = ShellCompat.taskLeash(organizer, taskId);
            if (leash == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) {
                return;
            }
            Object tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            try {
                XposedHelpers.callMethod(tx, "setCrop",
                        new Class<?>[]{Class.forName("android.view.SurfaceControl"),
                                android.graphics.Rect.class}, leash, null);
                XposedHelpers.callMethod(tx, "apply");
            } finally {
                try { XposedHelpers.callMethod(tx, "close"); } catch (Throwable ignored) {}
            }
            log("main task leash crop cleared task=" + taskId);
        } catch (Throwable error) {
            log("clear main task crop failed task=" + taskId + ": " + error);
        }
    }

    /** 延时清一次主任务 leash 裁切（进入一步/恢复/快捷启动后调用）。 */
    private void scheduleMainCropClear(long delayMs) {
        main.postDelayed(() -> {
            if (root == null || scene == SUSPENDED) return;
            if (!executeOnShell(() -> {
                try {
                    LiveTask mainTask = findMainTask();
                    if (mainTask != null) clearMainTaskLeashCrop(mainTask.id);
                    if (zoomed) applyMainCorner(true);
                } catch (Throwable error) {
                    log("main task crop clear failed: " + error);
                }
            })) {
                log("main task crop clear skipped: no shell queue");
            }
        }, delayMs);
    }

    /** 副任务区在滑动起始侧，主区在另一侧：左角滑入 → 主区在右；右角滑入 → 主区在左。 */
    private static volatile int pendingMainSide = -1;

    public static void setPendingMainSide(boolean mainOnRight) {
        MiStepHost host = sInstance;
        // 已经打开时的滑动是“关闭”，不改变下一次打开的方向。
        if (host != null && host.scene == ACTIVE) return;
        pendingMainSide = mainOnRight ? 1 : 0;
    }

    private void consumePendingMainSide() {
        int pending = pendingMainSide;
        if (pending < 0) return;
        pendingMainSide = -1;
        boolean right = pending == 1;
        if (right != mainOnRight) {
            log("pending main side applied: " + (right ? "right" : "left"));
            setMainSide(right);
        }
    }

    /** 调试广播：把主区任务 leash 从主区尺寸动画到目标槽（view 级交换动画的 POC）。 */
    public static void debugLeashAnim(int slotIndex, int durationMs, String pkg) {
        MiStepHost host = sInstance;
        if (host == null) {
            log("debugLeashAnim: host not started");
            return;
        }
        host.main.post(() -> host.runLeashAnimPoc(slotIndex, Math.max(150, durationMs), pkg));
    }

    private volatile int leashAnimFrames;
    /** POC 期间该格的 SF 底板必须停止心跳重建，否则会盖住动画中的真实任务画面。 */
    private volatile int leashPocSlot = -1;

    private void runLeashAnimPoc(int slotIndex, long durationMs, String pkg) {
        if (scene != ACTIVE || layout == null || slotIndex <= SLOT_MAIN
                || slotIndex >= SLOT_COUNT || slots[slotIndex].rect == null) {
            log("leash anim POC skipped slot=" + slotIndex + " scene=" + scene);
            return;
        }
        final int index = slotIndex;
        if (!executeOnShell(() -> {
            try {
                LiveTask task = null;
                try {
                    task = findMainTask();
                } catch (Throwable error) {
                    log("leash anim: findMainTask failed: " + error);
                }
                if (task == null && pkg != null) {
                    try {
                        task = findPackageTask(pkg);
                        log("leash anim: package fallback task="
                                + (task == null ? -1 : task.id) + " pkg=" + pkg);
                    } catch (Throwable error) {
                        log("leash anim: findPackageTask failed: " + error);
                    }
                }
                if (task == null) {
                    log("leash anim POC: no main task pkg=" + pkg);
                    return;
                }
                final LiveTask resolved = task;
                Object organizer = shellOrganizer();
                Object leash = organizer == null ? null
                        : ShellCompat.taskLeash(organizer, resolved.id);
                if (leash == null
                        || !Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) {
                    log("leash anim POC: no leash task=" + resolved.id);
                    return;
                }
                main.post(() -> animateLeashPoc(leash, slots[index].rect, index, resolved.id, durationMs));
            } catch (Throwable error) {
                log("leash anim POC setup failed: " + error);
            }
        })) {
            log("leash anim POC skipped: no shell queue");
        }
    }

    private void animateLeashPoc(Object leash, int[] rect, int slotIndex, int taskId,
            long durationMs) {
        final Rect dest = new Rect(rect[0], rect[1], rect[2], rect[3]);
        final float ratio = layout.mainScale;
        final float endScaleX = dest.width() / (ratio * screenW);
        final float endScaleY = dest.height() / (ratio * screenH);
        final float endX = (dest.left - layout.mainOffsetX) / ratio;
        final float endY = (dest.top - layout.mainOffsetY) / ratio;
        leashAnimFrames = 0;
        hideSlotChromeForPoc(slotIndex, true);
        try {
            ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(durationMs);
            anim.setInterpolator(fraction -> (float) LiveSwapGeometry.slideEasing(fraction));
            anim.addUpdateListener(a -> {
                float f = (float) a.getAnimatedValue();
                applyLeashTransform(leash, endX * f, endY * f,
                        1f + (endScaleX - 1f) * f, 1f + (endScaleY - 1f) * f);
            });
            anim.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator a) {
                    applyLeashTransform(leash, endX, endY, endScaleX, endScaleY);
                    log("leash anim POC finished task=" + taskId + " dest=" + dest
                            + " frames=" + leashAnimFrames);
                    main.postDelayed(() -> reverseLeashPoc(leash, taskId, slotIndex), 1200L);
                }
            });
            anim.start();
            log("leash anim POC start task=" + taskId + " dest=" + dest
                    + " duration=" + durationMs + " endScale=" + endScaleX + "x" + endScaleY);
        } catch (Throwable error) {
            log("leash anim POC failed: " + error);
        }
    }

    /** POC 期间隐藏目标格的宿主底板，让真实任务画面能在格子里可见（正式交换也会这么做）。 */
    private void hideSlotChromeForPoc(int slotIndex, boolean hide) {
        try {
            leashPocSlot = hide ? slotIndex : -1;
            View backing = slotIndex < sideBackingViews.length ? sideBackingViews[slotIndex] : null;
            if (backing != null) {
                backing.setVisibility(hide ? View.GONE : View.VISIBLE);
            }
            Slot slot = slots[slotIndex];
            if (slot != null) {
                if (hide) {
                    if (slot.hint != null) slot.hint.setVisibility(View.GONE);
                    removeCellBackground(slot);
                } else if (slot.hint != null) {
                    slot.hint.setVisibility(View.VISIBLE);
                }
            }
            if (root != null) {
                root.requestLayout();
                root.invalidate();
            }
            log("leash anim POC slot chrome hidden=" + hide + " slot=" + slotIndex);
        } catch (Throwable error) {
            log("leash anim chrome failed: " + error);
        }
    }

    private void reverseLeashPoc(Object leash, int taskId, int slotIndex) {
        // POC 只验证“主窗 live 缩小”；hold 后直接回位，避免再引入一套反向动画。
        applyLeashTransform(leash, 0f, 0f, 1f, 1f);
        hideSlotChromeForPoc(slotIndex, false);
        log("leash anim POC restored task=" + taskId);
    }

    /**
     * view 级主窗动画：把真实主任务 leash 在桥的洞内从主区矩形缩进目标格。
     * 与 SwapPreview 同时长、同曲线，桥只画侧栏/背景，主窗画面是真实任务表面。
     */
    private void startLiveMainShrink(Promotion ticket) {
        Object leash = ticket.mainLeash;
        if (leash == null || ticket.slot == null || ticket.slot.rect == null) return;
        int[] rect = ticket.slot.rect;
        final Rect dest = new Rect(rect[0], rect[1], rect[2], rect[3]);
        final float ratio = layout.mainScale;
        final float endScaleX = dest.width() / (ratio * screenW);
        final float endScaleY = dest.height() / (ratio * screenH);
        final float endX = (dest.left - layout.mainOffsetX) / ratio;
        final float endY = (dest.top - layout.mainOffsetY) / ratio;
        try {
            ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(SwapPreview.DURATION_MS);
            anim.setInterpolator(new PathInterpolator(0.33f, 0f, 0.2f, 1f));
            anim.addUpdateListener(a -> {
                float f = (float) a.getAnimatedValue();
                applyLeashTransform(leash, endX * f, endY * f,
                        1f + (endScaleX - 1f) * f, 1f + (endScaleY - 1f) * f);
            });
            anim.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator a) {
                    applyLeashTransform(leash, endX, endY, endScaleX, endScaleY);
                    log("live main shrink finished task=" + ticket.taskId
                            + " dest=" + dest + " frames=" + leashAnimFrames);
                }
            });
            leashAnimFrames = 0;
            anim.start();
            log("live main shrink start task=" + ticket.taskId + " dest=" + dest
                    + " duration=" + SwapPreview.DURATION_MS);
        } catch (Throwable error) {
            log("live main shrink failed: " + error);
        }
    }

    private void applyLeashTransform(Object leash, float x, float y, float sx, float sy) {
        try {
            Object tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            try {
                XposedHelpers.callMethod(tx, "setPosition", leash, x, y);
                XposedHelpers.callMethod(tx, "setMatrix", leash, sx, 0f, 0f, sy);
                XposedHelpers.callMethod(tx, "apply");
                leashAnimFrames++;
            } finally {
                try { XposedHelpers.callMethod(tx, "close"); } catch (Throwable ignored) {}
            }
        } catch (Throwable error) {
            log("leash anim frame failed: " + error);
        }
    }

    /** Bounds of the visible main pane while the host owns the display zoom. */
    static Rect activeMainBounds() {
        MiStepHost h = sInstance;
        if (h == null || h.scene != ACTIVE || !h.screenOn || h.layout == null) return null;
        MiStepLayout active = h.layout;
        return new Rect(active.mainX, active.mainY,
                active.mainX + active.mainWidth, active.mainY + active.mainHeight);
    }

    /** Workspace matrix for a registered native main-task animation, never for a swap. */
    static float[] activeMainTransform() {
        MiStepHost h = sInstance;
        if (h == null || !hostSceneActive() || h.layout == null
                || h.promotion != null || h.transferBusy || h.keyguardLocked) return null;
        MiStepLayout current = h.layout;
        return new float[]{current.mainScale, current.mainOffsetY, current.mainOffsetX};
    }

    static Rect nativeFreeformAnimationStart(Object change) {
        MiStepHost h = sInstance;
        float[] transform = activeMainTransform();
        if (h == null || transform == null || change == null) return null;
        try {
            Object task = XposedHelpers.callMethod(change, "getTaskInfo");
            if (task == null || windowModeOf(task) != 5
                    || XposedHelpers.getIntField(task, "displayId") != 0
                    || h.isSideToken(XposedHelpers.getObjectField(task, "token"))) return null;
            int startRotation = (Integer) XposedHelpers.callMethod(change, "getStartRotation");
            int endRotation = (Integer) XposedHelpers.callMethod(change, "getEndRotation");
            if (startRotation < 0 || startRotation != endRotation) return null;
            return NativeFreeformAnimation.startBounds(
                    (Rect) XposedHelpers.callMethod(change, "getStartAbsBounds"),
                    h.layout.width, h.layout.height, transform);
        } catch (Throwable error) { return null; }
    }

    static float[] activeStatusBarTransform() {
        MiStepHost h = sInstance;
        if (h == null || !h.zoomed || !h.screenOn || h.keyguardLocked || h.layout == null
                || h.root == null || h.root.getVisibility() != View.VISIBLE) return null;
        MiStepLayout current = h.layout;
        return new float[]{current.mainScale, current.mainOffsetY, current.mainOffsetX};
    }

    static float[] activeIslandMonitorTransform() {
        MiStepHost h = sInstance;
        if (h == null || SystemClock.uptimeMillis() < h.zoomAnimUntil) return null;
        return activeMainTransform();
    }

    static boolean hostSceneActive() {
        MiStepHost h = sInstance;
        return h != null && h.zoomed && h.scene == ACTIVE && h.screenOn
                && h.root != null && h.root.getVisibility() == View.VISIBLE;
    }

    static boolean shouldClampAnimationBounds(Object info, Object change) {
        MiStepHost h = sInstance;
        if (h == null || info == null || change == null) return false;
        try {
            int transitionType = (Integer) XposedHelpers.callMethod(info, "getType");
            int changeMode = (Integer) XposedHelpers.callMethod(change, "getMode");
            Object task = XposedHelpers.callMethod(change, "getTaskInfo");
            if (task == null) return false;
            Object token = XposedHelpers.getObjectField(task, "token");
            boolean sideTask = token == null || h.isSideToken(token) || windowModeOf(task) == 6;
            int startRotation = -1;
            int endRotation = -1;
            try {
                startRotation = (Integer) XposedHelpers.callMethod(change, "getStartRotation");
                endRotation = (Integer) XposedHelpers.callMethod(change, "getEndRotation");
            } catch (Throwable ignored) { }
            boolean rotating = startRotation >= 0 && endRotation >= 0
                    && startRotation != endRotation;
            return TransitionAnimationPolicy.shouldClampOpenBounds(
                    hostSceneActive(), h.promotion != null || h.transferBusy,
                    transitionType, changeMode, sideTask, windowModeOf(task), rotating);
        } catch (Throwable error) {
            return false;
        }
    }

    /** 等 TaskView 就绪再启动；宿主刚建时窗口可能还没 attach。 */
    private void launchWhenReady(int slot, String pkg, int attempt) {
        if (slot <= SLOT_MAIN || slot >= SLOT_COUNT) {
            return;
        }
        if (slots[slot].view == null && attempt < 8) {
            main.postDelayed(() -> launchWhenReady(slot, pkg, attempt + 1), 400L);
            return;
        }
        launchPackage(slot, pkg);
    }

    private void toggleVisibility() {
        main.post(() -> {
            if (scene == SUSPENDED) resumeSession();
            else if (scene == ACTIVE) suspendSession("exit");
        });
    }

    /** Transfer live tasks first. Removing a SurfaceView while still bound hides its task. */
    private void suspendSession(String reason) {
        cancelCloseBadgePress();
        cancelDragSwap("suspend:" + reason);
        hideCloseBadge(false);
        if (topBar != null) {
            topBar.closeQuickAppPicker();
            topBar.closeEditors(false);
        }
        if (!"native-landscape".equals(reason)) landscapeSuspended = false;
        statusBar.restore(); // Includes a deferred exit while native ownership is changing.
        MiStepClipboard.get(ctx).close();
        if (root == null) return;
        if (scene == RESUMING) {
            pendingSuspendReason = reason;
            suspendRequested = true;
            if (!workspaceEntering) return; // A native readoption still owns its callback.
            workspaceEntering = false;
            workspaceGeneration++; // Cancel a pending first-frame entry before it can shrink again.
            scene = ACTIVE;
        }
        if (scene != ACTIVE) return;
        if (promotion != null || transferBusy) {
            pendingSuspendReason = reason;
            suspendRequested = true;
            if (cellMotion != null) cellMotion.finish();
            if (sideDismiss != null && sideDismiss.isTracking()) sideDismiss.settle(false);
            log("suspend queued after task transfer: " + reason);
            if (promotion != null && promotion.nativeSwap)
                failPromotion(promotion, "suspend requested: " + reason);
            return;
        }
        for (Slot slot : slots) {
            if (slot.launching) {
                pendingSuspendReason = reason;
                suspendRequested = true;
                log("suspend queued after launch: " + reason);
                return;
            }
        }
        if (sideArmed || sideCaptured || isSideMotionRunning()) finishSideScroll();
        // v1.0.40: exit keeps still. Unhiding here made Douyin burst
        // into sound on the exit tap and autoplay on re-entry. Retained
        // bindings stay hidden in place; the park path keeps the task
        // hidden in the background and re-adopts it still (see
        // fullscreenExitTransaction / adoptExisting). Only an explicit
        // tap, resume badge, or desktop launch resumes a still task.
        // v1.0.52: renew the ban lease as exit begins so it never
        // lapses between exit fade and the exited heartbeat.
        suppressAllStill("workspace-exit");
        // v1.0.59: exit clears non-still residue; still uids stay
        // banned under lease renewal, owned set protects them.
        reconcileStillMuted("workspace-exit");
        final boolean keepBoundTasks = ("exit".equals(reason) || "homekey".equals(reason))
                && canRetainBoundTasks();
        retainedExitSourceEpoch = keepBoundTasks ? sceneEpoch : -1;
        retainedOnExit = keepBoundTasks;
        sceneEpoch++;
        scene = SUSPENDING;
        if (!keepBoundTasks) resetTopForSuspend();
        publishDesktopSideTasks();
        suspendRequested = false;
        pendingSuspendReason = null;
        closeSwapPreview();
        closeCellMovePreview();
        // fullscreen-only 的镜像承载任务仍在主区：退出前先移回，避免下次进入是一块黑屏。
        restoreCarrierToMain();
        if (mainBackdrop != null) {
            mainBackdrop.recycle();
            mainBackdrop = null;
        }
        hideIme();
        workspaceEntering = false;
        final long exitAnimation = ++workspaceGeneration;
        if (screenOn) writeZoomAnimated(false); else writeZoom(false);
        setZoomState(false);
        log("suspend begin; retain live task identities: " + reason);
        final long exitEpoch = sceneEpoch;
        Runnable returnTasks = () -> {
            if (scene != SUSPENDING || sceneEpoch != exitEpoch) return;
            if (keepBoundTasks) finishRetainedSuspend(exitEpoch);
            else returnUnboundOwnedCandidates(exitEpoch, () -> parkNext(1));
        };
        if (screenOn) playWorkspaceFade(false, exitAnimation, returnTasks);
        else {
            VsyncAnim.Handle previous = workspaceAnimator;
            workspaceAnimator = null;
            if (previous != null) previous.cancel();
            fadePlan = null; fadeViewport = null;
            setWorkspaceAlpha(0f);
            returnTasks.run();
        }
    }

    /**
     * v1.0.56 exit ghost, second pass: v1.0.55 hid cell backing/stroke
     * inside the fade transaction, but the ghost rectangles survived on
     * device. Two holes: (a) one invalid surface in the fade plan threw
     * before apply(), so the whole final-hide transaction was dropped;
     * (b) ungated ensureCellBackground callers (wallpaper callback,
     * updateHint, applyRect) could recreate+show a backing at alpha 1
     * after the fade, under a parent the fade no longer owned.
     * This sweep enumerates EVERY layer we own, hides each in its own
     * guarded write, destroys the backing/stroke buffer layers outright
     * (entry prearm recreates them), and logs per-layer evidence.
     */
    /**
     * Current exit-owned layers, nulls kept so evidence names absences.
     * Task-bound rows bind slot taskId/token; backing/stroke/viewport/
     * mirror are workspace-owned (taskId -1) and always swept.
     */
    private java.util.ArrayList<MiStepExitSweep.Row> collectExitSweepLayers() {
        java.util.ArrayList<MiStepExitSweep.Row> layers = new java.util.ArrayList<>();
        for (Slot slot : slots) {
            if (slot == null || slot.index <= SLOT_MAIN) continue;
            layers.add(new MiStepExitSweep.Row(slot.index, "parent",
                    slot.controller == null ? null
                            : getSurfaceField(slot.controller, "mSurfaceControl"),
                    slot.taskId, slot.taskToken));
            // v1.0.58: leash was never swept; WMS can reparent/show it
            // independently of the parent on retained exit.
            layers.add(new MiStepExitSweep.Row(slot.index, "leash",
                    slot.controller == null ? null
                            : getSurfaceField(slot.controller, "mTaskLeash"),
                    slot.taskId, slot.taskToken));
            layers.add(new MiStepExitSweep.Row(slot.index, "backing",
                    slot.cellBackground, -1, null));
            layers.add(new MiStepExitSweep.Row(slot.index, "stroke",
                    slot.topStroke, -1, null));
            // v1.0.61: carrier leash was never swept; a missed restore
            // leaves the main task as a cell-sized rectangle on desktop.
            layers.add(new MiStepExitSweep.Row(slot.index, "carrier",
                    slot.carrierLeash, slot.carrierTaskId, null));
        }
        if (promotion != null && promotion.liveBackdrop != null)
            layers.add(new MiStepExitSweep.Row(-1, "liveBackdrop",
                    promotion.liveBackdrop.surface, -1, null));
        layers.add(new MiStepExitSweep.Row(-1, "viewport", sideViewport, -1, null));
        layers.add(new MiStepExitSweep.Row(-1, "mirror", mirrorLayerSurface(), -1, null));
        return layers;
    }

    /** True while this row still names the slot's current task. */
    private boolean exitSweepRowBound(MiStepExitSweep.Row row) {
        if (!MiStepExitSweep.taskBound(row.name)) return true;
        Slot slot = row.slot > SLOT_MAIN && row.slot < slots.length ? slots[row.slot] : null;
        if (slot == null || slot.index != row.slot) return false;
        // A queued/in-flight native-fullscreen release means the task
        // is already the desktop's visible app; hiding it is the
        // v1.0.61 black-screen bug even before handoff completes.
        if (pendingRetainedReleases.containsNative(row.slot, row.taskId, row.token)
                || (retainedReleaseInFlight != null
                        && retainedReleaseInFlight.nativeFullscreen
                        && retainedReleaseInFlight.slotIndex == row.slot
                        && retainedReleaseInFlight.taskId == row.taskId
                        && retainedReleaseInFlight.token.equals(row.token)))
            return false;
        Object controllerToken = null;
        boolean controllerKnown = false;
        if (slot.controller != null) {
            try {
                controllerToken = XposedHelpers.getObjectField(
                        slot.controller, "mTaskToken");
                controllerKnown = true;
            } catch (Throwable unavailable) {
                // Unreadable controller: keep ghost protection (bound).
            }
        }
        return MiStepExitSweep.stillBound(row, slot.occupied, slot.parked, slot.carrier,
                slot.taskId, slot.carrierTaskId, slot.taskToken,
                controllerToken, controllerKnown);
    }

    /** Remove one released task's sweep rows; caller restores on failure. */
    private java.util.List<MiStepExitSweep.Row> removeExitSweepRows(
            Slot slot, int taskId, Object token) {
        java.util.List<MiStepExitSweep.Row> removed = MiStepExitSweep.removeForRelease(
                exitSweepSnapshot, slot == null ? -1 : slot.index, taskId, token);
        if (!removed.isEmpty())
            log("exit sweep rows removed for release slot=" + slot.index
                    + " task=" + taskId + " rows=" + removed.size());
        return removed;
    }

    private void restoreExitSweepRows(java.util.List<MiStepExitSweep.Row> removed,
            long sweepEpoch, String why) {
        if (removed == null || removed.isEmpty()) return;
        // A newer exit/resume owns the snapshot now; stale rows of the
        // old exit must not leak into it.
        if (sweepEpoch != exitSweepEpoch) return;
        int restored = MiStepExitSweep.restore(exitSweepSnapshot, removed);
        if (restored > 0)
            log("exit sweep rows restored rows=" + restored + " why=" + why);
    }

    private void hideAllWorkspaceLayers(String where) {
        StringBuilder evidence = new StringBuilder();
        boolean delayed = where.startsWith("delayed");
        java.util.ArrayList<MiStepExitSweep.Row> layers;
        if (!delayed) {
            exitSweepSnapshot.clear();
            exitSweepSnapshot.addAll(collectExitSweepLayers());
            exitSweepEpoch = sceneEpoch;
            layers = exitSweepSnapshot;
        } else {
            // Re-hide the exact exit surfaces (backing/stroke may now
            // be destroyed -> invalid evidence; parent may be detached
            // from its controller), plus any live layer recreated since
            // the exit sweep (resurrected backing/viewport) as *-live.
            // v1.0.62: a task-bound live row is only re-added while
            // that exact task is still bound and not mid-release;
            // otherwise the stale controller leash of a released task
            // would be re-hidden here (the black-screen bug).
            layers = new java.util.ArrayList<>(exitSweepSnapshot);
            for (MiStepExitSweep.Row live : collectExitSweepLayers()) {
                if (live.surface == null) continue;
                boolean known = false;
                for (MiStepExitSweep.Row swept : exitSweepSnapshot)
                    if (swept.surface == live.surface) { known = true; break; }
                if (known) continue;
                if (MiStepExitSweep.taskBound(live.name)) {
                    Slot owner = live.slot > SLOT_MAIN && live.slot < slots.length
                            ? slots[live.slot] : null;
                    if (owner == null || owner.promoting || !exitSweepRowBound(live))
                        continue;
                }
                layers.add(new MiStepExitSweep.Row(live.slot, live.name + "-live",
                        live.surface, live.taskId, live.token));
            }
            if (layers.isEmpty()) layers = collectExitSweepLayers();
        }
        Object tx = null;
        try {
            tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            for (MiStepExitSweep.Row layer : layers) {
                String label = layer.slot >= 0
                        ? layer.slot + ":" + layer.name : layer.name;
                Object surface = layer.surface;
                if (surface == null) {
                    evidence.append(' ').append(label).append("=absent");
                    continue;
                }
                if (!exitSweepRowBound(layer)) {
                    evidence.append(' ').append(label).append("=released-skip");
                    continue;
                }
                boolean valid = false;
                try {
                    valid = Boolean.TRUE.equals(
                            XposedHelpers.callMethod(surface, "isValid"));
                    if (valid) {
                        XposedHelpers.callMethod(tx, "setAlpha", surface, 0f);
                        XposedHelpers.callMethod(tx, "hide", surface);
                    }
                } catch (Throwable error) {
                    evidence.append(' ').append(label).append("=err");
                    continue;
                }
                evidence.append(' ').append(label)
                        .append(valid ? "=hidden" : "=invalid");
            }
            for (Slot slot : slots) {
                if (slot == null || slot.index <= SLOT_MAIN) continue;
                if (slot.view != null) slot.view.setAlpha(0f);
                if (slot.hint != null) slot.hint.setAlpha(0f);
            }
            XposedHelpers.callMethod(tx, "apply");
        } catch (Throwable error) {
            log("exit layer sweep failed where=" + where + ": " + error);
        } finally { closeSurfaceObject(tx, "close"); }
        // Destroy buffer layers so nothing can composite them later;
        // prearmEntrySurfaces recreates backing+stroke before reveal.
        for (Slot slot : slots)
            if (slot != null && slot.index > SLOT_MAIN) removeCellBackground(slot);
        for (View view : new View[]{globalBacking, topStripBacking, mainGapBacking,
                topBar, tabletTools, topTaskPane, toolbarPill})
            if (view != null) view.setAlpha(0f);
        for (View frame : frameViews) if (frame != null) frame.setAlpha(0f);
        for (View backing : sideBackingViews) if (backing != null) {
            backing.setAlpha(0f); backing.setVisibility(View.GONE);
        }
        if (sideInputViewport != null) sideInputViewport.setVisibility(View.GONE);
        // v1.0.61: root buffer itself was never swept; any child view
        // missed above resurrects if root becomes visible again.
        if (root != null) root.setAlpha(0f);
        releaseWorkspaceBackdrop();
        setMirrorLayerVisible(false);
        hideCloseBadge(false);
        releaseTransitionInputWindow();
        log("exit layer sweep where=" + where + " scene=" + scene + evidence);
    }

    /** Late resurrection guard: re-sweep after return/park transactions settle. */
    private void scheduleExitLayerSweep() {
        // v1.0.58: one 700ms sweep missed late WMS reparent/show of
        // retained leashes; re-sweep while still exited. Epoch pins the
        // re-sweep to this exit so a stale timer can never hide layers
        // of a later session.
        final long epoch = sceneEpoch;
        for (long delay : new long[]{700L, 1800L, 3500L, 8000L, 20000L})
            main.postDelayed(() -> {
                if (scene == SUSPENDED && sceneEpoch == epoch
                        && exitSweepEpoch == epoch)
                    hideAllWorkspaceLayers("delayed" + delay);
            }, delay);
    }

    private boolean canRetainBoundTasks() {
        if (root == null || root.getVisibility() != View.VISIBLE || !screenOn || retainedForLock
                || promotion != null || transferBusy || workspaceEntering || workspaceAnimator != null
                || topTransition != null || topSelectionPending
                || (topRoll != null && topRoll.rolling()) || cellMotion != null
                || (sideDismiss != null && sideDismiss.isTracking())) return false;
        int bound = 0;
        for (Slot slot : slots) {
            if (slot == null || !slot.occupied) continue;
            if (!isActive(slot) || slot.parked || slot.frozen || slot.promoting || slot.launching
                    || slot.closing || slot.nativeReleasePending || slot.windowMode != 6
                    || slot.taskToken == null || !controllerOwns(slot, slot.taskId, slot.taskToken)) return false;
            bound++;
        }
        if (bound == 0) return false;
        for (OwnedTask task : ownedTasks.values()) if (task.recoveryCandidate) return false;
        return true;
    }

    private void finishRetainedSuspend(long epoch) {
        if (scene != SUSPENDING || sceneEpoch != epoch) return;
        retainedOnExit = true;
        hideAllWorkspaceLayers("retained-suspend");
        releaseWorkspaceBackdrop();
        root.setVisibility(View.GONE);
        setMirrorLayerVisible(false);
        scene = SUSPENDED;
        publishDesktopSideTasks();
            log("host hidden; live TaskView bindings retained: " + describeTasks());
            scheduleExitLayerSweep();
        releaseVisibleNativeRetainedTask();
        scheduleDisplayGeometryRefresh();
    }

    /** A native launch may change the task before the exit fade completes. */
    private void releaseVisibleNativeRetainedTask() {
        for (Slot slot : slots) {
            if (slot.index <= SLOT_MAIN || !slot.occupied || slot.parked || slot.controller == null) continue;
            try {
                Object info = ShellCompat.currentTaskInfo(slot.controller, slot.taskId);
                if (ordinaryRoot(info, 1) && XposedHelpers.getBooleanField(info, "isRunning")) {
                    // v1.0.61: was return after first; other slots that
                    // also went native-fullscreen stayed hidden-bound.
                    releaseRetainedTaskToMain(slot, true);
                }
            } catch (Throwable unavailable) {
                log("retained native launch check unavailable slot=" + slot.index + ": " + unavailable);
            }
        }
    }

    /** A pending swap can leave A outside the saved slot; it remains in the recovery ledger. */
    private void returnUnboundOwnedCandidates(long epoch, Runnable complete) {
        OwnedTask next = null;
        for (OwnedTask candidate : ownedTasks.values()) {
            if (!candidate.recoveryCandidate) continue;
            boolean inSlot = false;
            for (Slot slot : slots) if (slot.index > 0 && slot.occupied
                    && candidate.token.equals(slot.taskToken)) { inSlot = true; break; }
            if (!inSlot) { next = candidate; break; }
        }
        if (next == null) { complete.run(); return; }
        returnUnboundOwnedCandidate(next, epoch, 0, complete);
    }

    private void returnUnboundOwnedCandidate(OwnedTask candidate, long epoch, int attempt, Runnable complete) {
        if (scene != SUSPENDING || sceneEpoch != epoch || ownedTasks.get(candidate.token) != candidate) return;
        if (!executeOnShell(() -> {
            if (scene != SUSPENDING || sceneEpoch != epoch || ownedTasks.get(candidate.token) != candidate) return;
            boolean ready = false;
            String error = "owned candidate not yet returned";
            try {
                Object controller = candidate.recoveryController;
                if (controller == null || candidate.userId < 0) throw new IllegalStateException("candidate owner/user absent");
                LiveTask identity = new LiveTask(candidate.id, candidate.token, null);
                Object organizer = XposedHelpers.getObjectField(controller, "mTaskOrganizer");
                Object core = rootInfo(identity);
                Object appeared;
                synchronized (XposedHelpers.getObjectField(organizer, "mLock")) {
                    appeared = ((android.util.SparseArray<?>) XposedHelpers.getObjectField(
                            organizer, "mTasks")).get(candidate.id);
                    if (appeared != null && !identity.matches(XposedHelpers.callMethod(appeared, "getTaskInfo")))
                        throw new IllegalStateException("candidate canonical token changed");
                }
                if (core == null) {
                    if (appeared != null) throw new IllegalStateException("candidate still in organizer outside root list");
                    Object pending = XposedHelpers.getObjectField(controller, "mPendingInfo");
                    if (candidate.token.equals(XposedHelpers.getObjectField(controller, "mTaskToken"))
                            || (pending != null && identity.matches(pending)))
                        throw new IllegalStateException("candidate still referenced by its controller");
                    ready = true; // Exact task is gone from both sources, never infer death from roots alone.
                } else {
                    if (!identity.matches(core) || XposedHelpers.getIntField(core, "userId") != candidate.userId
                            || (!ordinaryRoot(core, 1) && !ordinaryRoot(core, 6)))
                        throw new IllegalStateException("candidate identity/user/display/role changed");
                    Slot recovery = new Slot(-1);
                    recovery.controller = controller; recovery.taskId = candidate.id;
                    recovery.taskToken = candidate.token;
                    Promotion handback = new Promotion(recovery, new Slot[0]);
                    handback.background = true; handback.candidateRecovery = true;
                    if (attempt == 0 || ordinaryRoot(core, 6)) {
                        if (!applyWct("return-unbound-owned-candidate", fullscreenExitTransaction(handback)))
                            throw new IllegalStateException("candidate fullscreen transaction refused");
                    } else {
                        handoffPromotedTask(handback);
                        ready = handback.handoffComplete;
                    }
                }
            } catch (Throwable failure) { error = failure.toString(); }
            final boolean returned = ready;
            final String detail = error;
            main.post(() -> {
                if (scene != SUSPENDING || sceneEpoch != epoch || ownedTasks.get(candidate.token) != candidate) return;
                if (returned) {
                    ownedTasks.remove(candidate.token);
                    log("unbound owned candidate returned alive task=" + candidate.id);
                    returnUnboundOwnedCandidates(epoch, complete);
                } else if (attempt < 3) {
                    main.postDelayed(() -> returnUnboundOwnedCandidate(candidate, epoch, attempt + 1, complete), 350L);
                } else {
                    // Preserve the exact A/B ledger and attached surfaces for a later explicit exit.
                    scene = ACTIVE;
                    if (screenOn && !keyguardLocked) { setWorkspaceAlpha(1f); writeZoom(true); setZoomState(true); }
                    log("suspend stopped; unresolved owned candidate retained task=" + candidate.id + ": " + detail);
                }
            });
        })) {
            scene = ACTIVE;
            if (screenOn && !keyguardLocked) { setWorkspaceAlpha(1f); writeZoom(true); setZoomState(true); }
            log("suspend stopped; owned candidate Shell executor unavailable task=" + candidate.id);
        }
    }

    private void parkNext(int index) {
        if (index >= slots.length) {
            hideAllWorkspaceLayers("park-complete");
            releaseWorkspaceBackdrop();
            root.setVisibility(View.GONE);
            setMirrorLayerVisible(false);
            scene = SUSPENDED;
            publishDesktopSideTasks();
            log("host suspended; all side tasks returned alive: " + describeTasks());
            scheduleExitLayerSweep();
            scheduleDisplayGeometryRefresh();
            return;
        }
        Slot slot = slots[index];
        if (!slot.occupied || slot.parked || slot.taskToken == null) {
            parkNext(index + 1);
            return;
        }
        returnToSystem(slot, false, () -> {
            if(index==SLOT_TOP) {
                topTaskState.sceneChanged();
                // A still top task keeps its parked identity so re-entry
                // re-adopts it still and silent; clearing here would
                // orphan a hidden task. Live top tasks clear as before.
                if (!slot.still) clearSlot(slot);
                else log("still top parked across exit task=" + slot.taskId);
                topFace=false;
                if(topRoll!=null)topRoll.reset(false);
                if(topBar!=null && !layout.tabletLandscape) {topBar.setVisibility(View.VISIBLE);topBar.bringToFront();}
                if(topTaskPane!=null)topTaskPane.setVisibility(View.INVISIBLE);
            }
            parkNext(index + 1);
        }, error -> {
            // Some peers may already be parked. Restore them before exposing ACTIVE again.
            scene = RESUMING;
            setWorkspaceAlpha(1f);
            writeZoom(true);
            setZoomState(true);
            log("suspend incomplete; restore parked peers before resuming: " + error);
            resumeNext(1, sceneEpoch);
        });
    }

    private void resumeSession() {
        if (scene != SUSPENDED || !screenOn || root == null || !MiStepEntryGuard.canOpen(ctx)) return;
        landscapeSuspended = false;
        scene = RESUMING;
        exitSweepSnapshot.clear();
        exitSweepEpoch = -1;
        final long epoch = ++sceneEpoch;
        // v1.0.52: ban+hide+pause still apps before anything can
        // reveal them; lease kept refreshing while exited, this
        // closes the re-entry revive window.
        suppressAllStill("workspace-reentry-early");
        scheduleAllStillSuppress("workspace-reentry-early");
        // Read the foreground before showing our overlay or reclaiming any saved task.
        // A desktop launch while suspended is the user's new main-task choice.
        if (!executeOnShell(() -> {
            try {
                final java.util.Set<Object> foreground = new java.util.HashSet<>();
                for (Object info : rootInfos()) {
                    if (RetainedTaskRestorePolicy.preserveAsMain(ordinaryRoot(info, 1),
                            XposedHelpers.getBooleanField(info, "isVisible"),
                            XposedHelpers.getBooleanField(info, "isFocused"))) {
                        foreground.add(XposedHelpers.getObjectField(info, "token"));
                    }
                }
                main.post(() -> {
                    if (scene != RESUMING || sceneEpoch != epoch) return;
                    if (retainedOnExit) {
                        releaseForegroundRetainedTasks(epoch, foreground, 0,
                                () -> showResumingSession(epoch));
                        return;
                    }
                    for (Slot saved : slots) {
                        if (saved.parked && saved.occupied && saved.taskToken != null
                                && !RetainedTaskRestorePolicy.reclaim(
                                        saved.occupied, saved.parked, saved.taskToken, foreground)) {
                            int id = saved.taskId;
                            TaskWindowState state = saved.windowState;
                            saved.windowState = null;
                            clearSlot(saved); // Forget the slot; never remove or move the live task.
                            if (state != null) { state.slotIndex = SLOT_MAIN; state.active = true; }
                            log("resume kept desktop foreground task=" + id + " in main; old cell released");
                        }
                    }
                    showResumingSession(epoch);
                });
            } catch (Throwable error) {
                main.post(() -> {
                    if (scene != RESUMING || sceneEpoch != epoch) return;
                    scene = SUSPENDED;
                    log("resume stopped before reclaiming tasks: " + error);
                });
            }
        })) { scene = SUSPENDED; log("resume stopped: no Shell queue"); }
    }

    private void releaseForegroundRetainedTasks(long epoch, java.util.Set<Object> foreground,
            int index, Runnable complete) {
        if (scene != RESUMING || sceneEpoch != epoch) return;
        if (index >= slots.length) { complete.run(); return; }
        Slot slot = slots[index];
        if (!retainedOnExit || slot == null || !slot.occupied || slot.taskToken == null
                || !foreground.contains(slot.taskToken)) {
            releaseForegroundRetainedTasks(epoch, foreground, index + 1, complete);
            return;
        }
        int taskId = slot.taskId;
        Object token = slot.taskToken;
        if (!controllerOwns(slot, taskId, token)) {
            TaskWindowState state = slot.windowState;
            slot.windowState = null;
            clearSlot(slot);
            if (state != null) { state.slotIndex = SLOT_MAIN; state.active = true; }
            log("resume kept externally opened task=" + taskId + " in main");
            retainedOnExit = hasBoundTasks();
            releaseForegroundRetainedTasks(epoch, foreground, index + 1, complete);
            return;
        }
        returnToSystem(slot, true, () -> {
            clearSlot(slot);
            retainedOnExit = hasBoundTasks();
            log("resume released externally opened task=" + taskId + " to main");
            releaseForegroundRetainedTasks(epoch, foreground, index + 1, complete);
        }, error -> {
            if (scene == RESUMING && sceneEpoch == epoch) {
                scene = SUSPENDED;
                log("resume kept hidden; foreground task handoff failed id=" + taskId + ": " + error);
            }
        });
    }

    private boolean hasBoundTasks() {
        for (Slot slot : slots) if (slot != null && slot.occupied && !slot.parked
                && slot.taskToken != null) return true;
        return false;
    }

    private void showResumingSession(long epoch) {
        if (scene != RESUMING || sceneEpoch != epoch) return;
        if (retainedForLock) { keyguardResumeIndex = 1; return; }
        if (!MiStepEntryGuard.canOpen(ctx)) { scene = SUSPENDED; return; }
        refreshDisplayGeometry();
        consumePendingMainSide();
        suppressAllStill("workspace-reentry-show");
        setWorkspaceAlpha(0f);
        root.setAlpha(1f);
        root.setVisibility(View.VISIBLE);
        if (sideInputViewport != null) sideInputViewport.setVisibility(View.VISIBLE);
        setMirrorLayerVisible(true);
        main.postDelayed(this::collapseStatusBarPanels, 220L);
        beginWorkspaceEntry(() -> {
            if (scene != RESUMING || sceneEpoch != epoch) return;
            if (retainedOnExit) completeWorkspaceResume(epoch, true);
            else resumeNext(1, epoch);
        });
    }

    private void confirmRetainedResume(long epoch, int attempt, boolean visibilityRestored, Runnable reveal) {
        if (scene != RESUMING || sceneEpoch != epoch || !retainedOnExit) return;
        if (retainedForLock) { keyguardResumeIndex = 1; return; }
        if (suspendRequested || !screenOn) {
            scene = ACTIVE;
            suspendSession("navigation-during-retained-resume");
            return;
        }
        if (!executeOnShell(() -> {
            try {
                Object shell = XposedHelpers.getObjectField(transitions, "mTransitions");
                Runnable check = () -> {
                    if (scene != RESUMING || sceneEpoch != epoch || !retainedOnExit
                            || !screenOn || suspendRequested || retainedForLock) return;
                    String detail = null;
                    java.util.ArrayList<Object> hiddenRows = new java.util.ArrayList<>();
                    try {
                        java.util.List<?> roots = rootInfos();
                        for (Slot slot : slots) {
                            if (slot == null || !slot.occupied || slot.parked) continue;
                            LiveTask live = new LiveTask(slot);
                            Object core = null;
                            for (Object info : roots) {
                                if (live.matches(info)) { core = info; break; }
                            }
                            if (!isActive(slot) || !controllerOwns(slot, slot.taskId, slot.taskToken)
                                    || !ordinaryRoot(core, 6)) {
                                detail = "task/controller mismatch slot=" + slot.index;
                                hiddenRows.clear();
                                break;
                            }
                            if (slot.still) continue; // deliberately hidden, never repair
                            if (!presentsSlot(slot) || !cellPresentationVisible(slot)
                                    || slot.view == null || slot.view.getVisibility() != View.VISIBLE) continue;
                            Object leash = getSurfaceField(slot.controller, "mTaskLeash");
                            if (leash == null || getSurfaceField(slot.controller, "mSurfaceControl") == null
                                    || !mayWriteSideSurface(slot)) {
                                detail = "task surface unavailable slot=" + slot.index;
                                hiddenRows.clear();
                                break;
                            }
                            if (!XposedHelpers.getBooleanField(core, "isVisible")) {
                                detail = "task hidden slot=" + slot.index;
                                hiddenRows.add(slot.taskToken);
                            }
                        }
                        boolean restore = !visibilityRestored && !hiddenRows.isEmpty()
                                && scene == RESUMING && sceneEpoch == epoch && retainedOnExit
                                && screenOn && !suspendRequested && !retainedForLock;
                        if (restore) {
                            // Wake the visible roots together before waiting for native TaskView transitions.
                            Object wct = Class.forName("android.window.WindowContainerTransaction")
                                    .getDeclaredConstructor().newInstance();
                            for (Object token : hiddenRows) {
                                XposedHelpers.callMethod(wct, "setHidden", token, false);
                                XposedHelpers.callMethod(wct, "setAlwaysOnTop", token, true);
                                XposedHelpers.callMethod(wct, "reorder", token, true);
                            }
                            restore = applyWct("resume-retained-side-rows", wct);
                        }
                        final boolean restored = visibilityRestored || restore;
                        final String result = detail;
                        main.post(() -> finishRetainedResumeCheck(epoch, attempt, restored, result, reveal));
                    } catch (Throwable error) {
                        main.post(() -> finishRetainedResumeCheck(
                                epoch, attempt, visibilityRestored, error.toString(), reveal));
                    }
                };
                if (attempt == 0) check.run();
                else ShellCompat.call(shell, "runOnIdle", check);
            } catch (Throwable error) {
                main.post(() -> finishRetainedResumeCheck(
                        epoch, attempt, visibilityRestored, error.toString(), reveal));
            }
        })) finishRetainedResumeCheck(epoch, attempt, visibilityRestored, "no Shell queue", reveal);
    }

    private void finishRetainedResumeCheck(long epoch, int attempt, boolean visibilityRestored,
            String detail, Runnable reveal) {
        if (scene != RESUMING || sceneEpoch != epoch || !retainedOnExit) return;
        if (retainedForLock) { keyguardResumeIndex = 1; return; }
        if (suspendRequested || !screenOn) {
            scene = ACTIVE;
            suspendSession("navigation-during-retained-resume");
            return;
        }
        if (detail == null && attempt > 0) {
            setWorkspaceAlpha(0f);
            log("retained resume surfaces ready before workspace entry");
            reveal.run();
        } else if (attempt < 6) {
            main.postDelayed(() -> confirmRetainedResume(epoch, attempt + 1, visibilityRestored, reveal), 48L);
        } else {
            log("retained resume fell back to native task handback: " + detail);
            retainedOnExit = false;
            scene = ACTIVE;
            suspendSession("retained-resume-fallback");
        }
    }

    private void completeWorkspaceResume(long epoch, boolean retained) {
        if (scene != RESUMING || sceneEpoch != epoch) return;
        scene = ACTIVE;
        retainedOnExit = false;
        configureTabletTools();
        publishDesktopSideTasks();
        requestCompaction();
        topBar.applyOptions(workspaceOptions);
        refreshQuickApps();
        reassertSideTaskViews(retained ? "resume retained bindings" : "resume complete");
        sweepStillOrphans();
        // v1.0.50: re-ban first, reconcile second; still state must
        // read identically before and after exit/re-entry.
        for (Slot slot : slots) if (slot != null && slot.still)
            suppressStill(slot, "workspace-reentry-pre");
        reconcileStillMuted("workspace-reentry");
        scheduleAllStillSuppress("workspace-reentry");
        log((retained ? "host resumed with retained task bindings: "
                : "host resumed from retained task identities: ") + describeTasks());
        finishPendingSuspend();
    }

    private void resumeNext(int index, long epoch) {
        if (scene != RESUMING || epoch != sceneEpoch) return;
        if (retainedForLock) { keyguardResumeIndex = index; return; }
        if (suspendRequested || !screenOn) {
            scene = ACTIVE;
            suspendSession("navigation-during-resume");
            return;
        }
        if (index >= slots.length) {
            completeWorkspaceResume(epoch, false);
            return;
        }
        Slot slot = slots[index];
        if (!slot.occupied || !slot.parked) { resumeNext(index + 1, epoch); return; }
        if (slot.still) markStillTransferring(slot);
        LiveTask saved = new LiveTask(slot);
        adoptExisting(slot, saved, () -> resumeNext(index + 1, epoch), error -> {
            // External task removal is a real empty cell; a failed admission never launches it.
            updateHint(slot);
            log("resume task unavailable; keep existing system task, no relaunch: " + error);
            resumeNext(index + 1, epoch);
        });
    }

    private void finishPendingSuspend() {
        if (suspendRequested && scene == ACTIVE && promotion == null && !transferBusy) {
            String reason = pendingSuspendReason;
            pendingSuspendReason = null;
            suspendRequested = false;
            suspendSession(reason == null ? "deferred" : reason);
        }
    }

    /** Process-wide hooks, restricted to these exact three view/controller identities. */
    private static final ThreadLocal<java.util.List<MiStepSideClose>> nativeCloses = new ThreadLocal<>();
    private static final ThreadLocal<Object> closeStartTransaction = new ThreadLocal<>();
    private static final ThreadLocal<java.util.List<?>> externalChanges = new ThreadLocal<>();
    private static final ThreadLocal<Object> closeFinishTransaction = new ThreadLocal<>();
    private static void installLogicalBoundsHooks(ClassLoader cl) {
        if (boundsHooksReady) return;
        java.util.List<XC_MethodHook.Unhook> installed = new java.util.ArrayList<>();
        try {
            Class<?> view = XposedHelpers.findClass("com.android.wm.shell.taskview.TaskView", cl);
            Class<?> trans = XposedHelpers.findClass("com.android.wm.shell.taskview.TaskViewTransitions", cl);
            Class<?> control = XposedHelpers.findClass("com.android.wm.shell.taskview.TaskViewTaskController", cl);
            Class<?> listener = XposedHelpers.findClass("com.android.wm.shell.taskview.TaskView$Listener", cl);
            installed.addAll(MiStepKeyguardTransition.install(trans, owner -> {
                MiStepHost h = sInstance;
                return h != null && h.transitions == owner && h.retainedForLock && h.keyguardLocked
                        && (h.scene == ACTIVE || h.scene == RESUMING);
            }));
            final boolean bridgeTaskInfo = !ShellCompat.hasMethod(listener, "onTaskInfoChanged", 1);
            if (bridgeTaskInfo) {
                java.util.Set<XC_MethodHook.Unhook> callbacks = XposedBridge.hookAllMethods(control,
                        "onTaskInfoChanged", new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        MiStepHost h = sInstance;
                        if (p.hasThrowable() || p.args.length != 1 || h == null) return;
                        Slot slot = h.slotForObject(p.thisObject);
                        if (slot == null) return;
                        final Object info = p.args[0];
                        h.postForSlot(slot, owner -> h.onTaskInfo(owner.index, info));
                    }
                });
                if (callbacks.isEmpty()) throw new IllegalStateException("no legacy task-info callback");
                installed.addAll(callbacks);
            }
            installed.addAll(XposedBridge.hookAllMethods(trans, "startAnimation", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                    MiStepHost h = sInstance;
                    if ((p.args.length != 5 && p.args.length != 6) || h == null || h.transitions != p.thisObject) return;
                    if (!ShellCompat.hasMethod(trans, "isValidTaskView", 2)
                            && XposedHelpers.callMethod(p.thisObject, "findPending", p.args[0]) == null) {
                        externalChanges.set((java.util.List<?>) XposedHelpers.callMethod(p.args[1], "getChanges"));
                        p.setObjectExtra("mistep.external", true);
                    }
                    int callbackIndex = p.args.length - 1;
                    java.util.List<MiStepSideClose> closes = h.closingTasks(p.args[1]);
                    if (closes.isEmpty()) return;
                    p.setObjectExtra("mistep.closes", closes);
                    nativeCloses.set(closes);
                    closeStartTransaction.set(p.args[callbackIndex - 2]);
                    closeFinishTransaction.set(p.args[callbackIndex - 1]);
                    Object original = p.args[callbackIndex];
                    Class<?> callback = Class.forName("com.android.wm.shell.transition.Transitions$TransitionFinishCallback", false, cl);
                    java.util.concurrent.atomic.AtomicBoolean finished = new java.util.concurrent.atomic.AtomicBoolean();
                    p.args[callbackIndex] = java.lang.reflect.Proxy.newProxyInstance(cl, new Class<?>[]{callback}, (proxy, method, args) -> {
                        if (!"onTransitionFinished".equals(method.getName())) return method.invoke(original, args);
                        if (!finished.compareAndSet(false, true)) return null;
                        java.util.concurrent.atomic.AtomicInteger remaining = new java.util.concurrent.atomic.AtomicInteger(closes.size());
                        Runnable finish = () -> {
                            if (remaining.decrementAndGet() == 0)
                                XposedHelpers.callMethod(original, "onTransitionFinished", args[0]);
                        };
                        for (MiStepSideClose close : closes) close.animate(finish);
                        return null;
                    });
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    @SuppressWarnings("unchecked") java.util.List<MiStepSideClose> closes =
                            (java.util.List<MiStepSideClose>) p.getObjectExtra("mistep.closes");
                    if (p.getObjectExtra("mistep.external") != null) externalChanges.remove();
                    if (closes == null) return;
                    nativeCloses.remove();
                    closeStartTransaction.remove();
                    closeFinishTransaction.remove();
                    if (p.hasThrowable() || !Boolean.TRUE.equals(p.getResult()))
                        for (MiStepSideClose close : closes) close.abandon();
                }
            }));
            installed.addAll(XposedBridge.hookAllMethods(control, "prepareCloseAnimation", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    java.util.List<MiStepSideClose> closes = nativeCloses.get();
                    if (closes == null || p.hasThrowable() || p.args.length != 2) return;
                    for (MiStepSideClose close : closes)
                        if (close.controller == p.thisObject && close.surface == p.args[1]) {
                            try { close.prepare(p.args[0], closeFinishTransaction.get()); }
                            catch (Throwable error) { log("side close prepare: " + error); }
                        }
                }
            }));
            if (!ShellCompat.hasMethod(control, "prepareCloseAnimation", 2)) {
                installed.addAll(XposedBridge.hookAllMethods(control, "resetTaskInfo", new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        java.util.List<MiStepSideClose> closes = nativeCloses.get();
                        if (closes == null || p.hasThrowable()) return;
                        for (MiStepSideClose close : closes) if (close.controller == p.thisObject) {
                            try { close.prepare(closeStartTransaction.get(), closeFinishTransaction.get()); }
                            catch (Throwable error) { log("side close OS3 prepare: " + error); }
                        }
                    }
                }));
            }
            installed.add(XposedHelpers.findAndHookMethod(view, "onComputeInternalInsets",
                    XposedHelpers.findClass("android.view.ViewTreeObserver$InternalInsetsInfo", cl),
                    new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    MiStepHost h = sInstance;
                    // TaskView normally punches its app hole out of the Host. Mi Step
                    // owns the entire side strip for tap-to-promote. A moved/retired
                    // TaskView must not subtract another cell after our Host listener.
                    if (h != null && h.ownsViewOrController(p.thisObject)) p.setResult(null);
                }
            }));
            installed.add(XposedHelpers.findAndHookMethod(view, "getCurrentBoundsOnScreen", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    MiStepHost h = sInstance;
                    if (h != null && h.ownsViewOrController(p.thisObject)) p.setResult(h.logicalBounds(h.slotForObject(p.thisObject)));
                }
            }));
            // The new container must already clip a returning task when Shell receives it.
            installed.addAll(XposedBridge.hookAllMethods(control, "surfaceCreated", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    MiStepHost h = sInstance;
                    if (h == null || p.args.length != 1) return;
                    if (h.sideViewport == null && (h.scene != RESUMING || !h.retainedOnExit)) return;
                    Slot slot = h.slotForObject(p.thisObject);
                    if (slot == null) return;
                    if (h.retainedResumeStaging() && slot.occupied)
                        h.hideReturningTaskSurface(p.args[0]);
                    if (slot.sideRow >= 0) h.attachSideViewport(slot, p.args[0]);
                }
            }));
            XC_MethodHook rectGuard = new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    MiStepHost h = sInstance;
                    if (h != null && h.transitions == p.thisObject && h.ownsViewOrController(p.args[0]))
                        p.args[1] = h.logicalBounds(h.slotForObject(p.args[0]));
                }
            };
            boolean directBounds = ShellCompat.hasMethod(trans, "setTaskBounds", control, Rect.class);
            if (directBounds) {
                installed.add(XposedHelpers.findAndHookMethod(trans, "setTaskBounds", control, Rect.class, rectGuard));
            } else if (ShellCompat.hasMethod(control, "setWindowBounds", Rect.class)) {
                // AOSP14/OS2 routes TaskView bounds through the controller itself.
                installed.add(XposedHelpers.findAndHookMethod(control, "setWindowBounds", Rect.class,
                        new XC_MethodHook() {
                            @Override protected void beforeHookedMethod(MethodHookParam p) {
                                MiStepHost h = sInstance;
                                if (h != null && p.args.length == 1 && p.args[0] instanceof Rect
                                        && h.ownsViewOrController(p.thisObject))
                                    p.args[0] = h.logicalBounds(h.slotForObject(p.thisObject));
                            }
                        }));
            } else throw new IllegalStateException("no native TaskView bounds owner");
            if (directBounds && ShellCompat.hasMethod(trans, "lambda$setTaskBounds$6", 2)) {
                installed.add(XposedHelpers.findAndHookMethod(trans, "lambda$setTaskBounds$6", control, Rect.class, rectGuard));
            } else if (directBounds) {
                Class<?> consumer = XposedHelpers.findClass("com.android.wm.shell.taskview.TaskViewTransitions$$ExternalSyntheticLambda0", cl);
                installed.add(XposedHelpers.findAndHookMethod(consumer, "run", new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        MiStepHost h = sInstance;
                        if (h == null || XposedHelpers.getIntField(p.thisObject, "$r8$classId") != 0
                                || XposedHelpers.getObjectField(p.thisObject, "f$0") != h.transitions) return;
                        Object controller = XposedHelpers.getObjectField(p.thisObject, "f$1");
                        if (h.ownsViewOrController(controller))
                            XposedHelpers.setObjectField(p.thisObject, "f$2", h.logicalBounds(h.slotForObject(controller)));
                    }
                }));
            }
            java.util.Set<XC_MethodHook.Unhook> external = XposedBridge.hookAllMethods(trans,
                    "isValidTaskView", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    MiStepHost h = sInstance;
                    if (h != null && h.transitions == p.thisObject && p.args.length == 2
                            && p.args[1] == null && h.leaveExternalChangeToNative(p.args[0]))
                        p.setResult(false);
                }
            });
            if (external.isEmpty()) {
                external = XposedBridge.hookAllMethods(trans, "findTaskView", new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        MiStepHost h = sInstance;
                        java.util.List<?> changes = externalChanges.get();
                        if (changes == null || h == null || h.transitions != p.thisObject
                                || p.args.length != 1 || !h.ownsViewOrController(p.getResult())) return;
                        for (Object change : changes)
                            if (XposedHelpers.callMethod(change, "getTaskInfo") == p.args[0]
                                    && h.leaveExternalChangeToNative(change)) { p.setResult(null); return; }
                    }
                });
                if (external.isEmpty()) throw new IllegalStateException("no native task lookup guard");
            }
            installed.addAll(external);
            java.util.Set<XC_MethodHook.Unhook> unfold = XposedBridge.hookAllMethods(trans, "updateBoundsForUnfold", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    MiStepHost h = sInstance;
                    if (h == null || h.transitions != p.thisObject || p.args.length < 2
                            || !(p.args[0] instanceof Rect)) return;
                    for (Object arg : p.args) {
                        if (arg == null || !arg.getClass().getName().contains("RunningTaskInfo")) continue;
                        Object controller = XposedHelpers.callMethod(p.thisObject, "findTaskView", arg);
                        if (h.ownsViewOrController(controller)) {
                            for (Slot slot : h.slots) {
                                if (slot.controller == controller && !slot.parked
                                        && h.controllerOwns(slot, XposedHelpers.getIntField(arg, "taskId"),
                                        XposedHelpers.getObjectField(arg, "token"))) p.args[0] = h.logicalBounds(slot);
                            }
                        }
                    }
                }
            });
            installed.addAll(unfold);
            java.util.Set<XC_MethodHook.Unhook> opening = XposedBridge.hookAllMethods(trans, "prepareOpenAnimation", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    MiStepHost h = sInstance;
                    if (h != null && h.transitions == p.thisObject && p.args.length == 7
                            && h.ownsViewOrController(p.args[0])) {
                        Object info = p.args[4];
                        Object token = XposedHelpers.getObjectField(info, "token");
                        Object wct = p.args[6];
                        XposedHelpers.callMethod(wct, "setForceTranslucent", token, true);
                        XposedHelpers.callMethod(wct, "setAlwaysOnTop", token, true);
                        XposedHelpers.callMethod(wct, "setFocusable", token, true);
                        Slot slot = h.slotForObject(p.args[0]);
                        XposedHelpers.callMethod(wct, "setBounds", token, h.logicalBounds(slot));
                        h.applyTopConfiguration(wct, token, slot);
                    }
                }
            });
            installed.addAll(opening);
            legacyTaskInfoCallbacks = bridgeTaskInfo;
            boundsHooksReady = true;
            log("logical bounds guards installed: getter/queue/consumer/unfold");
        } catch (Throwable error) {
            for (XC_MethodHook.Unhook hook : installed) hook.unhook();
            log("logical bounds guards unavailable; no task admission: " + error);
        }
    }

    private Rect logicalBounds() { return new Rect(0, 0, screenW, screenH); }
    private Rect logicalBounds(Slot slot) {
        if(slot==null || slot.index!=SLOT_TOP)return logicalBounds();
        TopTaskGeometry upper=topGeometry();
        return new Rect(0,0,upper.logicalWidth,upper.logicalHeight);
    }
    private Slot slotForObject(Object object) {
        for(Slot slot:slots) if(slot.view==object || slot.controller==object)return slot;
        return null;
    }
    private TopTaskGeometry topGeometry() {
        if (layout.tabletLandscape) return new TopTaskGeometry(layout.interactiveBounds(),
                ctx.getResources().getDisplayMetrics().density);
        return new TopTaskGeometry(screenW,screenH,layout.topStrip,DeviceProfile.statusBarHeightPx(ctx),
                ctx.getResources().getDisplayMetrics().density);
    }
    /**
     * Keep app metrics in the same logical viewport as the hosted
     * surface and input. v1.0.44 foldable: re-assert for every slot,
     * not only the top task. After folding, a retained main task
     * (launcher) otherwise keeps the inner display's
     * screenSizeDp/smallestScreenWidthDp, lays out for the wide
     * inner screen and is cut by the side column on the outer one.
     */
    private void applyTopConfiguration(Object wct, Object token, Slot slot) {
        if (slot == null) return;
        Rect bounds = logicalBounds(slot);
        int dpi = slot.index == SLOT_TOP ? topGeometry().densityDpi : screenDensityDpi;
        XposedHelpers.callMethod(wct, "setAppBounds", token, bounds);
        // Inherit native density so retained app Views never mix cached px at two DPIs.
        XposedHelpers.callMethod(wct, "setDensityDpi", token, 0);
        int[] dp = FoldableGeometryPolicy.configDp(bounds.width(), bounds.height(), dpi);
        XposedHelpers.callMethod(wct, "setScreenSizeDp", token, dp[0], dp[1]);
        XposedHelpers.callMethod(wct, "setSmallestScreenWidthDp", token, dp[2]);
    }
    private int[] slotBounds(Slot slot) {
        return slot.index==SLOT_TOP ? topGeometry().bounds() : slot.index>=CELL_SLOT_COUNT
                ? new int[]{0,0,1,1} : layout.cellBounds(slot.index-1);
    }

    private java.util.Set<Integer> supportedTaskUsers() {
        long now = SystemClock.uptimeMillis();
        java.util.Set<Integer> cached = taskUserIds;
        if (cached != null && now - taskUserIdsReadAt < 5000L) return cached;
        synchronized (taskUsersLock) {
            cached = taskUserIds;
            now = SystemClock.uptimeMillis();
            if (cached != null && now - taskUserIdsReadAt < 5000L) return cached;
            java.util.Set<Integer> ids = new java.util.HashSet<>();
            int currentUser = currentUserId();
            ids.add(currentUser);
            try {
                UserManager users = ctx.getSystemService(UserManager.class);
                if (users != null) {
                    java.util.List<UserHandle> profiles = users.getUserProfiles();
                    if (profiles != null) {
                        for (UserHandle profile : profiles) {
                            if (profile != null) {
                                ids.add((Integer) XposedHelpers.callMethod(profile, "getIdentifier"));
                            }
                        }
                    }
                }
                taskUserIdsReadError = null;
            } catch (Throwable error) {
                String message = String.valueOf(error);
                if (!message.equals(taskUserIdsReadError)) {
                    log("associated task profiles unavailable; owner only: " + message);
                    taskUserIdsReadError = message;
                }
            }
            taskUserIds = java.util.Collections.unmodifiableSet(ids);
            taskUserIdsReadAt = now;
            log("task profile scope current=" + currentUser + " associated=" + ids);
            return taskUserIds;
        }
    }

    private boolean supportsTaskUser(int userId) {
        java.util.Set<Integer> ids = supportedTaskUsers();
        return TaskUserPolicy.allows(userId, currentUserId(), ids);
    }

    private int currentUserId() {
        try {
            return (Integer) XposedHelpers.callStaticMethod(
                    Class.forName("android.app.ActivityManager"), "getCurrentUser");
        } catch (Throwable ignored) {
            return (Integer) XposedHelpers.callStaticMethod(UserHandle.class, "getUserId",
                    android.os.Process.myUid());
        }
    }

    private boolean ownsViewOrController(Object object) {
        if (object == null) return false;
        for (Slot slot : slots)
            if (slot.index > 0 && !slot.parked && (slot.view == object || slot.controller == object)) return true;
        return false;
    }

    /** External mode1 CHANGE belongs to Launcher, not TaskView's immediate side reparent. */
    private boolean leaveExternalChangeToNative(Object change) {
        if (change == null || (scene != ACTIVE
                && !(retainedOnExit && (scene == SUSPENDING || scene == SUSPENDED)))
                || !screenOn || keyguardLocked || transferBusy) return false;
        try {
            int mode = (Integer) XposedHelpers.callMethod(change, "getMode");
            if (mode != 6 && mode != 3) return false;
            Object info = XposedHelpers.callMethod(change, "getTaskInfo");
            if (!ordinaryRoot(info, 1)) return false;
            int taskId = XposedHelpers.getIntField(info, "taskId");
            Object token = XposedHelpers.getObjectField(info, "token");
            for (Slot slot : slots) {
                if (slot.index <= 0 || !isActive(slot) || !slot.occupied || slot.parked
                        || slot.frozen || slot.launching || slot.modeAdmissionPending
                        || slot.taskId != taskId || token == null || !token.equals(slot.taskToken)
                        || !controllerOwns(slot, taskId, token)) continue;
                Promotion current = promotion;
                if (current != null && (!current.externalLaunch || current.slot != slot
                        || current.sceneEpoch != sceneEpoch || current.bindingEpoch != slot.taskEpoch))
                    return false;
                Object queue = XposedHelpers.getObjectField(transitions, "mPending");
                if (!(queue instanceof Iterable<?>)) return false;
                for (Object pending : (Iterable<?>) queue)
                    if (XposedHelpers.getObjectField(pending, "mTaskView") == slot.controller) return false;
                Object organizer = XposedHelpers.getObjectField(slot.controller, "mTaskOrganizer");
                synchronized (XposedHelpers.getObjectField(organizer, "mLock")) {
                    Object appeared = ((android.util.SparseArray<?>) XposedHelpers.getObjectField(
                            organizer, "mTasks")).get(taskId);
                    Object canonical = appeared == null ? null : XposedHelpers.callMethod(appeared, "getTaskInfo");
                    if (!ordinaryRoot(canonical, 1) || !token.equals(XposedHelpers.getObjectField(canonical, "token"))
                            || XposedHelpers.getIntField(canonical, "taskId") != taskId
                            || XposedHelpers.getIntField(canonical, "userId") != XposedHelpers.getIntField(info, "userId"))
                        return false;
                }
                log("external fullscreen change kept native task=" + taskId + " slot=" + slot.index);
                return true;
            }
        } catch (Throwable unavailable) { log("external native change guard unavailable: " + unavailable); }
        return false;
    }

    private java.util.List<?> rootInfos() throws Exception {
        Object service = XposedHelpers.callStaticMethod(Class.forName("android.app.ActivityTaskManager"), "getService");
        return (java.util.List<?>) XposedHelpers.callMethod(service, "getAllRootTaskInfos");
    }

    private Object rootInfo(LiveTask task) throws Exception {
        for (Object info : rootInfos()) if (task.matches(info)) return info;
        return null;
    }

    private boolean ordinaryRoot(Object info, int mode) {
        if (info == null || XposedHelpers.getIntField(info, "displayId") != 0
                || !supportsTaskUser(XposedHelpers.getIntField(info, "userId"))
                || Boolean.TRUE.equals(XposedHelpers.callMethod(info, "hasParentTask"))
                || !Integer.valueOf(mode).equals(XposedHelpers.callMethod(info, "getWindowingMode"))
                || !Integer.valueOf(1).equals(XposedHelpers.callMethod(info, "getActivityType"))) return false;
        ComponentName base = (ComponentName) XposedHelpers.getObjectField(info, "baseActivity");
        return base != null && !"com.miui.home".equals(base.getPackageName());
    }

    /** Some associated-profile roots are focused while the ROM reports isVisible=false. */
    private boolean mainTaskVisible(Object info) {
        return info != null && TaskUserPolicy.mayBeMainTask(
                XposedHelpers.getIntField(info, "userId"), currentUserId(), supportedTaskUsers(),
                XposedHelpers.getBooleanField(info, "isVisible"),
                XposedHelpers.getBooleanField(info, "isFocused"), false);
    }

    private boolean isSideToken(Object token) {
        for (Slot slot : slots) if (!slot.parked && token != null && token.equals(slot.taskToken)) return true;
        return false;
    }

    /** 诊断：打印当前所有 root task 的判定字段（findMainTask 漏判用）。 */
    private void dumpRoots(String reason) {
        try {
            java.util.List<?> roots = rootInfos();
            LiveTask main = null;
            try { main = findMainTask(); } catch (Throwable error) {
                log("roots[" + reason + "] findMainTask threw: " + error);
            }
            log("roots[" + reason + "] count=" + roots.size()
                    + " main=" + (main == null ? -1 : main.id));
            for (Object info : roots) {
                int taskId = XposedHelpers.getIntField(info, "taskId");
                int userId = XposedHelpers.getIntField(info, "userId");
                int type = (Integer) XposedHelpers.callMethod(info, "getActivityType");
                boolean visible = XposedHelpers.getBooleanField(info, "isVisible");
                boolean focused = XposedHelpers.getBooleanField(info, "isFocused");
                boolean hasParent = Boolean.TRUE.equals(
                        XposedHelpers.callMethod(info, "hasParentTask"));
                int mode = -1;
                try {
                    Object config = XposedHelpers.getObjectField(info, "configuration");
                    Object wc = XposedHelpers.getObjectField(config, "windowConfiguration");
                    mode = (Integer) XposedHelpers.callMethod(wc, "getWindowingMode");
                } catch (Throwable ignored) {}
                Object token = XposedHelpers.getObjectField(info, "token");
                boolean side = isSideToken(token);
                boolean ordinary = ordinaryRoot(info, 1);
                ComponentName base = (ComponentName) XposedHelpers.getObjectField(
                        info, "baseActivity");
                log("roots[" + reason + "] task=" + taskId + " type=" + type
                        + " user=" + userId
                        + " vis=" + visible + " focused=" + focused + " mode=" + mode
                        + " parent=" + hasParent + " side=" + side
                        + " ordinary=" + ordinary
                        + " base=" + (base == null ? "?" : base.getPackageName()));
            }
        } catch (Throwable error) {
            log("roots dump[" + reason + "] failed: " + error);
        }
    }

    /** 调试广播入口：打印 root 诊断。 */
    public static void debugRoots() {
        MiStepHost host = sInstance;
        if (host == null) {
            log("debugRoots: host not started");
            return;
        }
        if (!host.executeOnShell(() -> host.dumpRoots("debug"))) {
            log("debugRoots skipped: no shell queue");
        }
    }

    private LiveTask findMainTask() throws Exception {
        // A closing fullscreen app may remain visible while Home has already taken
        // focus. Visibility alone cannot make that departing app a swap participant.
        // If both claim focus the scene is still changing: retain both task bindings.
        LiveTask candidate = null;
        LiveTask focusedCandidate = null;
        boolean focusedHome = false;
        int visibleCandidates = 0;
        java.util.List<?> roots = rootInfos();
        for (Object info : roots) {
            if (isHomeRoot(info) && XposedHelpers.getBooleanField(info, "isVisible")
                    && XposedHelpers.getBooleanField(info, "isFocused")) focusedHome = true;
            if (!ordinaryRoot(info, 1)) continue;
            int userId = XposedHelpers.getIntField(info, "userId");
            boolean visible = XposedHelpers.getBooleanField(info, "isVisible");
            boolean focused = XposedHelpers.getBooleanField(info, "isFocused");
            boolean sideTask = isSideToken(XposedHelpers.getObjectField(info, "token"));
            if (!TaskUserPolicy.mayBeMainTask(userId, currentUserId(),
                    supportedTaskUsers(), visible, focused, sideTask)) continue;
            if (visible) visibleCandidates++;
            LiveTask task = new LiveTask(info);
            if (focused) {
                if (focusedCandidate != null)
                    throw new IllegalStateException("ambiguous focused main roots");
                focusedCandidate = task;
            }
            candidate = task;
            updateTaskWindowState(0, info, task.id, true);
        }
        if (focusedHome && focusedCandidate != null)
            throw new IllegalStateException("Home/app focus is changing; retain task bindings");
        if (focusedHome) return null;
        if (focusedCandidate != null) return focusedCandidate;
        if (visibleCandidates > 1) throw new IllegalStateException("ambiguous visible main roots");
        return candidate; // Home（type=2）不会被当主任务。
    }

    private LiveTask findPackageTask(String pkg) throws Exception {
        Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
        return findPackageTask(pkg, launch == null ? null : launch.getComponent());
    }

    private LiveTask findPackageTask(String pkg, ComponentName entry) throws Exception {
        if (entry == null) throw new IllegalStateException("task launcher entry unavailable");
        LiveTask candidate = null;
        for (Object info : rootInfos()) {
            if (!TaskUserPolicy.isCurrentUser(
                    XposedHelpers.getIntField(info, "userId"), currentUserId())) continue;
            ComponentName base = (ComponentName) XposedHelpers.getObjectField(info, "baseActivity");
            if (base == null || !pkg.equals(base.getPackageName())) continue;
            if (!TaskLaunchIdentity.matches(ctx.getPackageManager(), entry, info)) continue;
            if (!ordinaryRoot(info, 1) || isSideToken(XposedHelpers.getObjectField(info, "token")))
                throw new IllegalStateException("existing package task has unsupported owner/mode");
            if (candidate != null) throw new IllegalStateException("multiple package tasks; no implicit relaunch");
            candidate = new LiveTask(info);
        }
        return candidate;
    }

    private LiveTask existingHomeTask() throws Exception {
        LiveTask home = null;
        for (Object info : rootInfos()) {
            if (!isHomeRoot(info)) continue;
            if (home != null) throw new IllegalStateException("ambiguous existing Home roots");
            home = new LiveTask(info);
        }
        if (home == null) throw new IllegalStateException("existing Home root unavailable");
        return home;
    }

    private boolean isHomeRoot(Object info) {
        return info != null && Integer.valueOf(2).equals(
                    XposedHelpers.callMethod(info, "getActivityType"))
                && XposedHelpers.getIntField(info, "displayId") == 0
                && XposedHelpers.getIntField(info, "userId") == currentUserId()
                && !Boolean.TRUE.equals(XposedHelpers.callMethod(info, "hasParentTask"));
    }

    /** Reveal only the same Home that this app covered; never send a HOME launch intent. */
    private LiveTask existingHomeForCollection(LiveTask task) throws Exception {
        LiveTask home = existingHomeTask();
        HomeTaskReturn saved = coveredHome;
        if (saved != null && saved.covers(task.id, task.token)
                && !saved.restores(home.id, home.token))
            throw new IllegalStateException("covered Home identity changed; keep app in main");
        return home;
    }

    private Object homeForCollection(LiveTask task) throws Exception {
        return existingHomeForCollection(task).token;
    }

    private void adoptExisting(Slot slot, LiveTask task, Runnable success, Consumer<String> failure) {
        adoptExisting(slot, task, false, success, failure);
    }

    private void adoptExisting(Slot slot, LiveTask task, boolean collectFromMain,
            Runnable success, Consumer<String> failure) {
        if (!isActive(slot) || !boundsHooksReady || transferBusy || slot.frozen || slot.controller == null) {
            failure.accept("adoption busy/unavailable");
            return;
        }
        transferBusy = true;
        slot.promoting = true;
        slot.modeGuardUntil = SystemClock.uptimeMillis() + 2500L;
        slot.modeRepairAttempts = 0;
        slot.parked = false;
        slot.retiredTaskId = -1;
        prepareCellSurface(slot, true);
        final long epoch = sceneEpoch;
        if (!executeOnShell(() -> {
            boolean claimed = false;
            NativeObservation observation = null;
            try {
                Object core = rootInfo(task);
                if (core == null && absentFromShellAndController(slot, task)) {
                    main.post(() -> {
                        transferBusy = false;
                        slot.promoting = false;
                        if (slot.taskId == task.id && task.token.equals(slot.taskToken)) clearSlot(slot);
                        failure.accept("task confirmed gone from Core/Shell/controller");
                    });
                    return;
                }
                if (!ordinaryRoot(core, 1) || (collectFromMain && !XposedHelpers.getBooleanField(core, "isVisible")))
                    throw new IllegalStateException("required fullscreen source no longer available");
                Object controller = slot.controller;
                resetIdleTaskView(slot);
                if (XposedHelpers.getObjectField(controller, "mTaskToken") != null)
                    throw new IllegalStateException("destination controller is occupied");
                if (!Boolean.TRUE.equals(XposedHelpers.getObjectField(controller, "mSurfaceCreated"))
                        || getSurfaceField(controller, "mSurfaceControl") == null)
                    throw new IllegalStateException("destination surface unavailable");
                Object organizer = XposedHelpers.getObjectField(controller, "mTaskOrganizer");
                Object lock = XposedHelpers.getObjectField(organizer, "mLock");
                synchronized (lock) {
                    Object appeared = ((android.util.SparseArray<?>) XposedHelpers.getObjectField(organizer, "mTasks")).get(task.id);
                    if (appeared == null) throw new IllegalStateException("canonical task not in existing organizer");
                    Object info = XposedHelpers.callMethod(appeared, "getTaskInfo");
                    Object canonical = XposedHelpers.callMethod(appeared, "getLeash");
                    Object fallback = ((android.util.SparseArray<?>) XposedHelpers.getObjectField(organizer, "mTaskListeners")).get(-2);
                    Object explicit = ((android.util.SparseArray<?>) XposedHelpers.getObjectField(organizer, "mTaskListeners")).get(task.id);
                    if (!task.matches(info) || !ordinaryRoot(info, 1) || explicit != null
                            || fallback == null || XposedHelpers.callMethod(organizer, "getTaskListener", info, false) != fallback
                            || canonical == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(canonical, "isValid")))
                        throw new IllegalStateException("canonical identity/fullscreen ownership gate rejected");
                    Object wct = Class.forName("android.window.WindowContainerTransaction").getDeclaredConstructor().newInstance();
                    XposedHelpers.callMethod(wct, "setWindowingMode", task.token, 6);
                    XposedHelpers.callMethod(wct, "setBounds", task.token, logicalBounds(slot));
                    applyTopConfiguration(wct, task.token, slot);
                    XposedHelpers.callMethod(wct, "setForceTranslucent", task.token, true);
                    XposedHelpers.callMethod(wct, "setAlwaysOnTop", task.token, true);
                    XposedHelpers.callMethod(wct, "setFocusable", task.token, true);
                    // Re-adopting a still task (parked across exit/lock or
                    // transferred): keep it hidden through adoption so it
                    // never flashes visible or autoplays; the snapshot
                    // cover is its face until the user resumes it.
                    boolean adoptStill = stillByToken.containsKey(task.token);
                    XposedHelpers.callMethod(wct, "setHidden", task.token, adoptStill);
                    if (collectFromMain) XposedHelpers.callMethod(wct, "reorder", homeForCollection(task), true);
                    XposedHelpers.callMethod(wct, "reorder", task.token, true);
                    // Existing listener is retired by the organizer, never globally replaced.
                    claimed = true;
                    ShellCompat.call(organizer, "addListenerForTaskId", controller, task.id);
                    observation = observeNativeCommit(task.token,
                            () -> checkAdoption(slot, task, epoch, 0, success, failure));
                    ShellCompat.call(transitions, "startRootTask", controller, info, canonical, wct);
                    log("adopt existing task=" + task.id + " into slot=" + slot.index + " logical=" + logicalBounds(slot));
                }
            } catch (Throwable error) {
                cancelNativeObservation(observation);
                final boolean changed = claimed;
                main.post(() -> adoptionFailed(slot, task, changed, "adopt: " + error, failure));
            }
        })) adoptionFailed(slot, task, false, "no Shell queue", failure);
    }

    private void checkAdoption(Slot slot, LiveTask task, long epoch, int attempt,
            Runnable success, Consumer<String> failure) {
        if (!isActive(slot) || epoch != sceneEpoch) {
            adoptionFailed(slot, task, true, "scene changed during adoption", failure);
            return;
        }
        if (!executeOnShell(() -> {
            boolean ready = false;
            String detail;
            try {
                Object core = rootInfo(task);
                boolean adoptStill = stillByToken.containsKey(task.token);
                ready = ordinaryRoot(core, 6)
                        && (XposedHelpers.getBooleanField(core, "isVisible") || adoptStill)
                        && controllerOwns(slot, task.id, task.token)
                        && getSurfaceField(slot.controller, "mTaskLeash") != null;
                detail = "core/controller/leash=" + ready;
            } catch (Throwable error) { detail = error.toString(); }
            final boolean confirmed = ready;
            final String result = detail;
            main.post(() -> {
                if (epoch != sceneEpoch) {
                    adoptionFailed(slot, task, true, "stale adoption completion", failure);
                } else if (confirmed) {
                    bindTask(slot, task.id, task.token);
                    slot.pkg = task.pkg;
                    slot.occupied = true;
                    slot.taskVisible = !slot.still;
                    slot.launching = false;
                    slot.windowMode = 6; // Confirmed from Core and this controller above.
                    slot.promoting = false;
                    slot.parked = false;
                    transferBusy = false;
                    if (slot.still) {
                        StillRecord record = stillRecord(slot);
                        if (record != null) {
                            record.hiddenApplied = true;
                            record.transferring = false;
                        }
                        log("still re-adopted hidden slot=" + slot.index
                                + " task=" + task.id + " pkg=" + slot.pkg);
                    }
                    updateHint(slot);
                    updateTouchRegion(slot);
                    reapplyScale(slot);
                    publishDesktopSideTasks();
                    log("adoption confirmed same task=" + task.id + " slot=" + slot.index);
                    if(slot.index==SLOT_TOP)MiStepTopNativeCaption.refresh();
                    success.run();
                    main.postDelayed(() -> {
                        compactCellsAfterCollection();
                        // TaskView insertion can briefly hide sibling surfaces while the
                        // native transition settles. Re-show every already-owned cell
                        // without moving tasks or changing ownership.
                        main.postDelayed(() -> reassertSideTaskViews("adoption-settled"), 420L);
                    }, 120L);
                } else if (attempt < 2) {
                    main.postDelayed(() -> checkAdoption(slot, task, epoch, attempt + 1, success, failure), 500L);
                } else adoptionFailed(slot, task, true, result, failure);
            });
        })) adoptionFailed(slot, task, true, "no Shell queue for confirmation", failure);
    }

    /** A failed claim is handed back to the same native owner, never removed/restarted. */
    private void adoptionFailed(Slot slot, LiveTask task, boolean claimed, String error, Consumer<String> failure) {
        transferBusy = false;
        slot.launching = false;
        if (!claimed) {
            slot.promoting = slot.frozen;
            if (slot.occupied && slot.taskId == task.id && task.token.equals(slot.taskToken))
                slot.parked = true;
            updateHint(slot);
            failure.accept(error);
            return;
        }
        bindTask(slot, task.id, task.token);
        slot.pkg = task.pkg;
        slot.occupied = true;
        returnToSystem(slot, false, () -> {
            dropStillRecord(task.token, "adoption-failed");
            clearSlot(slot);
            failure.accept(error + "; handed back alive");
        }, rollback -> {
            // Do not clear a still-owned controller or let a later selection overwrite it.
            slot.frozen = true;
            slot.promoting = true;
            log("adoption rollback incomplete; frozen live task=" + task.id + ": " + rollback);
            failure.accept(error + "; binding frozen");
        });
    }

    private void returnToSystem(Slot slot, boolean front, Runnable success, Consumer<String> failure) {
        returnToSystem(slot,front,false,success,failure);
    }

    private void returnToSystem(Slot slot, boolean front, boolean liveMainReveal,
            Runnable success, Consumer<String> failure) {
        returnToSystem(slot, front, liveMainReveal, false, success, failure);
    }

    private void returnToSystem(Slot slot, boolean front, boolean liveMainReveal,
            boolean nativeAlreadyFullscreen, Runnable successIn, Consumer<String> failureIn) {
        // v1.0.62: this exact task leaves our ownership; its sweep
        // rows come out before the transfer so no delayed sweep can
        // hide the released leash. Failure puts them back.
        final java.util.List<MiStepExitSweep.Row> sweptRows =
                removeExitSweepRows(slot, slot.taskId, slot.taskToken);
        final long sweptEpoch = exitSweepEpoch;
        final java.util.concurrent.atomic.AtomicBoolean terminal =
                new java.util.concurrent.atomic.AtomicBoolean();
        Runnable success = () -> {
            terminal.set(true);
            successIn.run();
        };
        Consumer<String> failure = error -> {
            if (terminal.compareAndSet(false, true))
                restoreExitSweepRows(sweptRows, sweptEpoch, "return-failed");
            failureIn.accept(error);
        };
        Promotion ticket = new Promotion(slot, new Slot[0]);
        ticket.background = !front;
        ticket.revealTransition = liveMainReveal ? topTransition : null;
        ticket.liveMainReveal = ticket.revealTransition!=null;
        if(ticket.liveMainReveal) {
            ticket.revealTransition.setNativeRestore(()->{
                ticket.liveMainReveal=false;
                restoreTopMainOpacity(ticket);
            });
        }
        ticket.sceneEpoch = sceneEpoch;
        ticket.bindingEpoch = slot.taskEpoch;
        slot.promoting = true;
        transferBusy = true;
        recycleBuffered(slot);
        if (!executeOnShell(() -> {
            NativeObservation observation = null;
            try {
                if (!returnTicketCurrent(ticket)) throw new IllegalStateException("stale return ticket");
                LiveTask identity = new LiveTask(ticket.taskId, ticket.token, slot.pkg);
                Object core = rootInfo(identity);
                if (core == null) {
                    if (!absentFromShellAndController(slot, identity))
                        throw new IllegalStateException("task missing from roots but still alive in Shell/controller");
                    main.post(() -> {
                        if (!returnTicketCurrent(ticket)) return;
                        transferBusy = false; clearSlot(slot); success.run();
                    });
                    return;
                }
                Object current = XposedHelpers.getObjectField(slot.controller, "mTaskToken");
                if (nativeAlreadyFullscreen) {
                    if (!ordinaryRoot(core, 1) || (current != null && !ticket.token.equals(current)))
                        throw new IllegalStateException("native fullscreen handback changed identity or mode");
                    observation = observeNativeCommit(ticket.token,
                            () -> finishNativeReturnWhenIdle(ticket, success, failure));
                    return;
                }
                if (current == null && ordinaryRoot(core, 1)) {
                    main.post(() -> checkReturned(slot, ticket, 0, success, failure));
                    return;
                }
                if (!ticket.token.equals(current))
                    throw new IllegalStateException("return controller identity changed");
                if (!ticket.background && retainedOnExit && scene == SUSPENDED && ordinaryRoot(core, 6)) {
                    applyRetainedDesktopReturn(ticket, success, failure);
                    return;
                }
                observation = observeNativeCommit(ticket.token, () -> checkReturned(slot, ticket, 0, success, failure));
                if (!applyWct("return-live-task", fullscreenExitTransaction(ticket)))
                    throw new IllegalStateException("return transaction failed");
            } catch (Throwable error) {
                cancelNativeObservation(observation);
                main.post(() -> {
                    transferBusy = false;
                    slot.promoting = slot.frozen;
                    failure.accept(error.toString());
                });
            }
         })) { transferBusy = false; slot.promoting = slot.frozen; failure.accept("no Shell queue"); }
    }

    private void finishNativeReturnWhenIdle(Promotion ticket, Runnable success, Consumer<String> failure) {
        Slot slot = ticket.slot;
        Consumer<String> failed = error -> {
            transferBusy = false;
            if (returnTicketCurrent(ticket)) slot.promoting = slot.frozen;
            failure.accept(error);
        };
        if (!executeOnShell(() -> {
            try {
                Object shell = XposedHelpers.getObjectField(transitions, "mTransitions");
                ShellCompat.call(shell, "runOnIdle", (Runnable) () -> {
                    try {
                        if (!returnTicketCurrent(ticket))
                            throw new IllegalStateException("stale native return ticket");
                        Object core = rootInfo(new LiveTask(ticket.taskId, ticket.token, slot.pkg));
                        if (core != null) {
                            Object current = XposedHelpers.getObjectField(slot.controller, "mTaskToken");
                            if (!ordinaryRoot(core, 1) || (current != null && !ticket.token.equals(current)))
                                throw new IllegalStateException("native return no longer owns this binding");
                            Object cleanup = Class.forName("android.window.WindowContainerTransaction")
                                    .getDeclaredConstructor().newInstance();
                            appendTaskViewExitOverrides(cleanup, ticket);
                            if (scene == SUSPENDED && retainedOnExit && ticket.token.equals(current)
                                    && !XposedHelpers.getBooleanField(core, "isVisible")) {
                                // The old, hidden TaskView can carry its hidden flag into mode 1.
                                XposedHelpers.callMethod(cleanup, "setHidden", ticket.token, false);
                            }
                            if (!applyWct("clear-native-launch-overrides", cleanup))
                                throw new IllegalStateException("native return override cleanup failed");
                        }
                        main.post(() -> checkReturned(slot, ticket, 0, success, failure));
                    } catch (Throwable error) {
                        main.post(() -> failed.accept(error.toString()));
                    }
                });
            } catch (Throwable error) {
                main.post(() -> failed.accept(error.toString()));
            }
        })) failed.accept("no Shell queue for native fullscreen handback");
    }

    private void applyRetainedDesktopReturn(Promotion ticket, Runnable success,
            Consumer<String> failure) throws Exception {
        ticket.restoreMainOpacityAfterHandoff = true;
        ShellCompat.applySynchronized(transitions, ticket.slot.controller,
                fullscreenExitTransaction(ticket), sync -> {
                    Runnable confirm = () -> checkReturned(ticket.slot, ticket, 0, success, failure);
                    try {
                        XposedHelpers.callMethod(sync, "addTransactionCommittedListener",
                                (Executor) main::post, confirm);
                    } catch (Throwable unavailable) {
                        log("retained desktop draw commit signal unavailable task=" + ticket.taskId);
                        main.post(confirm);
                    }
                });
        log("retained desktop return waiting for window draw task=" + ticket.taskId);
    }

    private void restoreRetainedMainOpacityAfterHandoff(Promotion ticket) {
        restoreMainOpacity(ticket, "restore-retained-main-opacity", true);
    }

    private boolean returnTicketCurrent(Promotion ticket) {
        Slot slot = ticket.slot;
        return isActive(slot) && sceneEpoch == ticket.sceneEpoch && slot.taskEpoch == ticket.bindingEpoch
                && slot.taskId == ticket.taskId && ticket.token.equals(slot.taskToken);
    }

    /** Root enumeration alone does not prove death: child/moved tasks remain in Shell. */
    private boolean absentFromShellAndController(Slot slot, LiveTask task) {
        Object organizer = XposedHelpers.getObjectField(slot.controller, "mTaskOrganizer");
        synchronized (XposedHelpers.getObjectField(organizer, "mLock")) {
            Object appeared = ((android.util.SparseArray<?>) XposedHelpers.getObjectField(organizer, "mTasks")).get(task.id);
            if (appeared != null && task.matches(XposedHelpers.callMethod(appeared, "getTaskInfo"))) return false;
            Object current = XposedHelpers.getObjectField(slot.controller, "mTaskToken");
            Object pending = XposedHelpers.getObjectField(slot.controller, "mPendingInfo");
            return !task.token.equals(current) && (pending == null || !task.matches(pending));
        }
    }

    private void checkReturned(Slot slot, Promotion ticket, int attempt, Runnable success, Consumer<String> failure) {
        if (!returnTicketCurrent(ticket)) {
            transferBusy = false;
            failure.accept("stale return ticket; no new binding touched");
            return;
        }
        if (!executeOnShell(() -> {
            boolean ready = false, gone = false;
            String detail;
            try {
                if (!returnTicketCurrent(ticket)) throw new IllegalStateException("stale return on Shell queue");
                LiveTask identity = new LiveTask(ticket.taskId, ticket.token, slot.pkg);
                Object core = rootInfo(identity);
                if (core == null) {
                    gone = absentFromShellAndController(slot, identity);
                    ready = gone;
                } else if (ordinaryRoot(core, 1)) {
                    handoffPromotedTask(ticket);
                    ready = ticket.handoffComplete
                            && XposedHelpers.getObjectField(slot.controller, "mTaskToken") == null;
                }
                detail = "native handback=" + ready + " gone=" + gone;
            } catch (Throwable error) { detail = error.toString(); }
            final boolean done = ready, removed = gone;
            final String result = detail;
            main.post(() -> {
                if (!returnTicketCurrent(ticket)) {
                    transferBusy = false;
                    failure.accept("stale return completion; no new binding touched");
                    return;
                }
                if (done) {
                    ownedTasks.remove(ticket.token);
                    if (removed) clearSlot(slot);
                    else {
                        slot.promoting = false;
                        slot.frozen = false;
                        slot.parked = true;
                        slot.taskVisible = false;
                        slot.scaleSurface = null;
                        slot.scaleTaskId = Integer.MIN_VALUE;
                        slot.scaleApplied = -1f;
                        updateHint(slot);
                    }
                    transferBusy = false;
                    removeCellBackground(slot);
                    log("returned task id=" + ticket.taskId + " gone=" + removed + " front=" + !ticket.background);
                    success.run();
                } else if (attempt < 2 && !ticket.handoffAttempted) {
                    main.postDelayed(() -> checkReturned(slot, ticket, attempt + 1, success, failure), 500L);
                } else {
                    transferBusy = false;
                    slot.frozen |= ticket.handoffAttempted;
                    slot.promoting = slot.frozen;
                    failure.accept(result);
                }
            });
        })) { transferBusy = false; failure.accept("no Shell queue for handback"); }
    }

    private static final class RenderBinding {
        final Slot slot;
        final int id;
        final Object token, leash, parent;
        final long scene, binding;
        RenderBinding(Slot slot, long scene, Object leash, Object parent) {
            this.slot = slot; id = slot.taskId; token = slot.taskToken;
            this.scene = scene; binding = slot.taskEpoch; this.leash = leash; this.parent = parent;
        }
    }

    private void installRetainedSurfaces(ClassLoader cl) {
        if (!surfaceHooksReady) {
            java.util.List<XC_MethodHook.Unhook> installed = new java.util.ArrayList<>();
            try {
                Class<?> tx = Class.forName("android.view.SurfaceControl$Transaction");
                installed.addAll(XposedBridge.hookAllMethods(tx, "merge", new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        MiStepHost h = sInstance;
                        if (h != null && !p.hasThrowable() && p.args.length == 1) {
                            h.finishTransactions.merge(p.thisObject, p.args[0]);
                            h.workspaceFinishes.merge(p.thisObject, p.args[0]);
                            h.nativeObservations.merge(p.thisObject, p.args[0]);
                            h.keyguardTransactions.merge(p.thisObject, p.args[0]);
                        }
                    }
                }));
                installed.addAll(XposedBridge.hookAllMethods(tx, "apply", new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        MiStepHost h = sInstance;
                        if (h == null) return;
                        h.appendHiddenKeyguardSurfaces(p.thisObject, h.keyguardTransactions.take(p.thisObject));
                        java.util.List<RenderBinding> frames = h.finishTransactions.take(p.thisObject);
                        if (!frames.isEmpty()) h.appendRetainedSurfaces(p.thisObject, frames);
                        h.appendWorkspaceSurfaces(p.thisObject, h.workspaceFinishes.take(p.thisObject));
                        java.util.List<NativeObservation> checks = h.nativeObservations.take(p.thisObject);
                        if (!checks.isEmpty()) {
                            try {
                                Executor uiExecutor = action -> h.main.post(action);
                                XposedHelpers.callMethod(p.thisObject, "addTransactionCommittedListener",
                                        uiExecutor, (Runnable) () -> { for (NativeObservation check : checks) check.run(); });
                            } catch (Throwable unavailable) {
                                log("commit signal unavailable; retain bounded observation watchdog");
                            }
                        }
                    }
                }));
                installed.addAll(XposedBridge.hookAllMethods(tx, "close", new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        MiStepHost h = sInstance;
                        if (h != null) {
                            h.finishTransactions.forget(p.thisObject);
                            h.workspaceFinishes.forget(p.thisObject);
                            h.nativeObservations.forget(p.thisObject);
                            h.keyguardTransactions.forget(p.thisObject);
                        }
                    }
                }));
                if (installed.size() < 3) throw new IllegalStateException("missing finish transaction hooks");
                MiStepKeyguardTransition.installNativeStart(cl, (info, start) -> {
                    MiStepHost h = sInstance;
                    if (h != null && h.retainedForLock && h.keyguardWindowHidden)
                        h.keyguardTransactions.mark(start, java.util.Collections.singletonList(h.sceneEpoch));
                });
                surfaceHooksReady = true;
            } catch (Throwable error) {
                for (XC_MethodHook.Unhook hook : installed) hook.unhook();
                log("retained surface hooks unavailable: " + error);
                return;
            }
        }
        executeOnShell(() -> {
            try {
                Class<?> iface = XposedHelpers.findClass(
                        "com.android.wm.shell.transition.Transitions$TransitionObserver", cl);
                surfaceObserver = Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[]{iface},
                        (self, method, args) -> {
                            try {
                                String name = method.getName();
                                if ("onTransitionReady".equals(name) && args != null && args.length == 4) {
                                    if (retainedForLock && keyguardWindowHidden
                                            && (((Integer) XposedHelpers.callMethod(args[1], "getFlags")) & 0x100) != 0)
                                        keyguardTransactions.mark(args[3], java.util.Collections.singletonList(sceneEpoch));
                                    MiStepSwapTrace trace = swapTrace;
                                    if (trace != null) trace.transition(args[1], args[2], args[3]);
                                    trackRetainedSurfaces(args[1], args[2], args[3]);
                                    scheduleOverlayRefresh();
                                }
                                else if ("onTransitionMerged".equals(name)
                                        || "onTransitionFinished".equals(name)) traceSwapEvent(name);
                                else if ("hashCode".equals(name)) return System.identityHashCode(self);
                                else if ("equals".equals(name)) return self == args[0];
                                else if ("toString".equals(name)) return "MiStepRetainedSurfaceObserver";
                                // Target onTransitionFinished precedes finishT.apply: never restore here.
                            } catch (Throwable error) { log("surface observer stopped: " + error); }
                            return null;
                        });
                Object shellTransitions = XposedHelpers.getObjectField(transitions, "mTransitions");
                XposedHelpers.callMethod(shellTransitions, "registerObserver", surfaceObserver);
                log("retained surface observer registered; restore only in marked final apply");
            } catch (Throwable error) { log("surface observer unavailable: " + error); }
        });
    }

    private void trackRetainedSurfaces(Object info, Object start, Object finish) {
        NativeObservation observation = pendingNativeObservation;
        if (observation != null && !observation.consumed.get()) {
            java.util.List<?> observedChanges = (java.util.List<?>) XposedHelpers.callMethod(info, "getChanges");
            for (Object change : observedChanges) {
                Object task = XposedHelpers.callMethod(change, "getTaskInfo");
                if (task != null && observation.token.equals(XposedHelpers.getObjectField(task, "token"))) {
                    nativeObservations.mark(finish, java.util.Collections.singletonList(observation));
                    break;
                }
            }
        }
        if (!screenOn || (scene != ACTIVE && scene != RESUMING) || root == null) return;
        // A main activity's rotation/cleanup can reparent a previously adopted side
        // task even when that side token is absent from TransitionInfo. Resolve its
        // current canonical binding at the final apply, after native merges.
        workspaceFinishes.mark(finish, java.util.Collections.singletonList(sceneEpoch));
        // A CHANGE transition can lift an already-adopted task out of its TaskView
        // before rotating it. Keep its live hierarchy inside the same viewport
        // from the start transaction as well; final-only repair allows a fly-out.
        if (Integer.valueOf(6).equals(XposedHelpers.callMethod(info, "getType")))
            workspaceFinishes.mark(start, java.util.Collections.singletonList(sceneEpoch));
        boolean relevant = promotion != null || transferBusy;
        for (Slot slot : slots) if (slot.launching) relevant = true;
        java.util.List<?> changes = (java.util.List<?>) XposedHelpers.callMethod(info, "getChanges");
        for (Object change : changes) {
            Object task = XposedHelpers.callMethod(change, "getTaskInfo");
            if (task == null) continue;
            Object token = XposedHelpers.getObjectField(task, "token");
            if (isSideToken(token)) relevant = true;
        }
        if (!relevant) return;
        java.util.List<RenderBinding> frames = new java.util.ArrayList<>();
        for (Slot slot : slots) {
            if (!canRender(slot) || !slot.occupied || slot.promoting || slot.launching || slot.frozen
                    || !mayWriteSideSurface(slot)
                    || !controllerOwns(slot, slot.taskId, slot.taskToken)) continue;
            Object leash = getSurfaceField(slot.controller, "mTaskLeash");
            Object parent = getSurfaceField(slot.controller, "mSurfaceControl");
            if (leash != null && parent != null && leash != parent)
                frames.add(new RenderBinding(slot, sceneEpoch, leash, parent));
        }
        if (!frames.isEmpty() && !finishTransactions.mark(finish, frames))
            log("retained finish transaction cap; do not retry or touch unrelated transactions");
    }

    /**
     * WindowManager reports this overlay visible throughout fixed-rotation launches,
     * but MIUI can leave its last buffer under the transition until the next redraw.
     * Refresh only around a transition; this does not resize or recreate the host.
     */
    private void scheduleOverlayRefresh() {
        if (overlayRefreshScheduled) return;
        overlayRefreshScheduled = true;
        main.postDelayed(() -> {
            overlayRefreshScheduled = false;
            refreshOverlayAfterTransition();
        }, 60L);
        main.postDelayed(this::refreshOverlayAfterTransition, 380L);
    }

    private void refreshOverlayAfterTransition() {
        if (scene != ACTIVE || root == null || keyguardLocked) return;
        for (Slot slot : slots) if (slot.closing) {
            main.postDelayed(this::refreshOverlayAfterTransition, 120L);
            return;
        }
        if (swapPreview != null || cellMovePreview != null || promotion != null
                || transferBusy) {
            // Relayouting the host window during the visible bridge brings its
            // SurfaceView children forward for one composition. Retry after handoff.
            main.postDelayed(this::refreshOverlayAfterTransition, 120L);
            return;
        }
        try {
            root.setVisibility(View.VISIBLE);
        if (sideInputViewport != null) sideInputViewport.setVisibility(View.VISIBLE);
            root.setAlpha(1f);
            root.requestLayout();
            root.invalidate();
            if (root.getWindowToken() != null && wm != null && lp != null)
                wm.updateViewLayout(root, lp);
            log("overlay refreshed for transition");
        } catch (Throwable error) {
            log("overlay refresh failed: " + error);
        }
    }

    /** Append after native finish operations have merged, before the very same apply. */
    private void appendWorkspaceSurfaces(Object tx, java.util.List<Long> epochs) {
        if (!screenOn || (scene != ACTIVE && scene != RESUMING) || root == null
                || !epochs.contains(sceneEpoch)) return;
        java.util.List<RenderBinding> frames = new java.util.ArrayList<>();
        for (Slot slot : slots) {
            if (slot.index <= SLOT_MAIN || !canRender(slot) || !slot.occupied
                    || slot.parked || slot.promoting || slot.launching || slot.frozen
                    || !mayWriteSideSurface(slot)
                    || !controllerOwns(slot, slot.taskId, slot.taskToken)) continue;
            Object leash = getSurfaceField(slot.controller, "mTaskLeash");
            Object parent = getSurfaceField(slot.controller, "mSurfaceControl");
            if (leash != null && parent != null && leash != parent)
                frames.add(new RenderBinding(slot, sceneEpoch, leash, parent));
        }
        appendRetainedSurfaces(tx, frames);
    }

    private void appendRetainedSurfaces(Object tx, java.util.List<RenderBinding> frames) {
        java.util.Set<Slot> restored = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        int count = 0;
        for (RenderBinding frame : frames) {
            Slot slot = frame.slot;
            if (restored.contains(slot) || !canRender(slot) || slot.promoting || slot.launching || slot.frozen
                    || MiStepLiveSwap64.isBorrowingPeer(slot.controller, frame.id, frame.token)
                    || !mayWriteSideSurface(slot)
                    || frame.scene != sceneEpoch || frame.binding != slot.taskEpoch
                    || frame.id != slot.taskId || !frame.token.equals(slot.taskToken)
                    || !controllerOwns(slot, frame.id, frame.token)
                    || frame.leash != getSurfaceField(slot.controller, "mTaskLeash")
                    || frame.parent != getSurfaceField(slot.controller, "mSurfaceControl")) continue;
            try {
                // Same parent/crop/position/show contract as target TaskViewTransitions.updateSurface.
                XposedHelpers.callMethod(tx, "reparent", frame.leash, frame.parent);
                XposedHelpers.callMethod(tx, "setLayer", frame.leash, 0);
                XposedHelpers.callMethod(tx, "setPosition", frame.leash, 0f, 0f);
                XposedHelpers.callMethod(tx, "setWindowCrop", frame.leash, logicalBounds(slot));
                appendSlotViewport(tx, slot);
                float scale = scaleFor(slot);
                XposedHelpers.callMethod(tx, "setMatrix", frame.leash, scale, 0f, 0f, scale);
                XposedHelpers.callMethod(tx, "setAlpha", frame.leash, 1f);
                XposedHelpers.callMethod(tx, "show", frame.leash);
                if (retainedResumeStaging())
                    XposedHelpers.callMethod(tx, "setAlpha", frame.parent, 0f);
                restored.add(slot);
                count++;
            } catch (Throwable error) { log("retained surface skipped task=" + frame.id + ": " + error); }
        }
        if (count > 0) log("final transaction retained own side surfaces=" + count);
    }

    /** Native unlock may animate its wrappers, but our live tasks stay under the hidden Host. */
    private void appendHiddenKeyguardSurfaces(Object tx, java.util.List<Long> epochs) {
        if (!retainedForLock || !keyguardWindowHidden || root == null
                || !epochs.contains(sceneEpoch) || (scene != ACTIVE && scene != RESUMING)) return;
        int count = 0;
        for (Slot slot : slots) {
            if (slot == null || slot.index <= SLOT_MAIN || !isActive(slot) || !slot.occupied
                    || slot.parked || slot.promoting || slot.launching || slot.frozen
                    || !mayWriteSideSurface(slot) || !controllerOwns(slot, slot.taskId, slot.taskToken)) continue;
            Object leash = getSurfaceField(slot.controller, "mTaskLeash");
            Object parent = getSurfaceField(slot.controller, "mSurfaceControl");
            if (leash == null || parent == null || leash == parent) continue;
            try {
                XposedHelpers.callMethod(tx, "reparent", leash, parent);
                XposedHelpers.callMethod(tx, "setLayer", leash, 0);
                XposedHelpers.callMethod(tx, "setPosition", leash, 0f, 0f);
                XposedHelpers.callMethod(tx, "setWindowCrop", leash, logicalBounds(slot));
                float scale = scaleFor(slot);
                XposedHelpers.callMethod(tx, "setMatrix", leash, scale, 0f, 0f, scale);
                XposedHelpers.callMethod(tx, "setAlpha", leash, 1f);
                XposedHelpers.callMethod(tx, "show", leash);
                count++;
            } catch (Throwable error) { log("hidden retained parent skipped task=" + slot.taskId + ": " + error); }
        }
        if (count > 0) log("native keyguard transaction retained hidden parents=" + count);
    }


    private void setZoomState(boolean on) {
        on = on && !keyguardLocked && screenOn;
        zoomed = on;
        // Rounded main window while zoomed; square again fullscreen.
        final boolean rounded = on;
        main.postDelayed(() -> applyMainCorner(rounded), rounded ? 450L : 320L);
        HostEntry.setHostZoomed(on);
        MiStepStatusBarSampling.geometryChanged();
        HotZoneGesture.raiseAll(ctx);
    }

    /**
     * 写缩放触发文件（SystemUI 私有目录，system_server 侧轮询）。
     * 呼出/退出为 300ms 整屏缩放动画（system_server 侧 2.2.4+ 的 anim 命令）；
     * 动画结束后再写一次稳态续租，避免 4 秒租约把进行中的动画取消。
     */
    private static final long ZOOM_ANIM_MS = 420L; // v1.0.45 slower+smoother per user
    private VsyncAnim.Handle workspaceAnimator;
    // v1.0.45 fade fast path: surfaces/leashes/visibility resolved once
    // at fade start; per frame only alphas are written (no reflection,
    // no wallpaper-hole redraw every frame).
    private java.util.List<Object[]> fadePlan;
    private Object fadeViewport;
    private float fadeHoleAlpha = -1f;
    private boolean fadeFirstFrame;
    private boolean fadeExiting;
    private long workspaceGeneration;
    private volatile float workspaceAlpha = 1f;
    private boolean workspaceEntering;
    private long workspaceZoomStart;
    private MiStepLiveBackdrop workspaceBackdrop;
    private View workspaceBackdropOwner;
    private View.OnAttachStateChangeListener workspaceBackdropDetach;

    /** Wait for the real Host buffer/wallpaper before shrinking the existing main surface. */
    private void beginWorkspaceEntry(Runnable ready) {
        final long generation = ++workspaceGeneration;
        workspaceEntering = true;
        zoomAnimUntil = SystemClock.uptimeMillis() + 1000L;
        suppressAllStill("workspace-entry-pre");
        // v1.0.59: fresh entry reconciles too (was host-start and
        // retained re-entry only); non-still residue clears here.
        reconcileStillMuted("workspace-entry");
        setWorkspaceAlpha(0f);
        prearmEntrySurfaces();
        awaitWorkspaceFrame(generation, 0, ready);
    }

    private void prepareWorkspaceBackdrop(long generation, int attempt, Runnable ready) {
        if(generation!=workspaceGeneration || root==null || scene!=ACTIVE && scene!=RESUMING)return;
        if(layout.tabletLandscape && wallpaperBackdrop==null && attempt<24) {
            main.postDelayed(()->prepareWorkspaceBackdrop(generation,attempt+1,ready),16L);return;
        }
        if (!layout.tabletLandscape || workspaceBackdrop != null || wallpaperBackdrop == null) {
            ready.run(); return;
        }
        final View owner=root;
        MiStepWorkspaceBackdrop.acquire(ctx, main, root.getWindowToken(), wallpaperBackdrop,
                screenW, screenH, backdrop -> {
                    if (generation!=workspaceGeneration || root!=owner || !screenOn || keyguardLocked
                            || scene!=ACTIVE && scene!=RESUMING) {
                        if(backdrop!=null)backdrop.close();return;
                    }
                    workspaceBackdrop=backdrop;
                    if(backdrop!=null) {
                        workspaceBackdropOwner=owner;
                        workspaceBackdropDetach=new View.OnAttachStateChangeListener() {
                        @Override public void onViewAttachedToWindow(View view) {}
                        @Override public void onViewDetachedFromWindow(View view) {
                            if(workspaceBackdrop==backdrop)releaseWorkspaceBackdrop();
                        }
                        };
                        owner.addOnAttachStateChangeListener(workspaceBackdropDetach);
                    }
                    ready.run();
                }, MiStepHost::log);
    }

    private void releaseWorkspaceBackdrop() {
        if(workspaceBackdropOwner!=null && workspaceBackdropDetach!=null)
            workspaceBackdropOwner.removeOnAttachStateChangeListener(workspaceBackdropDetach);
        workspaceBackdropOwner=null;workspaceBackdropDetach=null;
        if(workspaceBackdrop!=null)workspaceBackdrop.close();
        workspaceBackdrop=null;
    }

    private void awaitWorkspaceFrame(long generation, int attempt, Runnable ready) {
        if (generation != workspaceGeneration || root == null || !screenOn || keyguardLocked
                || scene != ACTIVE && scene != RESUMING) return;
        if (wallpaperBackdrop == null && attempt < 24) {
            main.postDelayed(() -> awaitWorkspaceFrame(generation, attempt + 1, ready), 16L);
            return;
        }
        FrameLayout enteringRoot = root;
        Runnable start = () -> main.post(() -> {
            if (generation != workspaceGeneration || root != enteringRoot || !screenOn || keyguardLocked
                    || scene != ACTIVE && scene != RESUMING) return;
            if (scene == RESUMING && !sideOrder.isEmpty()) layoutSideViewport(true);
            // WM must see this Host's first buffer before validating its visible
            // window and lending the physical wallpaper parent. Reversing these
            // gates rejected every first entry and exposed an empty surround.
            Runnable reveal = () -> prepareWorkspaceBackdrop(generation, 0, () -> {
                if (generation != workspaceGeneration || root != enteringRoot || !screenOn || keyguardLocked
                        || scene != ACTIVE && scene != RESUMING) return;
                // v1.0.52: last synchronous suppress before reveal;
                // visibility repair must never beat this.
                suppressAllStill("workspace-entry-reveal");
                // Backing + leash radius preset before the first fade
                // frame, so occupied cells are rounded from frame one
                // (entry wedge flash, v1.0.39).
                prearmEntrySurfaces();
                writeZoomAnimated(true);
                setZoomState(true);
                scheduleMainCropClear(900L);
                playWorkspaceFade(true, generation, ready);
            });
            if (scene == RESUMING && retainedOnExit)
                confirmRetainedResume(sceneEpoch, 0, false, reveal);
            else reveal.run();
        });
        if (root.isAttachedToWindow() && root.isHardwareAccelerated()) {
            root.getViewTreeObserver().registerFrameCommitCallback(start);
            root.invalidate();
        } else start.run();
    }

    private void hideReturningTaskSurface(Object surface) {
        if (surface == null) return;
        Object tx = null;
        try {
            if (!Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid"))) return;
            tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(tx, "setAlpha", surface, 0f);
            XposedHelpers.callMethod(tx, "apply");
        } catch (Throwable error) { log("retained TaskView alpha setup failed: " + error); }
        finally { closeSurfaceObject(tx, "close"); }
    }

    private boolean retainedResumeStaging() {
        return scene == RESUMING && retainedOnExit && workspaceAlpha == 0f;
    }

    /** Fade Host controls and real TaskView surface parents; task buffers are never copied. */
    private void setWorkspaceAlpha(float value) {
        float previousAlpha = workspaceAlpha;
        workspaceAlpha = Math.max(0f, Math.min(1f, value));
        if (topBar != null) topBar.setAlpha(workspaceAlpha);
        if (tabletTools != null) tabletTools.setAlpha(workspaceAlpha);
        if (topTaskPane != null) topTaskPane.setAlpha(workspaceAlpha);
        if (toolbarPill != null) toolbarPill.setAlpha(workspaceAlpha * toolbarPillFade);
        for (View frame : frameViews) if (frame != null) frame.setAlpha(workspaceAlpha);
        if (fadePlan != null) {
            // Fast path (v1.0.45): plan resolved at fade start. Per
            // frame: view alphas + one transaction of surface alphas.
            // Wallpaper hole redraws are quantised to 0.025 alpha steps
            // (full-screen bitmap redraw every frame was the jank).
            if (globalBacking != null && layout != null && !layout.tabletLandscape) {
                globalBacking.setAlpha(workspaceAlpha);
                if (globalBacking.getBackground() instanceof WallpaperCropDrawable
                        && (fadeHoleAlpha < 0f
                                || Math.abs(workspaceAlpha - fadeHoleAlpha) >= 0.025f
                                || workspaceAlpha == 0f || workspaceAlpha == 1f)) {
                    fadeHoleAlpha = workspaceAlpha;
                    ((WallpaperCropDrawable) globalBacking.getBackground())
                            .setMainHole(workspaceMainHole(),
                                    RenderGeometry.radius(RenderGeometry.MAIN_RADIUS, screenW));
                }
            }
            boolean movingBackdrop = layout != null && layout.tabletLandscape;
            android.graphics.RectF hole = movingBackdrop ? workspaceMainHole() : null;
            updateWorkspaceBacking(topStripBacking, hole);
            updateWorkspaceBacking(mainGapBacking, hole);
            Object tx = null;
            try {
                if (fadeViewport != null && previousAlpha == 0f && workspaceAlpha > 0f) {
                    tx = Class.forName("android.view.SurfaceControl$Transaction")
                            .getDeclaredConstructor().newInstance();
                    XposedHelpers.callMethod(tx, "setAlpha", fadeViewport, 1f);
                    XposedHelpers.callMethod(tx, "show", fadeViewport);
                }
                // v1.0.55 exit ghost: square cell backing / top stroke are
                // buffer layers under the task parent; parent alpha alone
                // left them composited after exit (two square rectangles
                // over the desktop). Write every layer explicitly in this
                // one transaction and hide them all on the final frame.
                boolean fadeFinalHide = fadeExiting && workspaceAlpha == 0f;
                if (fadeFinalHide && fadeViewport != null) {
                    if (tx == null) tx = Class.forName("android.view.SurfaceControl$Transaction")
                            .getDeclaredConstructor().newInstance();
                    XposedHelpers.callMethod(tx, "setAlpha", fadeViewport, 0f);
                    XposedHelpers.callMethod(tx, "hide", fadeViewport);
                }
                for (Object[] entry : fadePlan) {
                    Slot slot = (Slot) entry[4];
                    LiveSwapVisualLease.writeAlpha(slot.hint,
                            taskCellsCovered && slot.index != SLOT_TOP ? 0f : workspaceAlpha);
                    boolean visible = (Boolean) entry[1];
                    if (slot.view != null) slot.view.setAlpha(visible ? 1f : 0f);
                    if (tx == null) tx = Class.forName("android.view.SurfaceControl$Transaction")
                            .getDeclaredConstructor().newInstance();
                    // Radius rides the first fade transaction (entry
                    // wedge prearm), then alphas only.
                    if (entry[2] != null && fadeFirstFrame) {
                        try { XposedHelpers.callMethod(tx, "setCornerRadius",
                                entry[2], (Float) entry[3]); }
                        catch (Throwable ignored) {}
                        try { XposedHelpers.callMethod(tx, "setShadowRadius", entry[2], 0f); }
                        catch (Throwable ignored) {}
                    }
                    // v1.0.56: guard each layer; one invalid surface
                    // must not abort the transaction before apply().
                    writeFadeLayer(tx, entry[0], visible ? workspaceAlpha : 0f,
                            fadeFinalHide, visible && previousAlpha == 0f
                                    && workspaceAlpha > 0f);
                    writeFadeLayer(tx, entry[5], workspaceAlpha, fadeFinalHide,
                            previousAlpha == 0f && workspaceAlpha > 0f);
                    writeFadeLayer(tx, entry[6],
                            Math.min(workspaceAlpha, 0.79f), fadeFinalHide,
                            previousAlpha == 0f && workspaceAlpha > 0f);
                }
                if (tx != null) XposedHelpers.callMethod(tx, "apply");
            } catch (Throwable error) { log("workspace surface fade: " + error); }
            finally { closeSurfaceObject(tx, "close"); }
            fadeFirstFrame = false;
            updateRefreshRateLock();
            return;
        }
        if (globalBacking != null && layout != null && !layout.tabletLandscape) {
            globalBacking.setAlpha(workspaceAlpha);
            if (globalBacking.getBackground() instanceof WallpaperCropDrawable)
                ((WallpaperCropDrawable) globalBacking.getBackground())
                        .setMainHole(workspaceMainHole(),
                                RenderGeometry.radius(RenderGeometry.MAIN_RADIUS, screenW));
        }
        boolean movingBackdrop = layout != null && layout.tabletLandscape;
        android.graphics.RectF hole = movingBackdrop ? workspaceMainHole() : null;
        updateWorkspaceBacking(topStripBacking, hole);
        updateWorkspaceBacking(mainGapBacking, hole);
        Object tx = null;
        try {
            Object viewport = sideViewport;
            if (viewport != null && (retainedResumeStaging() || (previousAlpha == 0f && workspaceAlpha > 0f))
                    && Boolean.TRUE.equals(XposedHelpers.callMethod(viewport, "isValid"))) {
                tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
                // Keep the row group concealed even if a native finish resets individual parents.
                XposedHelpers.callMethod(tx, "setAlpha", viewport, workspaceAlpha == 0f ? 0f : 1f);
            }
            for (int i = 1; i < slots.length; i++) {
                if (i < SLOT_COUNT) updateWorkspaceBacking(sideBackingViews[i], hole);
                Slot slot = slots[i];
                if (slot == null) continue;
                LiveSwapVisualLease.writeAlpha(slot.hint,
                        taskCellsCovered && slot.index != SLOT_TOP ? 0f : workspaceAlpha);
                if (slot.hint != null && slot.hint.getBackground() instanceof WallpaperCropDrawable)
                    ((WallpaperCropDrawable) slot.hint.getBackground()).setMainHole(hole);
                if (slot.hint != null && slot.hint.getBackground()!=null)
                    slot.hint.getBackground().setAlpha(255);
                if (!ownsCellPresentation(slot)) continue;
                boolean visible = cellPresentationVisible(slot);
                if (slot.view != null) slot.view.setAlpha(visible ? 1f : 0f);
                Object surface = getSurfaceField(slot.controller, "mSurfaceControl");
                if (surface == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid"))) continue;
                if (tx == null) tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
                if (visible) {
                    // Radius in the SAME transaction as the fade alpha:
                    // a native relayout may have reset the leash radius
                    // while suspended, and the first fade frame must
                    // already be rounded (entry wedge flash).
                    Object leash = getSurfaceField(slot.controller, "mTaskLeash");
                    if (leash != null) {
                        try { XposedHelpers.callMethod(tx, "setCornerRadius", leash,
                                slotCornerRadius(slot) / Math.max(0.05f, scaleFor(slot))); }
                        catch (Throwable ignored) {}
                        try { XposedHelpers.callMethod(tx, "setShadowRadius", leash, 0f); }
                        catch (Throwable ignored) {}
                    }
                }
                XposedHelpers.callMethod(tx, "setAlpha", surface, visible ? workspaceAlpha : 0f);
            }
            if (workspaceAlpha == 0f) {
                // v1.0.55: no-plan alpha-0 (screen-off exit, entry staging)
                // must also clear square backing/stroke layers, not only
                // task parents; entry fade shows them again.
                for (int i = 1; i < slots.length; i++) {
                    Slot slot = slots[i];
                    if (slot == null) continue;
                    for (Object layer : new Object[]{slot.cellBackground, slot.topStroke}) {
                        if (layer == null) continue;
                        if (tx == null) tx = Class.forName("android.view.SurfaceControl$Transaction")
                                .getDeclaredConstructor().newInstance();
                        XposedHelpers.callMethod(tx, "setAlpha", layer, 0f);
                        XposedHelpers.callMethod(tx, "hide", layer);
                    }
                }
                if (sideViewport != null) {
                    if (tx == null) tx = Class.forName("android.view.SurfaceControl$Transaction")
                            .getDeclaredConstructor().newInstance();
                    XposedHelpers.callMethod(tx, "setAlpha", sideViewport, 0f);
                    XposedHelpers.callMethod(tx, "hide", sideViewport);
                }
            }
            if (tx != null) XposedHelpers.callMethod(tx, "apply");
        } catch (Throwable error) { log("workspace surface fade: " + error); }
        finally { closeSurfaceObject(tx, "close"); }
        updateRefreshRateLock();
    }

    /** v1.0.46 borrow-7: host window requests the display's highest
     *  refresh rate while the workspace is visible; exit/background/
     *  screen-off/battery-saver restore the system default (0).
     *  Applied only on change; a failed update is logged and retried
     *  on the next state change, never reported as locked. */
    private void updateRefreshRateLock() {
        if (root == null || lp == null || wm == null) return;
        boolean powerSave = false;
        float maxRate = 0f;
        try {
            android.os.PowerManager power = (android.os.PowerManager)
                    ctx.getSystemService(Context.POWER_SERVICE);
            powerSave = power != null && power.isPowerSaveMode();
            Display display = ((DisplayManager) ctx.getSystemService(
                    Context.DISPLAY_SERVICE)).getDisplay(Display.DEFAULT_DISPLAY);
            if (display != null) {
                Display.Mode[] modes = display.getSupportedModes();
                float[] rates = new float[modes.length];
                int[] widths = new int[modes.length];
                int[] heights = new int[modes.length];
                for (int i = 0; i < modes.length; i++) {
                    rates[i] = modes[i].getRefreshRate();
                    widths[i] = modes[i].getPhysicalWidth();
                    heights[i] = modes[i].getPhysicalHeight();
                }
                Display.Mode current = display.getMode();
                maxRate = RefreshRatePolicy.maxRate(rates, widths, heights,
                        current.getPhysicalWidth(), current.getPhysicalHeight());
            }
        } catch (Throwable error) {
            log("refresh rate probe failed: " + error);
        }
        float desired = RefreshRatePolicy.desiredRate(
                workspaceOptions.lockHighRefresh,
                (scene == ACTIVE || scene == RESUMING) && workspaceAlpha > 0f
                        && root.getVisibility() == View.VISIBLE,
                screenOn, keyguardLocked, powerSave, maxRate);
        if (desired == appliedRefreshRate || desired == attemptedRefreshRate) return;
        attemptedRefreshRate = desired;
        float previous = lp.preferredRefreshRate;
        lp.preferredRefreshRate = desired;
        try {
            wm.updateViewLayout(root, lp);
            appliedRefreshRate = desired;
            log("refresh rate lock " + (desired > 0f
                    ? "on rate=" + desired : "off (system default)"));
        } catch (Throwable error) {
            lp.preferredRefreshRate = previous;
            log("refresh rate lock update FAILED desired=" + desired
                    + " applied=" + appliedRefreshRate + ": " + error);
        }
    }

    private void writeFadeLayer(Object tx, Object surface, float alpha,
            boolean hide, boolean show) {
        if (surface == null) return;
        try {
            if (!Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid")))
                return;
            XposedHelpers.callMethod(tx, "setAlpha", surface, alpha);
            if (hide) XposedHelpers.callMethod(tx, "hide", surface);
            else if (show) XposedHelpers.callMethod(tx, "show", surface);
        } catch (Throwable error) {
            log("fade layer write skipped: " + error);
        }
    }

    private android.graphics.RectF workspaceMainHole() {
        float scale = 1f + (layout.mainScale - 1f) * workspaceAlpha;
        float x = layout.mainOffsetX * workspaceAlpha, y = layout.mainOffsetY * workspaceAlpha;
        return new android.graphics.RectF(x, y, x + screenW * scale, y + screenH * scale);
    }

    /** Keep wallpaper opaque outside the moving main task; never fade to the empty display. */
    private void updateWorkspaceBacking(View view, android.graphics.RectF hole) {
        if (view == null) return;
        // Keep the editable cutout wallpaper visible throughout the real-task zoom.
        // The native wallpaper parent can gain its first composited buffer a frame
        // or more after acquisition; hiding this fallback exposed a black surround.
        boolean wallpaper = view.getBackground() instanceof WallpaperCropDrawable;
        // A cold Host still has plain page-color placeholders. They cannot cut
        // out the full-size main task, so keep them hidden until entry fades in.
        view.setAlpha(hole != null && wallpaper ? 1f : workspaceAlpha);
        if (wallpaper)
            ((WallpaperCropDrawable) view.getBackground()).setMainHole(hole);
    }

    private void playWorkspaceFade(boolean entering, long generation, Runnable complete) {
        VsyncAnim.Handle previous = workspaceAnimator;
        workspaceAnimator = null;
        if (previous != null) previous.cancel();
            fadePlan = null; fadeViewport = null;
        final float from = entering ? 0f : workspaceAlpha;
        final float to = entering ? 1f : 0f;
        fadeExiting = !entering;
        buildFadePlan();
        // Land the exact first frame synchronously: no one-frame
        // flash of the settled workspace before vsync takes over.
        setWorkspaceAlpha(from);
        boolean[] cancelled = {false};
        Runnable startAnim = () -> {
            if (cancelled[0] || generation != workspaceGeneration) return;
            workspaceAnimator = VsyncAnim.start(
                    entering ? "workspace-enter" : "workspace-exit",
                    ZOOM_ANIM_MS,
                    fraction -> (float) LiveSwapGeometry.slideEasing(fraction),
                    fraction -> {
                        if (generation == workspaceGeneration)
                            setWorkspaceAlpha(from + (to - from) * fraction);
                    },
                    () -> {
                        if (generation != workspaceGeneration) return;
                        workspaceAnimator = null;
                        if (entering) workspaceEntering = false;
                        // Final alpha while the plan is alive: exit hides
                        // surface/backing/stroke/viewport in that frame.
                        setWorkspaceAlpha(to);
                        fadePlan = null;
                        fadeViewport = null;
                        if (complete != null) complete.run();
                    }, MiStepHost::log);
        };
        long delay = layout != null && layout.tabletLandscape
                ? Math.max(0L, workspaceZoomStart - SystemClock.uptimeMillis()) : 0L;
        if (delay > 0L) {
            workspaceAnimator = () -> cancelled[0] = true;
            main.postDelayed(startAnim, delay);
        } else startAnim.run();
    }

    /** Resolve every fade surface once; frames then write alphas only. */
    private void buildFadePlan() {
        fadePlan = new java.util.ArrayList<>();
        fadeViewport = sideViewport;
        fadeHoleAlpha = -1f;
        fadeFirstFrame = true;
        for (int i = 1; i < slots.length; i++) {
            Slot slot = slots[i];
            if (slot == null) continue;
            // v1.0.55: a slot excluded here (not owned, surface already
            // gone) still owned a square backing layer that survived
            // exit as a ghost rectangle. Plan every slot that has any
            // layer; only the task surface write keeps the ownership gate.
            boolean owned = ownsCellPresentation(slot);
            Object surface = owned ? getSurfaceField(slot.controller, "mSurfaceControl") : null;
            if (surface == null && slot.cellBackground == null && slot.topStroke == null) continue;
            boolean visible = surface != null && cellPresentationVisible(slot);
            Object leash = visible ? getSurfaceField(slot.controller, "mTaskLeash") : null;
            float radius = leash == null ? 0f
                    : slotCornerRadius(slot) / Math.max(0.05f, scaleFor(slot));
            fadePlan.add(new Object[]{surface, visible, leash, radius, slot,
                    slot.cellBackground, slot.topStroke});
            if (slot.hint != null && slot.hint.getBackground() != null)
                slot.hint.getBackground().setAlpha(255);
        }
    }

    /** 动画期间宿主不得写普通稳态（会取消动画）；心跳按此时间窗跳过。 */
    private volatile long zoomAnimUntil;
    private long zoomCommandGeneration;

    private String zoomOnCommand() {
        return layout.mainScale + " " + layout.mainOffsetY + " " + layout.mainOffsetX;
    }

    private void writeZoomAnimated(boolean on) {
        final long generation = ++zoomCommandGeneration;
        final String steady = on ? zoomOnCommand() : "1 0 0";
        zoomAnimUntil = android.os.SystemClock.uptimeMillis() + ZOOM_ANIM_MS + 250L;
        workspaceZoomStart = layout.tabletLandscape ? SystemClock.uptimeMillis() + 32L : 0L;
        writeZoomLine("anim " + steady + " " + ZOOM_ANIM_MS
                + (workspaceZoomStart > 0 ? " at=" + workspaceZoomStart : ""));
        main.postDelayed(() -> {
            if (!ZoomLifecyclePolicy.shouldApplyDelayedWrite(generation,
                    zoomCommandGeneration, on, zoomed)) {
                log("stale zoom animation completion ignored generation=" + generation);
                return;
            }
            writeZoomLine(steady);
        }, ZOOM_ANIM_MS + 150L);
    }

    private void writeZoom(boolean on) {
        zoomCommandGeneration++;
        writeZoomLine(on ? zoomOnCommand() : "1 0 0");
    }

    private void writeZoomLine(String command) {
        writeZoomLine(command, System.currentTimeMillis());
    }

    // A3: last fully-delivered zoom command and its lease timestamp.
    // Consumers expire a request 15s after its timestamp
    // (ZoomCommand.ACTIVE_TIMEOUT_MS); the 4s heartbeat only has to
    // renew before that, so an identical command younger than 7s is
    // not rewritten to file/Settings/broadcast. Renewal then lands
    // at ~8s, leaving ~7s of margin (one missed heartbeat still
    // renews at ~12s, inside the lease). Anim commands, value
    // changes, clock jumps and any transport failure always write.
    private String lastZoomWrittenCommand;
    private long lastZoomWrittenAtMs;

    private void writeZoomLine(String command, long issuedAt) {
        if (keyguardLocked || !screenOn) command = "1 0 0";
        long zoomAgeMs = issuedAt - lastZoomWrittenAtMs;
        if (!command.startsWith("anim")
                && command.equals(lastZoomWrittenCommand)
                && zoomAgeMs >= 0L && zoomAgeMs < 7000L) return;
        // Independent transport: a failed private-file write must not suppress zoom/restore.
        boolean broadcastOk = broadcastZoom(command, issuedAt);
        boolean fileOk = false;
        try {
            java.io.File f = new java.io.File(ctx.getFilesDir(), "mistep-zoom");
            android.util.AtomicFile file = new android.util.AtomicFile(f);
            java.io.FileOutputStream stream = null;
            try {
                stream = file.startWrite();
                stream.write(command.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                file.finishWrite(stream);
                // system_server 需要读这个文件来应用单手模式缩放；AtomicFile 默认 0600，必须放开读权限。
                if (!f.setReadable(true, false)) {
                    log("writeZoom: setReadable(false) returned false");
                } else fileOk = true;
            } catch (java.io.IOException failure) {
                if (stream != null) file.failWrite(stream);
                throw failure;
            }
            log("zoom trigger written: " + command);
        } catch (Throwable t) {
            log("writeZoom failed: " + t);
        }
        // Only a fully delivered write may suppress the next renewal;
        // a failed transport retries on the very next call as before.
        if (broadcastOk && fileOk && !command.startsWith("anim")) {
            lastZoomWrittenCommand = command;
            lastZoomWrittenAtMs = issuedAt;
        }
    }


    /** 广播直投：绕过 system_server 读 SystemUI 私有文件的权限/SELinux 限制。 */
    private boolean broadcastZoom(String command, long issuedAt) {
        try {
            String encoded = ZoomChannelState.encode(command, issuedAt);
            String steady = command.trim();
            if (steady.startsWith("anim")) {
                String[] parts = steady.split("\\s+");
                if (parts.length < 4) return false;
                steady = parts[1] + " " + parts[2] + " " + parts[3];
            }
            boolean changed = !command.equals(lastBroadcastZoom);
            boolean settingsOk = true;
            try {
                // A heartbeat renews the timestamp too; rereading Settings must not renew it.
                if (!android.provider.Settings.Global.putString(ctx.getContentResolver(), "mistep_zoom", encoded)) {
                    settingsOk = false;
                    log("zoom settings write returned false");
                }
            } catch (Throwable settingsError) {
                settingsOk = false;
                log("zoom settings write failed: " + settingsError);
            }
            String[] parts = steady.split("\\s+");
            float scale = Float.parseFloat(parts[0]);
            float offsetY = Float.parseFloat(parts[1]);
            float offsetX = Float.parseFloat(parts[2]);
            android.content.Intent intent = new android.content.Intent("com.jiusis.mistep.ZOOM");
            intent.putExtra("request", encoded);
            intent.putExtra("scale", scale);
            intent.putExtra("offsetY", offsetY);
            intent.putExtra("offsetX", offsetX);
            intent.addFlags(android.content.Intent.FLAG_RECEIVER_REGISTERED_ONLY);
            ctx.sendBroadcast(intent);
            if (changed) log("zoom broadcast sent: " + command);
            lastBroadcastZoom = command;
            return settingsOk;
        } catch (Throwable error) {
            log("zoom broadcast failed: " + error);
            return false;
        }
    }
    private void startInternal() {
        main.post(() -> {
            if (!MiStepEntryGuard.canOpen(ctx)) {
                if (sInstance == this && root == null) sInstance = null;
                log("queued host start rejected while locked");
                return;
            }
            try {
                registerDesktopIconReceiver();
                buildLayout();
                createSubViews();
                registerWallpaperReceiver();
                main.postDelayed(this::collapseStatusBarPanels, 220L);
        main.postDelayed(this::loadWallpaperBackdrop, 250L);
            } catch (Throwable t) {
                log("startInternal FAILED: " + t);
                XposedBridge.log(t);
            }
        });
    }

    private void buildLayout() {
        workspaceSettings.refresh();
        readDisplayGeometry();
        int w = screenW;
        int h = screenH;
        int pendingSide = pendingMainSide;
        if (pendingSide >= 0) {
            pendingMainSide = -1;
            mainOnRight = pendingSide == 1;
            log("layout mainOnRight from gesture edge=" + mainOnRight);
        }
        log("device: " + DeviceProfile.describe(ctx));
        float layoutDensity = screenDensityDpi / 160f;
        layout = MiStepLayout.of(w, h, mainOnRight, layoutDensity, DeviceProfile.isTablet(ctx));
        CELL_SLOT_COUNT = 1 + layout.cellCount;
        mainOnRight = layout.mainOnRight;
        log("layout: " + layout.describe()
                + " mainScale=" + mainScale() + " cellScale=" + cellScale());

        root = new FrameLayout(ctx) {
            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                // v1.0.43: page popup is modal; no gesture tracker may
                // steal its taps (they fell through to the main task).
                if (pagePopupOpen || MiStepBarCustom.editorOpen)
                    return super.dispatchTouchEvent(event);
                if (transitionInput != null && transitionInput.consume(event.getActionMasked())) return true;
                if (handleClipboardOutsideTap(event)) return true;
                if (handlePillExtensionTap(event)) return true;
                if (trackSidePageGesture(event)) return true;
                boolean wasCaptured = sideCaptured;
                if (trackSideScroll(event)) {
                    if (!wasCaptured && event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        try { super.dispatchTouchEvent(cancel); } finally { cancel.recycle(); }
                    }
                    return true;
                }
                return super.dispatchTouchEvent(event) || sideArmed;
            }
        };
        transitionInput = new MiStepTransitionInput(root, this::acquireTransitionInputWindow, this::releaseTransitionInputWindow, blocked -> {
            liveSwapInputBlocked = blocked;
            for (Slot slot : slots) if (slot != null && slot.index > 0) updateTouchRegion(slot);
            if (root != null) { root.requestLayout(); root.invalidate(); }
        }, MiStepHost::log);
        root.setClipChildren(false);
        root.setBackgroundColor(0x00000000);
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) { observeSideViewportRoot(view); }
            @Override public void onViewDetachedFromWindow(View view) {
                // No more insets dispatch while detached: never let a
                // stale insets "keyboard up" keep the pill band carved.
                MiStepImeVisibility.updateInsets(false, null,
                        android.os.SystemClock.elapsedRealtime());
            }
        });
        // Local keyboard fallback (official WindowInsets ime signal),
        // OR-ed with the system_server broadcast inside
        // MiStepImeVisibility; each source only writes its own slot.
        // Insets are returned unconsumed so children/layout see exactly
        // what they saw before this listener existed.
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            try {
                int bottom = insets.getInsets(
                        android.view.WindowInsets.Type.ime()).bottom;
                boolean imeUp = insets.isVisible(
                        android.view.WindowInsets.Type.ime()) && bottom > 0;
                int width = view.getWidth() > 0 ? view.getWidth() : screenW;
                int height = view.getHeight() > 0 ? view.getHeight() : screenH;
                MiStepImeVisibility.updateInsets(imeUp,
                        imeUp ? new Rect(0, height - bottom, width, height)
                                : null,
                        android.os.SystemClock.elapsedRealtime());
            } catch (Throwable ignored) {
                // Broadcast slot still covers visibility.
            }
            return insets;
        });
        installHostTouchRegion();
        MiStepClipboard.setStateListener(() -> refreshHostTouchRegion(true));
        MiStepImeVisibility.setListener(() -> refreshHostTouchRegion(true));

        wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        // Explicit physical size: MATCH_PARENT can be inset by system
        // bars/cutout on some ROMs/foldables, leaving black side bars
        // outside the host. Runtime display bounds, any aspect/density.
        int[] hostSize = WorkspaceBackdropPolicy.hostWindowSize(screenW, screenH);
        lp = new WindowManager.LayoutParams(
                hostSize[0],
                hostSize[1],
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = 0;
        lp.y = 0;
        lp.setTitle("MiStepHost");
        HostWindowPolicy.configure(lp);
        // APPLICATION_OVERLAY 默认被状态栏/cutout 顶下去（真机 122px）。两者都关掉后
        // 窗口坐标系才等于屏幕坐标系（[0,0]-[1080,2460]）。
        try {
            lp.setFitInsetsTypes(0);
            log("fitInsetsTypes=0 applied");
        } catch (Throwable t) {
            log("setFitInsetsTypes failed: " + t);
        }
        try {
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            log("cutoutMode=ALWAYS applied");
        } catch (Throwable t) {
            log("cutout mode failed: " + t);
        }
        wm.addView(root, lp);
        registerDefaultDisplayListener();
        createMirrorLayer();
        log("host 2.9.41 HyperOS glass added " + w + "x" + h
                + " privateFlags=0x" + Integer.toHexString(
                        XposedHelpers.getIntField(lp, "privateFlags")));
        // v1.3.3：呼出Mi Step = 整块屏缩进主区（写缩放触发文件，system_server 轮询执行）。
        main.postDelayed(this::collapseStatusBarPanels, 220L);
        // Host-owned toolbar and app strip, matching the Mi Step 3.0 interaction surface.
        try {
            java.util.List<QuickApp> quickApps;
            try {
                quickApps = MiStepWarmup.quickApps(ctx);
            } catch (Throwable error) {
                quickApps = java.util.Collections.emptyList();
                log("top app strip unavailable: " + error);
            }
            topBar = new MiStepTopBar(ctx, layout, quickApps, new MiStepTopBar.Listener() {
                @Override public void onOpenSettings() { openSettingsInMain(); }
                @Override public void onOpenClipboard() {
                    // v1.0.34: clipboard is a toggle, so a duplicated
                    // pill tap (host + spy race) opened then instantly
                    // closed it and the button looked dead. Collapse
                    // repeats inside 700ms; log the gate either way.
                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - lastClipboardTapMs < 700L) {
                        log("clipboard tap deduped dt=" + (now - lastClipboardTapMs));
                        return;
                    }
                    lastClipboardTapMs = now;
                    log("clipboard tap scene=" + scene + " topFace=" + topFace
                            + " promotion=" + (promotion != null)
                            + " transferBusy=" + transferBusy);
                    if (scene == ACTIVE && promotion == null && !transferBusy) {
                        if (layout.tabletLandscape) setTabletToolsOpen(true);
                        topBar.toggleClipboard(wallpaperBackdrop, screenW, screenH,
                                layout.tabletLandscape ? null : root);
                    }
                }
                @Override public void onToggleTorch() {
                    if (scene == ACTIVE && promotion == null && !transferBusy)
                        MiStepSystemActions.toggleTorch(ctx);
                }
                @Override public void onScreenshot() {
                    if (scene == ACTIVE && promotion == null && !transferBusy)
                        MiStepSystemActions.takeScreenshot(ctx);
                }
                @Override public void onScreenRecord() {
                    if (scene == ACTIVE && promotion == null && !transferBusy)
                        MiStepSystemActions.toggleScreenRecord(ctx);
                }
                @Override public void onExit() {
                    log("top bar exit tapped");
                    toggleVisibility();
                }
                @Override public void onLaunch(QuickApp entry) { launchQuick(entry); }
                @Override public boolean canCustomizeApps() {
                    return scene == ACTIVE && screenOn && !keyguardLocked
                            && promotion == null && !transferBusy
                            && (!topFace || layout.tabletLandscape && tabletToolsOpen);
                }
                @Override public void onDragStart(MotionEvent event) { beginWindowDrag(event); }
                @Override public void onDragMove(MotionEvent event) { updateWindowDrag(event); }
                @Override public void onDragEnd(MotionEvent event) { finishWindowDrag(event); }
                @Override public void onOpenLandscape() { toggleTopFace(); }
                @Override public void onTaskCellsCovered(boolean covered) { setTaskCellsCovered(covered); }
                @Override public void onSwapSide() {
                    if (scene == ACTIVE && promotion == null && !transferBusy)
                        setMainSide(!mainOnRight);
                }
                @Override public void onNavHome() { requestMainHome(); }
                @Override public void onNavRecents() { requestRecents(); }
                @Override public void onLaunchPackage(String pkg) {
                    launchPackageInMain(pkg);
                }
                @Override public void onSaveOptions(WorkspaceOptions next) {
                    workspaceOptions = next;
                    new Thread(() -> {
                        boolean saved = WorkspaceSettingsStore.writeRemote(ctx, next);
                        log("bar options save remote=" + saved);
                    }, "mistep-bar-save").start();
                }
                @Override public void onEditorStateChanged() {
                    refreshHostTouchRegion(true);
                }
            });
            topBar.setOverlayHost(root);
            topBar.applyOptions(workspaceOptions);
            refreshQuickApps();
            // Global wallpaper backdrop first: margins/gaps/corners all show
            // the same blurred wallpaper; the main task hole stays transparent.
            globalBacking = new View(ctx);
            globalBacking.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            globalBacking.setClickable(false);
            globalBacking.setFocusable(false);
            globalBacking.setBackgroundColor(0x00000000);
            // Explicit full-display size: MATCH_PARENT can come up short of the
            // physical bottom (insets), leaving a black band under the pill.
            root.addView(globalBacking, 0, new FrameLayout.LayoutParams(screenW, screenH));
            topStripBacking = new View(ctx);
            topStripBacking.setClickable(false);
            topStripBacking.setFocusable(false);
            topStripBacking.setBackgroundColor(0x00000000);
            if (!layout.tabletLandscape) topStripBacking.setVisibility(View.GONE);
            root.addView(topStripBacking, new FrameLayout.LayoutParams(-1, layout.topStrip));
            topLiveClip=new FrameLayout(ctx);
            topLiveClip.setClipChildren(true);
            topLiveClip.setClipToPadding(true);
            topLiveClip.setClipBounds(new Rect(0,0,screenW,layout.tabletLandscape?screenH:layout.topStrip));
            root.addView(topLiveClip,new FrameLayout.LayoutParams(-1,layout.tabletLandscape?-1:layout.topStrip));
            if (layout.tabletLandscape) {
                topLiveClip.addView(topBar, new FrameLayout.LayoutParams(-1, layout.topStrip));
            } else {
                // Render panel: controls + app rail in one inset glass block.
                int[] panel = RenderGeometry.panelBounds(screenW, screenH);
                FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(
                        panel[2] - panel[0], panel[3] - panel[1]);
                panelParams.leftMargin = panel[0];
                panelParams.topMargin = panel[1];
                topBar.setGlassOrigin(panel[0], panel[1]);
                topLiveClip.addView(topBar, panelParams);
                // Toolbar header moves to the floating bottom pill.
                View header = topBar.detachHeader();
                toolbarPill = new FrameLayout(ctx);
                toolbarPill.setClipChildren(true);
                toolbarPill.setClipToOutline(true);
                toolbarPill.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override public void getOutline(View view, android.graphics.Outline outline) {
                        outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(),
                                RenderGeometry.radius(RenderGeometry.PILL_RADIUS, screenW));
                    }
                });
                int[] pill = RenderGeometry.pillBounds(screenW, screenH);
                FrameLayout.LayoutParams pillParams = new FrameLayout.LayoutParams(
                        pill[2] - pill[0], pill[3] - pill[1]);
                pillParams.leftMargin = pill[0];
                pillParams.topMargin = pill[1];
                toolbarPill.setBackground(HyperOsStyle.pillGlass(
                        RenderGeometry.radius(RenderGeometry.PILL_RADIUS, screenW),
                        RenderGeometry.strokeWidth(screenW)));
                toolbarPill.addView(header, new FrameLayout.LayoutParams(-1, -1));
                root.addView(toolbarPill, pillParams);
                toolbarPill.bringToFront();
                // A2: the touchable region is computed in the insets
                // listener and can go stale (old upper band) if it was
                // computed before the pill was laid out at its real
                // rect. Any pill bounds change forces a recompute so
                // the delivered band always covers the icon range.
                toolbarPill.addOnLayoutChangeListener(
                        (view, left, top, right, bottom,
                         oldLeft, oldTop, oldRight, oldBottom) -> {
                            if (left != oldLeft || top != oldTop
                                    || right != oldRight || bottom != oldBottom)
                                refreshHostTouchRegion();
                        });
            }
            topBar.setStatusBarInset(DeviceProfile.statusBarHeightPx(ctx));
            main.post(this::applyWallpaperBackdrops);
            for (int i = 1; i < CELL_SLOT_COUNT; i++) {
                View backing = new View(ctx);
                backing.setClickable(false);
                backing.setFocusable(false);
                // Phone: transparent until the exact wallpaper composite
                // arrives; a flat square backing painted the entry wedge
                // for ~1s while the blurred wallpaper was still loading.
                if (layout.tabletLandscape)
                    backing.setBackground(HyperOsStyle.topBackground(ctx));
                else backing.setBackgroundColor(0x00000000);
                int[] cell=layout.cellBounds(i-1);
                FrameLayout.LayoutParams rlp = layout.tabletLandscape
                        ? new FrameLayout.LayoutParams(cell[2]-cell[0], sideSegmentHeight(i))
                        : new FrameLayout.LayoutParams(cell[2]-cell[0], cell[3]-cell[1]);
                rlp.leftMargin = cell[0];
                rlp.topMargin = layout.tabletLandscape ? sideSegmentTop(i) : cell[1];
                backing.setLayoutParams(rlp);
                root.addView(backing);
                sideBackingViews[i] = backing;
            }
            if (!layout.tabletLandscape) createFrameViews();
            log("Mi Step top bar ready shortcuts=" + quickApps.size());
            updateSidePageIndicator();
        } catch (Throwable t) {
            log("top bar add failed: " + t);
        }
        root.post(this::updateTopBarState);
        loadWallpaperBackdrop();
        beginWorkspaceEntry(null);
        // Keep corner activation disabled while active; HyperOS GestureStub owns back gestures.
        HotZoneGesture.raiseAll(ctx);
        // v0.9.9：心跳保证热区始终在位上（面板关闭路径异常时也能自动恢复，否则会卡在"撤下"）。
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (root == null || sInstance != MiStepHost.this) {
                    return;
                }
                if (scene != ACTIVE || !screenOn || keyguardLocked || root.getVisibility() != View.VISIBLE) {
                    // v1.0.50: still ban lease must keep refreshing
                    // while exited/locked. Before, heartbeat returned
                    // here, the 16s server lease expired outside the
                    // workspace, and the still app was unbanned behind
                    // our back -- state then depended on re-entry/swap
                    // timing (silent on re-entry, brief sound on swap).
                    sweepStillOrphans();
                    for (StillRecord record : stillByToken.values())
                        requestStillMute(record);
                    main.postDelayed(this, 4000L);
                    return;
                }
                if (layout != null && !holdsLiveFlipZoom()
                        && android.os.SystemClock.uptimeMillis() >= zoomAnimUntil) {
                    writeZoom(true);
                }
                if (carrierSlotIndex >= 0) {
                    reassertCarrier();
                }
                refreshHostTouchRegion();
                attemptedRefreshRate = -1f;
                updateRefreshRateLock();
                if (!zoomed && !HotZoneGesture.isAttached()) {
                    log("hotzone heartbeat: re-raise");
                    HotZoneGesture.raiseAll(ctx);
                }
                // v1.1.3：转场可能覆盖 leash 的位置/矩阵（"只显示一部分"），心跳里周期性重发。
                if (zoomed) applyMainCorner(true);
                for (Slot s : slots) {
                    if (holdsLiveFlipZoom()) continue;
                    if (s.carrier || s.index == leashPocSlot) {
                        continue;
                    }
                    ensureCellBackground(s);
                    if (!s.occupied) {
                        // Self-heal a missed empty-cell hide (black wedges).
                        updateCellSurfaceVisibility(s);
                        continue;
                    }
                    if (s.cellRevealGated && !s.launching && !s.promoting) {
                        log("cell reveal gate heartbeat reveal slot=" + s.index);
                        updateHint(s);
                    }
                    if (s.promoting) {
                        continue;
                    }
                    // v1.0.49: freeze heartbeat redraws during swap
                    // animation; competing reapply/wallpaper work
                    // made motion look jittery despite fast frames.
                    // v1.0.50: lease refresh is not a redraw; never
                    // skip it, or a long swap sequence lets it lapse.
                    if (liveSwapInputBlocked) {
                        if (s.still) {
                            StillRecord r = stillRecord(s);
                            if (r != null) requestStillMute(r);
                        }
                        continue;
                    }
                    reapplyScale(s);
                    if (s.still) {
                        // A4: steady heartbeat only renews the ban lease
                        // (the audio guard; 4s renewal vs 16s lease).
                        // Full re-suppress (media pause + re-hide +
                        // TaskView invisible) stays on every event path:
                        // still enter, re-entry, side/top/live swap,
                        // drag settle, reapply, taskinfo-visible. If a
                        // revive was reported (taskVisible), the hide
                        // never landed, or a transfer is in flight,
                        // heartbeat still runs the full suppress.
                        StillRecord r = stillRecord(s);
                        if (r != null && !s.taskVisible && r.hiddenApplied
                                && !r.transferring) requestStillMute(r);
                        else suppressStill(s, "heartbeat");
                    }
                    else if (!s.taskVisible) scheduleSideVisibilityRepair(s);
                }
                main.postDelayed(this, 4000L);
            }
        }, 4000L);
    }

    private void createSubViews() {
        sideInputViewport = createSideInputViewport();
        root.addView(sideInputViewport, new FrameLayout.LayoutParams(-1, -1));
        updateSideInputViewportBounds();
        createNext(1);
    }

    private void updateSideInputViewportBounds() {
        if (sideInputViewport != null) sideInputViewport.setClipBounds(sideViewportBounds());
    }

    private FrameLayout createSideInputViewport() {
        FrameLayout viewport = new FrameLayout(ctx) {
            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                // setClipBounds limits drawing, but child touch dispatch uses full view bounds.
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                        && !isInSideViewport(event.getX(), event.getY())) return false;
                return super.dispatchTouchEvent(event);
            }
        };
        viewport.setClipChildren(false);
        return viewport;
    }

    private void createTopTaskControls() {
        Slot upper=slots[SLOT_TOP];upper.hint=makeEmptyHint();
        upper.hint.setOnClickListener(v->captureMainIntoTop());
        topTaskPane=new MiStepTopTaskPane(ctx,upper.hint);
        topTaskPane.setAlpha(workspaceAlpha);
        FrameLayout taskParent=layout.tabletLandscape?root:topLiveClip;
        taskParent.addView(topTaskPane,new FrameLayout.LayoutParams(-1,layout.topStrip));
        topRoll=new MiStepTopRoll(ctx,this::topRollSettled,this::renderTopRollFrame);
        topLiveClip.addView(topRoll,new FrameLayout.LayoutParams(-1,layout.topStrip));
        updateTopTaskGeometry();
        // The upper TaskView was added after the controls; its empty surface hole would
        // otherwise blank them until the first roll settles and reorders the views.
        if(!topFace && topBar!=null)topBar.bringToFront();
    }

    private void configureTabletTools() {
        if (root==null || topBar==null) return;
        if (tabletTools!=null) {root.removeView(tabletTools);tabletTools=null;}
        if (!layout.tabletLandscape) {
            tabletToolsOpen=false;
            topBar.clearTabletHeader();
            topBar.setVisibility(topFace?View.INVISIBLE:View.VISIBLE);
            return;
        }
        topFace=true;
        tabletTools=topBar.createTabletHeader(layout.toolHeight,
                ()->setTabletToolsOpen(!tabletToolsOpen));
        topBar.setTabletToolsExpanded(tabletToolsOpen,false);
        tabletTools.setAlpha(workspaceAlpha);
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(-1,layout.toolHeight);
        p.topMargin=0;
        root.addView(tabletTools,p);
        updateTopTaskGeometry();
    }

    private void setTabletToolsOpen(boolean open) {
        if (!layout.tabletLandscape || topBar==null || tabletTools==null) return;
        tabletToolsOpen=open;
        if (!open) {
            topBar.closeQuickAppPicker();
            MiStepClipboard.get(ctx).close();
            MiStepScanner.closeImmediately();
        }
        topBar.setTabletToolsExpanded(open,true);
        if (open) {topLiveClip.bringToFront();topBar.bringToFront();}
        tabletTools.bringToFront();
        root.requestLayout();
    }

    private void setTaskCellsCovered(boolean covered) {
        if (taskCellsCovered == covered) return;
        taskCellsCovered = covered;
        for (Slot slot : slots) if (slot.index > SLOT_MAIN && slot.index != SLOT_TOP) updateHint(slot);
        if (root != null) { root.requestLayout(); root.invalidate(); }
    }

    private void captureMainIntoTop() {
        if (slots[SLOT_TOP].still) { onSlotTapped(SLOT_TOP); return; }
        if(!topReady() || !topFace || slots[SLOT_TOP].occupied || topTaskState.busy() || topTransition!=null)return;
        TopCandidate current=currentTopCandidate();
        if(current==null) {
            android.widget.Toast.makeText(ctx,"先在主屏打开应用，再点此格收进来",android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        if(!startTopCollectionTransition(current,()->claimTopTask(current,true)))claimTopTask(current,true);
    }

    private boolean startTopCollectionTransition(TopCandidate selected,Runnable transfer) {
        Slot upper=slots[SLOT_TOP];
        if(root==null || topTransition!=null || upper.view==null || upper.controller==null)return false;
        try {
            Object organizer=XposedHelpers.getObjectField(upper.controller,"mTaskOrganizer");
            Object lock=XposedHelpers.getObjectField(organizer,"mLock");
            Object source;
            synchronized(lock) {
                Object appeared=((android.util.SparseArray<?>)XposedHelpers.getObjectField(organizer,"mTasks")).get(selected.task.id);
                if(appeared==null)return false;
                source=XposedHelpers.callMethod(appeared,"getLeash");
                if(!topCollectionSourceCurrent(organizer,selected,source))return false;
            }
            boolean started=startTopTaskTransition(true,false,transfer,source,
                    ()->topCollectionSourceCurrent(organizer,selected,source),upper.view,null);
            if(started) {
                MiStepTopTaskTransition prepared=topTransition;
                prepared.setNativeRestore(()->setTopCollectionTranslucent(selected,false));
                if(!executeOnShell(()->{
                    try {
                        if(topTransition!=prepared || !topCollectionSourceCurrent(organizer,selected,source))
                            throw new IllegalStateException("collection source changed before background sync");
                        Object wct=topCollectionTransaction(selected,true);
                        if(wct==null)throw new IllegalStateException("collection source no longer fullscreen");
                        MiStepSyncPreparation.submit(upper.controller,wct,action->main.post(action),()->{
                            if(topTransition==prepared) {
                                if(!prepared.collectionReady())setTopCollectionTranslucent(selected,false);
                            } else if(topTransition==null)setTopCollectionTranslucent(selected,false);
                        },error->{log("upper background sync failed: "+error);prepared.close();});
                    } catch(Throwable error) {
                        log("upper background sync unavailable: "+error);main.post(prepared::close);
                    }
                }))prepared.close();
            }
            return started;
        } catch(Throwable error) {
            log("upper live collection unavailable: "+error);return false;
        }
    }

    private boolean setTopCollectionTranslucent(TopCandidate selected,boolean translucent) {
        try {
            Object wct=topCollectionTransaction(selected,translucent);
            return wct!=null && applyWct("upper-live-collect-opacity-"+translucent,wct);
        } catch(Throwable error) {
            log("upper live collection opacity: "+error);return false;
        }
    }

    private Object topCollectionTransaction(TopCandidate selected,boolean translucent) throws Exception {
        Object info=rootInfo(selected.task);
        if(!selected.task.matches(info) || !ordinaryRoot(info,1)
                || XposedHelpers.getIntField(info,"userId")!=selected.key.userId)return null;
        Object wct=Class.forName("android.window.WindowContainerTransaction")
                .getDeclaredConstructor().newInstance();
        if(translucent) {
            XposedHelpers.callMethod(wct,"reorder",homeForCollection(selected.task),true);
            XposedHelpers.callMethod(wct,"reorder",selected.task.token,true);
        }
        XposedHelpers.callMethod(wct,"setForceTranslucent",selected.task.token,translucent);
        return wct;
    }

    private boolean topCollectionSourceCurrent(Object organizer,TopCandidate selected,Object surface) {
        try {
            synchronized(XposedHelpers.getObjectField(organizer,"mLock")) {
                Object appeared=((android.util.SparseArray<?>)XposedHelpers.getObjectField(organizer,"mTasks")).get(selected.task.id);
                if(appeared==null || XposedHelpers.callMethod(appeared,"getLeash")!=surface)return false;
                Object info=XposedHelpers.callMethod(appeared,"getTaskInfo");
                return selected.task.matches(info) && XposedHelpers.getIntField(info,"userId")==selected.key.userId
                        && ordinaryRoot(info,1) && mainTaskVisible(info);
            }
        } catch(Throwable unavailable) {return false;}
    }

    private boolean startTopTaskTransition(boolean intoTop, Runnable transfer) {
        return startTopTaskTransition(intoTop,false,transfer);
    }

    private boolean startLiveMainRevealTransition(Runnable transfer) {
        return startTopTaskTransition(false,true,transfer);
    }

    private boolean startLiveMainRevealTransition(Runnable transfer, TopTaskReturnPolicy.RevealFrame initial) {
        return startTopTaskTransition(false,true,transfer,null,null,null,initial);
    }

    private boolean startTopTaskTransition(boolean intoTop, boolean liveMainReveal, Runnable transfer) {
        return startTopTaskTransition(intoTop,liveMainReveal,transfer,null,null,null,null);
    }

    private boolean startTopTaskTransition(boolean intoTop, boolean liveMainReveal, Runnable transfer,
            Object source,java.util.function.BooleanSupplier sourceCurrent,View destination,
            TopTaskReturnPolicy.RevealFrame initial) {
        if(root==null || topTransition!=null)return false;
        if(intoTop ? source==null || sourceCurrent==null || destination==null : !liveMainReveal)return false;
        final long epoch=sceneEpoch;
        final FrameLayout drawingRoot=root;
        try {
            topTransition=new MiStepTopTaskTransition(drawingRoot,screenW,screenH,
                    ()->root==drawingRoot && sceneEpoch==epoch && scene==ACTIVE
                            && screenOn && !keyguardLocked && !suspendRequested,
                    transfer,closed->{
                        if(topTransition==closed)topTransition=null;
                        finishPendingSuspend();
                    },MiStepHost::log,initial);
            if(intoTop)topTransition.collect(source,sourceCurrent,destination);
            topTransition.start();
            return true;
        } catch(Throwable error) {
            cancelTopTaskTransition();
            log("upper transition unavailable; keep native handoff: "+error);
            return false;
        }
    }

    private void revealTopTaskTransition() {
        if(topTransition!=null)topTransition.reveal();
    }

    private void cancelTopTaskTransition() {
        if(topTransition!=null)topTransition.close();
    }

    private void updateTopTaskGeometry() {
        if(layout==null || topTaskPane==null || topRoll==null)return;
        Slot upper=slots[SLOT_TOP];
        FrameLayout taskParent=layout.tabletLandscape?root:topLiveClip;
        reparentTopView(upper.view,taskParent);
        reparentTopView(topTaskPane,taskParent);
        upper.rect=slotBounds(upper);applyRect(upper);
        if(layout.tabletLandscape) {
            topFace=true;
            topLiveClip.setLayoutParams(new FrameLayout.LayoutParams(-1,layout.topStrip));
            topLiveClip.setClipBounds(new Rect(0,0,screenW,layout.topStrip));
            FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(
                    upper.rect[2]-upper.rect[0],upper.rect[3]-upper.rect[1]);
            p.leftMargin=upper.rect[0];p.topMargin=upper.rect[1];
            topTaskPane.setLayoutParams(p);topTaskPane.setVisibility(View.VISIBLE);
            topTaskPane.setTranslationX(0);topTaskPane.setTranslationY(0);
            topTaskPane.setScaleX(1);topTaskPane.setScaleY(1);
            topRoll.setVisibility(View.GONE);
            upper.view.setScaleX(1);upper.view.setScaleY(1);
            upper.view.setClipBounds(new Rect(0,0,p.width,p.height));
            if(topTransition!=null)topTransition.applyCollectionFrame(upper.view);
            updateCellSurfaceVisibility(upper);
            return;
        }
        topRoll.setVisibility(View.VISIBLE);
        topLiveClip.setLayoutParams(new FrameLayout.LayoutParams(-1,layout.topStrip));
        topLiveClip.setClipBounds(new Rect(0,0,screenW,layout.topStrip));
        // Top window is the render block (18,18-902,360), full width with the
        // same margins as the panel; the pane must sit on those bounds, not
        // the full strip, or the empty hint / content shifts and narrows.
        int[] topBounds = RenderGeometry.topBounds(screenW, screenH);
        FrameLayout.LayoutParams paneParams = new FrameLayout.LayoutParams(
                topBounds[2] - topBounds[0], topBounds[3] - topBounds[1]);
        paneParams.leftMargin = topBounds[0];
        paneParams.topMargin = topBounds[1];
        topTaskPane.setLayoutParams(paneParams);
        topTaskPane.setTranslationX(0);topTaskPane.setTranslationY(0);
        topRoll.setLayoutParams(new FrameLayout.LayoutParams(-1,layout.topStrip));
        topRoll.renderFrame();
    }

    private void reparentTopView(View view,FrameLayout parent) {
        if(view==null || view.getParent()==parent)return;
        if(view.getParent() instanceof android.view.ViewGroup)
            ((android.view.ViewGroup)view.getParent()).removeView(view);
        parent.addView(view,view.getLayoutParams());
    }

    private boolean topReady() {
        return root!=null && scene==ACTIVE && screenOn && !keyguardLocked && !transferBusy
                && promotion==null && cellMotion==null && !workspaceEntering && topRoll!=null;
    }

    /** Match the current TOP binding, not a package, focused task or ordinary native window. */
    static boolean ownsTopNativeCaption(Object info) {
        MiStepHost h=sInstance;
        if(h==null || h.root==null || h.scene!=ACTIVE || info==null)return false;
        Slot upper=h.slots[SLOT_TOP];
        if(upper==null || !upper.occupied || upper.taskId<0 || upper.taskToken==null)return false;
        try {
            return XposedHelpers.getIntField(info,"displayId")==0
                    && Integer.valueOf(6).equals(XposedHelpers.callMethod(info,"getWindowingMode"))
                    && XposedHelpers.getIntField(info,"taskId")==upper.taskId
                    && upper.taskToken.equals(XposedHelpers.getObjectField(info,"token"));
        } catch(Throwable ignored) {return false;}
    }

    private void resetTopForSuspend() {
        tabletCoveredMain=null;tabletReturnedTop=null;
        cancelTopTaskTransition();
        topFaceGeneration++;
        topTaskState.sceneChanged();
        topSelectionPending=false;
        topFace=false;
        if(topRoll!=null)topRoll.reset(false);
        if(topTaskPane!=null)topTaskPane.setVisibility(View.INVISIBLE);
        tabletToolsOpen=false;
        if(topBar!=null) {
            if(layout.tabletLandscape) topBar.setTabletToolsExpanded(false,false);
            else {topBar.setVisibility(View.VISIBLE);topBar.bringToFront();}
        }
        refreshHostTouchRegion();
    }

    private void prepareLiveTopRoll() {
        ++topFaceGeneration;
        topTaskPane.occupied(slots[SLOT_TOP].occupied && !slots[SLOT_TOP].parked && !slots[SLOT_TOP].still);
        // Paint the other live face after SurfaceView clears its transparent hole.
        // The projected faces meet at an edge, so this does not cover the live task.
        topBar.bringToFront();
    }

    /** SurfaceView's frame transaction carries this transform to the original task surface. */
    private void renderTopRollFrame(TopRollMotion.Frame frame) {
        if(root==null || topBar==null || topTaskPane==null)return;
        if(layout.tabletLandscape) {updateTopTaskGeometry();return;}
        topBar.setPivotY(0f);
        topBar.setScaleY(Math.max(.0001f,frame.frontScale));
        topBar.setTranslationY(frame.frontTop);
        topTaskPane.setPivotY(0f);
        topTaskPane.setScaleY(Math.max(.0001f,frame.taskScale));
        topTaskPane.setTranslationY(frame.taskTop);
        Slot upper=slots[SLOT_TOP];
        if(upper.view!=null) {
            upper.view.setPivotY(0f);
            upper.view.setScaleY(Math.max(.0001f,frame.taskScale));
            // applyRect placed the view at rect top via setY (translation);
            // the roll frame must add to that, not overwrite it to 0, or the
            // top window sticks to the physical top edge (v1.0.12).
            int rectTop = upper.rect == null ? 0 : upper.rect[1];
            int rectLeft = upper.rect == null ? 0 : upper.rect[0];
            int rectW = upper.rect == null ? screenW : upper.rect[2] - upper.rect[0];
            int rectH = upper.rect == null ? layout.topStrip : upper.rect[3] - upper.rect[1];
            upper.view.setTranslationX(rectLeft);
            upper.view.setTranslationY(rectTop + frame.taskTop);
            float scale=Math.max(.0001f,frame.taskScale);
            int clipTop=Math.max(0,Math.min(rectH,(int)Math.floor(-frame.taskTop/scale)));
            int clipBottom=Math.max(clipTop,Math.min(rectH,
                    (int)Math.ceil((rectH-frame.taskTop)/scale)));
            upper.view.setClipBounds(new Rect(0,clipTop,rectW,clipBottom));
            if(topTransition!=null)topTransition.applyCollectionFrame(upper.view);
        }
        if(scene!=ACTIVE || !screenOn || keyguardLocked)return;
        boolean rolling=topRoll!=null && topRoll.rolling();
        topBar.setVisibility(rolling || !topRoll.showingTask()?View.VISIBLE:View.INVISIBLE);
        topTaskPane.setVisibility(rolling || topRoll.showingTask()?View.VISIBLE:View.INVISIBLE);
        if (frameViews[SLOT_TOP] != null) {
            // Top window double stroke, same as cells: it existed but the
            // top pane/clip was brought to front over it, so the settled
            // top window showed no border (v1.0.17). Follow the roll
            // transform and stay on top of the pane.
            View topFrame = frameViews[SLOT_TOP];
            topFrame.setPivotY(0f);
            topFrame.setScaleY(Math.max(.0001f, frame.taskScale));
            topFrame.setTranslationY(frame.taskTop);
            topFrame.setVisibility(
                    rolling || topRoll.showingTask() ? View.VISIBLE : View.INVISIBLE);
            if (topFrame.getVisibility() == View.VISIBLE && root != null
                    && root.indexOfChild(topFrame) != root.getChildCount() - 1)
                topFrame.bringToFront();
        }
        updateCellSurfaceVisibility(upper);
    }

    static int topGestureHeight() {
        int[] bounds=topGestureBounds();
        return bounds==null?0:bounds[3]-bounds[1];
    }

    static int[] topGestureBounds() {
        MiStepHost h=sInstance;
        if(h==null || !hostSceneActive() || h.suspendRequested || h.topTransition!=null)return null;
        boolean ready=h.topReady() || (h.sideDismiss!=null && h.sideDismissSlot==h.slots[SLOT_TOP]
                && h.sideDismiss.isTracking());
        if(!ready)return null;
        if(h.layout.tabletLandscape) return h.slots[SLOT_TOP].rect;
        return new int[]{0,0,h.screenW,h.layout.topStrip};
    }

    static String topGestureBlockReason() {
        MiStepHost h=sInstance;
        if(h==null) return "no-host";
        return "scene="+h.scene+" screenOn="+h.screenOn+" locked="+h.keyguardLocked
                +" transferBusy="+h.transferBusy+" promotion="+(h.promotion!=null)
                +" cellMotion="+(h.cellMotion!=null)+" entering="+h.workspaceEntering
                +" suspendReq="+h.suspendRequested+" transition="+(h.topTransition!=null)
                +" topFace="+h.topFace+" occupied="+h.slots[SLOT_TOP].occupied;
    }

    static int topGestureDirection() {
        MiStepHost h=sInstance;
        return h!=null && h.layout.tabletLandscape ? (h.layout.mainOnRight?-1:1) : 0;
    }

    static void requestTopBack(Object token) {
        MiStepHost h=sInstance;
        if(h==null || !h.layout.tabletLandscape || token==null || h.slots[SLOT_TOP].still
                || !token.equals(topDismissToken()))return;
        try { MiStepTopBack.request(h.ctx,token); log("tablet inner-edge back requested"); }
        catch(Throwable error) {log("tablet inner-edge back unavailable: "+error);}
    }

    private static int topDismissWidth(MiStepHost h) {
        int[] bounds=h.slots[SLOT_TOP].rect;
        return h.layout.tabletLandscape && bounds!=null ? bounds[2]-bounds[0] : h.screenW;
    }

    static boolean topDismissDirectionAllowed(float dx) {
        return Float.isFinite(dx) && dx!=0;
    }

    /* A visible real task lease remains authoritative throughout the gesture. */
    static Object topDismissToken() {
        MiStepHost h=sInstance;
        if(h==null || !h.topReady() || h.suspendRequested || h.topTransition!=null
                || !h.topFace || (!h.layout.tabletLandscape && h.topRoll.rolling()) || h.sideDismiss!=null)return null;
        Slot upper=h.slots[SLOT_TOP];
        TopTaskState.Key owner=h.topTaskState.owner();
        if(!upper.occupied || upper.parked || upper.frozen || upper.promoting || upper.launching
                || upper.closing || upper.view==null || upper.taskToken==null || owner==null
                || owner.taskId!=upper.taskId || !owner.token.equals(upper.taskToken)
                || !h.controllerOwns(upper,upper.taskId,upper.taskToken))return null;
        for(Slot slot:h.slots)if(slot.launching || slot.promoting || slot.closing)return null;
        return upper.taskToken;
    }

    static boolean beginTopDismiss(float dx,Object token) {
        MiStepHost h=sInstance;
        if(h!=null && h.slots[SLOT_TOP].still)return false;
        if(token==null || !token.equals(topDismissToken()) || !topDismissDirectionAllowed(dx))return false;
        final Slot upper=h.slots[SLOT_TOP];
        final long binding=upper.taskEpoch,epoch=h.sceneEpoch;
        final int taskId=upper.taskId;
        final View hostRoot=h.root;
        final TopTaskState.Key key=h.topTaskState.owner();
        final boolean intoMain=h.layout.tabletLandscape && dx*topGestureDirection()<0;
        h.topDismissDx=dx;h.topDismissDirection=Math.signum(dx);
        h.transferBusy=true;upper.promoting=true;
        try {
            final MiStepSideDismiss[] run=new MiStepSideDismiss[1];
            Runnable release=()->{
                run[0].close();
                if(h.sideDismiss==run[0]) {h.sideDismiss=null;h.sideDismissSlot=null;}
                if(h.root==hostRoot && h.sceneEpoch==epoch) {
                    h.updateHint(upper);h.updateTouchRegion(upper);hostRoot.invalidate();
                }
                h.finishPendingSuspend();
            };
            run[0]=new MiStepSideDismiss(hostRoot,upper.view,
                    h.topDismissDirection*(topDismissWidth(h)+HyperOsStyle.dp(h.ctx,8f)),
                    ()->h.root==hostRoot && h.sceneEpoch==epoch && h.scene==ACTIVE && h.screenOn
                            && !h.keyguardLocked && !h.suspendRequested && h.isActive(upper)
                            && upper.taskEpoch==binding && upper.taskId==taskId && token.equals(upper.taskToken),
                    reachedEdge->{
                        if(!reachedEdge) {
                            if(upper.taskEpoch==binding && upper.taskId==taskId)upper.promoting=upper.frozen;
                            h.transferBusy=false;release.run();return;
                        }
                        final TopCandidate covered=intoMain?h.currentTopCandidate():null;
                        Runnable handback=()->h.returnToSystem(upper,intoMain,
                                intoMain && h.topTransition!=null,()->{
                            h.topTaskState.release(key,true);
                            if(upper.taskEpoch==binding && upper.taskId==taskId)h.clearSlot(upper);
                            h.topOriginalSlot=null;h.topFromMain=false;
                            if(intoMain) {
                                h.tabletReturnedTop=key;
                                h.tabletCoveredMain=covered!=null && !covered.key.equals(key)?covered:null;
                            } else h.preferMainAfterTopChange();
                            log("upper horizontal swipe handed back task="+taskId+" front="+intoMain);
                            if(intoMain)h.revealTopTaskTransition();
                            release.run();
                        },error->{
                            h.cancelTopTaskTransition();
                            log("upper horizontal handback stopped; binding retained: "+error);release.run();
                        });
                        if(!intoMain) {handback.run();return;}
                        int[] bounds=upper.rect;
                        TopTaskReturnPolicy.RevealFrame initial=TopTaskReturnPolicy.tabletPushFrame(
                                upper.view.getX(),upper.view.getY(),bounds[2]-bounds[0],bounds[3]-bounds[1],
                                h.layout.mainOffsetX,h.layout.mainOffsetY,h.layout.mainScale,h.screenW,h.screenH);
                        if(!h.startLiveMainRevealTransition(handback,initial))handback.run();
                    },MiStepHost::log);
            h.sideDismiss=run[0];h.sideDismissSlot=upper;
            MiStepClipboard.get(h.ctx).close();MiStepScanner.closeImmediately();
            run[0].follow(dx);
            return true;
        } catch(Throwable error) {
            if(h.sideDismiss!=null && h.sideDismissSlot==upper) {
                h.sideDismiss.close();h.sideDismiss=null;h.sideDismissSlot=null;
            }
            h.transferBusy=false;upper.promoting=upper.frozen;
            log("upper horizontal preparation stopped: "+error);h.finishPendingSuspend();return false;
        }
    }

    static void moveTopDismiss(float dx) {
        MiStepHost h=sInstance;
        if(h!=null && h.sideDismiss!=null && h.sideDismissSlot==h.slots[SLOT_TOP]) {
            h.topDismissDx=dx;h.sideDismiss.follow(dx);
        }
    }

    static void endTopDismiss(boolean cancelled) {
        MiStepHost h=sInstance;
        if(h==null || h.sideDismiss==null || h.sideDismissSlot!=h.slots[SLOT_TOP])return;
        boolean commit=!cancelled && Math.signum(h.topDismissDx)==h.topDismissDirection
                && Math.abs(h.topDismissDx)>=Math.max(topDismissWidth(h)*.22f,HyperOsStyle.dp(h.ctx,72f));
        h.sideDismiss.settle(commit);
    }

    static boolean beginTopGesture() {
        MiStepHost h=sInstance;
        if(h==null || h.layout.tabletLandscape || topGestureHeight()==0)return false;
        if(!h.topRoll.rolling())h.prepareLiveTopRoll();
        h.topSelectionPending=!h.topFace;
        MiStepClipboard.get(h.ctx).close(); MiStepScanner.closeImmediately();
        h.topRoll.beginGesture();
        return true;
    }

    static void moveTopGesture(float displacement, long time) {
        MiStepHost h=sInstance;
        if(h!=null && h.topRoll!=null)h.topRoll.moveGesture(displacement,time);
    }

    static void endTopGesture(boolean cancelled) {
        MiStepHost h=sInstance;
        if(h!=null && h.topRoll!=null)h.topRoll.finishGesture(cancelled);
    }

    /** v1.0.63: bottom pill "Mi Step" title toggles the top window.
     *  It already opened the top face; now a second tap flips back
     *  through the same settled(false) path as the two-finger flip,
     *  so still/occupied top tasks keep their existing semantics.
     *  Tablet landscape keeps the old open-only behaviour. */
    private void toggleTopFace() {
        if (layout.tabletLandscape || !topFace) { openTopFace(true); return; }
        if (!topReady() || topRoll.rolling() || topTransition != null) return;
        MiStepClipboard.get(ctx).close(); MiStepScanner.closeImmediately();
        topSelectionPending = false; prepareLiveTopRoll(); topRoll.show(false);
        log("top face toggle close via pill title");
    }

    private void openTopFace(boolean manual) {
        if(!topReady() || topRoll.rolling() || topTransition!=null)return;
        if(topFace) {if(!slots[SLOT_TOP].occupied)showTopCandidates(); return;}
        MiStepClipboard.get(ctx).close(); MiStepScanner.closeImmediately();
        topSelectionPending=manual; prepareLiveTopRoll(); topRoll.show(true);
    }

    private void topRollSettled(boolean taskFace) {
        if(root==null || scene!=ACTIVE || !screenOn || keyguardLocked){refreshHostTouchRegion();return;}
        if(layout.tabletLandscape) {
            topFace=true;topSelectionPending=false;
            // The drawer owns its visibility until its current animation settles.
            updateTopTaskGeometry();updateHint(slots[SLOT_TOP]);root.requestLayout();refreshHostTouchRegion();return;
        }
        topFace=taskFace; topFaceGeneration++;
        topBar.setVisibility(taskFace?View.INVISIBLE:View.VISIBLE);
        // The empty SurfaceView can still clear its old hole while Shell finishes returning.
        // Paint the restored controls after it, including the now full-width adaptive hole.
        if(!taskFace)topBar.bringToFront();
        topTaskPane.setVisibility(taskFace?View.VISIBLE:View.INVISIBLE);
        if(!taskFace) {

            Slot upper=slots[SLOT_TOP];
            if(upper.occupied && upper.still) {
                // Face flip keeps still: never hand the hidden task back.
                log("upper still retained across face flip task=" + upper.taskId);
            } else if(upper.occupied) {
                Boolean mainOccupied=mainTaskOccupiedBeside(upper.taskId);
                boolean occupiedOrUnknown=mainOccupied==null || mainOccupied;
                if(TopTaskReturnPolicy.keepUpperTask(occupiedOrUnknown)) {
                    log("upper task retained in landscape TaskView while main is occupied or unknown task="
                            +upper.taskId);
                } else if(TopTaskReturnPolicy.liveCenterReveal(false,topFromMain,topOriginalSlot==null)) {
                    if(!startLiveMainRevealTransition(
                            ()->releaseTopTask(false,true,null,true)))
                        releaseTopTask(false,true,null);
                } else releaseTopTask(false,true,null);
            }
        } else if(!slots[SLOT_TOP].occupied) {
            showTopCandidates();
        }
        topSelectionPending=false;
        updateHint(slots[SLOT_TOP]); root.requestLayout(); refreshHostTouchRegion();
        scheduleAllStillSuppress("top-face-flip");
    }

    private TopCandidate candidate(Object info, Slot source) {
        LiveTask task=new LiveTask(info);
        TopTaskState.Key key=new TopTaskState.Key(task.id,XposedHelpers.getIntField(info,"userId"),task.token);
        Boolean directed=topDirections.get(key);
        boolean landscape=directed!=null?directed:configurationOrientationOf(info)==2
                || FullscreenRotationPolicy.requestsLandscape(requestedOrientationOf(info));
        return new TopCandidate(task,key,source,landscape);
    }

    private TopCandidate currentTopCandidate() {
        try {
            LiveTask task=findMainTask();
            Object info=task==null?null:rootInfo(task);
            return ordinaryRoot(info,1) && mainTaskVisible(info)?candidate(info,null):null;
        } catch(Throwable unavailable) {log("upper current candidate unavailable: "+unavailable);return null;}
    }

    private void showTopCandidates() {
        if(topTaskPane==null || !topFace || !topReady())return;
        topTaskPane.occupied(slots[SLOT_TOP].occupied && !slots[SLOT_TOP].parked && !slots[SLOT_TOP].still);
        root.requestLayout();
    }

    private Boolean mainTaskOccupiedBeside(int upperTaskId) {
        try {
            LiveTask mainTask=findMainTask();
            return mainTask!=null && mainTask.id!=upperTaskId;
        } catch(Throwable unavailable) {
            log("upper return cannot confirm main task: "+unavailable);
            return null;
        }
    }

    private void replaceTopTask(TopCandidate candidate) {
        if(!topReady())return;
        if(candidate.key.equals(topTaskState.owner())) {topTaskPane.occupied(true);root.requestLayout();return;}
        if(slots[SLOT_TOP].occupied)releaseTopTask(false,true,()->claimTopTask(candidate,true));
        else claimTopTask(candidate,true);
    }

    private void claimTopTask(TopCandidate selected, boolean manual) {
        claimTopTask(selected, manual, null, null);
    }

    /**
     * Claim with exactly-once completion callbacks (drag swap chains
     * its next step / rollback on these; every early return, refusal
     * and async failure must fire failure, never stall the chain).
     */
    private void claimTopTask(TopCandidate selected, boolean manual,
                              Runnable onSuccess, Runnable onFailure) {
        java.util.concurrent.atomic.AtomicBoolean done =
                new java.util.concurrent.atomic.AtomicBoolean();
        Runnable success = () -> {
            if (done.compareAndSet(false, true) && onSuccess != null) onSuccess.run();
        };
        Runnable failure = () -> {
            if (done.compareAndSet(false, true) && onFailure != null) onFailure.run();
        };
        if(!manual || !topReady() || !topFace || slots[SLOT_TOP].occupied) {cancelTopTaskTransition();failure.run();return;}
        try {
            Object fresh=rootInfo(selected.task);
            if(fresh==null || XposedHelpers.getIntField(fresh,"userId")!=selected.key.userId) {cancelTopTaskTransition();failure.run();return;}
            if(selected.source==null && (!ordinaryRoot(fresh,1) || !mainTaskVisible(fresh))) {cancelTopTaskTransition();failure.run();return;}
            if(selected.source!=null && (!ordinaryRoot(fresh,6) || !controllerOwns(selected.source,selected.task.id,selected.task.token))) {cancelTopTaskTransition();failure.run();return;}
            TopCandidate checked=candidate(fresh,selected.source);
            TopTaskState.Ticket ticket=topTaskState.request(checked.key,sceneEpoch,true,checked.landscape,manual,selected.source==null);
            if(ticket==null) {cancelTopTaskTransition();failure.run();return;}
            if (selected.source != null) markStillTransferring(selected.source);
            topTaskPane.message("正在接入原任务…");
            if(selected.source==null)adoptTopTask(checked,ticket,true,success,failure);
            else returnToSystem(selected.source,false,()->{
                if(!topTaskState.current(ticket,sceneEpoch)) {topTaskState.cancel(ticket);finishPendingSuspend();failure.run();return;}
                clearSlot(selected.source);
                adoptTopTask(checked,ticket,false,success,failure);
            },error->{topTaskState.cancel(ticket);topTaskPane.message("原窗口保持："+error);finishPendingSuspend();failure.run();});
        } catch(Throwable error) {cancelTopTaskTransition();log("upper admission stopped: "+error);topTaskPane.message("接入未完成，原任务保持");failure.run();}
    }

    private void adoptTopTask(TopCandidate selected, TopTaskState.Ticket ticket, boolean fromMain,
                              Runnable onSuccess, Runnable onFailure) {
        if(!topTaskState.current(ticket,sceneEpoch)) {cancelTopTaskTransition();if(onFailure!=null)onFailure.run();return;}
        prepareTopViewport(selected,()->adoptTopTaskPrepared(selected,ticket,fromMain,onSuccess,onFailure),
                error->topAdoptionFailed(selected,ticket,error,onFailure));
    }

    private void prepareTopViewport(TopCandidate selected,Runnable ready,Consumer<String> failure) {
        final java.util.concurrent.atomic.AtomicBoolean completed=new java.util.concurrent.atomic.AtomicBoolean();
        final Runnable timeout=()->{
            if(completed.compareAndSet(false,true))failure.accept("窗口信息准备超时");
        };
        try {
            android.os.Bundle row=new android.os.Bundle();
            row.putBinder("owner",desktopSceneOwner);
            row.putBinder("task",(android.os.IBinder)XposedHelpers.callMethod(selected.task.token,"asBinder"));
            row.putInt("taskId",selected.key.taskId);row.putInt("userId",selected.key.userId);
            row.putParcelable("bounds",logicalBounds(slots[SLOT_TOP]));
            main.postDelayed(timeout,1500L);
            ctx.sendOrderedBroadcast(new Intent(MiStepDesktopLaunchBridge.PREPARE_TOP).setPackage("android")
                    .putExtra("state",row),android.Manifest.permission.WRITE_SECURE_SETTINGS,
                    new BroadcastReceiver() {
                        @Override public void onReceive(Context c,Intent intent) {
                            if(!completed.compareAndSet(false,true))return;
                            main.removeCallbacks(timeout);
                            if(getResultCode()==-1)ready.run();else failure.accept("窗口信息准备被拒绝");
                        }
                    },main,0,null,null);
        } catch(Throwable error) {
            main.removeCallbacks(timeout);
            if(completed.compareAndSet(false,true))failure.accept("窗口信息准备失败："+error);
        }
    }

    private void adoptTopTaskPrepared(TopCandidate selected, TopTaskState.Ticket ticket, boolean fromMain,
                                      Runnable onSuccess, Runnable onFailure) {
        if(!topTaskState.current(ticket,sceneEpoch)) {cancelTopTaskTransition();if(onFailure!=null)onFailure.run();return;}
        adoptExisting(slots[SLOT_TOP],selected.task,fromMain,()->{
            if(!topTaskState.commit(ticket,sceneEpoch)) {releaseTopTask(false,false,null);if(onFailure!=null)onFailure.run();return;}
            topOriginalSlot=selected.source;topFromMain=fromMain;
            topTaskPane.occupied(true);
            updateTopTaskGeometry();applyFullscreenBounds(slots[SLOT_TOP]);applySlotScale(slots[SLOT_TOP]);
            publishDesktopSideTasks();
            root.requestLayout();
            log("upper task admitted task="+selected.key.taskId+" user="+selected.key.userId+" original="+(selected.source==null?"main":selected.source.index));
            restoreTabletCoveredMain(selected.key);
            revealTopTaskTransition();
            preferMainAfterTopChange();
            finishPendingSuspend();
            if(onSuccess!=null)onSuccess.run();
        },error->topAdoptionFailed(selected,ticket,error,onFailure));
    }

    private void topAdoptionFailed(TopCandidate selected,TopTaskState.Ticket ticket,String error,
                                   Runnable onFailure) {
            cancelTopTaskTransition();
            topTaskState.cancel(ticket);topTaskPane.message("横屏接入失败，正在归还原任务");
            log("upper adoption failed: "+error);
            Slot origin=selected.source;
            // Failure fires only after the origin restore attempt, so a
            // chained rollback sees the settled occupancy.
            Runnable done=()->{finishPendingSuspend();if(onFailure!=null)onFailure.run();};
            if(origin!=null && !origin.occupied && topReady() && !suspendRequested)
                adoptExisting(origin,selected.task,done,failure->{log("upper original slot restore: "+failure);done.run();});
            else done.run();
    }

    private void restoreTabletCoveredMain(TopTaskState.Key collected) {
        final TopCandidate covered=tabletCoveredMain;
        boolean returning=collected.equals(tabletReturnedTop);
        tabletCoveredMain=null;tabletReturnedTop=null;
        if(!layout.tabletLandscape || !returning || covered==null)return;
        final long epoch=sceneEpoch;
        executeOnShell(()->{
            if(scene!=ACTIVE || sceneEpoch!=epoch || suspendRequested
                    || !collected.equals(topTaskState.owner()))return;
            try {
                Object fresh=rootInfo(covered.task);
                if(!covered.task.matches(fresh) || !ordinaryRoot(fresh,1)
                        || XposedHelpers.getIntField(fresh,"userId")!=covered.key.userId
                        || isSideToken(covered.task.token))return;
                Object wct=Class.forName("android.window.WindowContainerTransaction")
                        .getDeclaredConstructor().newInstance();
                XposedHelpers.callMethod(wct,"setHidden",covered.task.token,false);
                XposedHelpers.callMethod(wct,"reorder",covered.task.token,true);
                if(applyWct("tablet-top-covered-main",wct))
                    log("tablet covered main restored task="+covered.key.taskId);
            } catch(Throwable unavailable) {log("tablet covered main no longer available: "+unavailable);}
        });
    }

    private void releaseTopTask(boolean front, boolean dismissed, Runnable after) {
        releaseTopTask(front,dismissed,after,false);
    }

    private void releaseTopTask(boolean front, boolean dismissed, Runnable after,
            boolean liveMainReveal) {
        if (front && topTransition != null) return;
        final Slot upper=slots[SLOT_TOP];
        final long binding=upper.taskEpoch;
        final int taskId=upper.taskId;
        final Object token=upper.taskToken;
        java.util.function.BooleanSupplier stillBound = () -> upper.taskEpoch == binding
                && upper.taskId == taskId && java.util.Objects.equals(upper.taskToken, token);
        // Explicit returns roll the real TOP and control faces before changing the task's mode.
        if(front && topReady() && slots[SLOT_TOP].occupied
                && !slots[SLOT_TOP].promoting && !suspendRequested
                && startLiveMainRevealTransition(()->{
                    if (!stillBound.getAsBoolean()) {
                        cancelTopTaskTransition();
                        return;
                    }
                    final MiStepTopTaskTransition bridge = topTransition;
                    Runnable handBack = () -> {
                        if (topTransition != bridge) {
                            if (topTransition == null && topReady() && topFace)
                                topRoll.reset(true);
                            return;
                        }
                        if (!stillBound.getAsBoolean()) {
                            cancelTopTaskTransition();
                            if (topReady() && topFace) topRoll.reset(true);
                            return;
                        }
                        releaseTopTaskNow(front, dismissed, after, true);
                    };
                    if (topFace && !layout.tabletLandscape) {
                        prepareLiveTopRoll();
                        topRoll.show(false, handBack);
                    } else handBack.run();
                }))return;
        releaseTopTaskNow(front,dismissed,after,liveMainReveal);
    }

    private void releaseTopTaskNow(boolean front, boolean dismissed, Runnable after) {
        releaseTopTaskNow(front,dismissed,after,false);
    }

    private void releaseTopTaskNow(boolean front, boolean dismissed, Runnable after,
            boolean liveMainReveal) {
        Slot upper=slots[SLOT_TOP];
        if(!upper.occupied) {cancelTopTaskTransition();if(after!=null)after.run();return;}
        if(scene!=ACTIVE || promotion!=null || transferBusy || upper.promoting) {cancelTopTaskTransition();return;}
        final LiveTask task=new LiveTask(upper);
        final TopTaskState.Key key=topTaskState.owner();
        final Slot origin=topOriginalSlot;
        boolean mainOccupied=false;
        if(front && topFace && topRoll!=null) {
            try {
                LiveTask mainTask=findMainTask();
                mainOccupied=mainTask!=null && mainTask.id!=task.id;
            } catch(Throwable unavailable) { log("upper return main task unavailable: "+unavailable); }
        }
        final boolean animateBackToMain=TopRollMotion.shouldAnimateBackToMain(mainOccupied);
        boolean returnFront=front;
        try { if(topFromMain && origin==null && findMainTask()==null)returnFront=true; } catch(Throwable ignored){}
        final boolean bringingFront=returnFront;
        if (upper.still && bringingFront) resumeStill(upper, true);
        else if (upper.still && !front) markStillTransferring(upper);
        returnToSystem(upper,bringingFront,liveMainReveal,()->{
            topTaskState.release(key,dismissed);clearSlot(upper);topOriginalSlot=null;
            Runnable finish=()->{
                if(front && topFace && topRoll!=null) {
                    if(topTransition!=null) {topRoll.reset(false);topRollSettled(false);}
                    else if(animateBackToMain) {prepareLiveTopRoll();topRoll.show(false);}
                    else {topRoll.reset(false);topRollSettled(false);}
                }
                revealTopTaskTransition();
                if(after!=null)after.run();finishPendingSuspend();
            };
            if(!front && origin!=null && isActive(origin) && !origin.occupied && scene==ACTIVE)
                adoptExisting(origin,task,finish,error->{
                    dropStillRecord(task.token, "upper-return-adopt-failed");
                    log("upper return original unavailable: "+error);finish.run();});
            else {
                if (!front) dropStillRecord(task.token, "upper-returned-background");
                finish.run();
            }
            log("upper task returned alive="+task.id+" front="+bringingFront+" dismissed="+dismissed);
        },error->{
            cancelTopTaskTransition();
            if (front && liveMainReveal && topFace && topRoll != null && !layout.tabletLandscape)
                topRoll.reset(true);
            topTaskPane.message("收回未确认，保留原任务："+error);
            if(!topFace) {topFace=true;topBar.setVisibility(View.INVISIBLE);topTaskPane.setVisibility(View.VISIBLE);}
            updateHint(upper);root.requestLayout();log("upper return stopped: "+error);finishPendingSuspend();
        });
    }

    static void onTopTaskState(Intent intent) {
        MiStepHost host=sInstance;
        if(host==null)return;
        final int taskId=intent.getIntExtra("task",-1), userId=intent.getIntExtra("user",-1);
        final Object token=intent.getParcelableExtra("token");
        final boolean landscape=intent.getBooleanExtra("landscape",false);
        if(taskId<0 || userId<0 || token==null)return;
        host.main.post(()->host.topTaskDirection(new TopTaskState.Key(taskId,userId,token),landscape));
    }

    private void topTaskDirection(TopTaskState.Key key, boolean landscape) {
        if(root==null || !supportsTaskUser(key.userId))return;
        topDirections.put(key,landscape);
        if(topDirections.size()>64)topDirections.keySet().removeIf(item->!item.equals(topTaskState.owner()) && !item.equals(key));
        topTaskState.observe(key,landscape);
        // Observe only. A direction change never opens the upper face or claims a task.
    }

    /** Default focus at admission only; later explicit top touches use native focus. */
    private void preferMainAfterTopChange() {
        final long epoch=sceneEpoch;
        executeOnShell(()->{
            if(epoch!=sceneEpoch || scene!=ACTIVE || suspendRequested || !screenOn || keyguardLocked)return;
            try {
                for(Object info:rootInfos())if(XposedHelpers.getBooleanField(info,"isFocused")
                        && windowModeOf(info)!=1 && !isSideToken(XposedHelpers.getObjectField(info,"token")))return;
                LiveTask target=findMainTask();
                if(target==null)target=existingHomeTask();
                Object info=rootInfo(target);
                if(info==null || windowModeOf(info)!=1 || !XposedHelpers.getBooleanField(info,"isVisible"))return;
                Object service=XposedHelpers.callStaticMethod(Class.forName("android.app.ActivityTaskManager"),"getService");
                XposedHelpers.callMethod(service,"setFocusedTask",target.id);
                log("upper default main focus task="+target.id);
            } catch(Throwable error) {log("upper main focus unavailable: "+error);}
        });
    }

    private void createNext(final int index) {
        if (index >= SLOT_COUNT) {
            configureTabletTools();
            log("TaskViews ready cells="+layout.cellCount+" interactive=1; system main has no TaskView");
            requestCompaction();
            return;
        }
        Slot owner = slots[index];
        ShellCompat.createTaskView(factory, ctx, executor, taskView ->
                main.post(() -> onTaskViewCreated(owner, taskView, true)));
    }

    private boolean onTaskViewCreated(Slot slot, Object taskViewObj, boolean next) {
        final int index = slot.index;
        boolean attached = false;
        try {
            View view = (View) taskViewObj;
            slot.view = view;
            slot.controller = ShellCompat.taskViewController(view);
            slot.rect = slotBounds(slot);

            Object listener = makeListener(index);
            XposedHelpers.callMethod(view, "setListener", executor, listener);

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    slot.rect[2] - slot.rect[0], slot.rect[3] - slot.rect[1]);
            if (!boundsHooksReady) throw new IllegalStateException("logical bounds hooks unavailable");
            // ViewGroup clipping does not constrain separately composed task surfaces.
            XposedHelpers.callMethod(view,"setEnableSurfaceClipping",true);
            if (index != SLOT_TOP && view instanceof android.view.SurfaceView) {
                // TaskView renders task leashes as children, not in its opaque buffer.
                // Do not expose SurfaceView's opaque resize colour between real frames.
                ((android.view.SurfaceView) view).getHolder().setFormat(PixelFormat.TRANSLUCENT);
            }
            if (slot.sideRow >= 0 && index >= CELL_SLOT_COUNT) view.setVisibility(View.INVISIBLE);
            if(index==SLOT_TOP) {
                // Compose the original TOP surface above the host instead of punching a hole
                // through the other live face. Set before attach; keep the native task parent.
                XposedHelpers.callMethod(view,"setZOrderOnTop",true);
                (layout.tabletLandscape?root:topLiveClip).addView(view,lp);
            } else (sideInputViewport == null ? root : sideInputViewport).addView(view, lp);
            applyRect(slot);
            ensureCellBackground(slot);

            if(index==SLOT_TOP) {
                createTopTaskControls();
                updateHint(slot); updateTouchRegion(slot);
                log("upper landscape TaskView ready");
                createNext(index+1);
                return true;
            }
            slot.hint = makeEmptyHint();
            slot.hint.setOnClickListener(v -> { if (!taskCellsCovered) onSlotTapped(slot.index); });
            (sideInputViewport == null ? root : sideInputViewport).addView(slot.hint, hintParams(slot));
            // 修：hint 在 applyRect 之后才创建，之前一直停在 (0,0)（屏幕上左上角那个多余的加号）。
            applyRect(slot);
            updateHint(slot);

            if (workspaceAlpha < 1f) setWorkspaceAlpha(workspaceAlpha);

            view.setOnClickListener(v -> { if (!taskCellsCovered) onSlotTapped(slotIndexOfView(v)); });
            view.setOnTouchListener((v, e) -> canRender(slot) && scene == ACTIVE && onSlotTouch(slot.index, e));
            updateTouchRegion(slot);
            log("slot " + index + " attached rect=" + java.util.Arrays.toString(slot.rect));
            attached = true;
        } catch (Throwable t) {
            log("onTaskViewCreated slot=" + index + " FAILED: " + t);
            XposedBridge.log(t);
        }
        if (next) createNext(index + 1);
        return attached;
    }

    private TextView makeEmptyHint() {
        TextView tv = new TextView(ctx) {
            private final android.graphics.Paint plus = new android.graphics.Paint(
                    android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(android.graphics.Canvas canvas) {
                super.onDraw(canvas);
                if (length() != 0) return;
                drawEmptyCellPlus(canvas, getWidth(), getHeight(), getCurrentTextColor(), plus);
            }
        };
        // SurfaceView clears a hole through the host. Paint above that hole while empty.
        tv.setBackground(HyperOsStyle.topBackground(ctx));
        tv.setElevation(0f);
        tv.setClipToOutline(true);
        tv.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(),
                        layout != null && !layout.tabletLandscape
                                ? RenderGeometry.radius(RenderGeometry.CELL_RADIUS, screenW)
                                : HyperOsStyle.dp(ctx, HyperOsStyle.CELL_RADIUS_DP));
            }
        });
        tv.setText("");
        tv.setTextColor(layout != null && !layout.tabletLandscape
                ? RenderGeometry.PLUS : HyperOsStyle.textSecondary(ctx));
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 38f);
        tv.setTypeface(android.graphics.Typeface.create(
                "sans-serif-light", android.graphics.Typeface.NORMAL));
        tv.setGravity(Gravity.CENTER);
        tv.setContentDescription("空白窗口，点按添加应用");
        return tv;
    }

    private void drawEmptyCellPlus(android.graphics.Canvas canvas, int width, int height,
            int color, android.graphics.Paint plus) {
        plus.setColor(color);
        plus.setStrokeWidth(HyperOsStyle.dp(ctx, 1.25f));
        plus.setStrokeCap(android.graphics.Paint.Cap.ROUND);
        float x = width * .5f, y = height * .5f;
        float radius = HyperOsStyle.dp(ctx, 10f);
        canvas.drawLine(x - radius, y, x + radius, y, plus);
        canvas.drawLine(x, y - radius, x, y + radius, plus);
    }

    private FrameLayout.LayoutParams hintParams(Slot slot) {
        return new FrameLayout.LayoutParams(
                slot.rect[2] - slot.rect[0], slot.rect[3] - slot.rect[1]);
    }

    /**
     * Undo applyStillHint (v1.0.44): still set text=" ", transparent
     * colour and the snapshot background; the top slot never restored
     * any of it, so the empty top window lost its centre "+" (the
     * plus only draws when text is empty) after a still task left it.
     */
    private void restoreEmptyHint(Slot slot) {
        if (slot.hint == null) return;
        slot.hint.setClickable(true);
        if (slot.hint.getBackground() instanceof StillDrawable) {
            // Force the glass back even while occupied (hint hidden):
            // refreshEmptyHintBackdrop skips occupied slots, which
            // would leave the stale snapshot for the next empty state.
            if (layout != null && !layout.tabletLandscape && slot.rect != null)
                slot.hint.setBackground(slot.index == SLOT_TOP
                        ? topGlass(slot.rect[0], slot.rect[1])
                        : cellGlass(slot.rect[0], slot.rect[1]));
            else slot.hint.setBackground(HyperOsStyle.topBackground(ctx));
        }
        refreshEmptyHintBackdrop(slot);
        if (slot.hint instanceof TextView) {
            TextView label = (TextView) slot.hint;
            boolean parked = slot.parked && slot.index != SLOT_TOP;
            label.setText(parked ? "恢复" : "");
            label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP,
                    parked ? 15f : 38f);
            label.setTextColor(parked ? HyperOsStyle.accent(ctx)
                    : layout != null && !layout.tabletLandscape
                            ? RenderGeometry.PLUS : HyperOsStyle.textSecondary(ctx));
            label.setContentDescription(parked ? "已保留的窗口，点按恢复"
                    : slot.index == SLOT_TOP ? "空白窗口，点按添加主屏应用"
                            : "空白窗口，点按添加应用");
            label.invalidate();
        }
    }

    /** 空格子显示"+"提示；有任务时隐藏。 */
    private void updateHint(Slot slot) {
        syncStillFlag(slot);
        if (slot.index != SLOT_TOP && slot.hint != null)
            LiveSwapVisualLease.writeAlpha(slot.hint, taskCellsCovered ? 0f : workspaceAlpha);
        if (!presentsSlot(slot)) {
            if(slot.hint!=null)slot.hint.setVisibility(View.GONE);
            updateCellSurfaceVisibility(slot);
            return;
        }
        if(slot.index==SLOT_TOP) {
            ensureCellBackground(slot); updateCellSurfaceVisibility(slot);
            if (slot.still || stillVisualHold(slot)) applyStillHint(slot);
            else restoreEmptyHint(slot);
            if(topTaskPane!=null)topTaskPane.occupied(slot.occupied && !slot.parked && !slot.still);
            refreshHostTouchRegion();
            return;
        }
        ensureCellBackground(slot);
        updateCellSurfaceVisibility(slot);
        if (slot.hint == null) {
            return;
        }
        if (slot.still || stillVisualHold(slot)) {
            applyStillHint(slot);
            return;
        }
        restoreEmptyHint(slot);
        slot.hint.setVisibility((slot.occupied && !slot.parked)
                || (sideCompacting && slot.sideRow >= 0) ? View.GONE : View.VISIBLE);
    }

    private boolean ownsCellPresentation(Slot slot) {
        // Shell owns the borrowed task parents until the whole handoff finishes.
        // clearSlot/bindTask is only a logical replacement during a native swap;
        // an independent hide here would blank the just-committed real task.
        // nativeCompleting: finishLiveHome clearSlot+restore ran while the
        // ticket was still promotion&&!cancelled, so the empty cell's hide
        // was skipped and never reconciled (black square wedges left behind
        // the rounded empty hint, v1.0.21 screenshot). Bindings are settled
        // by then; allow the reconcile.
        return !slot.promoting && !slot.launching && cellMotion == null
                && !(promotion != null && promotion.nativeSwap && !promotion.cancelled
                        && !promotion.nativeCompleting);
    }

    private boolean cellPresentationVisible(Slot slot) {
        boolean inViewport = sideScrolling && slot.sideRow >= 0 ? slot.sidePrepared : presentsSlot(slot);
        return inViewport && !(taskCellsCovered && slot.index != SLOT_TOP)
                && slot.occupied && !slot.parked && !slot.still && slot.taskToken != null
                && controllerOwns(slot, slot.taskId, slot.taskToken)
                && (slot.index!=SLOT_TOP || topFace
                        || (topRoll!=null && (topRoll.rolling() || topRoll.showingTask())));
    }

    /** The same gate owns normal updates, workspace fades and covered task cells. */
    private void updateCellSurfaceVisibility(Slot slot) {
        if (!ownsCellPresentation(slot)) return;
        // v1.0.58: callbacks after exit must never re-show a cell.
        boolean exited = scene == SUSPENDED
                || (scene == SUSPENDING && workspaceAlpha == 0f);
        boolean visible = !exited && cellPresentationVisible(slot);
        // An empty native container can be re-shown by SurfaceView's next position frame.
        // Its RenderNode must also be transparent; keep its surface alive for the next launch.
        if (slot.view != null) slot.view.setAlpha(visible ? 1f : 0f);
        Object surface = getSurfaceField(slot.controller, "mSurfaceControl");
        if (surface == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid"))) return;
        Object tx = null;
        try {
            tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
            if (visible) { // v1.0.23: radius in EVERY show txn; gate was consumed by hide calls
                // First visible frame must already be rounded: write the
                // leash radius in the SAME transaction that shows the
                // parent, never a frame earlier/later (v1.0.22).
                Object leash = getSurfaceField(slot.controller, "mTaskLeash");
                float radius = slotCornerRadius(slot)
                        / Math.max(0.05f, scaleFor(slot));
                if (leash != null) {
                    try { XposedHelpers.callMethod(tx, "setCornerRadius", leash, radius); }
                    catch (Throwable ignored) {}
                    try { XposedHelpers.callMethod(tx, "setShadowRadius", leash, 0f); }
                    catch (Throwable ignored) {}
                }
                if (slot.cellRevealGated) log("cell reveal slot=" + slot.index
                        + " leash=" + (leash != null) + " radius=" + radius);
            }
            boolean leashReady = !visible || !slot.cellRevealGated
                    || getSurfaceField(slot.controller, "mTaskLeash") != null;
            XposedHelpers.callMethod(tx, "setAlpha", surface,
                    visible && leashReady ? workspaceAlpha : 0f);
            XposedHelpers.callMethod(tx, visible && leashReady ? "show" : "hide", surface);
            XposedHelpers.callMethod(tx, "apply");
            if (visible && leashReady) slot.cellRevealGated = false;
            else if (visible) main.postDelayed(
                    () -> updateCellSurfaceVisibility(slot), 32L);
        } catch (Throwable error) { log("cell container visibility: " + error); }
        finally { closeSurfaceObject(tx, "close"); }
    }

    /** Open the destination hole while its opaque empty hint still covers it.
     * Native preparation owns show/hide; only make its eventual parent nontransparent.
     */
    private void prepareCellSurface(Slot slot, boolean gateReveal) {
        // v1.0.20 pre-created the backing, but the flash remained: at
        // prepare time the NEW task leash does not exist yet (launch) or
        // is still the fullscreen canonical leash (adopt), so no radius
        // could be written; WM then composited the square task surface
        // for the frames before onTaskCreated/checkAdoption reached
        // ensureCellBackground. v1.0.22: keep the parent surface hidden
        // (empty hint glass covers the cell) until updateCellSurface-
        // Visibility writes radius+show in one transaction. Live collect
        // passes gateReveal=false: its native animation owns the surface.
        ensureCellBackground(slot);
        Object surface = getSurfaceField(slot.controller, "mSurfaceControl");
        if (surface == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid"))) return;
        Object tx = null;
        try {
            tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
            if (gateReveal) {
                slot.cellRevealGated = true;
                if (slot.view != null) slot.view.setAlpha(0f);
                XposedHelpers.callMethod(tx, "setAlpha", surface, 0f);
                XposedHelpers.callMethod(tx, "hide", surface);
                log("cell reveal gated slot=" + slot.index);
            } else {
                if (slot.view != null) slot.view.setAlpha(1f);
                XposedHelpers.callMethod(tx, "setAlpha", surface, workspaceAlpha);
            }
            XposedHelpers.callMethod(tx, "apply");
        } catch (Throwable error) { log("cell destination preparation: " + error); }
        finally { closeSurfaceObject(tx, "close"); }
    }

    /** A host-owned backing stays inside the cell, below the real task, even for translucent apps. */
    private void ensureCellBackground(Slot slot) {
        // v1.0.56: never (re)create/show a backing while exited; ungated
        // callers resurrected the ghost rectangles after the exit fade.
        if (scene == SUSPENDED || (scene == SUSPENDING && workspaceAlpha == 0f)) {
            removeCellBackground(slot);
            return;
        }
        if (slot.sideRow >= 0 && slot.occupied && !slot.parked
                && slot.sidePrepared && !sideRowSettledInViewport(slot)
                && slot.cellBackground != null) {
            // v1.0.46: keep the existing backing through a page slide.
            // Removing it mid-slide and recreating it at settle popped
            // the wedges for one frame (the settle flash).
            return;
        }
        if ((!slot.occupied && !slot.launching && !slot.promoting) || slot.parked
                || (slot.sideRow >= 0 && !sideRowSettledInViewport(slot))) {
            // v1.0.43 wedge: paging mode used to skip the exact-backdrop
            // backing for every side row, so rounded corners exposed the
            // mismatched layer behind. Only skip while sliding/off-page;
            // settled in-viewport rows get the backing again (heartbeat
            // and page-settle both call here, key covers rect origin).
            removeCellBackground(slot);
            return;
        }
        if (wallpaperBackdrop != null) applyWallpaperBackdrops();
        if (root == null || slot.index <= SLOT_MAIN || slot.controller == null || slot.rect == null) {
            return;
        }
        Object parent = getSurfaceField(slot.controller, "mSurfaceControl");
        if (parent == null) return;
        int width = slot.rect[2] - slot.rect[0];
        int height = slot.rect[3] - slot.rect[1];
        int page = cellBackingColor(slot);
        // Buffer backing renders the exact global backdrop at this rect, so
        // the cache key must also cover wallpaper identity and rect origin
        // (side swap moves the crop; a stale buffer would show wrong pixels).
        int backingKey = page * 31 + System.identityHashCode(wallpaperBackdrop);
        backingKey = backingKey * 31 + slot.rect[0];
        backingKey = backingKey * 31 + slot.rect[1];
        if (parent == slot.cellBackgroundParent && width == slot.cellBackgroundWidth
                && height == slot.cellBackgroundHeight
                && backingKey == slot.cellBackgroundColor
                && slot.cellBackground != null) {
            // WM/TaskView relayout overwrites corner radius like it did the
            // main window (v1.0.12); reassert on every heartbeat pass.
            reassertCellCorner(slot, parent);
            if (slot.index == SLOT_TOP && slot.topStroke == null)
                ensureTopStroke(slot, parent, width, height);
            return;
        }
        removeCellBackground(slot);
        // Remember a failed attempt too: no allocation/log loop for the same surface generation.
        slot.cellBackgroundParent = parent;
        slot.cellBackgroundWidth = width;
        slot.cellBackgroundHeight = height;
        slot.cellBackgroundColor = backingKey;
        Object background = null;
        Object transaction = null;
        try {
            Object builder = Class.forName("android.view.SurfaceControl$Builder")
                    .getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(builder, "setName", "MiStepCellBacking" + slot.index);
            // v1.0.17 wedge rendering: a flat colour layer can never match
            // the gradient backdrop (pale wedge at every rounded corner of
            // side cells, top window and main). Render the exact global
            // backdrop into a buffer layer instead: same blurred wallpaper
            // bitmap, same screen coordinates, same MAIN_TINT/GLOBAL_ALPHA
            // composite as globalBacking, so the wedge pixels are identical
            // to the surrounding backdrop. Falls back to the flat sampled
            // colour only before the wallpaper arrives.
            boolean buffered = wallpaperBackdrop != null && !wallpaperBackdrop.isRecycled()
                    && !layout.tabletLandscape;
            if (buffered) {
                XposedHelpers.callMethod(builder, "setBufferSize", width, height);
                XposedHelpers.callMethod(builder, "setFormat", PixelFormat.RGBA_8888);
            } else {
                XposedHelpers.callMethod(builder, "setColorLayer");
            }
            XposedHelpers.callMethod(builder, "setParent", parent);
            background = XposedHelpers.callMethod(builder, "build");
            if (buffered) {
                android.view.Surface producer = (android.view.Surface)
                        android.view.Surface.class.getDeclaredConstructor(
                                Class.forName("android.view.SurfaceControl"))
                                .newInstance(background);
                android.graphics.Canvas canvas = producer.lockCanvas(null);
                try {
                    WallpaperCropDrawable exact = new WallpaperCropDrawable(
                            wallpaperBackdrop, screenW, screenH,
                            slot.rect[0], slot.rect[1],
                            HyperOsStyle.tintArgb(RenderGeometry.MAIN_TINT,
                                    RenderGeometry.GLOBAL_ALPHA));
                    exact.setBounds(0, 0, width, height);
                    exact.draw(canvas);
                } finally {
                    producer.unlockCanvasAndPost(canvas);
                }
                slot.cellBackgroundProducer = producer;
            }
            transaction = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            page = cellBackingColor(slot);
            if (!buffered) {
                XposedHelpers.callMethod(transaction, "setColor", background,
                        new float[]{android.graphics.Color.red(page) / 255f,
                                android.graphics.Color.green(page) / 255f,
                                android.graphics.Color.blue(page) / 255f});
            }
            XposedHelpers.callMethod(transaction, "setWindowCrop", background,
                    new Rect(0, 0, width, height));
            XposedHelpers.callMethod(transaction, "setLayer", background, -1);
            try { XposedHelpers.callMethod(transaction, "setAlpha", background,
                    workspaceAlpha); }
            catch (Throwable ignored) {}
            // Rounded small windows with depth: clip the task container and its
            // backing to the same radius and let SurfaceFlinger cast the shadow.
            float radius = slotCornerRadius(slot);
            for (Object surface : new Object[]{parent, background}) {
                // Parent clip would cut the square backing's corners too and
                // expose black; content rounding is on leash + WM surface.
                try { XposedHelpers.callMethod(transaction, "setCornerRadius", surface, 0f); }
                catch (Throwable ignored) {}
                try { XposedHelpers.callMethod(transaction, "setShadowRadius", surface,
                        0f); }
                catch (Throwable ignored) {}
            }
            // Leash radius in the SAME transaction that first shows the
            // backing, so no frame ever composites with WM's default
            // radius over the wedge (v1.0.20 flash-wedge fix).
            Object leash = getSurfaceField(slot.controller, "mTaskLeash");
            if (leash != null) {
                float k = Math.max(0.05f, scaleFor(slot));
                try { XposedHelpers.callMethod(transaction, "setCornerRadius", leash, radius / k); }
                catch (Throwable ignored) {}
                try { XposedHelpers.callMethod(transaction, "setShadowRadius", leash, 0f); }
                catch (Throwable ignored) {}
            }
            XposedHelpers.callMethod(transaction,
                    workspaceAlpha > 0f ? "show" : "hide", background);
            XposedHelpers.callMethod(transaction, "apply");
            if (slot.index == SLOT_TOP) ensureTopStroke(slot, parent, width, height);
            slot.cellBackground = background;
            background = null; // The slot owns only the newly created backing, never the parent.
            log("cell backing ready slot=" + slot.index
                    + " color=" + Integer.toHexString(page)
                    + " radius=" + radius + " parentRadius=0 squareBacking=1"
                    + " exactBackdrop=" + (slot.cellBackgroundProducer != null ? 1 : 0));
        } catch (Throwable failure) {
            log("cell backing failed slot=" + slot.index + ": " + failure);
        } finally {
            closeSurfaceObject(transaction, "close");
            if (background != null) destroyCellSurface(background);
        }
    }

    /**
     * Top-window double stroke (same frameStroke as cells) as a buffer
     * layer above the task leash. The top TaskView surface is
     * ZOrderOnTop, so the root frame View can never composite above the
     * occupied top window; this layer can, and it follows the roll
     * transform through the parent surface. Empty top keeps its glass
     * hint stroke; this covers the occupied state.
     */
    private void ensureTopStroke(Slot slot, Object parent, int width, int height) {
        if (layout == null || layout.tabletLandscape || parent == null
                || width <= 0 || height <= 0 || slot.topStroke != null) return;
        Object stroke = null;
        Object transaction = null;
        try {
            Object builder = Class.forName("android.view.SurfaceControl$Builder")
                    .getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(builder, "setName", "MiStepTopStroke");
            XposedHelpers.callMethod(builder, "setBufferSize", width, height);
            XposedHelpers.callMethod(builder, "setFormat", PixelFormat.RGBA_8888);
            XposedHelpers.callMethod(builder, "setParent", parent);
            // Trusted overlay if available: an opaque full-size layer above
            // the task makes InputDispatcher drop every touch as untrusted
            // occlusion (v1.0.28 diag: 16 drops, top gestures all dead).
            try { XposedHelpers.callMethod(builder, "setTrustedOverlay"); }
            catch (Throwable ignored) {}
            stroke = XposedHelpers.callMethod(builder, "build");
            android.view.Surface producer = (android.view.Surface)
                    android.view.Surface.class.getDeclaredConstructor(
                            Class.forName("android.view.SurfaceControl"))
                            .newInstance(stroke);
            android.graphics.Canvas canvas = producer.lockCanvas(null);
            try {
                canvas.drawColor(0, android.graphics.PorterDuff.Mode.CLEAR);
                android.graphics.drawable.Drawable frame = HyperOsStyle.frameStroke(
                        RenderGeometry.radius(RenderGeometry.TOP_RADIUS, screenW),
                        RenderGeometry.strokeWidth(screenW));
                frame.setBounds(0, 0, width, height);
                frame.draw(canvas);
            } finally {
                producer.unlockCanvasAndPost(canvas);
            }
            slot.topStrokeProducer = producer;
            transaction = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(transaction, "setWindowCrop", stroke,
                    new Rect(0, 0, width, height));
            XposedHelpers.callMethod(transaction, "setLayer", stroke, 10);
            // Cap below the 0.80 occlusion limit even if trusted overlay
            // is unavailable; the stroke stays clearly visible at 0.79.
            try { XposedHelpers.callMethod(transaction, "setAlpha", stroke,
                    Math.min(workspaceAlpha, 0.79f)); }
            catch (Throwable ignored) {}
            try { XposedHelpers.callMethod(transaction, "setCornerRadius", stroke, 0f); }
            catch (Throwable ignored) {}
            try { XposedHelpers.callMethod(transaction, "setShadowRadius", stroke, 0f); }
            catch (Throwable ignored) {}
            XposedHelpers.callMethod(transaction,
                    workspaceAlpha > 0f ? "show" : "hide", stroke);
            XposedHelpers.callMethod(transaction, "apply");
            slot.topStroke = stroke;
            stroke = null;
            log("top stroke layer ready " + width + "x" + height);
        } catch (Throwable failure) {
            log("top stroke layer failed: " + failure);
        } finally {
            closeSurfaceObject(transaction, "close");
            if (stroke != null) destroyCellSurface(stroke);
        }
    }

    /**
     * Empty-cell glass composite as a flat colour: blurred wallpaper sampled
     * under the cell rect, blended with the same tint/alpha the hint paints.
     * Occupied corners then match empty cells instead of reading black.
     */
    private int cellBackingColor(Slot slot) {
        if (layout == null || layout.tabletLandscape) return HyperOsStyle.page(ctx);
        // Wedge outside the rounded task must read as the global backdrop
        // (wallpaper + MAIN_TINT GLOBAL_ALPHA), not cell glass: the backing is square
        // and unclipped, so its corners fill the wedge (v1.0.15 black wedges
        // were the parent corner clip cutting the backing too, exposing the
        // black SurfaceView hole behind).
        int tint = RenderGeometry.MAIN_TINT;
        float a = RenderGeometry.GLOBAL_ALPHA;
        int base = 0xff8fb4cc;
        Bitmap bmp = wallpaperBackdrop;
        if (bmp != null && !bmp.isRecycled() && slot.rect != null
                && screenW > 0 && screenH > 0) {
            try {
                long r = 0, g = 0, b = 0;
                int n = 0;
                // Sample only near the four corners: the backing is one flat
                // colour and only its corners show in the wedge, so a whole
                // cell average mismatched the corner wallpaper (pale wedge).
                int cw = slot.rect[2] - slot.rect[0], ch = slot.rect[3] - slot.rect[1];
                int ix = Math.max(2, cw / 8), iy = Math.max(2, ch / 16);
                int[][] pts = {{slot.rect[0] + ix, slot.rect[1] + iy},
                        {slot.rect[2] - ix, slot.rect[1] + iy},
                        {slot.rect[0] + ix, slot.rect[3] - iy},
                        {slot.rect[2] - ix, slot.rect[3] - iy}};
                for (int[] pt : pts) {
                    {
                        int sx = pt[0];
                        int sy = pt[1];
                        int px = Math.max(0, Math.min(bmp.getWidth() - 1,
                                sx * bmp.getWidth() / screenW));
                        int py = Math.max(0, Math.min(bmp.getHeight() - 1,
                                sy * bmp.getHeight() / screenH));
                        int c = bmp.getPixel(px, py);
                        r += android.graphics.Color.red(c);
                        g += android.graphics.Color.green(c);
                        b += android.graphics.Color.blue(c);
                        n++;
                    }
                }
                if (n > 0) base = android.graphics.Color.rgb(
                        (int) (r / n), (int) (g / n), (int) (b / n));
            } catch (Throwable ignored) {}
        }
        return android.graphics.Color.rgb(
                Math.round(android.graphics.Color.red(tint) * a
                        + android.graphics.Color.red(base) * (1f - a)),
                Math.round(android.graphics.Color.green(tint) * a
                        + android.graphics.Color.green(base) * (1f - a)),
                Math.round(android.graphics.Color.blue(tint) * a
                        + android.graphics.Color.blue(base) * (1f - a)));
    }

    /** Reassert true SF corner clip on cell container, backing and leash. */
    private void reassertCellCorner(Slot slot, Object parent) {
        if (layout == null || layout.tabletLandscape || slot.promoting) return;
        Object tx = null;
        try {
            tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            float radius = slotCornerRadius(slot);
            for (Object surface : new Object[]{parent, slot.cellBackground}) {
                if (surface == null) continue;
                try { XposedHelpers.callMethod(tx, "setCornerRadius", surface, 0f); }
                catch (Throwable ignored) {}
                try { XposedHelpers.callMethod(tx, "setShadowRadius", surface, 0f); }
                catch (Throwable ignored) {}
            }
            Object leash = getSurfaceField(slot.controller, "mTaskLeash");
            if (leash != null) {
                float k = Math.max(0.05f, scaleFor(slot));
                try { XposedHelpers.callMethod(tx, "setCornerRadius", leash, radius / k); }
                catch (Throwable ignored) {}
                try { XposedHelpers.callMethod(tx, "setShadowRadius", leash, 0f); }
                catch (Throwable ignored) {}
            }
            XposedHelpers.callMethod(tx, "apply");
        } catch (Throwable ignored) {
        } finally {
            closeSurfaceObject(tx, "close");
        }
    }

    private void registerDefaultDisplayListener() {
        if (displayListener != null) return;
        try {
            displayManager = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
            if (displayManager == null) throw new IllegalStateException("DisplayManager unavailable");
            displayListener = new DisplayManager.DisplayListener() {
                @Override public void onDisplayAdded(int displayId) {}
                @Override public void onDisplayRemoved(int displayId) {}
                @Override public void onDisplayChanged(int displayId) {
                    if (displayId == Display.DEFAULT_DISPLAY) scheduleDisplayGeometryRefresh();
                }
            };
            displayManager.registerDisplayListener(displayListener, main);
            log("default display geometry listener registered");
        } catch (Throwable error) {
            displayListener = null;
            log("default display geometry listener unavailable: " + error);
        }
    }

    private void readDisplayGeometry() {
        android.util.DisplayMetrics metrics = ctx.getResources().getDisplayMetrics();
        int width = metrics.widthPixels;
        int height = metrics.heightPixels;
        try {
            if (displayManager == null) {
                displayManager = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
            }
            Display display = displayManager == null
                    ? null : displayManager.getDisplay(Display.DEFAULT_DISPLAY);
            if (display != null) {
                Point realSize = new Point();
                display.getRealSize(realSize);
                android.util.DisplayMetrics real = new android.util.DisplayMetrics();
                display.getRealMetrics(real);
                if (real.densityDpi > 0) screenDensityDpi = real.densityDpi;
                if (realSize.x > 0 && realSize.y > 0) {
                    width = realSize.x;
                    height = realSize.y;
                }
                displayRotation = display.getRotation();
            }
        } catch (Throwable error) {
            log("display geometry read fell back to resources: " + error);
        }
        if (width > 0 && height > 0) {
            boolean tablet = DeviceProfile.isTablet(ctx);
            screenW = WorkspaceDisplayPolicy.width(tablet, width, height);
            screenH = WorkspaceDisplayPolicy.height(tablet, width, height);
        }
    }

    private void scheduleDisplayGeometryRefresh() {
        if (geometryRefreshQueued) return;
        geometryRefreshQueued = true;
        main.postDelayed(() -> {
            geometryRefreshQueued = false;
            refreshDisplayGeometry();
        }, 120L);
    }

    private void refreshDisplayGeometry() {
        // The exit handback walks the physical slot array. Park it before remapping.
        if (root == null || displayManager == null
                || (scene == SUSPENDING && DeviceProfile.isTablet(ctx))) return;
        if (cellMotion != null || promotion != null && promotion.nativeSwap) {
            int oldWidth = screenW;
            int oldHeight = screenH;
            int oldRotation = displayRotation;
            readDisplayGeometry();
            int newWidth = screenW;
            int newHeight = screenH;
            int newRotation = displayRotation;
            // Display notifications also report non-geometric changes. Keep the
            // in-flight coordinate space intact until its finish or rollback.
            screenW = oldWidth;
            screenH = oldHeight;
            displayRotation = oldRotation;
            if (oldWidth == newWidth && oldHeight == newHeight && oldRotation == newRotation) {
                if (cellMotion != null) log("unchanged display geometry retains real cell motion");
                return;
            }
            if (cellMotion != null) {
                cellMotion.finish();
                scheduleDisplayGeometryRefresh();
                return;
            }
            geometryRefreshAfterLive = true;
            failPromotion(promotion, "display geometry changed during live swap "
                    + oldWidth + "x" + oldHeight + " r" + oldRotation
                    + " -> " + newWidth + "x" + newHeight + " r" + newRotation);
            return;
        }
        if (transferBusy || swapPreview != null || cellMovePreview != null) {
            if (geometryRefreshDeferrals++ < 8) {
                scheduleDisplayGeometryRefresh();
                return;
            }
        }
        geometryRefreshDeferrals = 0;
        int oldWidth = screenW;
        int oldHeight = screenH;
        int oldRotation = displayRotation;
        readDisplayGeometry();
        if(layout!=null && scene==ACTIVE && (oldWidth!=screenW || oldHeight!=screenH)) {
            screenW=oldWidth;screenH=oldHeight;displayRotation=oldRotation;
            log("display capacity change: return all real tasks before changing layout");
            suspendSession("display-layout-change");
            return;
        }
        if (NativeLandscapePolicy.shouldRestoreFromDisplay(
                landscapeSuspended, scene == SUSPENDED, displayRotation)) {
            log("restore workspace after native landscape rotation=" + displayRotation);
            resumeSession();
            return;
        }
        if (!DeviceProfile.isTablet(ctx)
                && displayRotation != FullscreenRotationPolicy.portraitDisplayRotation()) {
            if (oldRotation != displayRotation) {
                log("workspace retains portrait geometry during display rotation "
                        + displayRotation + "; waiting for WM portrait configuration");
            }
            return;
        }
        if ((oldWidth == screenW && oldHeight == screenH && oldRotation == displayRotation)
                || screenW <= 0 || screenH <= 0) return;

        boolean wasTabletLandscape = layout != null && layout.tabletLandscape;
        layout = makeAdaptiveLayout(mainOnRight);
        CELL_SLOT_COUNT=1+layout.cellCount;
        mainOnRight=layout.mainOnRight;
        updateSideInputViewportBounds();
        for(Slot saved:slots) if(saved.sideRow < 0 && saved.index>=CELL_SLOT_COUNT && saved.index!=SLOT_TOP
                && saved.parked) {
            log("layout capacity released system task="+saved.taskId);
            clearSlot(saved);
        }
        FrameLayout.LayoutParams topParams = new FrameLayout.LayoutParams(-1, layout.topStrip);
        if (topStripBacking != null) topStripBacking.setLayoutParams(topParams);
        if (topLiveClip != null) {
            topLiveClip.setLayoutParams(new FrameLayout.LayoutParams(-1,layout.tabletLandscape?-1:layout.topStrip));
            topLiveClip.setClipBounds(new Rect(0,0,screenW,layout.tabletLandscape?screenH:layout.topStrip));
        }
        if (topBar != null) {
            if (layout.tabletLandscape) {
                topBar.setLayoutParams(new FrameLayout.LayoutParams(-1, layout.topStrip));
            } else {
                int[] panel = RenderGeometry.panelBounds(screenW, screenH);
                FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(
                        panel[2] - panel[0], panel[3] - panel[1]);
                panelParams.leftMargin = panel[0];
                panelParams.topMargin = panel[1];
                topBar.setGlassOrigin(panel[0], panel[1]);
                topBar.setLayoutParams(panelParams);
            }
            topBar.setStatusBarInset(DeviceProfile.statusBarHeightPx(ctx));
        }
        if (toolbarPill != null && !layout.tabletLandscape) {
            int[] pill = RenderGeometry.pillBounds(screenW, screenH);
            FrameLayout.LayoutParams pillParams = new FrameLayout.LayoutParams(
                    pill[2] - pill[0], pill[3] - pill[1]);
            pillParams.leftMargin = pill[0];
            pillParams.topMargin = pill[1];
            toolbarPill.setLayoutParams(pillParams);
        }
        positionFrameViews();
        if (!sideOrder.isEmpty()) {
            if (layout.tabletLandscape && sideOrder.size() == slots.length - 3)
                sideOrder.add(slots[MiStepLayout.MAX_CELL_COUNT]);
            sideOffset = sideScrolling
                    ? SidePagePolicy.pageOffsetRows(currentSidePage(), layout.cellCount) : 0f;
            mapSideSlots((int) sideOffset);
            ensureSideViewport();
        }
        for (int i = 1; i < slots.length; i++) {
            Slot slot = slots[i];
            slot.rect = slotBounds(slot);
            applyRect(slot);
            updateTouchRegion(slot);
            updateHint(slot);
            View backing = i < SLOT_COUNT ? sideBackingViews[i] : null;
            if (backing != null && i<CELL_SLOT_COUNT) {
                int[] cell=layout.cellBounds(i-1);
                FrameLayout.LayoutParams params = layout.tabletLandscape
                        ? new FrameLayout.LayoutParams(cell[2]-cell[0], sideSegmentHeight(i))
                        : new FrameLayout.LayoutParams(cell[2]-cell[0], cell[3]-cell[1]);
                params.leftMargin = cell[0];
                params.topMargin = layout.tabletLandscape ? sideSegmentTop(i) : cell[1];
                backing.setLayoutParams(params);
                backing.setVisibility(View.VISIBLE);
            } else if(backing!=null) {
                backing.setVisibility(View.GONE);
            }
            if (slot.carrierTapView != null) {
                FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                        slot.rect[2] - slot.rect[0], slot.rect[3] - slot.rect[1]);
                params.leftMargin = slot.rect[0];
                params.topMargin = slot.rect[1];
                slot.carrierTapView.setLayoutParams(params);
            }
        }
        if (carrierBackdrop != null) {
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    layout.mainDispWidth, layout.mainDispHeight);
            params.leftMargin = layout.mainOffsetX;
            params.topMargin = layout.mainOffsetY;
            carrierBackdrop.setLayoutParams(params);
        }
        if (wasTabletLandscape && !layout.tabletLandscape) {
            Slot upper = slots[SLOT_TOP];
            topFace = upper.occupied && !upper.parked;
            if (topRoll != null) topRoll.reset(topFace);
            if (topTaskPane != null) topTaskPane.setVisibility(topFace ? View.VISIBLE : View.INVISIBLE);
            if (!topFace && topBar != null) topBar.bringToFront();
        }
        if (quickRailDock != null && !layout.tabletLandscape && layout.bottomReserve > 0) {
            FrameLayout.LayoutParams dock = new FrameLayout.LayoutParams(
                    -1, layout.bottomReserve);
            dock.topMargin = screenH - layout.bottomReserve;
            quickRailDock.setLayoutParams(dock);
        }
        configureTabletTools();
        updateTopTaskGeometry();
        applyWallpaperBackdrops();
        if (carrierSlotIndex >= 0) reassertCarrier();
        if (wm != null && lp != null) {
            try { wm.updateViewLayout(root, lp); }
            catch (Throwable error) { log("host window resize refresh failed: " + error); }
        }
        root.requestLayout();
        root.invalidate();
        boolean activeRoot = ZoomLifecyclePolicy.shouldReassertGeometry(
                scene == ACTIVE && !keyguardLocked, root.getVisibility() == View.VISIBLE, screenOn);
        if (activeRoot) writeZoom(true);
        else log("display geometry changed while host inactive; skip zoom/task reassert");
        boolean queued = activeRoot && executeOnShell(() -> {
            if (scene != ACTIVE) return;
            for (Slot slot : slots) {
                if (slot.index > SLOT_MAIN && slot.occupied && !slot.carrier
                        && !slot.promoting && !slot.launching) applyFullscreenBounds(slot);
            }
        });
        main.postDelayed(() -> {
            if (!ZoomLifecyclePolicy.shouldReassertGeometry(scene == ACTIVE && !keyguardLocked,
                    root != null && root.getVisibility() == View.VISIBLE, screenOn)) return;
            for (Slot slot : slots) {
                if (slot.index > SLOT_MAIN && slot.occupied && !slot.carrier) reapplyScale(slot);
            }
        }, queued ? 180L : 0L);
        log("display geometry changed " + oldWidth + "x" + oldHeight + " r" + oldRotation
                + " -> " + screenW + "x" + screenH + " r" + displayRotation
                + " queuedTaskBounds=" + queued + " " + layout.describe());
    }

    private void refreshQuickApps() {
        if (topBar == null || root == null) return;
        final MiStepTopBar readyBar = topBar;
        final FrameLayout readyRoot = root;
        final long readyEpoch = sceneEpoch;
        MiStepWarmup.whenQuickAppsReady(ctx, apps -> {
            if (sInstance == this && topBar == readyBar && root == readyRoot
                && sceneEpoch == readyEpoch && screenOn && !keyguardLocked)
                readyBar.setQuickApps(apps);
        });
    }

    private void updateTopBarState() {
        if (workspaceAnimator != null || workspaceAlpha < 1f) return;
        boolean available = scene == ACTIVE && screenOn && !keyguardLocked
                && promotion == null && !transferBusy;
        if (topBar != null) topBar.setAlpha(available ? 1f : 0.92f);
    }

    /** Hide the overlay window without detaching TaskViews or handing their tasks back. */
    private boolean setKeyguardWindowHidden(boolean hidden) {
        if (hidden == keyguardWindowHidden) return true;
        if (root == null || wm == null || lp == null) return false;
        float previousAlpha = lp.alpha;
        int previousFlags = lp.flags;
        if (hidden) {
            keyguardWindowAlpha = lp.alpha;
            keyguardWindowNotTouchable = (lp.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0;
            lp.alpha = 0f;
            lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        } else {
            lp.alpha = keyguardWindowAlpha;
            if (!keyguardWindowNotTouchable) lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        try {
            wm.updateViewLayout(root, lp);
            keyguardWindowHidden = hidden;
            root.requestLayout();
            return true;
        } catch (Throwable error) {
            lp.alpha = previousAlpha;
            lp.flags = previousFlags;
            log("lock window update failed: " + error);
            return false;
        }
    }

    private boolean retainWorkspaceForLock() {
        if (retainedForLock) {
            keyguardLocked = true;
            writeZoom(false);
            setZoomState(false);
            return setKeyguardWindowHidden(true);
        }
        if (root == null || (scene != ACTIVE && scene != RESUMING)) return false;
        // v1.0.40: lock keeps still too; unlock must not autoplay.
        keyguardLocked = true;
        retainedForLock = true;
        keyguardResumeIndex = scene == RESUMING && workspaceEntering ? 1 : -1;
        workspaceEntering = false;
        workspaceGeneration++;
        unlockReconcileAttempts = 0;
        // v1.0.51: a pill fade-out interrupted by lock must not leave
        // the bottom bar invisible after unlock.
        if (toolbarPillAnimator != null) {
            toolbarPillAnimator.cancel();
            toolbarPillAnimator = null;
        }
        toolbarPillFade = 1f;
        if (toolbarPill != null) toolbarPill.setAlpha(workspaceAlpha);
        VsyncAnim.Handle previous = workspaceAnimator;
        workspaceAnimator = null;
        if (previous != null) previous.cancel();
            fadePlan = null; fadeViewport = null;
        if (topBar != null) topBar.closeQuickAppPicker();
        MiStepClipboard.get(ctx).close();
        publishDesktopSideTasks();
        statusBar.restore();
        hideIme();
        writeZoom(false);
        setZoomState(false);
        if (!setKeyguardWindowHidden(true)) {
            retainedForLock = false;
            return false;
        }
        setMirrorLayerVisible(false);
        retainedWindowPrepared = false;
        final long generation = retainedWindowGeneration = System.currentTimeMillis();
        final long epoch = sceneEpoch;
        final View owner = root;
        MiStepRetainedWindow.request(ctx, main, root.getWindowToken(), generation,
                layout.mainScale, layout.mainOffsetX, layout.mainOffsetY, hidden -> {
            if (!hidden || sInstance != this || root != owner || sceneEpoch != epoch
                    || retainedWindowGeneration != generation || !retainedForLock
                    || !keyguardWindowHidden || MiStepEntryGuard.canOpen(ctx)) return;
            // WMS has confirmed that this exact window is hidden by native policy.
            // Keep its live buffer drawn at normal alpha behind that hidden parent.
            float oldAlpha = lp.alpha;
            lp.alpha = keyguardWindowAlpha;
            try {
                wm.updateViewLayout(root, lp);
                retainedWindowPrepared = true;
                log("native-hidden retained Host buffer warmed without showing window");
            } catch (Throwable error) { lp.alpha = oldAlpha; log("retained buffer warm stopped: " + error); }
        });
        log("lock segment BEGIN retained workspace; native lockscreen zoom restored");
        logLockDiag("segment-begin");
        return true;
    }

    private void leaveKeyguardPrivacy() {
        if (unlockHandoff != null && unlockHandoff.active()) return;
        if (!MiStepEntryGuard.canOpen(ctx)) return;
        // USER_PRESENT can precede SCREEN_ON. The native guard already confirms
        // an interactive, unlocked display before updating our broadcast cache.
        if (retainedForLock) screenOn = true;
        if (!screenOn) return;
        boolean restore = retainedForLock;
        keyguardLocked = false;
        if (restore && root != null && (scene == ACTIVE || scene == RESUMING)) {
            // The real workspace stayed attached. Restore its steady geometry
            // before revealing it; unlocking is not a new animated entry.
            workspaceGeneration++;
            workspaceEntering = false;
            zoomAnimUntil = 0L;
            setWorkspaceAlpha(1f);
            restoreRetainedWorkspaceSurfaces();
            if (!retainedWindowPrepared) writeZoom(true);
            // With a warm buffer, WMS restores the real main geometry in the very
            // transaction which natively shows this Host WindowState.
            setZoomState(true);
        }
        if (!setKeyguardWindowHidden(false)) {
            if (restore) {
                keyguardLocked = true;
                writeZoom(false);
                setZoomState(false);
            }
            // v1.0.51: a transient reveal failure used to strand the
            // workspace visible-but-untouchable (warm buffer alpha +
            // NOT_TOUCHABLE + locked flag blocking heartbeat/touch).
            logLockDiag("reveal-failed");
            scheduleUnlockReconcile("reveal-failed");
            return;
        }
        retainedForLock = false;
        publishDesktopSideTasks();
        if (restore && root != null && (scene == ACTIVE || scene == RESUMING)) {
            final int resumeIndex = keyguardResumeIndex;
            keyguardResumeIndex = -1;
            setMirrorLayerVisible(true);
            if (scene == RESUMING && resumeIndex >= 1) resumeNext(resumeIndex, sceneEpoch);
            else if (scene == ACTIVE) reassertSideTaskViews("unlock retained workspace");
            log("unlock restored retained workspace without entry animation: " + describeTasks());
        }
        updateTopBarState();
        if (scene == ACTIVE && screenOn) {
            for (Slot slot : slots) {
                if (slot.occupied && !slot.promoting) {
                    reapplyScale(slot);
                    scheduleSideVisibilityRepair(slot);
                }
            }
        }
        if (restore) restoreUnlockChrome("leave");
        log("keyguard privacy cleared");
        logLockDiag("leave-done");
        if (restore) log("lock segment END unlock restored");
    }

    /** v1.0.51: bottom pill, touch region, zoom and refresh rate are
     * reasserted after every retained unlock, whichever path ran. */
    private void restoreUnlockChrome(String reason) {
        if (scene != ACTIVE || !screenOn || keyguardLocked) return;
        setWorkspaceAlpha(1f);
        if (root != null) {
            root.setAlpha(1f);
            if (root.getVisibility() != View.VISIBLE)
                root.setVisibility(View.VISIBLE);
        }
        if (LockRestorePolicy.shouldRestorePill(toolbarPillFade,
                promotion != null || liveSwapInputBlocked)) {
            if (toolbarPillAnimator != null) {
                toolbarPillAnimator.cancel();
                toolbarPillAnimator = null;
            }
            toolbarPillFade = 1f;
        }
        if (toolbarPill != null) {
            if (toolbarPill.getVisibility() != View.VISIBLE)
                toolbarPill.setVisibility(View.VISIBLE);
            toolbarPill.setAlpha(workspaceAlpha * toolbarPillFade);
            toolbarPill.bringToFront();
        }
        // v1.0.52: a stranded NOT_TOUCHABLE / faded window alpha is
        // cleared outright; the warm-buffer path could leave both
        // behind with every lock flag already reading clean.
        if (lp != null && root != null && wm != null
                && (lp.alpha < 0.99f || (lp.flags
                        & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)) {
            lp.alpha = 1f;
            lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { wm.updateViewLayout(root, lp); }
            catch (Throwable error) { log("unlock window force failed: " + error); }
        }
        // Main window must not stay fullscreen-cut under the top panel
        // when the warm-buffer WMS transaction did not restore zoom.
        writeZoom(true);
        setZoomState(true);
        refreshHostTouchRegion(true);
        attemptedRefreshRate = -1f;
        updateRefreshRateLock();
        updateTopBarState();
        log("unlock chrome restored reason=" + reason);
    }

    private int occupiedSlotCount() {
        int count = 0;
        for (Slot slot : slots) if (slot.occupied) count++;
        return count;
    }

    private int stillSlotCount() {
        int count = 0;
        for (Slot slot : slots) if (slot.occupied && slot.still) count++;
        return count;
    }

    /** Package names + task state per slot at lock/unlock, so a
     * freeze can be correlated with whichever app sat in main/side/
     * top (user suspects WeChat). Package only, never content; the
     * heal itself stays generic, nothing keyed to a package. */
    private String lockSlotSnapshot() {
        StringBuilder out = new StringBuilder("[");
        for (Slot slot : slots) {
            if (!slot.occupied) continue;
            if (out.length() > 1) out.append(',');
            out.append(slot.index == SLOT_MAIN ? "main"
                    : slot.index == SLOT_TOP ? "top" : "side" + slot.index)
                .append(':').append(slot.pkg == null ? "?" : slot.pkg)
                .append('#').append(slot.taskId)
                .append(slot.taskVisible ? ":vis" : ":hid")
                .append(slot.still ? ":still" : "")
                .append(slot.parked ? ":parked" : "")
                .append(slot.frozen ? ":frozen" : "")
                .append(slot.carrier ? ":carrier" : "")
                .append(":mode").append(slot.windowMode);
        }
        return out.append(']').toString();
    }

    private void logLockDiag(String stage) {
        log("lock diag stage=" + stage
                + " scene=" + scene + " screenOn=" + screenOn
                + " retained=" + retainedForLock
                + " locked=" + keyguardLocked
                + " hidden=" + keyguardWindowHidden
                + " prepared=" + retainedWindowPrepared
                + " lpAlpha=" + (lp == null ? -1f : lp.alpha)
                + " notTouchable=" + (lp != null && (lp.flags
                        & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)
                + " workspaceAlpha=" + workspaceAlpha
                + " pillFade=" + toolbarPillFade
                + " pillAlpha=" + (toolbarPill == null ? -1f
                        : toolbarPill.getAlpha())
                + " rootVis=" + (root == null ? -1 : root.getVisibility())
                + " canOpen=" + MiStepEntryGuard.canOpen(ctx)
                + " attempts=" + unlockReconcileAttempts
                + " occupied=" + occupiedSlotCount()
                + " still=" + stillSlotCount()
                + " slots=" + lockSlotSnapshot());
    }

    /** Watchdog: re-check lock residue shortly after unlock and heal
     * it, bounded so a genuinely locked device is never fought. */
    private void scheduleUnlockReconcile(String reason) {
        if (!LockRestorePolicy.retryAllowed(unlockReconcileAttempts)) return;
        final long generation = ++unlockReconcileGeneration;
        for (long delay : new long[]{350L, 1200L, 3000L, 6000L}) {
            main.postDelayed(() -> {
                if (generation != unlockReconcileGeneration) return;
                reconcileUnlock(reason + "+" + delay);
            }, delay);
        }
    }

    private void reconcileUnlock(String reason) {
        if (unlockHandoff != null && unlockHandoff.active()) return;
        boolean canOpen = MiStepEntryGuard.canOpen(ctx);
        boolean notTouchable = lp != null && (lp.flags
                & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0;
        if (!LockRestorePolicy.shouldReconcile(canOpen, screenOn,
                scene == ACTIVE || scene == RESUMING, retainedForLock,
                keyguardLocked, keyguardWindowHidden, notTouchable,
                toolbarPillFade, workspaceAlpha)) {
            // v1.0.52: no known residue -- still force-reassert the
            // chrome (pill/touch/zoom/alpha) and check the stuck
            // signature, because the occasional freeze left no flag
            // this gate knew to look at.
            boolean chromeBusy = promotion != null || transferBusy
                    || dragSlot != null || liveSwapInputBlocked
                    || workspaceEntering || workspaceAnimator != null;
            if (LockRestorePolicy.shouldForceChrome(canOpen, screenOn,
                    scene == ACTIVE, retainedForLock, keyguardLocked,
                    keyguardWindowHidden, chromeBusy)) {
                boolean stuck = LockRestorePolicy.stuckDetected(notTouchable,
                        lp == null ? 1f : lp.alpha, workspaceAlpha,
                        toolbarPill == null ? 1f : toolbarPill.getAlpha(),
                        root != null && root.getVisibility() == View.VISIBLE,
                        toolbarPill != null
                                && toolbarPill.getVisibility() == View.VISIBLE);
                if (stuck) logLockDiag("STUCK-DETECTED-" + reason);
                restoreUnlockChrome("force-" + reason);
                if (stuck) logLockDiag("STUCK-HEALED-" + reason);
            }
            return;
        }
        unlockReconcileAttempts++;
        logLockDiag("reconcile-" + reason);
        if (retainedForLock || keyguardLocked || keyguardWindowHidden)
            leaveKeyguardPrivacy();
        // Reveal may have failed again inside leave; force one direct
        // retry here so NOT_TOUCHABLE cannot strand the workspace.
        if (LockRestorePolicy.shouldRetryReveal(canOpen, retainedForLock,
                keyguardWindowHidden, unlockReconcileAttempts)) {
            keyguardLocked = false;
            if (setKeyguardWindowHidden(false)) {
                retainedForLock = false;
                setMirrorLayerVisible(true);
                if (scene == ACTIVE) reassertSideTaskViews("unlock reconcile");
            } else {
                keyguardLocked = true;
            }
        }
        if (!retainedForLock && !keyguardLocked && !keyguardWindowHidden) {
            unlockReconcileAttempts = 0;
            restoreUnlockChrome("reconcile-" + reason);
        }
        logLockDiag("reconcile-done-" + reason);
        if (retainedForLock || keyguardLocked || keyguardWindowHidden)
            scheduleUnlockReconcile("reconcile-retry");
    }

    /** Restore existing task parents before the retained overlay becomes visible. */
    private void restoreRetainedWorkspaceSurfaces() {
        if (!retainedForLock || !keyguardWindowHidden || keyguardLocked || !screenOn
                || root == null || (scene != ACTIVE && scene != RESUMING)) return;
        Object tx = null;
        try {
            tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
            appendWorkspaceSurfaces(tx, java.util.Collections.singletonList(sceneEpoch));
            XposedHelpers.callMethod(tx, "apply");
        } catch (Throwable error) { log("retained unlock surface restore failed: " + error); }
        finally { closeSurfaceObject(tx, "close"); }
    }


    /** 只取桌面壁纸做高斯模糊底（不使用应用内容），供顶栏/侧栏格子的液态玻璃使用。 */
    private void loadWallpaperBackdrop() {
        if (wallpaperBackdropRequested) return;
        if (wallpaperBackdrop != null && !wallpaperBackdrop.isRecycled()) {
            applyWallpaperBackdrops();
            return;
        }
        if (screenW <= 0 || screenH <= 0) return;
        wallpaperBackdropRequested = true;
        Thread loader = new Thread(() -> {
            Bitmap ready = null;
            try {
                ready = MiStepWarmup.wallpaper(ctx, screenW, screenH);
            } catch (Throwable error) {
                log("wallpaper blur failed: " + error);
            }
            final Bitmap bitmap = ready;
            main.post(() -> {
                wallpaperBackdropRequested = false;
                if (bitmap == null || bitmap.isRecycled()) {
                    log("wallpaper blur unavailable");
                    return;
                }
                if (wallpaperBackdrop != null) {
                    MiStepClipboard.get(ctx).close();
                    wallpaperBackdrop.recycle();
                }
                wallpaperBackdrop = bitmap;
                log("wallpaper gaussian backdrop ready " + bitmap.getWidth() + "x" + bitmap.getHeight());
                applyWallpaperBackdrops();
                // Upgrade any flat-colour cell backing to the exact
                // backdrop buffer now, not at the next heartbeat.
                for (Slot slot : slots)
                    if (slot.index > SLOT_MAIN && slot.occupied && !slot.parked)
                        ensureCellBackground(slot);
            });
        }, "MiStepWallpaperBlur");
        loader.start();
    }

    /** White hairline frames: main task, each cell, top window (render blocks). */
    private void createFrameViews() {
        for (int i = 0; i < SLOT_COUNT; i++) {
            if (frameViews[i] != null) continue;
            View frame = new View(ctx);
            frame.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            frame.setClickable(false);
            frame.setFocusable(false);
            int design = i == SLOT_MAIN ? RenderGeometry.MAIN_RADIUS
                    : i == SLOT_TOP ? RenderGeometry.TOP_RADIUS : RenderGeometry.CELL_RADIUS;
            frame.setBackground(HyperOsStyle.frameStroke(
                    RenderGeometry.radius(design, screenW), RenderGeometry.strokeWidth(screenW)));
            frame.setAlpha(workspaceAlpha);
            root.addView(frame);
            frameViews[i] = frame;
        }
        positionFrameViews();
    }

    private void positionFrameViews() {
        if (layout == null || layout.tabletLandscape) return;
        for (int i = 0; i < SLOT_COUNT; i++) {
            View frame = frameViews[i];
            if (frame == null) continue;
            int[] b;
            if (i == SLOT_MAIN) {
                // Frame rect == fitted content rect (same aspect as display),
                // so the white border aligns with cells' top/bottom edges.
                b = layout.mainBounds();
            } else if (i == SLOT_TOP) {
                b = RenderGeometry.topBounds(screenW, screenH);
                frame.setVisibility(topFace ? View.VISIBLE : View.INVISIBLE);
                if (topRoll == null || !topRoll.rolling()) {
                    frame.setScaleY(1f);
                    frame.setTranslationY(0f);
                }
            } else if (i < CELL_SLOT_COUNT) {
                b = layout.cellBounds(i - 1);
            } else {
                frame.setVisibility(View.GONE);
                continue;
            }
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    Math.max(1, b[2] - b[0]), Math.max(1, b[3] - b[1]));
            params.leftMargin = b[0];
            params.topMargin = b[1];
            frame.setLayoutParams(params);
            frame.bringToFront();
        }
        if (toolbarPill != null) toolbarPill.bringToFront();
        // Touch region is computed in the insets listener; force a refresh
        // on layout/state changes so a stale region cannot eat edge swipes.
        if (root != null) root.requestApplyInsets();
    }

    private android.graphics.drawable.Drawable cellGlass(int x, int y) {
        return HyperOsStyle.glassBlock(wallpaperBackdrop, screenW, screenH, x, y,
                HyperOsStyle.tintArgb(RenderGeometry.CELL_TINT, RenderGeometry.CELL_ALPHA),
                RenderGeometry.radius(RenderGeometry.CELL_RADIUS, screenW),
                RenderGeometry.strokeWidth(screenW));
    }

    private android.graphics.drawable.Drawable topGlass(int x, int y) {
        return HyperOsStyle.glassBlock(wallpaperBackdrop, screenW, screenH, x, y,
                HyperOsStyle.tintArgb(RenderGeometry.CELL_TINT, RenderGeometry.CELL_ALPHA),
                RenderGeometry.radius(RenderGeometry.TOP_RADIUS, screenW),
                RenderGeometry.strokeWidth(screenW));
    }

    /** True SurfaceFlinger corner clip for the main task leash (no corner wedges). */
    private void applyMainCorner(boolean rounded) {
        if (layout == null || layout.tabletLandscape) return;
        executeOnShell(() -> {
            try {
                LiveTask mainTask = findMainTask();
                if (mainTask == null) return;
                Object organizer = shellOrganizer();
                if (organizer == null) return;
                Object leash = ShellCompat.taskLeash(organizer, mainTask.id);
                if (leash == null || !Boolean.TRUE.equals(
                        XposedHelpers.callMethod(leash, "isValid"))) {
                    log("main corner: leash unavailable task=" + mainTask.id);
                    return;
                }
                Object tx = Class.forName("android.view.SurfaceControl$Transaction")
                        .getDeclaredConstructor().newInstance();
                try {
                    // Leash is scaled by the zoom matrix; divide so the visible
                    // radius matches the render frame radius.
                    float radius = rounded
                            ? RenderGeometry.radius(RenderGeometry.MAIN_RADIUS, screenW)
                                    / Math.max(0.1f, layout.mainScale)
                            : 0f;
                    XposedHelpers.callMethod(tx, "setCornerRadius", leash, radius);
                    try { XposedHelpers.callMethod(tx, "setShadowRadius", leash, 0f); }
                    catch (Throwable ignored) {}
                    XposedHelpers.callMethod(tx, "apply");
                    log("main corner radius=" + radius + " task=" + mainTask.id);
                } finally {
                    try { XposedHelpers.callMethod(tx, "close"); } catch (Throwable ignored) {}
                }
            } catch (Throwable error) {
                log("main corner failed: " + error);
            }
        });
    }

    /**
     * A1: hash of every input applyWallpaperBackdrops reads (directly or
     * via positionFrameViews / refreshEmptyHintBackdrop /
     * updateWorkspaceBackdropVisibility). Layout is immutable, so its
     * identity (checked separately) covers all geometry it carries;
     * screen size, alpha, pill fade, dark-mode tint, scene/epoch
     * (entry/exit always rebuild), view identities, backing margins,
     * frame/top-face/roll state and per-slot hint inputs are mixed in.
     */
    private long wallpaperBackdropKey() {
        long[] state = {1469598103934665603L};
        java.util.function.LongConsumer fold = value -> {
            state[0] ^= value;
            state[0] *= 1099511628211L;
        };
        Bitmap bmp = wallpaperBackdrop;
        fold.accept(System.identityHashCode(bmp));
        fold.accept(bmp == null ? 0 : bmp.isRecycled() ? 1 : 2);
        fold.accept(bmp == null || bmp.isRecycled() ? 0
                : ((long) bmp.getWidth() << 32) | bmp.getHeight());
        fold.accept(System.identityHashCode(layout));
        fold.accept(((long) screenW << 32) | (screenH & 0xffffffffL));
        fold.accept(Float.floatToIntBits(workspaceAlpha));
        fold.accept(Float.floatToIntBits(toolbarPillFade));
        fold.accept(ctx.getResources().getConfiguration().uiMode & 48);
        fold.accept(scene);
        fold.accept(sceneEpoch);
        fold.accept(CELL_SLOT_COUNT);
        fold.accept(System.identityHashCode(root));
        fold.accept(System.identityHashCode(globalBacking));
        fold.accept(System.identityHashCode(toolbarPill));
        fold.accept(System.identityHashCode(topBar));
        fold.accept(System.identityHashCode(quickRailDock));
        fold.accept(System.identityHashCode(topStripBacking));
        fold.accept(System.identityHashCode(mainGapBacking));
        fold.accept(topFace ? 1 : 0);
        fold.accept(topRoll != null && topRoll.rolling() ? 1 : 0);
        for (View frame : frameViews) fold.accept(System.identityHashCode(frame));
        for (View backing : sideBackingViews)
            fold.accept(System.identityHashCode(backing));
        for (int i = 1; i < CELL_SLOT_COUNT; i++) {
            View backing = sideBackingViews[i];
            fold.accept(System.identityHashCode(backing));
            if (backing != null
                    && backing.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams bp =
                        (FrameLayout.LayoutParams) backing.getLayoutParams();
                fold.accept(((long) bp.leftMargin << 32) | (bp.topMargin & 0xffffffffL));
            }
        }
        Slot upper = slots[SLOT_TOP];
        if (upper != null) {
            fold.accept(System.identityHashCode(upper.hint));
            fold.accept(upper.occupied ? 1 : 0);
            fold.accept(upper.hint != null
                    && upper.hint.getBackground() instanceof StillDrawable ? 1 : 0);
        }
        for (int i = 1; i < slots.length; i++) {
            if (i == SLOT_TOP) continue;
            Slot slot = slots[i];
            if (slot == null) { fold.accept(-1); continue; }
            fold.accept(presentsSlot(slot) ? 1 : 0);
            fold.accept(slot.still ? 1 : 0);
            fold.accept(stillVisualHold(slot) ? 1 : 0);
            fold.accept(slot.occupied ? 1 : 0);
            fold.accept(slot.parked ? 1 : 0);
            fold.accept(System.identityHashCode(slot.hint));
            if (slot.rect != null)
                for (int v : slot.rect) fold.accept(v);
            else fold.accept(-2);
        }
        return state[0];
    }

    private void applyWallpaperBackdrops() {
        // A1: heartbeat ensureCellBackground used to rebuild every
        // wallpaper drawable before its own cache check. Skip only
        // when every input is unchanged; wallpaper swap, geometry,
        // alpha and scene transitions all change the key (entry
        // prearm included) and rebuild exactly as before.
        long backdropKey = wallpaperBackdropKey();
        if (wallpaperBackdropApplied
                && wallpaperBackdropAppliedBitmap == wallpaperBackdrop
                && wallpaperBackdropAppliedLayout == layout
                && wallpaperBackdropAppliedKey == backdropKey) return;
        if (root != null && layout != null) {
            if (layout.tabletLandscape) {
                if (mainGapBacking == null) {
                    mainGapBacking = new View(ctx);
                    mainGapBacking.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    mainGapBacking.setBackground(HyperOsStyle.topBackground(ctx));
                    root.addView(mainGapBacking);
                }
                int[] bounds = layout.mainGapBounds();
                FrameLayout.LayoutParams gap = new FrameLayout.LayoutParams(bounds[2]-bounds[0], bounds[3]-bounds[1]);
                gap.leftMargin = bounds[0];
                gap.topMargin = bounds[1];
                mainGapBacking.setLayoutParams(gap);
                mainGapBacking.setAlpha(1f);
                View backing = sideBackingViews[SLOT_TOP];
                if (backing == null) {
                    backing = new View(ctx);
                    backing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    sideBackingViews[SLOT_TOP] = backing;
                    root.addView(backing, 0);
                }
                int[] side = layout.interactiveBounds();
                FrameLayout.LayoutParams sideParams = new FrameLayout.LayoutParams(side[2]-side[0], side[3]-side[1]);
                sideParams.leftMargin=side[0];sideParams.topMargin=side[1];
                backing.setLayoutParams(sideParams);
            } else if (mainGapBacking != null) {
                root.removeView(mainGapBacking);
                mainGapBacking = null;
            }
            if (!layout.tabletLandscape && sideBackingViews[SLOT_TOP] != null) {
                root.removeView(sideBackingViews[SLOT_TOP]);
                sideBackingViews[SLOT_TOP] = null;
            }
        }
        updateWorkspaceBackdropVisibility();
        // Black-bar fix (generic): backdrop always spans the full runtime
        // display and always paints (wallpaper, or opaque fallback tint
        // with the main hole) so margins/gaps never show black behind.
        if (globalBacking != null && layout != null && !layout.tabletLandscape) {
            int[] bd = WorkspaceBackdropPolicy.backdropBounds(screenW, screenH);
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(
                    bd[2] - bd[0], bd[3] - bd[1]);
            bp.leftMargin = bd[0];
            bp.topMargin = bd[1];
            globalBacking.setLayoutParams(bp);
            if (wallpaperBackdrop == null || wallpaperBackdrop.isRecycled()) {
                WallpaperCropDrawable fallback = new WallpaperCropDrawable(null,
                        screenW, screenH, 0, 0,
                        RenderGeometry.MAIN_TINT | 0xff000000);
                fallback.setMainHole(workspaceMainHole(),
                        RenderGeometry.radius(RenderGeometry.MAIN_RADIUS, screenW));
                globalBacking.setBackground(fallback);
                globalBacking.setAlpha(workspaceAlpha);
            }
        }
        if (wallpaperBackdrop == null || wallpaperBackdrop.isRecycled() || layout == null) {
            recordWallpaperBackdropApplied(backdropKey);
            return;
        }
        if (globalBacking != null && !layout.tabletLandscape) {
            WallpaperCropDrawable global = new WallpaperCropDrawable(wallpaperBackdrop,
                    screenW, screenH, 0, 0,
                    HyperOsStyle.tintArgb(RenderGeometry.MAIN_TINT, RenderGeometry.GLOBAL_ALPHA));
            global.setMainHole(workspaceMainHole(),
                    RenderGeometry.radius(RenderGeometry.MAIN_RADIUS, screenW));
            globalBacking.setBackground(global);
            globalBacking.setAlpha(workspaceAlpha);
        }
        if (toolbarPill != null) {
            // Translucent glass over the global backdrop, not an opaque
            // wallpaper crop (solid grey over dark bottom wallpaper).
            toolbarPill.setBackground(HyperOsStyle.pillGlass(
                    RenderGeometry.radius(RenderGeometry.PILL_RADIUS, screenW),
                    RenderGeometry.strokeWidth(screenW)));
            toolbarPill.setAlpha(workspaceAlpha * toolbarPillFade);
        }
        positionFrameViews();
        if (mainGapBacking != null) {
            int[] bounds = layout.mainGapBounds();
            mainGapBacking.setBackground(new WallpaperCropDrawable(wallpaperBackdrop, screenW, screenH,
                    bounds[0], bounds[1], HyperOsStyle.topWallpaperTint(ctx)));
        }
        if (sideBackingViews[SLOT_TOP] != null) {
            int[] bounds = layout.interactiveBounds();
            sideBackingViews[SLOT_TOP].setBackground(new WallpaperCropDrawable(wallpaperBackdrop, screenW, screenH,
                    bounds[0], bounds[1], HyperOsStyle.topWallpaperTint(ctx)));
        }
        if (topBar != null) topBar.setWallpaperBackdrop(wallpaperBackdrop, screenW, screenH);
        if (quickRailDock != null && layout.bottomReserve > 0) {
            // Square dock, same frosted transparent backdrop as the top bar.
            quickRailDock.setClipToOutline(false);
            quickRailDock.setOutlineProvider(null);
            quickRailDock.setBackground(new WallpaperCropDrawable(wallpaperBackdrop, screenW, screenH,
                    0, screenH - layout.bottomReserve, HyperOsStyle.topWallpaperTint(ctx)));
        }
        if (topStripBacking != null && layout.tabletLandscape) {
            topStripBacking.setBackground(new WallpaperCropDrawable(wallpaperBackdrop, screenW, screenH,
                    0, 0, HyperOsStyle.topWallpaperTint(ctx)));
        }
        Slot upper=slots[SLOT_TOP];
        if(upper!=null && upper.hint!=null && !upper.occupied && !layout.tabletLandscape
                && !(upper.hint.getBackground() instanceof StillDrawable)) {
            int[] top = RenderGeometry.topBounds(screenW, screenH);
            // Hint lives inside topTaskPane, which already sits on the top
            // bounds: fill the pane, do not offset by the bounds again.
            upper.hint.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
            upper.hint.setBackground(topGlass(top[0], top[1]));
        }
        for (int i = 1; i < CELL_SLOT_COUNT; i++) {
            View backing = sideBackingViews[i];
            if (backing == null) continue;
            FrameLayout.LayoutParams bp = (FrameLayout.LayoutParams) backing.getLayoutParams();
            int bx = bp == null ? 0 : bp.leftMargin, by = bp == null ? 0 : bp.topMargin;
            // Square exact global composite (wallpaper + MAIN_TINT
            // GLOBAL_ALPHA, no corner clip): if it ever shows in a cell
            // wedge it matches the surrounding backdrop pixel for pixel.
            backing.setBackground(layout.tabletLandscape
                    ? new WallpaperCropDrawable(wallpaperBackdrop, screenW, screenH,
                            bx, by, HyperOsStyle.topWallpaperTint(ctx))
                    : new WallpaperCropDrawable(wallpaperBackdrop, screenW, screenH,
                            bx, by, HyperOsStyle.tintArgb(RenderGeometry.MAIN_TINT,
                                    RenderGeometry.GLOBAL_ALPHA)));
        }
        for (int i = 1; i < slots.length; i++) {
            if (i == SLOT_TOP) continue;
            Slot slot = slots[i];
            if (slot != null && presentsSlot(slot)) refreshEmptyHintBackdrop(slot);
        }
        updateWorkspaceBackdropVisibility();
        recordWallpaperBackdropApplied(backdropKey);
    }

    private void recordWallpaperBackdropApplied(long backdropKey) {
        wallpaperBackdropAppliedBitmap = wallpaperBackdrop;
        wallpaperBackdropAppliedLayout = layout;
        wallpaperBackdropAppliedKey = backdropKey;
        wallpaperBackdropApplied = true;
    }

    /** Empty rows, including newly freed task owners, must match the wallpaper in the transition. */
    private void refreshEmptyHintBackdrop(Slot slot) {
        if (slot.still || stillVisualHold(slot)) return;
        if (slot.hint == null || slot.rect == null || (slot.occupied && !slot.parked)) return;
        // Empty cell/top window: same glass block as occupied windows.
        if (layout != null && !layout.tabletLandscape) {
            slot.hint.setBackground(slot.index == SLOT_TOP
                    ? topGlass(slot.rect[0], slot.rect[1])
                    : cellGlass(slot.rect[0], slot.rect[1]));
            return;
        }
        slot.hint.setBackground(wallpaperBackdrop == null || wallpaperBackdrop.isRecycled()
                ? HyperOsStyle.topBackground(ctx)
                : new WallpaperCropDrawable(wallpaperBackdrop, screenW, screenH,
                        slot.rect[0], slot.rect[1], HyperOsStyle.topWallpaperTint(ctx)));
    }

    /** Apply the same cold-entry gate to newly created and replaced backgrounds. */
    private void updateWorkspaceBackdropVisibility() {
        if (layout == null) return;
        // Wallpaper can arrive during a task handoff; do not rewrite its Surface alpha.
        android.graphics.RectF hole = layout.tabletLandscape ? workspaceMainHole() : null;
        for (View backing : new View[]{topStripBacking,mainGapBacking})
            updateWorkspaceBacking(backing, hole);
        for (int i=1;i<SLOT_COUNT;i++) {
            View backing=sideBackingViews[i];
            updateWorkspaceBacking(backing, hole);
            Slot slot=slots[i];
            if (slot!=null && slot.hint!=null && slot.hint.getBackground() instanceof WallpaperCropDrawable)
                ((WallpaperCropDrawable) slot.hint.getBackground()).setMainHole(hole);
        }
    }

    /** 角部滑动起手在状态栏区域时 MIUI 通知栏/控制中心会被顺带拉出并盖住主区；打开一步后主动收起。 */
    private void collapseStatusBarPanels() {
        try {
            Object sbm = ctx.getSystemService(Context.STATUS_BAR_SERVICE);
            if (sbm == null) return;
            java.lang.reflect.Method method = sbm.getClass().getMethod("collapsePanels");
            method.invoke(sbm);
            log("status bar panels collapsed");
        } catch (Throwable error) {
            log("collapse status bar panels failed: " + error);
        }
    }

    /** 换壁纸后自动重算模糊底，避免一步里还是旧壁纸。 */
    private void registerWallpaperReceiver() {
        if (wallpaperReceiver != null) return;
        try {
            wallpaperReceiver = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    log("wallpaper changed; reloading blur backdrop");
                    MiStepClipboard.get(ctx).close();
                    if (wallpaperBackdrop != null) {
                        wallpaperBackdrop.recycle();
                        wallpaperBackdrop = null;
                    }
                    wallpaperBackdropRequested = false;
                    loadWallpaperBackdrop();
                }
            };
            ctx.registerReceiver(wallpaperReceiver, new IntentFilter(Intent.ACTION_WALLPAPER_CHANGED));
            log("wallpaper change receiver registered");
        } catch (Throwable error) {
            log("wallpaper receiver failed: " + error);
        }
    }

    private void registerDesktopIconReceiver() {
        if (desktopIconReceiver != null) return;
        try {
            desktopIconReceiver = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    if (intent != null && intent.getBooleanExtra("before", false)) {
                        preannounceDesktopLaunch(intent.getBundleExtra("binding"));
                        return;
                    }
                    String pkg = intent == null ? null : intent.getStringExtra("package");
                    promoteSideTaskForDesktopLaunch(pkg,
                            intent == null ? -1 : intent.getIntExtra("userId", -1),
                            intent == null ? null : intent.getParcelableExtra("component", ComponentName.class));
                }
            };
            IntentFilter filter = new IntentFilter(DESKTOP_ICON_LAUNCH_ACTION);
            ctx.registerReceiver(desktopIconReceiver, filter,
                    "android.permission.MANAGE_ACTIVITY_TASKS", main,
                    Context.RECEIVER_EXPORTED);
            log("desktop icon launch receiver registered");
        } catch (Throwable error) {
            desktopIconReceiver = null;
            log("desktop icon launch receiver failed: " + error);
        }
    }

    private void preannounceDesktopLaunch(android.os.Bundle binding) {
        if (binding == null || !screenOn || keyguardLocked) return;
        final boolean hostRoute = binding.getBoolean("hostRoute", false);
        final boolean registeredAsRetained = binding.getBoolean("retainedRoute", false);
        final long registeredScene = binding.getLong("scene", -1L);
        final boolean retainedRoute = hostRoute && retainedOnExit && (scene == SUSPENDING || scene == SUSPENDED)
                && registeredScene >= 0 && registeredScene == (registeredAsRetained ? sceneEpoch : retainedExitSourceEpoch);
        if (!retainedRoute && (scene != ACTIVE || registeredAsRetained || registeredScene != sceneEpoch)) return;
        int taskId = binding.getInt("taskId", -1);
        android.os.IBinder token = binding.getBinder("task");
        for (Slot slot : slots) {
            if (!isActive(slot) || !slot.occupied || slot.parked || slot.frozen || slot.closing || slot.nativeReleasePending
                    || slot.taskId != taskId || slot.taskToken == null
                    || slot.taskEpoch != binding.getLong("binding", -1L)
                    || !java.util.Objects.equals(slot.pkg, binding.getString("package"))) continue;
            try {
                if (!java.util.Objects.equals(token, XposedHelpers.callMethod(slot.taskToken, "asBinder"))) return;
                if (hostRoute) {
                    if (SystemClock.uptimeMillis() > binding.getLong("deadline", 0L)) {
                        log("desktop host route expired without changing task=" + taskId); return;
                    }
                    if (retainedRoute) {
                        // v1.0.62: release queue serializes behind a
                        // busy transfer; the 32ms retry loop used to
                        // expire at the binding deadline and drop it.
                        log("desktop launch preannounced retained task=" + taskId + " slot=" + slot.index);
                        releaseRetainedTaskToMain(slot);
                    } else if (scene == SUSPENDING || transferBusy || promotion != null || slot.promoting || slot.launching
                            || sideCompacting || sideDesktopRevealing || sideDismiss != null) {
                        main.postDelayed(() -> preannounceDesktopLaunch(binding), 32L);
                    } else if (slot.windowMode == 6 && !slot.carrier
                            && controllerOwns(slot, slot.taskId, slot.taskToken)) {
                        // v1.0.53: icon click pops the cell app straight
                        // into main, NO swap (Home stays out of the cell,
                        // cell empties). Still / non-current page / top
                        // hidden face must not gate on mayWriteSideSurface.
                        if (slot.index == SLOT_TOP) {
                            if (slot.still) resumeStill(slot, true);
                            log("desktop icon pops top task=" + taskId + " to main, no swap");
                            releaseTopTask(true, true, null);
                        } else if (sideScrolling && slot.sideRow >= 0 && !sideRowInPlace(slot)) {
                            revealSideTaskForDesktop(slot, binding);
                            return;
                        } else {
                            if (slot.still) resumeStill(slot, true);
                            log("desktop icon pops side task=" + taskId
                                    + " slot=" + slot.index + " row=" + slot.sideRow
                                    + " to main, no swap");
                            swapWithMain(slot.index, true);
                        }
                    }
                } else queueSidePromotion(slot, true);
            } catch (Throwable unavailable) { log("desktop preannouncement rejected: " + unavailable); }
            return;
        }
    }

    /** Publish only confirmed bindings; system_server rechecks each native task before use. */
    private void publishDesktopSideTasks() {
        final long sequence = ++desktopRegistrationSequence;
        final long epoch = sceneEpoch;
        final java.util.List<Slot> owners = new java.util.ArrayList<>();
        for (Slot slot : slots) if (slot != null && slot.index > 0
                && (slot.index < CELL_SLOT_COUNT || slot.sideRow >= 0 || retainedOnExit
                        && (scene == SUSPENDING || scene == SUSPENDED))) owners.add(slot);
        final boolean active = scene == ACTIVE && screenOn && !keyguardLocked && root != null;
        final boolean keepRecents = root != null && (scene != SUSPENDED || retainedOnExit);
        Runnable send = () -> {
            if (sequence != desktopRegistrationSequence || epoch != sceneEpoch) return;
            android.os.Bundle state = new android.os.Bundle();
            java.util.ArrayList<android.os.Bundle> rows = new java.util.ArrayList<>();
            java.util.ArrayList<android.os.Bundle> recents = new java.util.ArrayList<>();
            if (active || keepRecents) for (Slot slot : owners) {
                try {
                    if (!isActive(slot) || !slot.occupied || slot.parked || slot.taskId < 0
                            || slot.taskToken == null || slot.pkg == null
                            || !controllerOwns(slot, slot.taskId, slot.taskToken)) continue;
                    Object organizer = XposedHelpers.getObjectField(slot.controller, "mTaskOrganizer");
                    synchronized (XposedHelpers.getObjectField(organizer, "mLock")) {
                        Object appeared = ((android.util.SparseArray<?>) XposedHelpers.getObjectField(
                                organizer, "mTasks")).get(slot.taskId);
                        Object info = appeared == null ? null : XposedHelpers.callMethod(appeared, "getTaskInfo");
                        if (info == null || !slot.taskToken.equals(XposedHelpers.getObjectField(info, "token"))) continue;
                        android.os.Bundle row = new android.os.Bundle();
                        row.putBinder("task", (android.os.IBinder) XposedHelpers.callMethod(slot.taskToken, "asBinder"));
                        row.putInt("taskId", slot.taskId);
                        row.putInt("userId", XposedHelpers.getIntField(info, "userId"));
                        row.putInt("displayId", XposedHelpers.getIntField(info, "displayId"));
                        row.putString("package", slot.pkg);
                        row.putLong("scene", epoch);
                        row.putLong("binding", slot.taskEpoch);
                        row.putBoolean("sideClipped", slot.sideRow >= 0 && !slot.sideShown);
                        if (keepRecents && (scene != SUSPENDED || retainedOnExit)
                                && windowModeOf(info) == 6) recents.add(row);
                        // v1.0.53: publish still / non-current-page rows too;
                        // exact token/pkg/user/mode6 is rechecked in
                        // system_server before any interception.
                        if (active && scene == ACTIVE && screenOn && !keyguardLocked
                                && !slot.frozen && !slot.carrier && !slot.promoting
                                && !slot.launching && windowModeOf(info) == 6) rows.add(row);
                    }
                } catch (Throwable unavailable) { log("desktop binding omitted: " + unavailable); }
            }
            if (sequence != desktopRegistrationSequence || epoch != sceneEpoch) return;
            state.putBinder("owner", desktopSceneOwner);
            state.putBoolean("retained", retainedOnExit && (scene == SUSPENDING || scene == SUSPENDED));
            if (active && scene == ACTIVE && screenOn && !keyguardLocked) {
                try {
                    LiveTask mainTask = findMainTask();
                    Object info = mainTask == null ? null : rootInfo(mainTask);
                    if (info != null && windowModeOf(info) == 1) {
                        android.os.Bundle row = new android.os.Bundle();
                        row.putBinder("task", (android.os.IBinder) XposedHelpers.callMethod(mainTask.token, "asBinder"));
                        row.putInt("taskId", mainTask.id);
                        row.putInt("userId", XposedHelpers.getIntField(info, "userId"));
                        row.putInt("displayId", XposedHelpers.getIntField(info, "displayId"));
                        state.putBundle("rotationMain", row);
                    }
                } catch (Throwable changing) { log("rotation main binding omitted: " + changing); }
            }
            Slot upper = slots[SLOT_TOP];
            TopTaskState.Key upperOwner = topTaskState.owner();
            if (active && scene == ACTIVE && screenOn && !keyguardLocked && topFace
                    && upperOwner != null && upperOwner.taskId == upper.taskId
                    && upperOwner.token.equals(upper.taskToken)
                    && isActive(upper) && upper.occupied && !upper.parked
                    && !upper.frozen && !upper.promoting && !upper.launching
                    && upper.taskToken != null && controllerOwns(upper, upper.taskId, upper.taskToken)) {
                TopTaskGeometry geometry = topGeometry();
                android.os.Bundle topInput = new android.os.Bundle();
                topInput.putBinder("task", (android.os.IBinder) XposedHelpers.callMethod(upper.taskToken, "asBinder"));
                topInput.putInt("taskId", upper.taskId);
                topInput.putInt("userId", upperOwner.userId);
                topInput.putInt("displayId", 0);
                topInput.putInt("width", geometry.logicalWidth);
                topInput.putInt("height", geometry.logicalHeight);
                topInput.putFloat("scale", geometry.scale);
                topInput.putFloat("left", geometry.left);
                topInput.putFloat("top", geometry.top);
                state.putBundle("topInput", topInput);
                if (upper.pkg != null && !upper.carrier && upper.windowMode == 6) {
                    android.os.Bundle launch = new android.os.Bundle(topInput);
                    launch.putString("package", upper.pkg);
                    launch.putLong("scene", epoch);
                    launch.putLong("binding", upper.taskEpoch);
                    state.putBundle("topLaunch", launch);
                }
            }
            state.putLong("sequence", sequence);
            state.putParcelableArrayList("rows", rows);
            state.putParcelableArrayList("recents", recents);
            ctx.sendBroadcast(new Intent(MiStepDesktopLaunchBridge.ACTION).setPackage("android")
                    .putExtra("state", state), android.Manifest.permission.WRITE_SECURE_SETTINGS);
        };
        if (active || keepRecents) executeOnShell(send); else send.run();
    }

    private void promoteSideTaskForDesktopLaunch(String pkg, int launchUser, ComponentName entry) {
        if (pkg == null || entry == null || !pkg.equals(entry.getPackageName()) || scene != ACTIVE) return;
        if (!supportsTaskUser(launchUser)) return;
        String[] packages = new String[slots.length - 1];
        int[] users = new int[slots.length - 1];
        boolean[] occupied = new boolean[slots.length - 1];
        for (int i = 1; i < slots.length; i++) {
            packages[i - 1] = slots[i].pkg;
            occupied[i - 1] = sideTaskMatchesEntry(slots[i], launchUser, entry);
            users[i - 1] = launchUser;
        }
        int sideIndex = DesktopIconLaunchPolicy.uniqueSideSlot(pkg, launchUser, packages, users, occupied);
        if (sideIndex < 0) {
            log("desktop launch has no unique side task package=" + pkg);
            return;
        }
        Slot match = slots[sideIndex + 1];
        if (match.index == SLOT_TOP) {
            // v1.0.53: pop top app into main, no swap, top empties.
            if (match.still) resumeStill(match, true);
            log("desktop icon pops top task package=" + pkg + " task=" + match.taskId
                    + " to main, no swap");
            releaseTopTask(true, true, null);
            return;
        }
        log("desktop icon selected side task package=" + pkg + " slot=" + match.index
                + " task=" + match.taskId + "; pop to main, no swap");
        if (match.still) resumeStill(match, true);
        queueSidePromotion(match, true);
    }

    private boolean sideTaskMatchesUser(Slot slot, int user) {
        if (user < 0 || slot == null || !slot.occupied || slot.parked || slot.frozen
                || slot.controller == null || slot.taskToken == null) return false;
        try {
            Object info = XposedHelpers.getObjectField(slot.controller, "mTaskInfo");
            return controllerOwns(slot, slot.taskId, slot.taskToken)
                    && XposedHelpers.getIntField(info, "userId") == user;
        } catch (Throwable unavailable) { return false; }
    }

    private boolean sideTaskMatchesEntry(Slot slot, int user, ComponentName entry) {
        if (!sideTaskMatchesUser(slot, user)) return false;
        try {
            Object info = XposedHelpers.getObjectField(slot.controller, "mTaskInfo");
            return TaskLaunchIdentity.matches(ctx.getPackageManager(), entry, info);
        } catch (Throwable unavailable) { return false; }
    }

    private void queueSidePromotion(Slot slot, boolean desktopLaunch) {
        if (slot == null || slot.index <= SLOT_MAIN || !isActive(slot)
                || !slot.occupied || slot.taskId < 0 || slot.taskToken == null
                || slot.parked || slot.frozen || slot.launching) return;
        PendingSidePromotion pending = slot.pendingSidePromotion;
        if (pending != null && pending.taskId == slot.taskId
                && pending.token.equals(slot.taskToken)
                && pending.bindingEpoch == slot.taskEpoch
                && pending.sceneEpoch == sceneEpoch) {
            pending.desktopLaunch |= desktopLaunch;
            return;
        }
        pending = new PendingSidePromotion(slot, sceneEpoch, desktopLaunch,
                SystemClock.uptimeMillis() + SIDE_PROMOTION_TIMEOUT_MS);
        slot.pendingSidePromotion = pending;
        retrySidePromotion(pending);
    }

    private void retrySidePromotion(PendingSidePromotion request) {
        Slot slot = request.slot;
        if (slot.pendingSidePromotion != request) return;
        boolean sameTask = scene == ACTIVE && isActive(slot) && slot.occupied
                && !slot.parked && !slot.frozen && !slot.launching
                && SidePromotionPolicy.sameBinding(request.taskId, request.token,
                        request.sceneEpoch, request.bindingEpoch, request.pkg,
                        slot.taskId, slot.taskToken, sceneEpoch, slot.taskEpoch, slot.pkg);
        if (!sameTask) {
            slot.pendingSidePromotion = null;
            log("pending side promotion cancelled: task binding changed slot=" + slot.index);
            return;
        }
        if (promotion != null && promotion.slot == slot
                && promotion.taskId == request.taskId && request.token.equals(promotion.token)) {
            slot.pendingSidePromotion = null;
            return;
        }
        if (slot.modeAdmissionPending && !request.desktopLaunch) {
            slot.pendingSidePromotion = null;
            return;
        }
        long now = SystemClock.uptimeMillis();
        long wait = SidePromotionPolicy.retryDelay(now, request.deadline,
                slot.modeGuardUntil, promotion != null || transferBusy || slot.promoting
                        || slot.windowMode != 1);
        if (wait < 0L || request.attempts >= 40) {
            slot.pendingSidePromotion = null;
            log("pending side promotion expired slot=" + slot.index + " task=" + request.taskId
                    + " mode=" + slot.windowMode + " attempts=" + request.attempts);
            if (slot.windowMode == 6) reapplyScale(slot);
            return;
        }
        if (wait == 0L) {
            slot.pendingSidePromotion = null;
            log("pending side promotion execute slot=" + slot.index + " task=" + request.taskId
                    + " desktop=" + request.desktopLaunch + " mode=" + slot.windowMode);
            // The system has already made this task fullscreen. Submitting another
            // fullscreen TaskView pending here repeats prepareOpen/updateBounds and
            // suppresses the original Launcher transition. Observe that transition.
            beginExternalPromotion(request);
            return;
        }
        request.attempts++;
        main.postDelayed(() -> retrySidePromotion(request), wait);
    }

    private void beginExternalPromotion(PendingSidePromotion request) {
        Slot slot = request.slot;
        if (promotion != null || transferBusy || !isActive(slot)
                || !SidePromotionPolicy.sameBinding(request.taskId, request.token,
                        request.sceneEpoch, request.bindingEpoch, request.pkg,
                        slot.taskId, slot.taskToken, sceneEpoch, slot.taskEpoch, slot.pkg)
                || slot.windowMode != 1) return;
        Promotion ticket = new Promotion(slot, slots);
        ticket.sceneEpoch = sceneEpoch;
        ticket.bindingEpoch = slot.taskEpoch;
        ticket.externalLaunch = true;
        ticket.previousMainOnRight = mainOnRight;
        ticket.targetMainOnRight = mainOnRight;
        promotion = ticket;
        slot.promoting = true;
        recycleBuffered(slot);
        MiStepClipboard.get(ctx).close();
        statusBar.hideFor(ticket, () -> {
            if (promotion == ticket && !ticket.cancelled)
                failPromotion(ticket, "external promotion status-bar lease expired");
        });
        if (!executeOnShell(() -> {
            try {
                if (!externalPromotionCurrent(ticket)) return;
                ticket.homeBeforeCover = existingHomeTask();
                traceSwap(ticket);
                observeNativeCommit(ticket.token, () -> afterExternalTransitionIdle(ticket));
                log("observe external fullscreen task=" + ticket.taskId
                        + "; retain original launch, no second fullscreen pending");
            } catch (Throwable error) {
                main.post(() -> failPromotion(ticket, "external prepare: " + error));
            }
        })) failPromotion(ticket, "external promotion Shell executor unavailable");
    }

    private boolean externalPromotionCurrent(Promotion ticket) {
        return promotion == ticket && !ticket.cancelled && !ticket.cancelRequested && scene == ACTIVE
                && screenOn && !keyguardLocked
                && sceneEpoch == ticket.sceneEpoch && isActive(ticket.slot)
                && ticket.slot.taskEpoch == ticket.bindingEpoch
                && ticket.slot.taskId == ticket.taskId
                && ticket.token.equals(ticket.slot.taskToken);
    }

    private void afterExternalTransitionIdle(Promotion ticket) {
        if (!externalPromotionCurrent(ticket)) return;
        if (!executeOnShell(() -> {
            try {
                if (!externalPromotionCurrent(ticket)) return;
                Object shellTransitions = XposedHelpers.getObjectField(transitions, "mTransitions");
                // The exact target ROM queues this until pending transitions and all
                // tracks are idle. Its finish observer runs before finishT.apply.
                ShellCompat.call(shellTransitions, "runOnIdle", (Runnable) () ->
                        main.post(() -> {
                            if (externalPromotionCurrent(ticket)) checkPromotion(ticket, 0);
                        }));
            } catch (Throwable error) {
                main.post(() -> failPromotion(ticket, "external transition idle unavailable: " + error));
            }
        })) failPromotion(ticket, "external transition Shell queue unavailable");
    }

    private void scheduleSideSurfaceRestore(Slot slot, int taskId, Object token,
            long bindingEpoch, long epoch) {
        for (long delay : new long[]{90L, 320L, 800L}) {
            main.postDelayed(() -> {
                if (scene != ACTIVE || sceneEpoch != epoch || !isActive(slot)
                        || slot.taskId != taskId || slot.taskEpoch != bindingEpoch
                        || !java.util.Objects.equals(slot.taskToken, token)
                        || !slot.occupied || slot.promoting || slot.parked
                        || slot.windowMode != 6) return;
                reapplyScale(slot);
            }, delay);
        }
    }


    private MiStepLayout makeAdaptiveLayout(boolean right) {
        return MiStepLayout.of(screenW, screenH, right, screenDensityDpi / 160f,
                DeviceProfile.isTablet(ctx));
    }


    /** 调试广播入口：打印宿主 View 树（定位残带/残留视图）。 */
    public static void debugDumpViews() {
        MiStepHost host = sInstance;
        if (host == null) { log("debugDumpViews: host not started"); return; }
        host.main.post(() -> host.dumpViewTree());
    }

    private void dumpViewTree() {
        if (root == null) { log("view tree: root null"); return; }
        log("view tree root children=" + root.getChildCount());
        dumpViewRecursive(root, 0);
    }

    private void dumpViewRecursive(View view, int depth) {
        if (view == null) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < depth; i++) sb.append("| ");
        sb.append(view.getClass().getSimpleName())
                .append(" vis=").append(view.getVisibility())
                .append(" l=").append(view.getLeft()).append(" t=").append(view.getTop())
                .append(" w=").append(view.getWidth()).append(" h=").append(view.getHeight())
                .append(" a=").append(view.getAlpha());
        if (view.getBackground() != null) {
            sb.append(" bg=").append(view.getBackground().getClass().getSimpleName());
        }
        log("view: " + sb);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                dumpViewRecursive(group.getChildAt(i), depth + 1);
            }
        }
    }


    /** 交换确认后把新主任务 leash 完全复位：position/matrix/alpha/crop，避免副格残留变换把画面顶到主区上方。 */
    private void resetMainTaskLeash(int taskId) {
        if (taskId < 0) return;
        try {
            Object organizer = shellOrganizer();
            if (organizer == null) return;
            Object leash = ShellCompat.taskLeash(organizer, taskId);
            if (leash == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) {
                return;
            }
            Object tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            try {
                XposedHelpers.callMethod(tx, "setPosition",
                        new Class<?>[]{Class.forName("android.view.SurfaceControl"),
                                float.class, float.class}, leash, 0f, 0f);
                XposedHelpers.callMethod(tx, "setMatrix",
                        new Class<?>[]{Class.forName("android.view.SurfaceControl"),
                                float.class, float.class, float.class, float.class},
                        leash, 1f, 0f, 0f, 1f);
                XposedHelpers.callMethod(tx, "setAlpha",
                        new Class<?>[]{Class.forName("android.view.SurfaceControl"),
                                float.class}, leash, 1f);
                XposedHelpers.callMethod(tx, "setCrop",
                        new Class<?>[]{Class.forName("android.view.SurfaceControl"),
                                android.graphics.Rect.class}, leash, null);
                XposedHelpers.callMethod(tx, "apply");
            } finally {
                try { XposedHelpers.callMethod(tx, "close"); } catch (Throwable ignored) {}
            }
            log("main task leash reset task=" + taskId);
        } catch (Throwable error) {
            log("reset main task leash failed task=" + taskId + ": " + error);
        }
    }

    private void launchQuick(QuickApp entry) {
        if (entry == null || entry.component == null || scene != ACTIVE
                || promotion != null || transferBusy) return;
        for (Slot slot : slots) {
            if (slot.index > SLOT_MAIN && sideTaskMatchesEntry(slot, currentUserId(), entry.component)) {
                log("top shortcut promotes existing side task slot=" + slot.index);
                onSlotTapped(slot.index);
                return;
            }
        }
        Intent launch = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(entry.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            ctx.startActivity(launch);
            log("top shortcut launch main " + entry.component.flattenToShortString());
            scheduleMainCropClear(1400L);
        } catch (Throwable error) {
            log("top shortcut launch failed: " + error);
            android.widget.Toast.makeText(ctx, "无法打开 " + entry.label,
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    /** Bottom-bar custom-app tool: same main-window launch as the rail. */
    private void launchPackageInMain(String pkg) {
        if (pkg == null || pkg.isEmpty() || scene != ACTIVE
                || promotion != null || transferBusy) return;
        for (Slot slot : slots) {
            if (slot.index > SLOT_MAIN && pkg.equals(slot.pkg)) {
                onSlotTapped(slot.index);
                return;
            }
        }
        Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
        // Global search / notes may expose no LAUNCHER entry; fall
        // back to an exported MAIN activity instead of giving up.
        if (launch == null) launch = exportedMainIntent(pkg);
        if (launch == null) {
            android.widget.Toast.makeText(ctx, "这个应用打不开",
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            ctx.startActivity(launch);
            scheduleMainCropClear(1400L);
        } catch (Throwable error) {
            log("bar custom app launch failed: " + error);
            android.widget.Toast.makeText(ctx, "这个应用打不开",
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private Intent exportedMainIntent(String pkg) {
        try {
            android.content.pm.PackageManager pm = ctx.getPackageManager();
            Intent probe = new Intent(Intent.ACTION_MAIN).setPackage(pkg);
            for (android.content.pm.ResolveInfo info
                    : pm.queryIntentActivities(probe, 0)) {
                if (info.activityInfo != null && info.activityInfo.exported
                        && info.activityInfo.enabled) {
                    log("bar launch exported main " + pkg + "/"
                            + info.activityInfo.name);
                    return new Intent(Intent.ACTION_MAIN).setComponent(
                            new ComponentName(pkg, info.activityInfo.name));
                }
            }
            android.content.pm.PackageInfo info = pm.getPackageInfo(pkg,
                    android.content.pm.PackageManager.GET_ACTIVITIES);
            if (info.activities != null)
                for (android.content.pm.ActivityInfo activity : info.activities)
                    if (activity.exported && activity.enabled) {
                        log("bar launch exported activity " + pkg + "/"
                                + activity.name);
                        return new Intent(Intent.ACTION_MAIN).setComponent(
                                new ComponentName(pkg, activity.name));
                    }
        } catch (Throwable error) {
            log("bar launch fallback failed " + pkg + ": " + error);
        }
        return null;
    }

    private void openSettingsInMain() {
        if (scene != ACTIVE || promotion != null || transferBusy) return;
        for (Slot slot : slots) {
            if (slot.index > SLOT_MAIN && sideTaskMatchesUser(slot, currentUserId())
                    && "com.android.settings".equals(slot.pkg)) {
                onSlotTapped(slot.index);
                return;
            }
        }
        try {
            Intent settings = new Intent(android.provider.Settings.ACTION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            ctx.startActivity(settings);
            log("system settings launched in main");
        } catch (Throwable error) {
            log("system settings launch failed: " + error);
            android.widget.Toast.makeText(ctx, "无法打开系统设置",
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void beginWindowDrag(MotionEvent event) {
        if (isSideMotionRunning()) finishSideScroll();
        dragMoved = false;
        dragStartRawX = event.getRawX();
        dragStartRawY = event.getRawY();
        dragTarget = null;
    }

    private void updateWindowDrag(MotionEvent event) {
        float dx = event.getRawX() - dragStartRawX;
        float dy = event.getRawY() - dragStartRawY;
        if (!dragMoved && dx * dx + dy * dy < dp(10) * dp(10)) return;
        dragMoved = true;
        if (swapGhost == null) createDragGhost();
        if (swapGhost != null) {
            swapGhost.setX(event.getRawX() - swapGhost.getWidth() * 0.5f);
            swapGhost.setY(event.getRawY() - swapGhost.getHeight() * 0.5f);
        }
        Slot target = slotAtPoint(event.getRawX(), event.getRawY());
        if (target != dragTarget) {
            setDropHighlight(dragTarget, false);
            dragTarget = target;
            setDropHighlight(dragTarget, true);
        }
    }

    private void finishWindowDrag(MotionEvent event) {
        boolean cancelled = event.getActionMasked() == MotionEvent.ACTION_CANCEL;
        boolean moved = dragMoved;
        Slot target = slotAtPoint(event.getRawX(), event.getRawY());
        setDropHighlight(dragTarget, false);
        if (swapGhost != null) {
            root.removeView(swapGhost);
            swapGhost = null;
        }
        dragTarget = null;
        if (!moved || cancelled) return;
        if (target == null) {
            log("window drag ended outside side cells");
            return;
        }
        if (target.occupied) {
            log("window drag target occupied slot=" + target.index);
            android.widget.Toast.makeText(ctx, "请拖到空白副槽",
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        log("window drag collect main into slot=" + target.index);
        captureMainIntoEmptySlot(target);
    }

    private void createDragGhost() {
        TextView ghost = new TextView(ctx);
        ghost.setText("当前应用");
        ghost.setTextColor(HyperOsStyle.textPrimary(ctx));
        ghost.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f);
        ghost.setTypeface(android.graphics.Typeface.create(
                "sans-serif-medium", android.graphics.Typeface.NORMAL));
        ghost.setGravity(Gravity.CENTER);
        ghost.setAlpha(0.92f);
        ghost.setElevation(1600f);
        ghost.setBackground(HyperOsStyle.glassPill(ctx, 18f, true));
        int width = dp(120), height = dp(56);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(width, height);
        params.leftMargin = Math.round(dragStartRawX - width * 0.5f);
        params.topMargin = Math.round(dragStartRawY - height * 0.5f);
        root.addView(ghost, params);
        swapGhost = ghost;
        root.requestLayout();
    }

    private void setDropHighlight(Slot slot, boolean active) {
        if (slot == null || slot.hint == null) return;
        slot.hint.setScaleX(1f);
        slot.hint.setScaleY(1f);
        LiveSwapVisualLease.writeAlpha(slot.hint, 1f);
    }

    /** 侧栏第 slotIndex 格的分段底板 top（与相邻格共享边界，保证列无缝）。 */
    private int sideSegmentTop(int slotIndex) {
        if(layout!=null && layout.tabletLandscape)return layout.cellBounds(slotIndex-1)[1];
        if (slotIndex <= 1 || layout == null) return layout == null ? 0 : layout.topStrip;
        int[] previous = layout.cellBounds(slotIndex - 2);
        return previous[3];
    }

    /** 侧栏第 slotIndex 格的分段底板高度。 */
    private int sideSegmentHeight(int slotIndex) {
        if (layout == null) return 1;
        if(layout.tabletLandscape) {
            int[] b=layout.cellBounds(slotIndex-1);return b[3]-b[1];
        }
        int top = sideSegmentTop(slotIndex);
        int bottom = slotIndex >= CELL_SLOT_COUNT - 1 ? screenH - layout.bottomReserve - layout.dotsReserve : layout.cellBounds(slotIndex - 1)[3];
        return Math.max(1, bottom - top);
    }

    private Slot slotAtPoint(float x, float y) {
        if (!isInSideViewport(x, y)) return null;
        for (Slot slot : slots) {
            if (slot.index <= SLOT_MAIN || slot.index >= CELL_SLOT_COUNT || slot.rect == null) continue;
            if (slot.sideRow >= 0 && !slot.sideShown) continue;
            if (x >= slot.rect[0] && x < slot.rect[2]
                    && y >= slot.rect[1] && y < slot.rect[3]) return slot;
        }
        return null;
    }

    private int dp(float value) {
        return Math.round(ctx.getResources().getDisplayMetrics().density * value);
    }

    private boolean presentsSlot(Slot slot) {
        if (slot.index == SLOT_TOP) return true;
        return slot.sideRow >= 0 ? slot.sideShown : slot.index < CELL_SLOT_COUNT;
    }

    private boolean canMoveSideRows() {
        return scene == ACTIVE && screenOn && !keyguardLocked && !workspaceEntering
                && !taskCellsCovered && !transferBusy && promotion == null && cellMotion == null
                && sideDismiss == null && carrierSlotIndex < 0;
    }

    private boolean isInSideViewport(float x, float y) {
        return layout != null && layout.sideViewportContains(x, y);
    }

    private Rect sideViewportBounds() {
        return new Rect(layout.sideViewportLeft, layout.sideViewportTop,
                layout.sideViewportRight, layout.sideViewportBottom);
    }

    private boolean trackSideScroll(MotionEvent event) {
        // v1.0.40: single-finger side scrolling disabled; paging is
        // two-finger only so dismiss/drag/long-press keep their gestures.
        if (true) return false;
        final int action = event.getActionMasked();
        // A fired long press owns this stream: side scroll must not
        // capture the vertical drag moves (side<->side drag in
        // scrolling mode) before the slot touch handler sees them.
        if (dragSlot != null || dragArmedSlot != null) {
            if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL
                    || action == MotionEvent.ACTION_POINTER_DOWN
                    || action == MotionEvent.ACTION_POINTER_UP) {
                sideArmed = sideCaptured = false;
                recycleSideVelocity();
            }
            return false;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            recycleSideVelocity();
            sideCaptured = false;
            sideDownX = event.getX();
            sideDownY = event.getY();
            sideLastPosition = layout.tabletLandscape ? sideDownX : sideDownY;
            sideArmed = sideScrolling && canMoveSideRows()
                    && (maxSideOffset() > 0 || isSideMotionRunning())
                    && isInSideViewport(sideDownX, sideDownY);
            if (sideArmed) {
                sideVelocity = android.view.VelocityTracker.obtain();
                if (isSideMotionRunning()) {
                    if (!sideCompacting && !sideDesktopRevealing) cancelSideAnimator();
                    sideCaptured = true;
                }
                sideVelocity.addMovement(event);
            }
            return sideCaptured;
        }
        if (!sideArmed && !sideCaptured) return false;
        if (sideVelocity != null) sideVelocity.addMovement(event);
        if (!canMoveSideRows() || action == MotionEvent.ACTION_POINTER_DOWN
                || action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) {
            boolean consumed = sideCaptured;
            int velocity = 0;
            if (consumed && action == MotionEvent.ACTION_UP && sideVelocity != null) {
                ViewConfiguration config = ViewConfiguration.get(ctx);
                sideVelocity.computeCurrentVelocity(1000, config.getScaledMaximumFlingVelocity());
                int pointer = event.getPointerId(0);
                float pixelsPerSecond = -(layout.tabletLandscape
                        ? sideVelocity.getXVelocity(pointer) : sideVelocity.getYVelocity(pointer));
                if (Math.abs(pixelsPerSecond) >= config.getScaledMinimumFlingVelocity())
                    velocity = Math.round(pixelsPerSecond);
            }
            sideArmed = sideCaptured = false;
            recycleSideVelocity();
            if (!consumed && compactPending) requestCompaction();
            if (consumed && !sideCompacting && !sideDesktopRevealing) {
                if (canMoveSideRows()) {
                    if (!flingSideRows(velocity)) settleSideScroll();
                }
                else finishSideScroll();
            }
            return consumed;
        }
        if (sideCompacting || sideDesktopRevealing) return sideCaptured;
        if (action != MotionEvent.ACTION_MOVE) return sideCaptured;
        boolean horizontal = layout.tabletLandscape;
        float position = horizontal ? event.getX() : event.getY();
        if (!sideCaptured) {
            float dx = event.getX() - sideDownX;
            float dy = event.getY() - sideDownY;
            float along = horizontal ? dx : dy;
            float across = horizontal ? dy : dx;
            int slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
            if (Math.max(Math.abs(along), Math.abs(across)) <= slop) return false;
            sideArmed = false;
            if (Math.abs(along) <= Math.abs(across)) {
                recycleSideVelocity();
                return false;
            }
            sideCaptured = true;
            sideLastPosition = (horizontal ? sideDownX : sideDownY) + Math.copySign(slop, along);
        }
        setSideOffset(sideOffset + (sideLastPosition - position) / sidePitch());
        sideLastPosition = position;
        return true;
    }

    private float sidePitch() {
        return layout.sideScrollPitch();
    }

    private int maxSideOffset() {
        return SidePagePolicy.pageOffsetRows(sidePageCount - 1, layout.cellCount);
    }

    private int currentSidePage() {
        return layout == null ? 0
                : SidePagePolicy.pageOfOffset(sideOffset, layout.cellCount,
                        sidePageCount);
    }

    private void syncLayoutPageCount() {
        if (layout != null) layout.sidePageCount = sidePageCount;
    }

    private void updateSidePageIndicator() {
        syncLayoutPageCount();
        if (topBar != null) topBar.setSidePageLabel(null);
        ensurePageDots();
        if (pageDots != null) pageDots.invalidate();
    }

    /** v1.0.41 page dots in the strip freed under the lifted cells. */
    private void ensurePageDots() {
        if (root == null || layout == null || layout.tabletLandscape) return;
        if (pageDots == null) {
            pageDots = new View(ctx) {
                private float downX, downY;
                private boolean longFired;
                private final Runnable longPress = () -> {
                    longFired = true;
                    showPagePopup();
                };
                @Override protected void onDraw(android.graphics.Canvas canvas) {
                    super.onDraw(canvas);
                    int count = SidePagePolicy.dotCount(sidePageCount);
                    int current = Math.min(currentSidePage(), count - 1);
                    float r = Math.max(3f, getHeight() * 0.16f);
                    float gap = r * 3.2f;
                    float cx = getWidth() / 2f - gap * (count - 1) / 2f;
                    android.graphics.Paint paint = new android.graphics.Paint(
                            android.graphics.Paint.ANTI_ALIAS_FLAG);
                    for (int i = 0; i < count; i++) {
                        paint.setColor(i == current ? 0xffffffff : 0x66ffffff);
                        canvas.drawCircle(cx + gap * i, getHeight() / 2f,
                                i == current ? r * 1.25f : r, paint);
                    }
                }
                @Override public boolean onTouchEvent(MotionEvent event) {
                    switch (event.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            downX = event.getX(); downY = event.getY();
                            longFired = false;
                            removeCallbacks(longPress);
                            postDelayed(longPress,
                                    ViewConfiguration.getLongPressTimeout());
                            return true;
                        case MotionEvent.ACTION_MOVE: {
                            float dx = event.getX() - downX;
                            float dy = event.getY() - downY;
                            int slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
                            if (Math.abs(dx) > slop || Math.abs(dy) > slop)
                                removeCallbacks(longPress);
                            // v1.0.46: dots slide follows the finger,
                            // push-and-squeeze, stops where it stops.
                            if (!longFired && sidePageCount > 1
                                    && Math.abs(dx) > slop
                                    && Math.abs(dx) > Math.abs(dy)) {
                                if (!pageDragActive)
                                    beginPageDrag(downX, event.getEventTime());
                                movePageDrag(event.getX(), event.getEventTime());
                            }
                            return true;
                        }
                        case MotionEvent.ACTION_UP: {
                            removeCallbacks(longPress);
                            if (pageDragActive) settlePageDrag(false);
                            return true;
                        }
                        default:
                            removeCallbacks(longPress);
                            if (pageDragActive) settlePageDrag(true);
                            return true;
                    }
                }
            };
            pageDots.setContentDescription("侧栏页码，左右滑切换，长按管理页");
            root.addView(pageDots);
        }
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                layout.cellWidth, Math.max(1, layout.dotsReserve));
        params.leftMargin = layout.cellX;
        params.topMargin = layout.sideViewportBottom;
        pageDots.setLayoutParams(params);
        pageDots.bringToFront();
    }

    /** v1.0.42 page manager: long-press dots. Rows jump to a page, the
     *  x closes that page (later pages shift forward), bottom + adds a
     *  page (max 6) -- the only way pages are added. Near-opaque panel,
     *  all touches intercepted so nothing falls through to windows. */
    private void showPagePopup() {
        if (root == null || layout == null || closingSidePage) return;
        hidePageClosePopup();
        pagePopupOpen = true;
        FrameLayout popup = new FrameLayout(ctx);
        popup.setBackgroundColor(0x40000000);
        popup.setClickable(true);
        popup.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_UP)
                hidePageClosePopup();
            return true;
        });
        // v1.0.43: same tone as the custom quick-apps page (light glass
        // panel, dark text, pale row cards, large radius).
        FrameLayout panel = new FrameLayout(ctx);
        // v1.0.41: unified popup glass translucency.
        panel.setBackground(HyperOsStyle.popupGlass(ctx, 28f));
        panel.setClickable(true);
        panel.setOnTouchListener((v, e) -> true);
        int pad = dp(14), rowH = dp(56), gap = dp(8);
        int panelW = Math.min(dp(248), screenW - dp(32));
        int current = currentSidePage();
        TextView title = new TextView(ctx);
        title.setText("页面");
        title.setTextColor(0xff14181d);
        title.setTextSize(20f);
        title.setTypeface(android.graphics.Typeface.create(
                "sans-serif-medium", android.graphics.Typeface.NORMAL));
        title.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-1, dp(44));
        tp.leftMargin = pad + dp(6); tp.topMargin = pad;
        panel.addView(title, tp);
        int rowsTop = pad + dp(44);
        for (int i = 0; i < sidePageCount; i++) {
            final int page = i;
            boolean isCurrent = page == current;
            android.graphics.drawable.GradientDrawable card =
                    new android.graphics.drawable.GradientDrawable();
            card.setColor(isCurrent ? 0xffd9e9fb : 0xffeef1f5);
            card.setCornerRadius(dp(18));
            TextView item = new TextView(ctx);
            item.setText((isCurrent ? "● " : "○ ") + "第" + (page + 1) + "页");
            item.setTextColor(0xff1a1d21);
            item.setTextSize(16f);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(18), 0, dp(52), 0);
            item.setBackground(card);
            item.setClickable(true);
            item.setOnClickListener(v -> {
                hidePageClosePopup();
                requestSidePage(page, Integer.compare(page, currentSidePage()));
            });
            FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(
                    panelW - pad * 2, rowH);
            ip.leftMargin = pad;
            ip.topMargin = rowsTop + i * (rowH + gap);
            panel.addView(item, ip);
            TextView close = new TextView(ctx);
            close.setText("✕");
            close.setTextSize(15f);
            close.setGravity(Gravity.CENTER);
            boolean enabled = sidePageCount > 1;
            close.setTextColor(enabled ? 0xff5a636e : 0x445a636e);
            android.graphics.drawable.GradientDrawable circle =
                    new android.graphics.drawable.GradientDrawable();
            circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            circle.setColor(0x14000000);
            close.setBackground(circle);
            close.setClickable(enabled);
            if (enabled) close.setOnClickListener(v -> {
                reopenPagePopup = true;
                hidePageClosePopup();
                closeSidePage(page);
            });
            FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(dp(34), dp(34));
            cp.leftMargin = panelW - pad - dp(42);
            cp.topMargin = rowsTop + i * (rowH + gap) + (rowH - dp(34)) / 2;
            panel.addView(close, cp);
        }
        TextView add = new TextView(ctx);
        boolean canAdd = SidePagePolicy.canAddPage(sidePageCount);
        add.setText("＋");
        add.setTextSize(22f);
        add.setGravity(Gravity.CENTER);
        add.setTextColor(canAdd ? 0xff1677ff : 0x441677ff);
        android.graphics.drawable.GradientDrawable addCard =
                new android.graphics.drawable.GradientDrawable();
        addCard.setColor(0xffffffff);
        addCard.setCornerRadius(dp(18));
        add.setBackground(addCard);
        add.setClickable(canAdd);
        if (canAdd) add.setOnClickListener(v -> {
            hidePageClosePopup();
            addSidePage();
        });
        FrameLayout.LayoutParams ap = new FrameLayout.LayoutParams(
                panelW - pad * 2, rowH);
        ap.leftMargin = pad;
        ap.topMargin = rowsTop + sidePageCount * (rowH + gap);
        panel.addView(add, ap);
        int panelH = ap.topMargin + rowH + pad;
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(panelW, panelH);
        pp.leftMargin = Math.max(dp(12),
                Math.min(screenW - panelW - dp(12),
                        layout.cellX + layout.cellWidth / 2 - panelW / 2));
        pp.topMargin = Math.max(layout.topStrip,
                layout.sideViewportBottom - panelH - dp(8));
        popup.addView(panel, pp);
        pageClosePopup = popup;
        popup.setElevation(dp(24));
        root.addView(popup, new FrameLayout.LayoutParams(-1, -1));
        popup.bringToFront();
        refreshHostTouchRegion(true);
    }

    private void hidePageClosePopup() {
        boolean wasOpen = pagePopupOpen;
        pagePopupOpen = false;
        if (pageClosePopup != null && root != null)
            root.removeView(pageClosePopup);
        pageClosePopup = null;
        if (wasOpen) refreshHostTouchRegion(true);
    }

    /** Only page-adding path (popup +): build the new page's real
     *  TaskViews first, then slide to it. */
    private void addSidePage() {
        if (layout == null || !SidePagePolicy.canAddPage(sidePageCount)
                || !canMoveSideRows()) return;
        int page = sidePageCount;
        logSidePageDiag("add-before");
        sidePageCount++;
        syncLayoutPageCount();
        desiredSideRows = Math.max(desiredSideRows,
                SidePagePolicy.rowsForPage(page, layout.cellCount));
        updateSidePageIndicator();
        // v1.0.46: page count feeds the wrap/near math; relayout and
        // reconcile the visible page now so existing windows never
        // sit transparent while the new rows are being built.
        layoutSideViewport(true);
        reconcileCurrentSidePage("add-after");
        log("side page added pages=" + sidePageCount);
        if (sideOrder.size() < desiredSideRows) {
            pendingSidePage = page;
            appendSideRow();
        } else {
            switchSidePage(page, 1);
        }
    }

    /** Close a page: its apps return to background (not killed, same
     *  handback as swipe-remove), later pages shift forward, the freed
     *  empty slots park at the end for reuse. */
    private void closeSidePage(int closed) {
        if (closingSidePage || sidePageCount <= 1 || layout == null
                || closed < 0 || closed >= sidePageCount
                || !canMoveSideRows()) return;
        int cellCount = layout.cellCount;
        int from = closed * cellCount;
        if (from >= sideOrder.size()) return;
        java.util.ArrayList<Slot> pageSlots = new java.util.ArrayList<>(
                sideOrder.subList(from,
                        Math.min(sideOrder.size(), from + cellCount)));
        closingSidePage = true;
        logSidePageDiag("close-before");
        closeSidePageSlots(pageSlots, 0, () -> {
            closingSidePage = false;
            sideOrder.removeAll(pageSlots);
            sideOrder.addAll(pageSlots);
            int current = SidePagePolicy.pageAfterClose(
                    currentSidePage(), closed, sidePageCount);
            sidePageCount--;
            syncLayoutPageCount();
            desiredSideRows = Math.min(desiredSideRows,
                    SidePagePolicy.rowsForPage(sidePageCount - 1, cellCount));
            pendingSidePage = -1;
            cancelSideAnimator();
            sideOffset = SidePagePolicy.pageOffsetRows(current, cellCount);
            mapSideSlots((int) sideOffset);
            layoutSideViewport(true);
            updateSidePageIndicator();
            reconcileCurrentSidePage("close-after");
            log("side page closed=" + (closed + 1)
                    + " pages=" + sidePageCount + " current=" + (current + 1));
            if (reopenPagePopup) { reopenPagePopup = false; showPagePopup(); }
        });
    }

    private void closeSidePageSlots(java.util.List<Slot> pageSlots, int index,
                                    Runnable done) {
        if (index >= pageSlots.size()) { done.run(); return; }
        Slot slot = pageSlots.get(index);
        if (!slot.occupied || slot.taskId < 0 || slot.taskToken == null
                || slot.controller == null) {
            closeSidePageSlots(pageSlots, index + 1, done);
            return;
        }
        final int taskId = slot.taskId;
        // Closing a page hands tasks back to the background; a still
        // task must be unhidden/unmuted first or it returns carrying
        // the hidden flag and may vanish from recents (v1.0.57).
        // No play: it is going to the background, not resuming.
        if (slot.still) resumeStill(slot, false);
        returnToSystem(slot, false, () -> {
            if (slot.taskId == taskId) clearSlot(slot);
            closeSidePageSlots(pageSlots, index + 1, done);
        }, error -> {
            log("close page handback stopped task=" + taskId + ": " + error);
            closeSidePageSlots(pageSlots, index + 1, done);
        });
    }

    /** Two-finger horizontal swipe inside the side column switches page.
     *  v1.0.46 finger-follow: displacement maps directly to page
     *  progress (push-and-squeeze like the top roll), finger stops =
     *  animation stops; release settles by distance/velocity. */
    private boolean trackSidePageGesture(MotionEvent event) {
        final int action = event.getActionMasked();
        if (layout == null || layout.tabletLandscape || !sideScrolling) {
            pageGestureArmed = pageGestureFired = false;
            if (pageDragActive) settlePageDrag(true);
            return false;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN && event.getPointerCount() == 2
                && scene == ACTIVE && screenOn && !keyguardLocked
                && dragSlot == null
                && isInSideViewport(event.getX(0), event.getY(0))
                && isInSideViewport(event.getX(1), event.getY(1))) {
            // v1.0.47: a second finger in the side column is a paging
            // intent even if the first finger already armed a long-press
            // drag or started an outward dismiss; requiring those to be
            // idle made paging intermittently unresponsive (stuck).
            if (dragArmedSlot != null) cancelDragSwap("page-gesture");
            if (sideDismiss != null && sideDismiss.isTracking())
                sideDismiss.settle(false);
            pageGestureArmed = true;
            pageGestureFired = false;
            pageGestureStartX = (event.getX(0) + event.getX(1)) / 2f;
            pageGestureStartY = (event.getY(0) + event.getY(1)) / 2f;
            return false;
        }
        if (!pageGestureArmed) return false;
        if (action == MotionEvent.ACTION_MOVE && event.getPointerCount() >= 2) {
            float cx = (event.getX(0) + event.getX(1)) / 2f;
            float cy = (event.getY(0) + event.getY(1)) / 2f;
            float dx = cx - pageGestureStartX;
            float dy = cy - pageGestureStartY;
            int slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
            if (sidePageCount > 1 && Math.abs(dx) > slop
                    && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                if (!pageDragActive) {
                    pageGestureFired = true;
                    beginPageDrag(pageGestureStartX, event.getEventTime());
                }
                movePageDrag(cx, event.getEventTime());
            }
            return pageGestureFired;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
                || action == MotionEvent.ACTION_POINTER_UP) {
            boolean consumed = pageGestureFired;
            if (pageDragActive && (action != MotionEvent.ACTION_POINTER_UP
                    || event.getPointerCount() <= 2))
                settlePageDrag(action == MotionEvent.ACTION_CANCEL);
            if (event.getPointerCount() <= 2) pageGestureArmed = pageGestureFired = false;
            return consumed;
        }
        return pageGestureFired;
    }

    private float pageDragWidthPx() {
        return layout == null ? 1f : layout.cellWidth + layout.gap;
    }

    /** v1.0.48 diagnostics for the occupied-window jump/stuck report:
     *  gesture phase, offset and every attached occupied row's rect,
     *  view squeeze and leash scale. Lands in the runtime log, so an
     *  exported diagnostic bundle shows where the state machine sat. */
    private void logSidePageDiag(String phase) {
        StringBuilder sb = new StringBuilder("side page diag ").append(phase)
                .append(" offset=").append(sideOffset)
                .append(" page=").append(currentSidePage() + 1)
                .append('/').append(sidePageCount)
                .append(" drag=").append(pageDragActive)
                .append(" anim=").append(sidePageAnim != null)
                .append(" mainOnRight=").append(mainOnRight);
        for (Slot slot : sideOrder) {
            if (!slot.occupied) continue;
            sb.append(" [row").append(slot.sideRow)
                    .append(" rect=").append(java.util.Arrays.toString(slot.rect))
                    .append(" viewAlpha=").append(slot.view == null ? -1f
                            : slot.view.getAlpha())
                    .append(" viewScaleX=").append(slot.view == null ? -1f
                            : slot.view.getScaleX())
                    .append(" leashK=").append(slot.scaleApplied)
                    .append(" wantK=").append(scaleFor(slot))
                    .append(" shown=").append(slot.sideShown)
                    .append(" prepared=").append(slot.sidePrepared)
                    .append(" taskVisible=").append(slot.taskVisible)
                    .append(']');
        }
        log(sb.toString());
    }

    private void beginPageDrag(float startX, long time) {
        // v1.0.47: take over from wherever a settle animation currently
        // is instead of snapping back to the seated page offset (that
        // rebase made occupied windows jump when a fast repeat swipe
        // interrupted the previous settle).
        pageDragActive = true;
        cancelSideAnimator();
        // Virtual page (may be -1 or sidePageCount during a wrap
        // settle) so progress/target stay continuous with sideOffset.
        pageDragStartPage = Math.round(sideOffset / (float) layout.cellCount);
        pageDragStartOffset = sideOffset;
        pageDragStartX = pageDragLastX = startX;
        pageDragVelocity = 0f;
        pageDragLastTime = time;
        pageDragDiagOffset = sideOffset;
        logSidePageDiag("drag-begin");
    }

    private void movePageDrag(float x, long time) {
        if (!pageDragActive || layout == null) return;
        if (time > pageDragLastTime) {
            float measured = (x - pageDragLastX) * 1000f / (time - pageDragLastTime);
            pageDragVelocity = pageDragVelocity * 0.35f
                    + Math.max(-4000f, Math.min(4000f, measured)) * 0.65f;
        }
        pageDragLastX = x;
        pageDragLastTime = time;
        setSideOffset(SidePagePolicy.dragOffsetRows(pageDragStartOffset,
                x - pageDragStartX, pageDragWidthPx(), layout.cellCount));
        if (Math.abs(sideOffset - pageDragDiagOffset) >= 0.75f) {
            pageDragDiagOffset = sideOffset;
            logSidePageDiag("drag-move");
        }
        if (pageDots != null) pageDots.invalidate();
    }

    private void settlePageDrag(boolean cancelled) {
        if (!pageDragActive) return;
        pageDragActive = false;
        if (layout == null) return;
        // Progress is measured from the start page's seated offset, so
        // a drag that interrupted a settle mid-flight still settles by
        // where it actually is, not by this drag's travel alone.
        float progress = (sideOffset - SidePagePolicy.pageOffsetRows(
                pageDragStartPage, layout.cellCount)) / layout.cellCount;
        // Settle only ever lands on the start page or an adjacent one;
        // stepping from the virtual start page keeps wrap settles
        // sliding the same way instead of reversing across all pages.
        // Direction is the projected landing's, not the progress
        // sign (reverse fling), and a cancel returns to the virtual
        // start so the rebase below wraps instead of stranding a
        // negative / past-the-end offset.
        int virtual = SidePagePolicy.settleVirtualPage(pageDragStartPage,
                progress, pageDragVelocity, pageDragWidthPx(), cancelled);
        int page = Math.floorMod(virtual,
                SidePagePolicy.pageCount(sidePageCount));
        int target = SidePagePolicy.pageOffsetRows(virtual, layout.cellCount);
        float remaining = Math.abs(target - sideOffset) / layout.cellCount;
        log("side page drag settle page=" + (page + 1) + "/" + sidePageCount
                + " progress=" + progress + " velocity=" + pageDragVelocity);
        logSidePageDiag("drag-settle");
        updateSidePageIndicator();
        animateSideOffset(target, SidePagePolicy.settleDurationMs(remaining), () -> {
            sideOffset = SidePagePolicy.pageOffsetRows(page, layout.cellCount);
            mapSideSlots((int) sideOffset);
            layoutSideViewport(true);
            commitSideScrollPosition();
            logSidePageDiag("drag-settled");
            if (compactPending) requestCompaction();
        });
    }

    private void requestSidePage(int page, int direction) {
        if (layout == null || page < 0 || page >= sidePageCount
                || !canMoveSideRows()
                || page == currentSidePage() && pendingSidePage < 0) {
            updateSidePageIndicator();
            return;
        }
        int rows = SidePagePolicy.rowsForPage(page, layout.cellCount);
        if (sideOrder.size() < rows) {
            // Rows for an existing page (e.g. after close/reuse): create
            // real TaskViews first, switch only when every row exists.
            desiredSideRows = Math.max(desiredSideRows, rows);
            pendingSidePage = page;
            pendingSideDirection = direction;
            appendSideRow();
            return;
        }
        switchSidePage(page, direction);
    }

    private void switchSidePage(int page, int direction) {
        pendingSidePage = -1;
        syncLayoutPageCount();
        int current = currentSidePage();
        int virtual = Math.round(sideOffset / (float) layout.cellCount)
                + SidePagePolicy.virtualTargetPage(
                        current, page, direction, sidePageCount) - current;
        int target = SidePagePolicy.pageOffsetRows(virtual, layout.cellCount);
        log("side page switch to " + (page + 1) + "/" + sidePageCount
                + " offset=" + sideOffset + "->" + target);
        updateSidePageIndicator();
        // Same clock/curve/duration as the top roll (VsyncAnim 420ms
        // smootherstep); wrap slides keep their direction, then rebase.
        animateSideOffset(target, LiveSwapGeometry.ANIM_MS, () -> {
            sideOffset = SidePagePolicy.pageOffsetRows(page, layout.cellCount);
            mapSideSlots((int) sideOffset);
            layoutSideViewport(true);
            commitSideScrollPosition();
            if (compactPending) requestCompaction();
        });
    }

    private void setSideOffset(float offset) {
        float next = Math.min(maxSideOffset() + layout.cellCount,
                Math.max(-(float) layout.cellCount, offset));
        if (next == sideOffset) return;
        sideOffset = next;
        layoutSideViewport(false);
    }

    private void cancelSideAnimator() {
        android.animation.ValueAnimator animator = sideScrollAnimator;
        sideScrollAnimator = null;
        if (animator != null) animator.cancel();
        if (sidePageAnim != null) {
            sidePageAnim.cancel(); sidePageAnim = null;
            // v1.0.47: cancelling a settle must not strand the column
            // half-squeezed. If nothing supersedes it (new animation or
            // finger drag, both set synchronously by callers), settle
            // to the nearest page on the next main-loop turn.
            if (root != null) root.post(() -> {
                if (sidePageAnim != null || pageDragActive || layout == null
                        || layout.tabletLandscape || !sideScrolling) return;
                int nearest = Math.round(sideOffset / (float) layout.cellCount)
                        * layout.cellCount;
                if (sideOffset != nearest) animateSideOffset(nearest,
                        SidePagePolicy.settleDurationMs(
                                Math.abs(nearest - sideOffset) / layout.cellCount),
                        () -> {
                            int page = SidePagePolicy.pageOfOffset(
                                    sideOffset, layout.cellCount, sidePageCount);
                            sideOffset = SidePagePolicy.pageOffsetRows(
                                    page, layout.cellCount);
                            mapSideSlots((int) sideOffset);
                            layoutSideViewport(true);
                            commitSideScrollPosition();
                        });
            });
        }
        if (sideFlingFrame != null) {
            if (root != null) root.removeCallbacks(sideFlingFrame);
            sideFlingFrame = null;
            sideFling.forceFinished(true);
        }
        sideCompacting = false;
        sideCompactionShift.clear();
        if (sideDesktopRevealing) {
            sideDesktopRevealing = false;
            ++sideRevealGeneration;
        }
    }

    private boolean isSideMotionRunning() {
        return sideScrollAnimator != null || sidePageAnim != null
                || sideFlingFrame != null || sideDesktopRevealing;
    }

    private void recycleSideVelocity() {
        if (sideVelocity != null) {
            sideVelocity.recycle();
            sideVelocity = null;
        }
    }

    private boolean flingSideRows(int velocity) {
        final int start = Math.round(sideOffset * sidePitch());
        final int end = Math.round(maxSideOffset() * sidePitch());
        if (velocity == 0 || root == null || end <= 0 || (velocity < 0 && start <= 0)
                || (velocity > 0 && start >= end)
                || !android.animation.ValueAnimator.areAnimatorsEnabled()) return false;
        cancelSideAnimator();
        if (sideFling == null) sideFling = new android.widget.OverScroller(ctx);
        sideFling.fling(0, start, 0, velocity, 0, 0, 0, end);
        final FrameLayout host = root;
        final long epoch = sceneEpoch;
        sideFlingFrame = new Runnable() {
            @Override public void run() {
                if (sideFlingFrame != this) return;
                if (root != host || sceneEpoch != epoch || !canMoveSideRows()) {
                    finishSideScroll();
                    return;
                }
                if (sideFling.computeScrollOffset()) {
                    setSideOffset(sideFling.getCurrY() / sidePitch());
                    host.postOnAnimation(this);
                } else {
                    sideFlingFrame = null;
                    settleSideScroll();
                }
            }
        };
        log("side fling start offset=" + sideOffset + " velocity=" + velocity
                + " projected=" + (sideFling.getFinalY() / sidePitch()));
        host.postOnAnimation(sideFlingFrame);
        return true;
    }

    private void settleSideScroll() {
        final int target = Math.max(0,
                Math.min(maxSideOffset(), Math.round(sideOffset)));
        if (sideOffset == target || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            finishSideScroll();
            return;
        }
        animateSideOffset(target, 160L, this::finishSideScroll);
    }

    private void animateSideOffset(int target, long duration, Runnable done) {
        if (sideOffset == target) {
            setSideOffset(target);
            done.run();
            return;
        }
        cancelSideAnimator();
        final float from = sideOffset;
        VsyncAnim.Handle[] holder = new VsyncAnim.Handle[1];
        holder[0] = VsyncAnim.start("side-page", duration,
                fraction -> (float) LiveSwapGeometry.slideEasing(fraction),
                fraction -> {
                    // No canMoveSideRows gate: a transient busy flag
                    // mid-settle froze the column half-squeezed.
                    if (sidePageAnim == holder[0])
                        setSideOffset(from + (target - from) * fraction);
                },
                () -> {
                    if (sidePageAnim != holder[0]) return;
                    sidePageAnim = null;
                    done.run();
                }, null);
        sidePageAnim = holder[0];
        // Watchdog: if vsync callbacks stop (host churn), force the
        // settle to land instead of leaving windows stuck squeezed.
        if (root != null) root.postDelayed(() -> {
            if (sidePageAnim != holder[0]) return;
            logSidePageDiag("settle-watchdog");
            sidePageAnim = null;
            holder[0].cancel();
            setSideOffset(target);
            done.run();
        }, duration + 600L);
    }

    private void finishSideScroll() {
        boolean compacting = sideCompacting;
        cancelSideAnimator();
        recycleSideVelocity();
        sideArmed = sideCaptured = false;
        if (!sideScrolling && !compacting) return;
        commitSideScrollPosition();
        if (compacting) for (Slot slot : sideAttached) updateHint(slot);
        if (compactPending) requestCompaction();
    }

    /** Current-page occupied rows must never sit transparent after an
     *  add/close/jump/settle, whatever edge did or did not fire. */
    private void reconcileCurrentSidePage(String reason) {
        if (layout == null || scene != ACTIVE) return;
        for (Slot slot : sideOrder) {
            if (!slot.occupied || slot.still || !slot.sideShown) continue;
            updateHint(slot);
            if (!slot.taskVisible) {
                slot.visibilityRepair.reset();
                scheduleSideVisibilityRepair(slot, true);
            }
        }
        logSidePageDiag(reason);
    }

    private void commitSideScrollPosition() {
        if (sideScrolling) {
            sideOffset = Math.max(0,
                    Math.min(maxSideOffset(), Math.round(sideOffset)));
            mapSideSlots((int) sideOffset);
            layoutSideViewport(false);
            syncSideViewportFocus();
        } else {
            layoutSideViewport(true);
        }
        publishDesktopSideTasks();
        updateSidePageIndicator();
        reconcileCurrentSidePage("settle-reconcile");
        for (Slot slot : sideAttached) {
            ensureCellBackground(slot);
            // v1.0.48: settle always reasserts the full cell leash
            // scale; a mid-slide reapply must never strand a task
            // at a squeezed scale.
            if (slot.occupied && slot.sideShown) reapplyScale(slot);
        }
        log("side scroll settled row=" + (int) sideOffset + describeTasks());
    }

    /** Settled (no page motion) and fully inside the side viewport. */
    private boolean sideRowSettledInViewport(Slot slot) {
        return layout != null && !sideCaptured && !isSideMotionRunning()
                && slot.rect != null
                && slot.rect[0] >= layout.sideViewportLeft
                && slot.rect[2] <= layout.sideViewportRight
                && slot.rect[1] >= layout.sideViewportTop
                && slot.rect[3] <= layout.sideViewportBottom;
    }

    private boolean sideRowInPlace(Slot slot) {
        return !sideCaptured && !isSideMotionRunning()
                && slot.index < CELL_SLOT_COUNT && slot.rect != null
                && slot.rect[0] >= layout.sideViewportLeft && slot.rect[2] <= layout.sideViewportRight
                && slot.rect[1] >= layout.sideViewportTop && slot.rect[3] <= layout.sideViewportBottom;
    }

    private void revealSideTaskForDesktop(Slot slot, android.os.Bundle binding) {
        final FrameLayout host = root;
        final int old = Math.round(sideOffset);
        final long epoch = sceneEpoch;
        final int revealPage = SidePagePolicy.pageOfRow(slot.sideRow, layout.cellCount);
        sidePageCount = Math.max(sidePageCount,
                Math.min(SidePagePolicy.MAX_PAGES, revealPage + 1));
        syncLayoutPageCount();
        final int target = SidePagePolicy.pageOffsetRows(revealPage, layout.cellCount);
        cancelSideAnimator();
        recycleSideVelocity();
        sideArmed = sideCaptured = false;
        sideDesktopRevealing = true;
        final long generation = ++sideRevealGeneration;
        log("desktop side reveal start task=" + slot.taskId + " from=" + sideOffset + " to=" + target);
        animateSideOffset(target, Math.min(430L, 235L + 45L * Math.abs(target - old)), () -> {
            if (root != host || generation != sideRevealGeneration || !sideDesktopRevealing) return;
            commitSideScrollPosition();
            Runnable afterFrame = () -> {
                if (root != host || generation != sideRevealGeneration || !sideDesktopRevealing) return;
                sideDesktopRevealing = false;
                if (sceneEpoch == epoch && scene == ACTIVE && sideRowInPlace(slot)) {
                    log("desktop side reveal committed row=" + (int) sideOffset + " task=" + slot.taskId);
                    preannounceDesktopLaunch(binding);
                }
                if (compactPending) requestCompaction();
            };
            if (host.isHardwareAccelerated() && host.isAttachedToWindow()
                    && host.getViewTreeObserver().isAlive()) {
                host.getViewTreeObserver().registerFrameCommitCallback(() -> main.post(afterFrame));
                host.invalidate();
                main.postDelayed(() -> {
                    if (root == host && generation == sideRevealGeneration && sideDesktopRevealing) {
                        sideDesktopRevealing = false;
                        log("desktop side reveal frame not committed task=" + slot.taskId);
                        if (compactPending) requestCompaction();
                    }
                }, 350L);
            } else host.postOnAnimation(afterFrame);
        });
    }

    /**
     * A Slot always owns the same TaskView, controller and listener. Only after scrolling
     * settles do the visible owners take the physical indices used by swaps.
     */
    private void mapSideSlots(int firstRow) {
        Slot[] mapped = slots.clone();
        int tail = sideOrder.size() == slots.length - 2 ? CELL_SLOT_COUNT : SLOT_COUNT;
        for (int i = 0; i < sideOrder.size(); i++) {
            Slot owner = sideOrder.get(i);
            owner.sideRow = i;
            int viewportRow = i - firstRow;
            if (tail == SLOT_TOP) tail++; // TOP is independent of the scrolling row.
            int position = viewportRow >= 0 && viewportRow < layout.cellCount
                    ? 1 + viewportRow : tail++;
            mapped[position] = owner;
        }
        for (int i = 1; i < mapped.length; i++) {
            mapped[i].position(i);
            syncSlotWindowState(mapped[i]);
        }
        slots = mapped;
    }

    private void layoutSideViewport(boolean all) {
        if (root == null || layout == null || sideOrder.isEmpty()) return;
        if (all) {
            ensureSideViewport();
            for (Slot slot : sideOrder) applySideRow(slot, sideOffset, sideScrolling);
            syncSideViewportFocus();
        } else {
            for (int i = sideAttached.size() - 1; i >= 0; i--) {
                Slot slot = sideAttached.get(i);
                if (!nearSideViewport(slot.sideRow, sideOffset)) {
                    sideAttached.remove(i);
                    applySideRow(slot, sideOffset, false);
                }
            }
            for (Slot slot : sideOrder) applySideRow(slot, sideOffset, true);
        }
        root.invalidate();
    }

    /** Keep near rows warm without letting a clipped activity or its dialog take focus. */
    private void syncSideViewportFocus() {
        final long epoch = sceneEpoch;
        executeOnShell(() -> {
            if (sceneEpoch != epoch || (scene != ACTIVE && scene != RESUMING)
                    || !screenOn || keyguardLocked) return;
            try {
                Object wct = null;
                int clipped = 0;
                for (Slot slot : slots) {
                    if (slot.sideRow < 0 || !slot.occupied || slot.parked || slot.promoting
                            || slot.launching || slot.closing || slot.frozen) continue;
                    final int id = slot.taskId;
                    final Object token = slot.taskToken;
                    if (token == null || !controllerOwns(slot, id, token)
                            || windowModeOf(currentOrganizedTaskInfo(slot, id, token)) != 6) continue;
                    if (wct == null) wct = Class.forName("android.window.WindowContainerTransaction")
                            .getDeclaredConstructor().newInstance();
                    boolean focusable = slot.sideShown;
                    XposedHelpers.callMethod(wct, "setFocusable", token, focusable);
                    if (!focusable) clipped++;
                }
                if (sceneEpoch == epoch && wct != null)
                    applyWct("side-viewport-focus-outside-" + clipped, wct);
            } catch (Throwable error) {
                log("side viewport focus update: " + error);
            }
        });
    }

    /** Reparent in the draw transaction when ViewRootImpl replaces the native host surface. */
    private void observeSideViewportRoot(View observedRoot) {
        try {
            Object viewRoot = XposedHelpers.callMethod(observedRoot, "getViewRootImpl");
            Class<?> callback = XposedHelpers.findClass(
                    "android.view.ViewRootImpl$SurfaceChangedCallback", viewRoot.getClass().getClassLoader());
            Object observer = Proxy.newProxyInstance(callback.getClassLoader(), new Class<?>[]{callback},
                    (proxy, method, args) -> {
                        String name = method.getName();
                        if (observedRoot == root && sideViewport != null && !sideViewportCrop.isEmpty()
                                && args != null && args.length == 1
                                && ("surfaceCreated".equals(name) || "surfaceReplaced".equals(name))) {
                            try {
                                if (XposedHelpers.callMethod(observedRoot, "getViewRootImpl") != viewRoot)
                                    return null;
                                stageSideViewport(args[0], liveHostRootSurface(), sideViewportCrop);
                            } catch (Throwable error) {
                                log("side viewport host refresh failed: " + error);
                            }
                        }
                        return null;
                    });
            XposedHelpers.callMethod(viewRoot, "addSurfaceChangedCallback", observer);
            log("side viewport host callback registered");
        } catch (Throwable error) {
            log("side viewport host callback unavailable: " + error);
        }
    }

    private void stageSideViewport(Object tx, Object host, Rect crop) {
        XposedHelpers.callMethod(tx, "reparent", sideViewport, host);
        XposedHelpers.callMethod(tx, "setLayer", sideViewport, -2);
        XposedHelpers.callMethod(tx, "setWindowCrop", sideViewport, crop);
        // v1.0.61: ungated show resurrected the whole side subtree after
        // exit (surfaceCreated callback / relayout while SUSPENDED).
        if (scene == SUSPENDED || scene == SUSPENDING) {
            XposedHelpers.callMethod(tx, "setAlpha", sideViewport, 0f);
            XposedHelpers.callMethod(tx, "hide", sideViewport);
            return;
        }
        if (retainedResumeStaging()) XposedHelpers.callMethod(tx, "setAlpha", sideViewport, 0f);
        else XposedHelpers.callMethod(tx, "setAlpha", sideViewport, 1f);
        XposedHelpers.callMethod(tx, "show", sideViewport);
    }

    /** Fixed in display coordinates; SurfaceView may update its child position asynchronously. */
    private boolean ensureSideViewport() {
        Object tx = null;
        try {
            Object host = liveHostRootSurface();
            if (sideViewport == null
                    || !Boolean.TRUE.equals(XposedHelpers.callMethod(sideViewport, "isValid"))) {
                closeSurfaceObject(sideViewport, "release");
                Object builder = Class.forName("android.view.SurfaceControl$Builder")
                        .getDeclaredConstructor().newInstance();
                XposedHelpers.callMethod(builder, "setName", "MiStepSideViewport");
                XposedHelpers.callMethod(builder, "setParent", host);
                XposedHelpers.callMethod(builder, "setContainerLayer");
                sideViewport = XposedHelpers.callMethod(builder, "build");
                sideViewportCrop.setEmpty();
            }
            Rect crop = sideViewportBounds();
            tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
            stageSideViewport(tx, host, crop);
            XposedHelpers.callMethod(tx, "apply");
            sideViewportCrop.set(crop);
            return true;
        } catch (Throwable error) {
            log("side viewport unavailable: " + error);
            return false;
        } finally { closeSurfaceObject(tx, "close"); }
    }

    private void attachSideViewport(Slot slot, Object surface) {
        Object viewport = sideViewport;
        if (surface == null || viewport == null || sideViewportCrop.isEmpty()
                || surface == slot.sideViewportSurface && viewport == slot.sideViewportParent) return;
        Object tx = null;
        try {
            if (!Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid"))) return;
            tx = Class.forName("android.view.SurfaceControl$Transaction").getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(tx, "reparent", surface, viewport);
            XposedHelpers.callMethod(tx, "apply");
            slot.sideViewportSurface = surface;
            slot.sideViewportParent = viewport;
        } catch (Throwable error) { log("side viewport slot=" + slot.index + ": " + error); }
        finally { closeSurfaceObject(tx, "close"); }
    }

    private boolean nearSideViewport(int row, float offset) {
        if (layout.tabletLandscape || sidePageCount <= 1) {
            int start = (int) Math.floor(offset);
            return row >= start - 2 && row < start + layout.cellCount + 3;
        }
        return SidePagePolicy.nearPage(row, offset, layout.cellCount,
                sidePageCount);
    }

    private boolean clipToSideViewport(Rect rect) {
        return rect.intersect(layout.sideViewportLeft, layout.sideViewportTop,
                layout.sideViewportRight, layout.sideViewportBottom);
    }

    private void applySideRow(Slot slot, float offset, boolean scrolling) {
        Float shiftFrom = sideCompacting ? sideCompactionShift.get(slot) : null;
        if (shiftFrom != null) offset -= shiftFrom * (1f - sideCompactionProgress);
        int row = slot.sideRow - (int) Math.floor(offset);
        int[] rect = layout.sideScrollBounds(slot.sideRow, offset);
        boolean near = scrolling ? nearSideViewport(slot.sideRow, offset)
                : row >= 0 && row < layout.cellCount && !sideScrolling;
        Rect crop = new Rect(rect[0], rect[1], rect[2], rect[3]);
        boolean shown = near && clipToSideViewport(crop);
        boolean changed = shown != slot.sideShown;
        boolean preparationChanged = near != slot.sidePrepared;
        boolean preparing = near && preparationChanged;
        slot.sideShown = shown;
        slot.sidePrepared = near;
        slot.rect = rect;
        if (near) {
            if (!sideAttached.contains(slot)) sideAttached.add(slot);
        } else {
            sideAttached.remove(slot);
        }
        if (shown) crop.offset(-rect[0], -rect[1]);
        else crop.setEmpty();
        if (near) attachSideViewport(slot, getSurfaceField(slot.controller, "mSurfaceControl"));
        placeSideView(slot.view, rect, crop);
        placeSideView(slot.hint, rect, crop);
        if (slot.view != null) {
            int visibility = near ? View.VISIBLE : View.INVISIBLE;
            if (slot.view.getVisibility() != visibility) slot.view.setVisibility(visibility);
        }
        // v1.0.46: a shown occupied row whose view alpha was left at 0
        // (add-page race) stayed transparent until the next page add;
        // any layout pass now reconciles it instead of trusting the
        // unchanged shown/prepared flags.
        boolean alphaStuck = shown && slot.occupied && !slot.still
                && slot.view != null && slot.view.getAlpha() == 0f
                && workspaceAlpha > 0f && scene == ACTIVE;
        if (changed || preparationChanged || alphaStuck) updateHint(slot);
        else if (shown) refreshEmptyHintBackdrop(slot);
        if (preparing && slot.occupied) reapplyScale(slot);
        // v1.0.48 self-heal: a seated occupied row whose leash scale
        // is not the full cell scale (stale squeezed value from any
        // mid-slide reapply) gets restored on the next layout pass
        // instead of staying a narrow strip until the next page add.
        if (shown && slot.occupied && !slot.still && layout != null
                && !layout.tabletLandscape
                && rect[2] - rect[0] >= layout.cellWidth
                && slot.scaleApplied > 0f
                && Math.abs(slot.scaleApplied - scaleFor(slot)) > 0.0005f) {
            log("side row scale heal row=" + slot.sideRow
                    + " leashK=" + slot.scaleApplied
                    + " wantK=" + scaleFor(slot));
            reapplyScale(slot);
        }
        // v1.0.49: with 2 pages both stay prepared, so returning to
        // page 1 fired no preparing edge and its tasks (hidden while
        // away) stayed transparent until adding a 3rd page created
        // one. The shown edge must trigger the same unhide repair.
        if (SidePagePolicy.needsVisibilityRepair(changed && shown, preparing,
                slot.occupied, slot.still, slot.taskVisible)) {
            slot.visibilityRepair.reset();
            scheduleSideVisibilityRepair(slot, true);
        }
        updateTouchRegion(slot);
    }

    private void placeSideView(View view, int[] rect, Rect crop) {
        if (view == null) return;
        view.setX(rect[0]);
        view.setY(rect[1]);
        // v1.0.46 push-and-squeeze: keep the view at full cell size and
        // squeeze with scaleX around its left edge, so the task surface
        // is transformed, not resized (resizing every frame churned
        // the task config and flashed at settle).
        int fullWidth = layout == null || layout.tabletLandscape
                ? rect[2] - rect[0] : layout.cellWidth;
        float scaleX = fullWidth > 0
                ? Math.max(0.01f, (rect[2] - rect[0]) / (float) fullWidth) : 1f;
        view.setPivotX(0f);
        view.setPivotY(0f);
        view.setScaleX(scaleX);
        android.view.ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params != null && (params.width != fullWidth || params.height != rect[3] - rect[1])) {
            params.width = fullWidth;
            params.height = rect[3] - rect[1];
            view.setLayoutParams(params);
        }
        if (crop != null && !crop.isEmpty() && scaleX != 1f) {
            // Clip bounds are in unscaled local coordinates.
            crop = new Rect(Math.round(crop.left / scaleX), crop.top,
                    Math.round(crop.right / scaleX), crop.bottom);
        }
        view.setClipBounds(crop);
    }

    /** All busy operations retain their physical slots until their final frame. */
    private boolean compactScrollingSideRows() {
        final boolean enabled = workspaceOptions.scrollSideTasks;
        if (!enabled && sideOrder.isEmpty()) return false;
        if (slots[1].view == null || slots[SLOT_TOP].view == null) return true;
        if (!ensureSideViewport()) return true;
        if (sideOrder.isEmpty()) {
            int capacity = DeviceProfile.isTablet(ctx) ? MiStepLayout.MAX_CELL_COUNT : layout.cellCount;
            for (int i = 1; i <= capacity; i++) sideOrder.add(slots[i]);
        }
        final boolean wasScrolling = sideScrolling;
        final float previousOffset = sideOffset;
        final int requestedRow = Math.round(wasScrolling ? previousOffset : savedSideOffset);
        final Slot anchor = sideOrder.get(Math.min(sideOrder.size() - 1, requestedRow));
        // Once created, these rows keep their TaskViews across the toggle. Fixed
        // mode compacts the current physical cells and keeps the other rows parked.
        final int rowCount = enabled ? sideOrder.size() : layout.cellCount;
        // v1.0.23: no auto-sort; rows keep their positions, empty rows stay put.
        sideScrolling = enabled;
        if (enabled) {
            int anchorRow = anchor.occupied ? sideOrder.indexOf(anchor) : requestedRow;
            int page = Math.min(sidePageCount - 1,
                    SidePagePolicy.pageOfRow(Math.max(anchorRow, Math.round(previousOffset)), layout.cellCount));
            // Keep the page the user is on; compaction must not yank pages.
            page = wasScrolling ? Math.min(sidePageCount - 1, currentSidePage()) : page;
            sideOffset = SidePagePolicy.pageOffsetRows(page, layout.cellCount);
        } else {
            if (wasScrolling || anchor.occupied)
                savedSideOffset = anchor.occupied ? sideOrder.indexOf(anchor) : requestedRow;
            sideOffset = 0;
        }
        mapSideSlots((int) sideOffset);
        layoutSideViewport(true);
        Slot last = sideOrder.get(sideOrder.size() - 1);
        if (enabled && last.occupied
                && sideOrder.size() < SidePagePolicy.rowsForPage(
                        sidePageCount - 1, layout.cellCount)) appendSideRow();
        updateSidePageIndicator();
        return true;
    }

    /** Keep each original SurfaceView in motion while its row fills the gap. */
    private void animateSideCompaction() {
        final FrameLayout host = root;
        final long epoch = sceneEpoch;
        sideCompacting = true;
        sideCompactionProgress = 0f;
        for (Slot row : sideOrder) {
            applySideRow(row, sideOffset, sideScrolling);
            if (!row.occupied) updateHint(row);
        }
        android.animation.ValueAnimator animation = android.animation.ValueAnimator.ofFloat(0f, 1f);
        sideScrollAnimator = animation;
        animation.setDuration(LiveSwapGeometry.ANIM_MS);
        animation.setInterpolator(fraction -> (float) LiveSwapGeometry.slideEasing(fraction));
        animation.addUpdateListener(frame -> {
            if (sideScrollAnimator != animation || root != host || sceneEpoch != epoch) return;
            sideCompactionProgress = (float) frame.getAnimatedValue();
            for (Slot slot : sideCompactionShift.keySet()) applySideRow(slot, sideOffset, sideScrolling);
            host.invalidate();
        });
        animation.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animator) {
                if (sideScrollAnimator != animation) return;
                finishSideScroll();
                log("side compaction settled");
            }
        });
        log("side compaction start moving=" + sideCompactionShift.size());
        animation.start();
    }

    private void appendSideRow() {
        if (pendingSideView != null) return;
        if (layout != null && sideOrder.size() >= SidePagePolicy.maxRows(layout.cellCount)) return;
        final Object request = new Object();
        pendingSideView = request;
        try {
            ShellCompat.createTaskView(factory, ctx, executor, taskView ->
                    main.post(() -> finishAppendingSideRow(request, taskView)));
        } catch (Throwable error) {
            pendingSideView = null;
            log("add side row TaskView: " + error);
            return;
        }
        main.postDelayed(() -> {
            if (pendingSideView != request) return;
            pendingSideView = null;
            log("add side row TaskView: callback timed out");
        }, LAUNCH_TIMEOUT_MS);
    }

    private void finishAppendingSideRow(Object request, Object taskView) {
        if (pendingSideView != request || root == null || sInstance != this) {
            releaseUnattachedSideView(taskView);
            return;
        }
        pendingSideView = null;
        Slot[] existing = slots;
        Slot owner = new Slot(existing.length);
        owner.sideRow = sideOrder.size();
        Slot[] expanded = java.util.Arrays.copyOf(existing, existing.length + 1);
        expanded[owner.index] = owner;
        sideOrder.add(owner);
        slots = expanded;
        if (onTaskViewCreated(owner, taskView, false)) {
            if (sideOrder.size() < desiredSideRows) appendSideRow();
            else if (pendingSidePage >= 0 && canMoveSideRows())
                switchSidePage(pendingSidePage, pendingSideDirection);
            requestCompaction();
            return;
        }
        sideOrder.remove(owner);
        sideAttached.remove(owner);
        slots = existing;
        if (owner.hint != null) sideInputViewport.removeView(owner.hint);
        if (owner.view != null) sideInputViewport.removeView(owner.view);
        releaseUnattachedSideView(taskView);
    }

    private void releaseUnattachedSideView(Object taskView) {
        try { XposedHelpers.callMethod(taskView, "release"); }
        catch (Throwable error) { log("unused side TaskView release: " + error); }
    }

    private void removeCellBackground(Slot slot) {
        if (slot.topStrokeProducer != null) {
            try { slot.topStrokeProducer.release(); } catch (Throwable ignored) {}
            slot.topStrokeProducer = null;
        }
        if (slot.topStroke != null) {
            destroyCellSurface(slot.topStroke);
            slot.topStroke = null;
        }
        Object background = slot.cellBackground;
        slot.cellBackground = null;
        slot.cellBackgroundParent = null;
        if (slot.cellBackgroundProducer != null) {
            try { slot.cellBackgroundProducer.release(); } catch (Throwable ignored) {}
            slot.cellBackgroundProducer = null;
        }
        if (background == null) return;
        destroyCellSurface(background);
    }

    private void destroyCellSurface(Object background) {
        Object transaction = null;
        try {
            transaction = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(transaction, "remove", background);
            XposedHelpers.callMethod(transaction, "apply");
        } catch (Throwable failure) {
            log("cell backing cleanup failed: " + failure);
        } finally {
            closeSurfaceObject(transaction, "close");
            closeSurfaceObject(background, "release");
        }
    }

    private void closeSurfaceObject(Object object, String method) {
        if (object == null) return;
        try {
            XposedHelpers.callMethod(object, method);
        } catch (Throwable failure) {
            log("cell backing " + method + " failed: " + failure);
        }
    }

    private int slotIndexOfView(View view) {
        for (Slot s : slots) {
            if (s.view == view) {
                return s.index;
            }
        }
        return -1;
    }

    private void applyRect(Slot slot) {
        if (slot.sideRow >= 0) {
            applySideRow(slot, sideScrolling ? sideOffset : 0f, sideScrolling);
            return;
        }
        if (slot.rect == null) {
            return;
        }
        if (slot.view != null) {
            slot.view.setX(slot.rect[0]);
            slot.view.setY(slot.rect[1]);
            if (slot.view.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) slot.view.getLayoutParams();
                lp.width = slot.rect[2] - slot.rect[0];
                lp.height = slot.rect[3] - slot.rect[1];
                slot.view.setLayoutParams(lp);
            }
            if (slot.index != SLOT_TOP)
                slot.view.setClipBounds(new Rect(0, 0,
                        slot.rect[2] - slot.rect[0], slot.rect[3] - slot.rect[1]));
        }
        if (slot.hint != null) {
            boolean paneLocal=slot.index==SLOT_TOP;
            slot.hint.setX(paneLocal?0:slot.rect[0]);
            slot.hint.setY(paneLocal?0:slot.rect[1]);
            if (slot.hint.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) slot.hint.getLayoutParams();
                lp.width = paneLocal?-1:slot.rect[2] - slot.rect[0];
                lp.height = paneLocal?-1:slot.rect[3] - slot.rect[1];
                slot.hint.setLayoutParams(lp);
            }
        }
        ensureCellBackground(slot);
    }

    /**
     * Exchange the whole main/side orientation. The official layout keeps the two
     * windows anchored to opposite edges, so the shrinking and growing panes share a
     * moving divider instead of crossing through each other's centre.
     */
    private void setMainSide(boolean right) {
        if (layout != null && mainOnRight == right) return;
        // v1.0.50: re-ban still apps BEFORE the swap revives their
        // lifecycle; scheduled passes alone raced the revive and
        // let sound leak briefly during the page swap.
        for (Slot slot : slots) if (slot != null && slot.still)
            suppressStill(slot, "main-side-swap-pre");
        try {
            applyMainLayout(makeAdaptiveLayout(right));
            // Reopening from the opposite corner prepares Host geometry first.
            // The entry frame gate owns its animated zoom; an early steady write
            // would shrink the real main task before the backdrop is drawable.
            if (root != null && scene == ACTIVE && !workspaceEntering) writeZoom(true);
            scheduleAllStillSuppress("main-side-swap");
        } catch (Throwable error) {
            log("main side switch failed: " + error);
        }
    }

    /** Host geometry only. A live flip sends its correlated WMS zoom separately. */
    private void applyMainLayout(MiStepLayout target) {
        if (target == null || target.width != screenW || target.height != screenH)
            throw new IllegalArgumentException("stale Host layout");
        mainOnRight = target.mainOnRight;
        layout = target;
        MiStepStatusBarSampling.geometryChanged();
        if (topBar != null) topBar.setMainOnRight(mainOnRight);
        log("main side layout: " + (mainOnRight ? "right" : "left") + " " + layout.describe());
        applyWallpaperBackdrops();
        if (root == null) return;
        updateSideInputViewportBounds();
        if (layout.tabletLandscape) updateTopTaskGeometry();
        layoutSideViewport(true);
        for (int i = 1; i < CELL_SLOT_COUNT; i++) {
            Slot slot = slots[i];
            slot.rect = slotBounds(slot);
            applyRect(slot);
            updateTouchRegion(slot);
        }
        for (int i = 1; i < CELL_SLOT_COUNT; i++) {
            View backing = sideBackingViews[i];
            if (backing == null
                    || !(backing.getLayoutParams() instanceof FrameLayout.LayoutParams)) continue;
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) backing.getLayoutParams();
            int[] cell=target.cellBounds(i-1);
            // Same cell bounds as creation/refresh: the old segment geometry
            // (flush edge, sideWidth, shared-boundary tops) shifted the column
            // after a side swap and doubled the empty cell's border.
            params.leftMargin = cell[0];
            params.topMargin = target.tabletLandscape ? sideSegmentTop(i) : cell[1];
            params.width = cell[2]-cell[0];
            params.height = target.tabletLandscape ? sideSegmentHeight(i) : cell[3]-cell[1];
            backing.setLayoutParams(params);
        }
        positionFrameViews();
        hidePageClosePopup();
        updateSidePageIndicator();
        applyWallpaperBackdrops();
        root.requestLayout();
        root.invalidate();
        // Side swap moves the side column union; force the touchable
        // region (pill band included, same both orientations) to
        // recompute instead of leaving the pre-swap region delivered.
        refreshHostTouchRegion();
    }

    /** Touchable region lives in the insets listener; force recompute
     *  after top-face/occupancy changes or a stale region eats touches. */
    private long lastTouchRegionRelayoutAt;
    private String lastTouchRegionSignature;
    private long lastHostTouchInputKey;
    private boolean hostTouchInputApplied;
    private long lastHostTouchAppliedAt;
    private void refreshHostTouchRegion() { refreshHostTouchRegion(false); }

    /**
     * A2: hash of every input the insets listener (installHostTouchRegion)
     * and updatePillGestureExclusion read: lock/screen, clipboard,
     * preview/swap gates, layout identity (immutable geometry), screen
     * size, measured pill band, root location/attach state, window
     * params, top-face/roll and the occupied-top carve-out.
     */
    private long hostTouchInputKey() {
        long[] state = {1469598103934665603L};
        java.util.function.LongConsumer fold = value -> {
            state[0] ^= value;
            state[0] *= 1099511628211L;
        };
        fold.accept(keyguardLocked ? 1 : 0);
        fold.accept(screenOn ? 1 : 0);
        MiStepClipboard clipboard = MiStepClipboard.peek();
        fold.accept(clipboard != null && clipboard.isOpen() ? 1 : 0);
        fold.accept(swapPreview != null ? 1 : 0);
        fold.accept(cellMovePreview != null ? 1 : 0);
        fold.accept(liveSwapInputBlocked ? 1 : 0);
        fold.accept(pagePopupOpen ? 1 : 0);
        fold.accept(MiStepBarCustom.editorOpen ? 1 : 0);
        fold.accept(MiStepImeVisibility.visible() ? 1 : 0);
        Rect imeRect = MiStepImeVisibility.rect();
        fold.accept(imeRect.left); fold.accept(imeRect.top);
        fold.accept(imeRect.right); fold.accept(imeRect.bottom);
        fold.accept(System.identityHashCode(layout));
        fold.accept(((long) screenW << 32) | (screenH & 0xffffffffL));
        fold.accept(System.identityHashCode(root));
        fold.accept(root != null && root.isAttachedToWindow() ? 1 : 0);
        fold.accept(root == null ? -1 : root.getVisibility());
        if (layout != null && !layout.tabletLandscape) {
            int[] pillTouch = pillTouchScreenBounds();
            for (int v : pillTouch) fold.accept(v);
            int[] rootLoc = new int[2];
            if (root != null) root.getLocationOnScreen(rootLoc);
            fold.accept(rootLoc[0]);
            fold.accept(rootLoc[1]);
        }
        if (lp != null) {
            fold.accept(Float.floatToIntBits(lp.alpha));
            fold.accept(lp.flags);
            fold.accept(lp.width);
            fold.accept(lp.height);
        }
        fold.accept(topFace ? 1 : 0);
        fold.accept(topRoll != null && topRoll.showingTask() ? 1 : 0);
        Slot upper = slots[SLOT_TOP];
        if (upper != null) {
            fold.accept(upper.occupied ? 1 : 0);
            fold.accept(upper.parked ? 1 : 0);
            fold.accept(upper.still ? 1 : 0);
            if (upper.rect != null)
                for (int v : upper.rect) fold.accept(v);
            else fold.accept(-2);
        }
        return state[0];
    }

    private void refreshHostTouchRegion(boolean force) {
        if (root == null) return;
        long now = android.os.SystemClock.uptimeMillis();
        // A2: heartbeat used to requestApplyInsets + updateViewLayout
        // every 4s even when the region inputs were identical. Skip
        // while unchanged, but reassert at least every 60s so an
        // externally dropped region still self-heals; force (clipboard
        // / still paths) always applies immediately as before.
        long inputKey = hostTouchInputKey();
        if (!force && hostTouchInputApplied
                && inputKey == lastHostTouchInputKey
                && now - lastHostTouchAppliedAt < 60000L) return;
        updatePillGestureExclusion();
        root.requestApplyInsets();
        // requestApplyInsets alone may not recompute internal insets when
        // nothing else changed, leaving a stale touchable region that
        // eats top-window touches. Force a relayout, throttled (clipboard
        // open/close bypasses the throttle: a stale region there either
        // starves the panel buttons or eats main-window touches).
        boolean relaidOut = false;
        if (wm != null && lp != null && root.isAttachedToWindow()
                && (force || now - lastTouchRegionRelayoutAt >= 400L)) {
            lastTouchRegionRelayoutAt = now;
            try { wm.updateViewLayout(root, lp); relaidOut = true; }
            catch (Throwable ignored) {}
        }
        // Record only a delivered relayout: a throttled/failed pass
        // must be retried by the next event/heartbeat, not deduped.
        if (relaidOut) {
            lastHostTouchInputKey = inputKey;
            hostTouchInputApplied = true;
            lastHostTouchAppliedAt = now;
        }
    }

    /** v1.0.30: log the applied touchable region only when it changes,
     *  so diagnostics can verify the pill band and spot state races
     *  (heartbeat refresh recomputes the same region every 4s). */
    private void logTouchRegion(Region touchable) {
        String signature = String.valueOf(touchable);
        if (signature.equals(lastTouchRegionSignature)) return;
        lastTouchRegionSignature = signature;
        String pillBand = "";
        if (layout != null && !layout.tabletLandscape) {
            int[] pill = pillScreenBounds();
            int[] band = pillTouchScreenBounds();
            pillBand = " pill=" + pill[1] + ".." + pill[3]
                    + " band=" + band[1] + ".." + band[3]
                    + " centreDiff2=" + ((band[1] + band[3]) - (pill[1] + pill[3]));
        }
        log("host touch region=" + signature + pillBand
                + " scene=" + scene + " topFace=" + topFace
                + " mainOnRight=" + mainOnRight);
    }

    /**
     * v1.0.47: while the keyboard is up, carve its frame AND the whole
     * pill touch band out of the host region. Carving the IME frame
     * alone fixed the side/bottom cells (they sit inside the frame)
     * but not the bottom bar: the IME frame can end above the pill
     * band (bottom gesture strip below the keyboard window), leaving
     * the band deliverable, so taps on the keyboard's bottom rows
     * fired pill buttons. The band sits below the main window's
     * bottom edge, so a carved band falls to wallpaper/system
     * gestures, never to the app underneath. Keyboard hidden: no
     * carve, pill taps work as before (also in editor/clipboard
     * modal regions, which share this carve).
     */
    private void carveImeFromTouchRegion(Region touchable) {
        if (!MiStepImeVisibility.visible()) return;
        int[] rootLoc = new int[2];
        if (root != null) root.getLocationOnScreen(rootLoc);
        Rect ime = MiStepImeVisibility.rect();
        ime.offset(-rootLoc[0], -rootLoc[1]);
        // v1.0.55: the symbol/punctuation panel renders BELOW its
        // published IME frame (nav-strip height lower), so carving
        // only the frame left the host eating taps on the lower half
        // of every key -- taps landed only on the icon's top half,
        // the same display/touch split as the old pill-band bug.
        // While the keyboard is up nothing host-owned below its top
        // edge may take input: carve the full width down to the
        // screen bottom, like the pill band is centred on the icon.
        ime.left = Math.min(ime.left, -rootLoc[0]);
        ime.right = Math.max(ime.right, screenW - rootLoc[0]);
        ime.bottom = Math.max(ime.bottom, screenH - rootLoc[1]);
        touchable.op(ime, Region.Op.DIFFERENCE);
        if (layout != null && !layout.tabletLandscape) {
            int[] pillTouch = pillTouchScreenBounds();
            touchable.op(new Rect(pillTouch[0] - rootLoc[0],
                    pillTouch[1] - rootLoc[1],
                    pillTouch[2] - rootLoc[0],
                    pillTouch[3] - rootLoc[1]), Region.Op.DIFFERENCE);
        }
    }

    /** Only the top strip / side column receive host input; transitions may cover the display. */
    private void installHostTouchRegion() {
        Class<?> listenerClass = XposedHelpers.findClass(
                "android.view.ViewTreeObserver$OnComputeInternalInsetsListener", ctx.getClassLoader());
        Object listener = Proxy.newProxyInstance(listenerClass.getClassLoader(),
                new Class<?>[]{listenerClass}, (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                        if ("equals".equals(method.getName())) return proxy == args[0];
                        return "MiStepHostTouchRegion";
                    }
                    if (!"onComputeInternalInsets".equals(method.getName()) || root == null) {
                        return null;
                    }
                    Object info = args[0];
                    XposedHelpers.callMethod(info, "setTouchableInsets", 3); // TOUCHABLE_INSETS_REGION
                    Region touchable = (Region) XposedHelpers.getObjectField(info, "touchableRegion");
                    touchable.setEmpty();
                    if (keyguardLocked || !screenOn) {
                        logTouchRegion(touchable);
                        return null;
                    }
                    if (pagePopupOpen || MiStepBarCustom.editorOpen) {
                        // editor/popup still yields to keyboard below
                        // v1.0.43: popup panel extends over the main
                        // window, outside the normal host region (top
                        // panel / side column / pill), so its +/row taps
                        // passed through to the main task. Cover the
                        // display while open; region shrinks back on
                        // close via refreshHostTouchRegion(true).
                        touchable.set(0, 0, screenW, screenH);
                        carveImeFromTouchRegion(touchable);
                        logTouchRegion(touchable);
                        return null;
                    }
                    MiStepClipboard clipboard = MiStepClipboard.peek();
                    if (clipboard != null && clipboard.isOpen()) {
                        // v1.0.35 modal clipboard: the panel floats over
                        // the main window, outside the normal host region
                        // (top panel / side column / pill), so its close
                        // and trash taps passed through to the main task
                        // and did nothing. Cover the display while open;
                        // root dispatch closes on outside taps and lets
                        // panel/pill taps through. Region shrinks back on
                        // close via the clipboard state listener.
                        touchable.set(0, 0, screenW, screenH);
                        carveImeFromTouchRegion(touchable);
                        logTouchRegion(touchable);
                        return null;
                    }
                    if (swapPreview != null || cellMovePreview != null) {
                        touchable.set(0, 0, screenW, screenH);
                    } else if (liveSwapInputBlocked) {
                        touchable.set(0, 0, screenW, screenH);
                    } else if (layout.tabletLandscape) {
                        touchable.set(0, 0, screenW, layout.topStrip);
                        int[] b=layout.interactiveBounds();
                        touchable.op(new Rect(b[0],b[1],b[2],b[3]),Region.Op.UNION);
                    } else {
                        // Phone: host input only where host controls actually are.
                        // Margins, the main window, physical left/right edges and
                        // the bottom gesture band must pass through to the system
                        // gesture monitors / main task (v1.0.12 covered the whole
                        // top strip and bottom reserve: back + swipe-up died).
                        int[] panel = RenderGeometry.panelBounds(screenW, screenH);
                        touchable.set(panel[0], panel[1], panel[2], panel[3]);
                        touchable.op(new Rect(layout.cellX, layout.topStrip,
                                        layout.cellX + layout.cellWidth,
                                        screenH - layout.bottomReserve), Region.Op.UNION);
                        // v1.0.32 A2: pill band anchored to the measured
                        // pill rect, converted to root-local coordinates
                        // (region space), centred exactly on the icon
                        // centre and containing the whole pill, so any
                        // icon point is delivered to the host. No bottom
                        // carve-out: swipe-up starting below the visual
                        // pill arms the bottom spy, which pilfers at 2dp
                        // intent before any pill click can fire.
                        int[] pillTouch = pillTouchScreenBounds();
                        int[] rootLoc = new int[2];
                        root.getLocationOnScreen(rootLoc);
                        touchable.op(new Rect(pillTouch[0] - rootLoc[0],
                                pillTouch[1] - rootLoc[1],
                                pillTouch[2] - rootLoc[0],
                                pillTouch[3] - rootLoc[1]), Region.Op.UNION);
                        if (topFace) {
                            int[] top = RenderGeometry.topBounds(screenW, screenH);
                            touchable.op(new Rect(top[0], top[1], top[2], top[3]),
                                    Region.Op.UNION);
                        }
                    }
                    {
                        Slot upper=slots[SLOT_TOP];
                        // Occupied top window: always carve its rect out of
                        // the host region so taps/scrolls/long-press reach
                        // the task directly (v1.0.28). The old gate
                        // (pane choosing / rolling / promoting) left the
                        // host eating every top touch whenever any flag
                        // lagged, and the region only recomputes on insets.
                        if((topFace || (topRoll!=null && topRoll.showingTask())) && upper.occupied && !upper.parked && !upper.still && upper.rect!=null)
                            touchable.op(new Rect(upper.rect[0],upper.rect[1],upper.rect[2],upper.rect[3]),Region.Op.DIFFERENCE);
                    }
                    carveImeFromTouchRegion(touchable);
                    logTouchRegion(touchable);
                    return null;
                });
        XposedHelpers.callMethod(root.getViewTreeObserver(),
                "addOnComputeInternalInsetsListener", listener);
        log("host input: top/side only; system main passes through");
    }

    /** Side TaskViews return their touch areas to the host for tap/drag arbitration. */
    private void updateTouchRegion(Slot slot) {
        try {
            if (slot.view == null) {
                return;
            }
            // Only side cells exist. Their own scaled contents still use targeted injection.
            // A2: resolve the target rect first and skip re-applying an
            // identical region to the same view (scroll rows call this
            // per row); reassert at least every 30s so an externally
            // cleared region still self-heals. A6: cached Method.
            Rect visible = null;
            boolean full = false;
            if (liveSwapInputBlocked || (slot.sideRow >= 0 && !slot.sideShown)) {
                full = true;
            } else if (slot.index != SLOT_TOP && slot.rect != null) {
                int[] rect = slot.rect;
                visible = new Rect(rect[0], rect[1], rect[2], rect[3]);
                if (slot.sideRow >= 0 && !clipToSideViewport(visible)) {
                    full = true;
                    visible = null;
                }
            }
            long key = full ? 1L ^ (((long) screenW << 32) | (screenH & 0xffffffffL))
                    : visible == null ? 0L : 2L;
            if (visible != null) {
                key = key * 1099511628211L ^ visible.left;
                key = key * 1099511628211L ^ visible.top;
                key = key * 1099511628211L ^ visible.right;
                key = key * 1099511628211L ^ visible.bottom;
                key ^= ((long) screenW << 32) | (screenH & 0xffffffffL);
            }
            long now = android.os.SystemClock.uptimeMillis();
            if (slot.touchRegionView == slot.view && slot.touchRegionKey == key
                    && now - slot.touchRegionAppliedAt < 30000L) return;
            Method m = obscuredTouchRegionMethod(slot.view.getClass());
            Region arg = full ? new Region(0, 0, screenW, screenH)
                    : visible == null ? null : new Region(visible);
            m.invoke(slot.view, arg);
            slot.touchRegionView = slot.view;
            slot.touchRegionKey = key;
            slot.touchRegionAppliedAt = now;
        } catch (Throwable t) {
            slot.touchRegionView = null;
            log("updateTouchRegion slot=" + slot.index + " failed: " + t);
        }
    }

    // ---------------------------------------------------------------- v0.9 触摸仲裁与定向注入

    /**
     * 触摸规则（官方Mi Step语义 + 演示需要）：
     *   主区由系统处理，宿主不接收其触摸；
     *   副格有任务 → 轻点=与主区交换；滑动取消轻点，始终不操作副任务；
     *   空槽 → 不消费，交给宿主点击处理。
     */
    private boolean onSlotTouch(int slotIndex, MotionEvent e) {
        if (slotIndex <= SLOT_MAIN || slotIndex >= CELL_SLOT_COUNT) return false;
        if (taskCellsCovered) return true;
        Slot slot = slots[slotIndex];
        // Our MOVE session owns this pointer even while the task-transfer gate is held.
        if (sideDismiss != null && sideDismissSlot == slot) return followSideDismiss(slot, e);
        // An armed/active drag must always see its UP/CANCEL/second
        // finger, even if a transfer started meanwhile: swallowing the
        // UP here leaked the ghost and left the drag armed forever.
        if ((dragSlot == slot || dragArmedSlot == slot)
                && e.getActionMasked() != MotionEvent.ACTION_DOWN) {
            boolean handled = handleDragMotion(slot, e.getActionMasked(),
                    e.getRawX(), e.getRawY(), e.getPointerCount());
            if (handled || dragSlot == null) {
                if (e.getActionMasked() == MotionEvent.ACTION_UP
                        || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                    recycleBuffered(slot);
                    slot.injecting = false;
                }
                return true;
            }
        }
        if (slot.promoting || slot.launching || slot.closing || slot.frozen || slot.parked
                || transferBusy || promotion != null || cellMotion != null) {
            recycleBuffered(slot);
            slot.injecting = false;
            return true;
        }
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            log("slotTouch down slot=" + slotIndex + " occupied=" + slot.occupied
                    + " x=" + e.getRawX() + " y=" + e.getRawY());
        }
        if (!slot.occupied || slot.view == null) {
            return false;
        }
        boolean dismissUp = sideScrolling && layout.tabletLandscape;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                // A fresh DOWN supersedes any stale arm/drag whose UP
                // was lost; never carry it into the new stream.
                if (dragSlot != null) cancelDragSwap("new-down");
                dragArmedSlot = null;
                dragConsumedSlot = null;
                recycleBuffered(slot);
                slot.bufferedDown = MotionEvent.obtain(e);
                slot.touchTaskEpoch = slot.taskEpoch;
                slot.touchSceneEpoch = sceneEpoch;
                slot.injecting = false;
                armCloseBadgePress(slot, e);
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (handleDragMotion(slot, MotionEvent.ACTION_MOVE,
                        e.getRawX(), e.getRawY(), e.getPointerCount())) return true;
                if (closeBadgePressSlot == slot && closeBadgePress.active()
                        && !closeBadgePress.move(e.getPointerId(0), e.getPointerCount(),
                                e.getRawX(), e.getRawY(),
                                ViewConfiguration.get(ctx).getScaledTouchSlop())) {
                    cancelCloseBadgePress();
                }
                if (slot.bufferedDown != null && e.getPointerCount() == 1
                        && slot.touchTaskEpoch == slot.taskEpoch && slot.touchSceneEpoch == sceneEpoch) {
                    float dx = e.getRawX() - slot.bufferedDown.getRawX();
                    float dy = e.getRawY() - slot.bufferedDown.getRawY();
                    int slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
                    if (Math.abs(dx) > slop || Math.abs(dy) > slop) slot.injecting = true;
                    float along = dismissUp ? dy : dx;
                    float across = dismissUp ? dx : dy;
                    if (MiStepSideDismissGesture.starts(dismissUp || mainOnRight, along, across, slop)) {
                        dismissSideToBackground(slot);
                        if (sideDismiss != null && sideDismissSlot == slot) sideDismiss.follow(along);
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_POINTER_UP:
                // Second finger anywhere cancels an armed/active drag:
                // the remaining finger must not drop at its position.
                if (dragSlot != null || dragArmedSlot != null)
                    cancelDragSwap("second-pointer");
                if (closeBadgePressSlot == slot) cancelCloseBadgePress();
                recycleBuffered(slot);
                slot.injecting = true;
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (handleDragMotion(slot, e.getActionMasked(),
                        e.getRawX(), e.getRawY(), e.getPointerCount())) {
                    recycleBuffered(slot);
                    slot.injecting = false;
                    return true;
                }
                dragArmedSlot = null;
                if (closeBadgePressSlot == slot) cancelCloseBadgePress();
                MotionEvent down = slot.bufferedDown;
                boolean current = down != null && e.getActionMasked() == MotionEvent.ACTION_UP
                        && e.getPointerCount() == 1 && down.getPointerCount() == 1
                        && e.getPointerId(0) == down.getPointerId(0)
                        && slot.touchTaskEpoch == slot.taskEpoch && slot.touchSceneEpoch == sceneEpoch;
                float dx = current ? e.getRawX() - down.getRawX() : 0;
                float dy = current ? e.getRawY() - down.getRawY() : 0;
                int slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
                boolean dismiss = current && !slot.still && acceptsSideDismiss(
                        slot, dismissUp, dx, dy, e.getEventTime() - down.getEventTime());
                boolean tap = current && !slot.injecting && Math.abs(dx) <= slop && Math.abs(dy) <= slop;
                recycleBuffered(slot);
                slot.injecting = false;
                if (dismiss) {
                    dismissSideToBackground(slot);
                    if (sideDismiss != null && sideDismissSlot == slot) {
                        sideDismiss.follow(dismissUp ? dy : dx);
                        sideDismiss.settle(true);
                    }
                } else if (tap) {
                    log("cell tap slot=" + slotIndex + " -> swap");
                    onSlotTapped(slotIndex);
                }
                if (compactPending) compactCells();
                return true;
            }
            default:
                return false;
        }
    }

    private void recycleBuffered(Slot slot) {
        if (slot.bufferedDown != null) {
            slot.bufferedDown.recycle();
            slot.bufferedDown = null;
        }
    }

    private boolean followSideDismiss(Slot slot, MotionEvent e) {
        MiStepSideDismiss run = sideDismiss;
        if (!run.isTracking()) return true;
        MotionEvent down = slot.bufferedDown;
        int action = e.getActionMasked();
        boolean current = down != null && e.getPointerCount() == 1
                && e.getPointerId(0) == down.getPointerId(0)
                && slot.touchTaskEpoch == slot.taskEpoch && slot.touchSceneEpoch == sceneEpoch;
        float dx = current ? e.getRawX() - down.getRawX() : 0f;
        float dy = current ? e.getRawY() - down.getRawY() : 0f;
        boolean dismissUp = sideScrolling && layout.tabletLandscape;
        float along = dismissUp ? dy : dx;
        if (action == MotionEvent.ACTION_MOVE && current) { run.follow(along); return true; }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL || !current
                || action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) {
            boolean commit = current && action == MotionEvent.ACTION_UP
                    && acceptsSideDismiss(slot, dismissUp, dx, dy, e.getEventTime() - down.getEventTime());
            if (current) run.follow(along);
            recycleBuffered(slot); slot.injecting = false;
            run.settle(commit);
        }
        return true;
    }

    private boolean acceptsSideDismiss(Slot slot, boolean dismissUp, float dx, float dy, long elapsed) {
        if (slot.rect == null) return false;
        int span = dismissUp ? slot.rect[3] - slot.rect[1] : slot.rect[2] - slot.rect[0];
        return MiStepSideDismissGesture.accepts(dismissUp || mainOnRight,
                dismissUp ? dy : dx, dismissUp ? dx : dy, span,
                ctx.getResources().getDisplayMetrics().density,
                ViewConfiguration.get(ctx).getScaledTouchSlop(), elapsed);
    }

    private void dismissSideToBackground(Slot slot) {
        if (slot.still) return; // still: resume/close/drag only, no dismiss
        if (scene != ACTIVE || !screenOn || keyguardLocked || transferBusy || promotion != null
                || cellMotion != null || !isActive(slot) || !slot.occupied || slot.carrier
                || slot.parked || slot.frozen || slot.promoting || slot.launching || slot.closing
                || slot.taskId < 0 || slot.taskToken == null || slot.controller == null) return;
        for (Slot other : slots) if (other.launching || other.promoting || other.closing) return;
        final int taskId = slot.taskId;
        final long binding = slot.taskEpoch;
        final long epoch = sceneEpoch;
        final View hostRoot = root;
        log("side outward swipe -> background task=" + taskId + " slot=" + slot.index);
        MiStepLiveBackdrop preparing = null;
        LiveSwapVisualLease preparingVisuals = null;
        try {
            final MiStepLayout geometry = layout;
            final int emptyMask = 1 << slot.index;
            Rect strip = liveSideStrip(geometry);
            final MiStepLiveBackdrop backing = preparing = MiStepLiveBackdrop.create(liveHostRootSurface(),
                    wallpaperBackdrop, screenW, screenH, strip, strip,
                    canvas -> drawLiveEmptyHints(canvas, geometry, geometry, emptyMask), MiStepHost::log);
            final LiveSwapVisualLease visuals = preparingVisuals =
                    new LiveSwapVisualLease(sideBackingViews[slot.index], slot.hint);
            transferBusy = true;
            slot.promoting = true;
            final MiStepSideDismiss[] run = new MiStepSideDismiss[1];
            Runnable release = () -> {
                run[0].close();
                if (sideDismiss == run[0]) { sideDismiss = null; sideDismissSlot = null; }
                recycleBuffered(slot); slot.injecting = false;
                if (root == hostRoot && sceneEpoch == epoch) {
                    for (Slot cell : slots) updateCellSurfaceVisibility(cell);
                    visuals.restore();
                    hostRoot.invalidate();
                } else visuals.restore();
                backing.closeAfterFrame(hostRoot);
                if (compactPending) compactCells();
                finishPendingSuspend();
            };
            boolean dismissUp = sideScrolling && geometry.tabletLandscape;
            int span = dismissUp ? slot.rect[3] - slot.rect[1] : slot.rect[2] - slot.rect[0];
            float distance = (dismissUp || mainOnRight ? -1f : 1f)
                    * (span + HyperOsStyle.dp(ctx, 8f));
            run[0] = new MiStepSideDismiss(hostRoot, slot.view, distance, dismissUp,
                    () -> root == hostRoot && sceneEpoch == epoch && scene == ACTIVE
                            && isActive(slot) && slot.taskEpoch == binding && slot.taskId == taskId,
                    reachedEdge -> {
                        if (!reachedEdge) {
                            if (slot.taskEpoch == binding && slot.taskId == taskId) slot.promoting = slot.frozen;
                            transferBusy = false; release.run(); return;
                        }
                        returnToSystem(slot, false, () -> {
                            // Hide the empty real container before restoring its offscreen View.
                            if (slot.taskEpoch == binding && slot.taskId == taskId) clearSlot(slot);
                            log("side swipe handed back task=" + taskId + "; kept in system background");
                            release.run();
                        }, error -> {
                            log("side swipe handback stopped; binding retained task=" + taskId + ": " + error);
                            release.run();
                        });
                    }, MiStepHost::log);
            sideDismiss = run[0];
            sideDismissSlot = slot;
            log("side outward real View animation task=" + taskId + " distance=" + distance);
            // MOVE positions the real view immediately; UP completes or rebounds from it.
        } catch (Throwable error) {
            if (preparingVisuals != null) preparingVisuals.restore();
            if (preparing != null) preparing.closeAfterFrame(hostRoot);
            transferBusy = false;
            slot.promoting = slot.frozen;
            log("side outward preparation stopped: " + error);
            finishPendingSuspend();
        }
    }

    // ---------------------------------------------------------------- v1.0.21 长按关闭叉号

    private boolean closeBadgeEligible(Slot slot) {
        return scene == ACTIVE && screenOn && !keyguardLocked && !suspendRequested
                && promotion == null && !transferBusy && cellMotion == null
                && topTransition == null && !sideCaptured && !isSideMotionRunning()
                && (layout == null || layout.tabletLandscape
                    || topRoll == null || !topRoll.rolling())
                && sideDismiss == null && isActive(slot) && slot.occupied
                && !slot.carrier && !slot.parked && !slot.frozen
                && !slot.promoting && !slot.launching && !slot.closing
                && !slot.nativeReleasePending
                && slot.taskId >= 0 && slot.taskToken != null && slot.rect != null;
    }

    private void armCloseBadgePress(Slot slot, MotionEvent e) {
        cancelCloseBadgePress();
        if (!closeBadgeEligible(slot)) return;
        closeBadgePress.down(e.getPointerId(0), e.getPointerCount(),
                e.getRawX(), e.getRawY(), e.getEventTime());
        if (!closeBadgePress.active()) return;
        closeBadgePressSlot = slot;
        closeBadgePressEpoch = slot.taskEpoch;
        main.postDelayed(closeBadgePressCheck, CloseBadgeGesture.LONG_PRESS_MS);
    }

    private void cancelCloseBadgePress() {
        main.removeCallbacks(closeBadgePressCheck);
        closeBadgePress.reset();
        closeBadgePressSlot = null;
    }

    private void fireCloseBadgePress() {
        Slot slot = closeBadgePressSlot;
        boolean ready = slot != null && closeBadgePress.ready(SystemClock.uptimeMillis());
        cancelCloseBadgePress();
        if (!ready || slot.taskEpoch != closeBadgePressEpoch
                || slot.bufferedDown == null || !closeBadgeEligible(slot)) return;
        // Long press consumed: the following UP must not tap-swap.
        slot.injecting = true;
        armDragSwap(slot,
                slot.bufferedDown != null ? slot.bufferedDown.getRawX() : 0f,
                slot.bufferedDown != null ? slot.bufferedDown.getRawY() : 0f);
        showCloseBadge(slot);
    }

    /** Top window long press (spy-recognized in HotZoneGesture). */
    static int[] topCloseBadgeBounds() {
        MiStepHost h = sInstance;
        if (h == null || !hostSceneActive() || h.topTransition != null
                || topDismissToken() == null) return null;
        Slot upper = h.slots[SLOT_TOP];
        int[] bounds = h.layout.tabletLandscape && upper.rect != null
                ? upper.rect : RenderGeometry.topBounds(h.screenW, h.screenH);
        return bounds == null ? null : bounds.clone();
    }

    static void requestTopCloseBadge(Object token, float downX, float downY) {
        MiStepHost h = sInstance;
        if (h == null || token == null) return;
        h.main.post(() -> {
            Slot upper = h.slots[SLOT_TOP];
            if (!token.equals(topDismissToken()) || !h.closeBadgeEligible(upper)) return;
            h.armDragSwap(upper, downX, downY);
            h.showCloseBadge(upper);
        });
    }

    private static final int BADGE_CLOSE = 0, BADGE_STILL = 1, BADGE_RESUME = 2;

    /** Dual badges: right-top ✕ close (unchanged), left-top ❚❚ still / ▶ resume. */
    private void showCloseBadge(Slot slot) {
        hideCloseBadge(false);
        int[] rect = slot.index == SLOT_TOP && !layout.tabletLandscape
                ? RenderGeometry.topBounds(screenW, screenH) : slot.rect;
        if (rect == null) return;
        float density = ctx.getResources().getDisplayMetrics().density;
        int cy = rect[1] + Math.round(14f * density);
        int closeCx = rect[2] - Math.round(14f * density);
        int stillCx = rect[0] + Math.round(14f * density);
        int leftKind = StillPolicy.leftBadgeAction(slot.still)
                == StillPolicy.BADGE_RESUME_IN_PLACE ? BADGE_RESUME : BADGE_STILL;
        try {
            View[] close = addBadgeWindow(closeCx, cy, BADGE_CLOSE);
            View[] still = addBadgeWindow(stillCx, cy, leftKind);
            if (close == null) return;
            closeBadgeRoot = (FrameLayout) close[0];
            closeBadgeView = close[1];
            if (still != null) {
                stillBadgeRoot = (FrameLayout) still[0];
                stillBadgeView = still[1];
            }
            closeBadgeSlot = slot;
            closeBadgeTaskId = slot.taskId;
            closeBadgeEpoch = slot.taskEpoch;
            closeBadgeToken = slot.taskToken;
            closeBadgeClosing = false;
            for (View badge : new View[]{closeBadgeView, stillBadgeView}) {
                if (badge == null) continue;
                badge.setScaleX(0.3f);
                badge.setScaleY(0.3f);
                badge.setAlpha(0f);
                badge.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(190L)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f))
                        .start();
            }
            closeBadgeView.performHapticFeedback(
                    android.view.HapticFeedbackConstants.LONG_PRESS);
            main.removeCallbacks(closeBadgeTimeout);
            main.postDelayed(closeBadgeTimeout, CloseBadgeGesture.BADGE_TIMEOUT_MS);
            log("dual badge shown slot=" + slot.index + " task=" + slot.taskId
                    + " pkg=" + slot.pkg + " still=" + slot.still);
        } catch (Throwable error) {
            log("dual badge show failed: " + error);
            hideCloseBadge(false);
        }
    }

    /** One badge-sized overlay window; outside touches pass through. */
    private View[] addBadgeWindow(int cx, int cy, int kind) {
        float density = ctx.getResources().getDisplayMetrics().density;
        int size = Math.round(36f * density);
        FrameLayout badgeRoot = new FrameLayout(ctx);
        badgeRoot.setClipChildren(false);
        badgeRoot.setBackgroundColor(0x00000000);
        View badge = new View(ctx) {
            private final android.graphics.Paint fill = new android.graphics.Paint(
                    android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Paint ring = new android.graphics.Paint(
                    android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Paint glyph = new android.graphics.Paint(
                    android.graphics.Paint.ANTI_ALIAS_FLAG);
            // A11: reused across draws; onDraw allocates nothing.
            private final android.graphics.Path tri = new android.graphics.Path();
            {
                fill.setColor((HyperOsStyle.POPUP_ALPHA_DARK << 24) | 0x1E1E22);
                ring.setStyle(android.graphics.Paint.Style.STROKE);
                ring.setColor(0xCCFFFFFF);
                ring.setStrokeWidth(Math.max(1f, density));
                glyph.setColor(0xFFFFFFFF);
                glyph.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                glyph.setStrokeWidth(2.2f * density);
            }
            @Override protected void onDraw(android.graphics.Canvas canvas) {
                float r = Math.min(getWidth(), getHeight()) / 2f;
                float c = r;
                canvas.drawCircle(c, c, r - ring.getStrokeWidth(), fill);
                canvas.drawCircle(c, c, r - ring.getStrokeWidth(), ring);
                float arm = r * 0.36f;
                if (kind == BADGE_CLOSE) {
                    canvas.drawLine(c - arm, c - arm, c + arm, c + arm, glyph);
                    canvas.drawLine(c + arm, c - arm, c - arm, c + arm, glyph);
                } else if (kind == BADGE_STILL) {
                    float bar = Math.max(2f * density, r * 0.16f);
                    glyph.setStyle(android.graphics.Paint.Style.FILL);
                    canvas.drawRoundRect(c - arm, c - arm, c - arm + bar, c + arm,
                            bar / 2f, bar / 2f, glyph);
                    canvas.drawRoundRect(c + arm - bar, c - arm, c + arm, c + arm,
                            bar / 2f, bar / 2f, glyph);
                } else {
                    glyph.setStyle(android.graphics.Paint.Style.FILL);
                    glyph.setColor(0xB3FFFFFF); // ▶ resume, semi-transparent
                    tri.reset();
                    tri.moveTo(c - arm * 0.7f, c - arm);
                    tri.lineTo(c + arm, c);
                    tri.lineTo(c - arm * 0.7f, c + arm);
                    tri.close();
                    canvas.drawPath(tri, glyph);
                }
            }
        };
        badge.setContentDescription(kind == BADGE_CLOSE ? "关闭应用"
                : kind == BADGE_STILL ? "静止" : "继续播放");
        FrameLayout.LayoutParams badgeParams = new FrameLayout.LayoutParams(size, size);
        badgeRoot.addView(badge, badgeParams);
        badge.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.animate().cancel();
                    v.animate().scaleX(0.82f).scaleY(0.82f).alpha(0.85f)
                            .setDuration(90L).start();
                    return true;
                case MotionEvent.ACTION_UP: {
                    boolean inside = event.getX() >= -size / 2f
                            && event.getX() <= size * 1.5f
                            && event.getY() >= -size / 2f
                            && event.getY() <= size * 1.5f;
                    if (inside) {
                        if (kind == BADGE_CLOSE) confirmCloseBadge();
                        else confirmStillBadge(kind == BADGE_RESUME);
                    } else {
                        v.animate().scaleX(1f).scaleY(1f).alpha(1f)
                                .setDuration(120L).start();
                        hideCloseBadge(true);
                    }
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    v.animate().scaleX(1f).scaleY(1f).alpha(1f)
                            .setDuration(120L).start();
                    return true;
                default:
                    return true;
            }
        });
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = cx - size / 2;
        params.y = cy - size / 2;
        params.setTitle(kind == BADGE_CLOSE ? "MiStepCloseBadge" : "MiStepStillBadge");
        params.windowAnimations = 0;
        HostWindowPolicy.configure(params);
        try { params.setFitInsetsTypes(0); } catch (Throwable ignored) {}
        try {
            params.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        } catch (Throwable ignored) {}
        WindowManager windowManager =
                (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        windowManager.addView(badgeRoot, params);
        return new View[]{badgeRoot, badge};
    }

    private void onCloseBadgeTimeout() {
        hideCloseBadge(true);
        // Badge window is also the drag-arm window: a long press that
        // timed out must not turn a later touch into a drag.
        if (dragSlot == null) dragArmedSlot = null;
    }

    private void hideCloseBadge(boolean animate) {
        main.removeCallbacks(closeBadgeTimeout);
        FrameLayout badgeRoot = closeBadgeRoot;
        View badge = closeBadgeView;
        FrameLayout stillRoot = stillBadgeRoot;
        View stillBadge = stillBadgeView;
        closeBadgeRoot = null;
        closeBadgeView = null;
        stillBadgeRoot = null;
        stillBadgeView = null;
        closeBadgeSlot = null;
        closeBadgeTaskId = -1;
        closeBadgeToken = null;
        closeBadgeClosing = false;
        hideBadgeWindow(badgeRoot, badge, animate);
        hideBadgeWindow(stillRoot, stillBadge, animate);
    }

    private void hideBadgeWindow(FrameLayout badgeRoot, View badge, boolean animate) {
        if (badgeRoot == null) return;
        Runnable remove = () -> {
            try {
                WindowManager windowManager =
                        (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
                windowManager.removeView(badgeRoot);
            } catch (Throwable ignored) {}
        };
        if (animate && badge != null) {
            badge.animate().cancel();
            badge.animate().scaleX(0.3f).scaleY(0.3f).alpha(0f).setDuration(130L)
                    .withEndAction(remove).start();
            main.postDelayed(remove, 400L);
        } else remove.run();
    }

    /** Spy forwards top-window motion after its long press fired (pilfered). */
    static void onTopDragMotion(int action, float rawX, float rawY) {
        MiStepHost h = sInstance;
        if (h == null) return;
        // Never let a drag exception reach the SystemUI main looper:
        // handleDragMotion already catches, this is the outer belt.
        h.main.post(() -> {
            try {
                h.handleDragMotion(h.slots[SLOT_TOP], action, rawX, rawY, 1);
            } catch (Throwable error) {
                log("top drag motion failed, cancelling drag: " + error);
                try { h.cancelDragSwap("top-motion-exception"); } catch (Throwable ignored) {}
            }
        });
    }

    static boolean topDragArmed() {
        MiStepHost h = sInstance;
        return h != null && h.dragArmedSlot != null
                && h.dragArmedSlot.index == SLOT_TOP
                && !DragSwapPolicy.armExpired(h.dragArmedAt,
                        SystemClock.uptimeMillis());
    }

    /** Arm a drag from a fired long press; identity is pinned here. */
    private void armDragSwap(Slot slot, float downX, float downY) {
        if (dragSlot != null) cancelDragSwap("rearm");
        dragArmedSlot = slot;
        dragConsumedSlot = slot;
        dragDownX = downX;
        dragDownY = downY;
        dragArmedAt = SystemClock.uptimeMillis();
        dragSceneEpoch = sceneEpoch;
        dragTaskEpoch = slot.taskEpoch;
        dragTaskId = slot.taskId;
        dragTaskToken = slot.taskToken;
    }

    private boolean dragIdentityCurrent(Slot slot) {
        return slot != null && scene == ACTIVE && screenOn && !keyguardLocked
                && !suspendRequested && sceneEpoch == dragSceneEpoch
                && slot.taskEpoch == dragTaskEpoch && slot.taskId == dragTaskId
                && dragTaskId >= 0
                && java.util.Objects.equals(slot.taskToken, dragTaskToken)
                && slot.occupied && isActive(slot);
    }

    /**
     * Cancel any armed/active drag and restore operability: ghost and
     * highlight removed, source alpha restored, badge hidden. Safe to
     * call repeatedly and from exception paths; never throws.
     */
    private void cancelDragSwap(String reason) {
        Slot source = dragSlot;
        View ghost = dragSwapGhost;
        View highlight = swapHighlight;
        dragSlot = null;
        dragArmedSlot = null;
        dragSwapGhost = null;
        swapHighlight = null;
        dragTargetKind = DragSwapPolicy.NONE;
        dragTargetSlot = null;
        dragHighlightRect = null;
        main.removeCallbacks(dragWatchdog);
        try {
            if (ghost != null && ghost.getParent() != null)
                ((android.view.ViewGroup) ghost.getParent()).removeView(ghost);
            if (highlight != null && highlight.getParent() != null)
                ((android.view.ViewGroup) highlight.getParent()).removeView(highlight);
            if (source != null && source.view != null) {
                source.view.setAlpha(1f);
                updateCellSurfaceVisibility(source);
            }
            hideCloseBadge(false);
        } catch (Throwable error) {
            log("drag cancel cleanup failed (" + reason + "): " + error);
        }
        if (source != null)
            log("drag swap cancelled slot=" + source.index + " reason=" + reason);
    }

    /** Returns true when the motion belongs to an armed/active drag. */
    private boolean handleDragMotion(Slot slot, int action, float x, float y,
                                     int pointerCount) {
        if (dragSlot == null && dragArmedSlot != slot && dragConsumedSlot != slot)
            return false;
        try {
            if (pointerCount > 1
                    || action == MotionEvent.ACTION_POINTER_DOWN
                    || action == MotionEvent.ACTION_POINTER_UP) {
                cancelDragSwap("second-pointer");
                return true;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                if (dragSlot == null && dragArmedSlot != slot) {
                    // Long-press stream already consumed (arm timed out
                    // or drag cancelled): swallow moves until UP so the
                    // same stream cannot become a dismiss/scroll.
                    return dragConsumedSlot == slot;
                }
                if (!dragIdentityCurrent(slot)) {
                    cancelDragSwap("identity-changed");
                    return true;
                }
                if (dragSlot == null) {
                    if (DragSwapPolicy.armExpired(dragArmedAt,
                            SystemClock.uptimeMillis())) {
                        cancelDragSwap("arm-timeout");
                        return true;
                    }
                    float density = ctx.getResources().getDisplayMetrics().density;
                    if (Math.hypot(x - dragDownX, y - dragDownY) < 18f * density)
                        return true;
                    if (!startDrag(slot, x, y)) {
                        cancelDragSwap("start-failed");
                        return true;
                    }
                }
                updateDrag(x, y);
                return true;
            }
            if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL) {
                boolean wasDragging = dragSlot != null;
                if (dragConsumedSlot == slot) dragConsumedSlot = null;
                if (wasDragging) finishDrag(action == MotionEvent.ACTION_UP, x, y);
                else dragArmedSlot = null; // badge stays tappable via closeBadgeSlot
                return wasDragging;
            }
            return dragSlot != null;
        } catch (Throwable error) {
            // A drag bug must never crash/freeze SystemUI.
            log("drag motion failed, cancelling drag: " + error);
            cancelDragSwap("motion-exception");
            return true;
        }
    }

    private boolean startDrag(Slot slot, float x, float y) {
        if (!closeBadgeEligible(slot) || root == null) return false;
        int[] rect = dragSourceRect(slot);
        if (rect == null) return false;
        // Leak guard: a previous ghost/highlight must never survive.
        if (dragSwapGhost != null || swapHighlight != null) {
            View oldGhost = dragSwapGhost;
            View oldHighlight = swapHighlight;
            dragSwapGhost = null;
            swapHighlight = null;
            if (oldGhost != null && oldGhost.getParent() != null)
                ((android.view.ViewGroup) oldGhost.getParent()).removeView(oldGhost);
            if (oldHighlight != null && oldHighlight.getParent() != null)
                ((android.view.ViewGroup) oldHighlight.getParent()).removeView(oldHighlight);
        }
        dragSlot = slot;
        dragTargetKind = DragSwapPolicy.NONE;
        dragTargetSlot = null;
        dragHighlightRect = null;
        dragStartedAt = SystemClock.uptimeMillis();
        hideCloseBadge(false);
        float density = ctx.getResources().getDisplayMetrics().density;
        int w = Math.max(1, Math.round((rect[2] - rect[0]) * 0.92f));
        int hgt = Math.max(1, Math.round((rect[3] - rect[1]) * 0.92f));
        android.widget.TextView ghost = new android.widget.TextView(ctx);
        ghost.setText(displayLabel(slot.pkg)
                + (slot.still ? " · 已静止" : ""));
        ghost.setTextColor(0xffffffff);
        ghost.setTextSize(13f);
        ghost.setGravity(android.view.Gravity.CENTER);
        ghost.setSingleLine(true);
        ghost.setEllipsize(android.text.TextUtils.TruncateAt.END);
        ghost.setPadding(Math.round(10f * density), 0, Math.round(10f * density), 0);
        ghost.setBackground(HyperOsStyle.pillGlass(
                RenderGeometry.radius(RenderGeometry.CELL_RADIUS, screenW),
                Math.max(1, RenderGeometry.strokeWidth(screenW))));
        ghost.setAlpha(0.92f);
        ghost.setElevation(24f * density);
        ghost.setLayoutParams(new FrameLayout.LayoutParams(w, hgt));
        root.addView(ghost);
        dragSwapGhost = ghost;
        View highlight = new View(ctx);
        highlight.setBackground(HyperOsStyle.frameStroke(
                RenderGeometry.radius(RenderGeometry.CELL_RADIUS, screenW),
                Math.max(2, Math.round(2.5f * density))));
        highlight.setVisibility(View.INVISIBLE);
        root.addView(highlight, new FrameLayout.LayoutParams(1, 1));
        swapHighlight = highlight;
        ghost.bringToFront();
        if (slot.view != null) slot.view.setAlpha(0.45f);
        ghost.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        main.removeCallbacks(dragWatchdog);
        main.postDelayed(dragWatchdog, DragSwapPolicy.DRAG_TIMEOUT_MS + 100L);
        log("drag swap start slot=" + slot.index + " task=" + slot.taskId);
        updateDrag(x, y);
        return true;
    }

    /** Visible source rect in screen coordinates. */
    private int[] dragSourceRect(Slot slot) {
        if (slot.index == SLOT_TOP) {
            return layout.tabletLandscape
                    ? (slot.rect == null ? null : slot.rect.clone())
                    : RenderGeometry.topBounds(screenW, screenH);
        }
        return slot.rect == null ? null : slot.rect.clone();
    }

    private boolean dragSlotBusy(Slot slot) {
        return slot == null || slot.carrier || slot.parked || slot.frozen
                || slot.promoting || slot.launching || slot.closing
                || slot.nativeReleasePending;
    }

    /**
     * Resolve the drop target from visible rects only. Side cells are
     * clipped to the side viewport (scroll), busy/carrier/hidden cells
     * and a busy/rolling top window are not candidates. Dropping on
     * the top panel (topFace=false) still targets TOP; execution
     * rolls the top face open first.
     */
    private DragSwapPolicy.Target resolveDragTarget(Slot source, float x, float y) {
        int[] topRect = null;
        Slot upper = slots[SLOT_TOP];
        if (source.index != SLOT_TOP && !dragSlotBusy(upper)
                && topTransition == null
                && (layout.tabletLandscape || topRoll == null || !topRoll.rolling())) {
            topRect = layout.tabletLandscape
                    ? (upper.rect == null ? null : upper.rect.clone())
                    : RenderGeometry.topBounds(screenW, screenH);
        }
        int count = Math.max(0, CELL_SLOT_COUNT - 1);
        int[] cellSlots = new int[count];
        int[][] cellRects = new int[count][];
        int[] viewport = layout == null ? null : new int[]{
                layout.sideViewportLeft, layout.sideViewportTop,
                layout.sideViewportRight, layout.sideViewportBottom};
        for (int i = 1; i < CELL_SLOT_COUNT; i++) {
            Slot cell = slots[i];
            cellSlots[i - 1] = i;
            if (cell == null || cell.rect == null || dragSlotBusy(cell)
                    || (cell.sideRow >= 0 && !cell.sideShown)) {
                cellRects[i - 1] = null;
                continue;
            }
            cellRects[i - 1] = DragSwapPolicy.clip(cell.rect, viewport);
        }
        return DragSwapPolicy.resolve(source.index == SLOT_TOP, source.index,
                dragSourceRect(source), topRect, cellSlots, cellRects,
                layout == null ? null : layout.mainBounds(), x, y);
    }

    private void updateDrag(float x, float y) {
        Slot source = dragSlot;
        if (source == null) return;
        if (dragSwapGhost != null) {
            dragSwapGhost.setX(x - dragSwapGhost.getLayoutParams().width / 2f);
            dragSwapGhost.setY(y - dragSwapGhost.getLayoutParams().height / 2f);
        }
        DragSwapPolicy.Target target = resolveDragTarget(source, x, y);
        Slot targetSlot = target.kind == DragSwapPolicy.SIDE
                ? slots[target.slotIndex] : null;
        boolean changed = target.kind != dragTargetKind
                || targetSlot != dragTargetSlot
                || !java.util.Arrays.equals(target.rect, dragHighlightRect);
        dragTargetKind = target.kind;
        dragTargetSlot = targetSlot;
        dragHighlightRect = target.rect;
        if (!changed || swapHighlight == null) return;
        // Only touch layout/z-order when the highlighted window
        // changes; per-MOVE bringToFront/layout thrashes the
        // SystemUI main thread during a drag.
        if (target.rect == null) {
            swapHighlight.setVisibility(View.INVISIBLE);
        } else {
            FrameLayout.LayoutParams hp = (FrameLayout.LayoutParams)
                    swapHighlight.getLayoutParams();
            hp.width = target.rect[2] - target.rect[0];
            hp.height = target.rect[3] - target.rect[1];
            swapHighlight.setLayoutParams(hp);
            swapHighlight.setX(target.rect[0]);
            swapHighlight.setY(target.rect[1]);
            swapHighlight.setVisibility(View.VISIBLE);
            swapHighlight.bringToFront();
            if (dragSwapGhost != null) dragSwapGhost.bringToFront();
        }
    }

    private void finishDrag(boolean drop, float x, float y) {
        Slot source = dragSlot;
        View ghost = dragSwapGhost;
        View highlight = swapHighlight;
        if (source == null) {
            cancelDragSwap("finish-without-source");
            return;
        }
        // Resolve the target BEFORE clearing drag state. The v1.0.31
        // code nulled dragSlot first and dragTargetRect then dereferenced
        // it whenever topFace was true: NPE on the SystemUI main thread,
        // black screen, leaked ghost, workspace torn down.
        DragSwapPolicy.Target target;
        try {
            target = drop && dragIdentityCurrent(source)
                    ? resolveDragTarget(source, x, y)
                    : new DragSwapPolicy.Target(DragSwapPolicy.NONE, -1, null);
        } catch (Throwable error) {
            log("drag drop resolve failed, cancelling: " + error);
            target = new DragSwapPolicy.Target(DragSwapPolicy.NONE, -1, null);
        }
        dragSlot = null;
        dragArmedSlot = null;
        dragSwapGhost = null;
        swapHighlight = null;
        dragTargetKind = DragSwapPolicy.NONE;
        dragTargetSlot = null;
        dragHighlightRect = null;
        main.removeCallbacks(dragWatchdog);
        if (source.view != null) {
            source.view.setAlpha(1f);
            updateCellSurfaceVisibility(source);
        }
        Runnable cleanup = () -> {
            if (ghost != null && ghost.getParent() != null)
                ((android.view.ViewGroup) ghost.getParent()).removeView(ghost);
            if (highlight != null && highlight.getParent() != null)
                ((android.view.ViewGroup) highlight.getParent()).removeView(highlight);
        };
        int[] animateTo = target.rect != null ? target.rect : dragSourceRect(source);
        if (ghost != null && animateTo != null) {
            ghost.animate()
                    .x((animateTo[0] + animateTo[2]) / 2f
                            - ghost.getLayoutParams().width / 2f)
                    .y((animateTo[1] + animateTo[3]) / 2f
                            - ghost.getLayoutParams().height / 2f)
                    .alpha(0f).setDuration(200L)
                    .withEndAction(cleanup).start();
            main.postDelayed(cleanup, 400L);
        } else cleanup.run();
        if (target.kind == DragSwapPolicy.NONE) {
            log("drag swap cancelled slot=" + source.index + " drop=" + drop);
            return;
        }
        log("drag swap drop source=" + source.index + " kind=" + target.kind
                + " target=" + target.slotIndex);
        try {
            executeDragSwap(source, target);
        } catch (Throwable error) {
            log("drag swap execute failed, state retained: " + error);
            cancelDragSwap("execute-exception");
        }
    }

    /**
     * Watchdog for drag-initiated async transfers. Normal chains
     * settle in ~3s; past the timeout restore operability (input
     * blocker, ghost, badge, top transition) and log loudly instead
     * of leaving SystemUI frozen behind a stuck transition.
     */
    private Object armDragTransferWatchdog(String what) {
        final Object token = new Object();
        dragTransferToken = token;
        main.postDelayed(() -> {
            if (dragTransferToken != token) return;
            dragTransferToken = null;
            if (!transferBusy && promotion == null && topTransition == null
                    && dragSlot == null) return;
            log("drag transfer watchdog fired (" + what + ") transferBusy="
                    + transferBusy + " promotion=" + (promotion != null)
                    + " topTransition=" + (topTransition != null)
                    + "; restoring operability");
            cancelDragSwap("transfer-watchdog");
            hideCloseBadge(false);
            cancelTopTaskTransition();
            setLiveSwapInputBlocked(false);
            if (promotion != null) failPromotion(promotion, "drag transfer watchdog");
            if (transferBusy && promotion == null) {
                // Return/adopt callbacks are bounded (~3s); a still-busy
                // gate here means the callback was lost. Reopening the
                // gate lets the user operate again; late callbacks still
                // identity-check before touching any binding.
                transferBusy = false;
                for (Slot slot : slots) {
                    if (slot != null && slot.promoting && !slot.frozen)
                        slot.promoting = false;
                }
            }
            refreshHostTouchRegion();
            if (root != null) { root.requestLayout(); root.invalidate(); }
            finishPendingSuspend();
        }, DragSwapPolicy.TRANSFER_TIMEOUT_MS);
        return token;
    }

    private void completeDragTransfer(Object token) {
        if (dragTransferToken == token) dragTransferToken = null;
        sweepStillOrphans();
    }

    /** Roll the top face open (phone) before a top claim/swap chain. */
    private void ensureTopFaceOpen(Object token, Runnable next, Runnable failure) {
        if (topFace || layout.tabletLandscape) { next.run(); return; }
        if (!topReady() || topRoll == null || topRoll.rolling()
                || topTransition != null) {
            log("drag to top: top face cannot open now");
            failure.run();
            return;
        }
        topSelectionPending = false;
        prepareLiveTopRoll();
        topRoll.show(true, () -> {
            if (dragTransferToken != token) {
                log("drag to top: roll settled after watchdog, chain aborted");
                return;
            }
            topRollSettled(true);
            if (topFace) next.run();
            else failure.run();
        });
    }

    private void executeDragSwap(Slot source, DragSwapPolicy.Target target) {
        if (!dragIdentityCurrent(source) || !closeBadgeEligible(source)) {
            log("drag swap aborted: source no longer eligible slot=" + source.index);
            return;
        }
        Slot targetSlot = target.kind == DragSwapPolicy.SIDE
                ? slots[target.slotIndex] : null;
        if (target.kind == DragSwapPolicy.SIDE
                && (targetSlot == null || targetSlot == source
                    || dragSlotBusy(targetSlot))) {
            log("drag swap aborted: target cell busy");
            return;
        }
        int plan = DragSwapPolicy.plan(source.index == SLOT_TOP, target.kind,
                targetSlot != null && targetSlot.occupied,
                slots[SLOT_TOP].occupied);
        // Still follows the task: main resumes it, every small-window
        // destination keeps it (records marked transferring so the
        // return+adopt rebind does not drop them).
        if (StillPolicy.carryForDragPlan(plan) == StillPolicy.CARRY_RESUME_TO_MAIN) {
            if (source.still) resumeStill(source, true);
        } else if (plan != DragSwapPolicy.PLAN_SIDE_SIDE) {
            // Side<->side moves the Slot owner whole and never unhides;
            // marking transferring there would strand the record.
            markStillTransferring(source);
            if (targetSlot != null) markStillTransferring(targetSlot);
            markStillTransferring(slots[SLOT_TOP]);
        }
        if (StillPolicy.carryForDragPlan(plan) == StillPolicy.CARRY_KEEP_STILL) {
            // Drag settle transactions can revive audio like re-entry.
            scheduleStillSuppress(source, "drag-settle");
            if (targetSlot != null) scheduleStillSuppress(targetSlot, "drag-settle");
            scheduleStillSuppress(slots[SLOT_TOP], "drag-settle");
        }
        switch (plan) {
            case DragSwapPolicy.PLAN_SIDE_SIDE:
                dragSideSideSwap(source, targetSlot);
                return;
            case DragSwapPolicy.PLAN_SIDE_TO_MAIN: {
                if (source.index >= CELL_SLOT_COUNT) {
                    log("drag to main aborted: source not a visible cell");
                    return;
                }
                Object token = armDragTransferWatchdog("side-to-main");
                swapWithMain(source.index);
                // swapWithMain is async; watchdog clears itself when
                // promotion/transfer settle, token kept for that check.
                if (promotion == null && !transferBusy) completeDragTransfer(token);
                return;
            }
            case DragSwapPolicy.PLAN_TOP_TO_MAIN:
                dragTopToMain();
                return;
            case DragSwapPolicy.PLAN_CELL_TO_TOP_EMPTY: {
                TopCandidate candidate = dragCandidate(source);
                if (candidate == null) return;
                Object token = armDragTransferWatchdog("cell-to-top-empty");
                ensureTopFaceOpen(token, () -> claimTopTask(candidate, true,
                        () -> {
                            log("drag cell to empty top done task=" + candidate.key.taskId);
                            completeDragTransfer(token);
                        },
                        () -> {
                            log("drag cell to empty top failed; task retained");
                            completeDragTransfer(token);
                        }),
                        () -> completeDragTransfer(token));
                return;
            }
            case DragSwapPolicy.PLAN_CELL_TOP_SWAP:
                dragTopCellSwap(source);
                return;
            case DragSwapPolicy.PLAN_TOP_CELL_SWAP:
                dragTopCellSwap(targetSlot);
                return;
            case DragSwapPolicy.PLAN_TOP_TO_CELL_EMPTY:
                dragTopToEmptyCell(targetSlot);
                return;
            default:
                log("drag swap cancelled by plan source=" + source.index);
        }
    }

    private TopCandidate dragCandidate(Slot cell) {
        try {
            Object info = rootInfo(new LiveTask(cell));
            if (info == null) {
                log("drag candidate: task info unavailable slot=" + cell.index);
                return null;
            }
            return candidate(info, cell);
        } catch (Throwable error) {
            log("drag candidate failed: " + error);
            return null;
        }
    }

    private void dragSideSideSwap(Slot source, Slot targetSlot) {
        int a = sideOrder.indexOf(source);
        int b = sideOrder.indexOf(targetSlot);
        int mode = DragSwapPolicy.sideSideMode(a >= 0, b >= 0,
                source.index, targetSlot.index, CELL_SLOT_COUNT);
        if (mode == DragSwapPolicy.PLAN_CANCEL) {
            log("drag side swap aborted: inconsistent side state a=" + a + " b=" + b
                    + " source=" + source.index + " target=" + targetSlot.index);
            return;
        }
        int[] rectA = source.rect == null ? null : source.rect.clone();
        int[] rectB = targetSlot.rect == null ? null : targetSlot.rect.clone();
        if (mode == DragSwapPolicy.SIDE_SIDE_ORDER) {
            java.util.Collections.swap(sideOrder, a, b);
            mapSideSlots((int) sideOffset);
            layoutSideViewport(true);
        } else {
            // Fixed mode (infinite cells off, the default): sideOrder
            // is never populated, so swap the physical cell positions.
            // The Slot owner (TaskView, task, listeners) moves whole;
            // per-position backing/frame views stay with the position.
            int pa = source.index;
            int pb = targetSlot.index;
            if (slots[pa] != source || slots[pb] != targetSlot) {
                log("drag side swap aborted: stale physical position");
                return;
            }
            SlotPositions.swap(slots, pa, pb);
            for (Slot slot : new Slot[]{source, targetSlot}) {
                syncSlotWindowState(slot);
                slot.rect = slotBounds(slot);
                applyRect(slot);
                reapplyScale(slot);
            }
        }
        positionFrameViews();
        updateHint(source);
        updateHint(targetSlot);
        updateTouchRegion(source);
        updateTouchRegion(targetSlot);
        refreshHostTouchRegion();
        publishDesktopSideTasks();
        animateSlotFrom(source, rectA);
        animateSlotFrom(targetSlot, rectB);
        log("drag side swap done mode=" + mode + " a=" + a + " b=" + b
                + " slots=" + source.index + "<->" + targetSlot.index
                + " tasks=" + source.taskId + "<->" + targetSlot.taskId);
    }

    /** Top task -> main; old main takes the origin cell when it is free. */
    private void dragTopToMain() {
        final Slot origin = topOriginalSlot;
        TopCandidate mainCandidate = null;
        try {
            mainCandidate = currentTopCandidate();
        } catch (Throwable error) {
            log("drag top to main: main candidate unavailable: " + error);
        }
        final TopCandidate coveredMain = mainCandidate;
        Object token = armDragTransferWatchdog("top-to-main");
        releaseTopTask(true, true, () -> {
            if (coveredMain != null && origin != null && isActive(origin)
                    && !origin.occupied && scene == ACTIVE) {
                adoptExisting(origin, coveredMain.task,
                        () -> {
                            log("drag top to main done; old main into origin cell="
                                    + origin.index + " task=" + coveredMain.key.taskId);
                            updateHint(origin);
                            completeDragTransfer(token);
                        },
                        error -> {
                            log("drag top to main: old main stays in background: "
                                    + error);
                            completeDragTransfer(token);
                        });
            } else {
                if (coveredMain != null)
                    log("drag top to main done; old main retained in background"
                            + " (no free origin cell) task=" + coveredMain.key.taskId);
                completeDragTransfer(token);
            }
        });
    }

    /** Top task -> empty cell, with rollback to the top window on failure. */
    private void dragTopToEmptyCell(Slot cell) {
        Slot upper = slots[SLOT_TOP];
        LiveTask topTask = new LiveTask(upper);
        TopTaskState.Key key = topTaskState.owner();
        Slot savedOrigin = topOriginalSlot;
        boolean savedFromMain = topFromMain;
        Object token = armDragTransferWatchdog("top-to-empty-cell");
        returnToSystem(upper, false,
                () -> {
                    topTaskState.release(key, true);
                    clearSlot(upper);
                    updateHint(upper);
                    adoptExisting(cell, topTask,
                            () -> {
                                log("drag top to empty cell done cell=" + cell.index
                                        + " task=" + topTask.id);
                                updateHint(cell);
                                completeDragTransfer(token);
                            },
                            error -> {
                                log("drag top to empty cell adopt failed, "
                                        + "rolling back to top: " + error);
                                rollbackTopTask(topTask, key, savedOrigin,
                                        savedFromMain, token, 0);
                            });
                },
                error -> {
                    log("drag top to empty cell return failed; top retained: " + error);
                    restoreTopAfterDragFailure();
                    completeDragTransfer(token);
                });
    }

    /**
     * True one-to-one top <-> cell swap, whichever side was dragged:
     * top task out to background, cell task claims the top window,
     * then the old top task adopts into the now-empty cell. Every
     * failure path either retains the original binding or rolls the
     * old top task back into the top window; a task is never removed,
     * worst case it stays alive in the system background (logged).
     */
    private void dragTopCellSwap(Slot cell) {
        Slot upper = slots[SLOT_TOP];
        if (!upper.occupied || !cell.occupied) {
            log("drag top/cell swap aborted: occupancy changed");
            return;
        }
        TopCandidate candidate = dragCandidate(cell);
        if (candidate == null) return;
        LiveTask topTask = new LiveTask(upper);
        TopTaskState.Key key = topTaskState.owner();
        if (key == null || key.taskId != topTask.id
                || !key.token.equals(topTask.token)) {
            log("drag top/cell swap aborted: top owner mismatch");
            return;
        }
        Slot savedOrigin = topOriginalSlot;
        boolean savedFromMain = topFromMain;
        Object token = armDragTransferWatchdog("top-cell-swap");
        ensureTopFaceOpen(token, () -> {
            if (!slots[SLOT_TOP].occupied || !cell.occupied
                    || slots[SLOT_TOP].taskId != topTask.id
                    || cell.taskId != candidate.key.taskId) {
                log("drag top/cell swap aborted after roll: occupancy changed");
                completeDragTransfer(token);
                return;
            }
            returnToSystem(slots[SLOT_TOP], false,
                    () -> {
                        topTaskState.release(key, true);
                        clearSlot(slots[SLOT_TOP]);
                        updateHint(slots[SLOT_TOP]);
                        claimTopTask(candidate, true,
                                () -> adoptExisting(cell, topTask,
                                        () -> {
                                            log("drag top/cell swap done cell="
                                                    + cell.index + " topTask="
                                                    + candidate.key.taskId
                                                    + " cellTask=" + topTask.id);
                                            updateHint(cell);
                                            updateHint(slots[SLOT_TOP]);
                                            completeDragTransfer(token);
                                        },
                                        error -> {
                                            // Cell task is in top; old top
                                            // task alive in background,
                                            // cell empty. Not lost.
                                            log("drag top/cell swap: old top task "
                                                    + topTask.id + " retained in "
                                                    + "background, cell empty: "
                                                    + error);
                                            updateHint(cell);
                                            completeDragTransfer(token);
                                        }),
                                () -> {
                                    log("drag top/cell swap claim failed, "
                                            + "rolling old top task back");
                                    rollbackTopTask(topTask, key, savedOrigin,
                                            savedFromMain, token, 0);
                                });
                    },
                    error -> {
                        log("drag top/cell swap return failed; top retained: "
                                + error);
                        restoreTopAfterDragFailure();
                        completeDragTransfer(token);
                    });
        }, () -> completeDragTransfer(token));
    }

    /** Unfreeze the top binding after a failed return, if still ours. */
    private void restoreTopAfterDragFailure() {
        Slot upper = slots[SLOT_TOP];
        try {
            if (upper.occupied && upper.taskToken != null
                    && controllerOwns(upper, upper.taskId, upper.taskToken)) {
                upper.promoting = false;
                upper.frozen = false;
            }
            updateHint(upper);
            refreshHostTouchRegion();
        } catch (Throwable error) {
            log("drag top restore failed: " + error);
        }
    }

    /** Put the old top task back into the (empty) top window. */
    private void rollbackTopTask(LiveTask topTask, TopTaskState.Key key,
                                 Slot savedOrigin, boolean savedFromMain,
                                 Object token, int attempt) {
        Slot upper = slots[SLOT_TOP];
        if (scene != ACTIVE || upper.occupied) {
            log("drag rollback skipped: top occupied/scene changed; task "
                    + topTask.id + " retained in background");
            completeDragTransfer(token);
            return;
        }
        if (transferBusy || promotion != null) {
            if (attempt < 4) {
                main.postDelayed(() -> rollbackTopTask(topTask, key, savedOrigin,
                        savedFromMain, token, attempt + 1), 700L);
            } else {
                log("drag rollback gave up busy; task " + topTask.id
                        + " retained in background");
                completeDragTransfer(token);
            }
            return;
        }
        TopTaskState.Ticket ticket = key == null ? null
                : topTaskState.request(key, sceneEpoch, true, false, true, false);
        if (ticket == null) {
            log("drag rollback: top ticket unavailable; task " + topTask.id
                    + " retained in background");
            completeDragTransfer(token);
            return;
        }
        adoptExisting(upper, topTask,
                () -> {
                    if (topTaskState.commit(ticket, sceneEpoch)) {
                        topOriginalSlot = savedOrigin;
                        topFromMain = savedFromMain;
                        topTaskPane.occupied(true);
                        updateTopTaskGeometry();
                        applyFullscreenBounds(upper);
                        applySlotScale(upper);
                        log("drag rollback done: task " + topTask.id
                                + " back in top window");
                    } else {
                        log("drag rollback commit failed; task " + topTask.id
                                + " in top view without owner ticket");
                    }
                    updateHint(upper);
                    completeDragTransfer(token);
                },
                error -> {
                    topTaskState.cancel(ticket);
                    log("drag rollback adopt failed; task " + topTask.id
                            + " retained in background: " + error);
                    completeDragTransfer(token);
                });
    }

    /** Swap animation: view starts at its old rect offset, settles to new. */
    private void animateSlotFrom(Slot slot, int[] oldRect) {
        if (slot == null || oldRect == null || slot.rect == null) return;
        float dx = oldRect[0] - slot.rect[0];
        float dy = oldRect[1] - slot.rect[1];
        if (dx == 0 && dy == 0) return;
        // applyRect/placeSideView position cells with setX/setY, which
        // store the cell origin in translationX/Y (layout margins are
        // zero). Animating translation to 0 therefore flew the swapped
        // TaskView and hint to the parent's top-left corner, under the
        // top panel: the cell looked empty/blurred and the task was
        // "gone" (v1.0.33 device videos). Capture the resting
        // translation applyRect just wrote and animate old->resting.
        final int[] settledRect = slot.rect.clone();
        for (View view : new View[]{slot.view, slot.hint}) {
            if (view == null) continue;
            final float endX = view.getTranslationX();
            final float endY = view.getTranslationY();
            view.animate().cancel();
            view.setTranslationX(DragSwapPolicy.swapAnimStart(endX, dx));
            view.setTranslationY(DragSwapPolicy.swapAnimStart(endY, dy));
            view.animate().translationX(endX).translationY(endY)
                    .setDuration(260L)
                    .setInterpolator(new android.view.animation.PathInterpolator(
                            0.22f, 0.61f, 0.21f, 1f))
                    .withEndAction(() -> {
                        view.setTranslationX(endX);
                        view.setTranslationY(endY);
                    })
                    .start();
        }
        // Final-frame reconciliation: whatever interrupted the
        // animation (cancel, relayout, surface rebuild), re-assert the
        // settled geometry/visibility once it should be over, as long
        // as the slot still owns the same cell.
        main.postDelayed(() -> {
            if (!isActive(slot) || slot.rect == null
                    || !java.util.Arrays.equals(slot.rect, settledRect)) return;
            applyRect(slot);
            updateHint(slot);
            updateCellSurfaceVisibility(slot);
            updateTouchRegion(slot);
        }, 320L);
    }

    // ---------------------------------------------------------------- v1.0.39 静止

    private void syncStillFlag(Slot slot) {
        if (slot == null) return;
        StillRecord record = slot.taskToken == null ? null
                : stillByToken.get(slot.taskToken);
        slot.still = record != null && record.taskId == slot.taskId;
    }

    private StillRecord stillRecord(Slot slot) {
        if (slot == null || slot.taskToken == null) return null;
        StillRecord record = stillByToken.get(slot.taskToken);
        return record != null && record.taskId == slot.taskId ? record : null;
    }

    private boolean stillVisualHold(Slot slot) {
        return slot != null && stillVisualSlot == slot && !slot.still
                && stillVisualToken != null
                && stillVisualToken.equals(slot.taskToken);
    }

    private void markStillTransferring(Slot slot) {
        StillRecord record = stillRecord(slot);
        if (record != null) {
            record.transferring = true;
            record.hiddenApplied = false;
        }
    }

    /** Records whose task never landed back in a slot: unhide, drop. */
    private void sweepStillOrphans() {
        java.util.Iterator<java.util.Map.Entry<Object, StillRecord>> it =
                stillByToken.entrySet().iterator();
        while (it.hasNext()) {
            java.util.Map.Entry<Object, StillRecord> entry = it.next();
            StillRecord record = entry.getValue();
            // v1.0.59: sweep every unbound record, not only
            // transferring ones. A non-transferring orphan (slot
            // rebound/cleared by another path) was owned forever by
            // reconcile and its ban lease renewed by the exited
            // heartbeat: permanent silence (Bilibili).
            boolean bound = false;
            for (Slot slot : slots)
                if (slot.taskToken != null && slot.taskToken.equals(entry.getKey())
                        && slot.taskId == record.taskId && slot.occupied) bound = true;
            if (bound) continue;
            it.remove();
            requestStillUnmute(record);
            setTaskHidden(entry.getKey(), false, "still-orphan-release");
            if (record.snapshot != null && !record.snapshot.isRecycled())
                record.snapshot.recycle();
            log("still orphan released task=" + record.taskId + " pkg=" + record.pkg);
        }
    }

    private boolean setTaskHidden(Object token, boolean hidden, String what) {
        if (token == null) return false;
        try {
            Object wct = Class.forName("android.window.WindowContainerTransaction")
                    .getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(wct, "setHidden", token, hidden);
            try { XposedHelpers.callMethod(wct, "setFocusable", token, !hidden); }
            catch (Throwable ignored) {}
            return applyWct(what, wct);
        } catch (Throwable error) {
            log(what + " failed: " + error);
            return false;
        }
    }

    private String appLabel(String pkg) {
        if (pkg == null) return "";
        try {
            android.content.pm.ApplicationInfo info =
                    ctx.getPackageManager().getApplicationInfo(pkg, 0);
            CharSequence label = ctx.getPackageManager().getApplicationLabel(info);
            return label == null ? pkg : label.toString();
        } catch (Throwable ignored) {
            return pkg;
        }
    }

    /** Never show a raw package name in UI; fall back to a generic label. */
    private String displayLabel(String pkg) {
        if (pkg == null || pkg.isEmpty()) return "当前应用";
        String label = appLabel(pkg);
        return label == null || label.isEmpty() || label.equals(pkg) ? "当前应用" : label;
    }

    /** Enumerate active sessions, match by package. Returns {wasPlaying, acted}. */
    private boolean[] mediaSessionCommand(String pkg, boolean pause) {
        boolean wasPlaying = false, acted = false;
        if (pkg == null) return new boolean[]{false, false};
        try {
            MediaSessionManager manager = (MediaSessionManager)
                    ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (manager == null) return new boolean[]{false, false};
            java.util.List<MediaController> sessions = manager.getActiveSessions(null);
            if (sessions == null) return new boolean[]{false, false};
            for (MediaController controller : sessions) {
                if (controller == null || !pkg.equals(controller.getPackageName()))
                    continue;
                PlaybackState state = controller.getPlaybackState();
                int stateCode = state == null ? PlaybackState.STATE_NONE
                        : state.getState();
                boolean playing = stateCode == PlaybackState.STATE_PLAYING
                        || stateCode == PlaybackState.STATE_BUFFERING;
                long actions = state == null ? 0L : state.getActions();
                if (pause) {
                    if (playing) wasPlaying = true;
                    if (StillPolicy.shouldPauseOnEnter(playing,
                            (actions & PlaybackState.ACTION_PAUSE) != 0)) {
                        controller.getTransportControls().pause();
                        acted = true;
                    }
                } else if ((actions & PlaybackState.ACTION_PLAY) != 0) {
                    controller.getTransportControls().play();
                    acted = true;
                }
            }
        } catch (Throwable error) {
            // No session / no permission: backgrounding still stops most
            // video; music without a reachable session is a known boundary.
            log("still media " + (pause ? "pause" : "play") + " pkg=" + pkg
                    + " unavailable: " + error);
        }
        return new boolean[]{wasPlaying, acted};
    }

    /** Left badge tap: enter still, or resume in place when already still. */
    private void confirmStillBadge(boolean resume) {
        Slot slot = closeBadgeSlot;
        if (slot == null || closeBadgeClosing) return;
        if (slot.taskEpoch != closeBadgeEpoch || slot.taskId != closeBadgeTaskId
                || !java.util.Objects.equals(slot.taskToken, closeBadgeToken)
                || !closeBadgeEligible(slot)) {
            hideCloseBadge(true);
            return;
        }
        hideCloseBadge(false);
        if (resume) {
            if (slot.still) resumeStill(slot, true);
            return;
        }
        if (!StillPolicy.canEnter(slot.occupied, slot.carrier, slot.parked,
                slot.frozen, slot.promoting, slot.launching, slot.closing,
                slot.still)) return;
        final int taskId = slot.taskId;
        final Object token = slot.taskToken;
        final long epoch = slot.taskEpoch;
        final String pkg = slot.pkg;
        final int[] rect = slot.index == SLOT_TOP && !layout.tabletLandscape
                ? RenderGeometry.topBounds(screenW, screenH)
                : slot.rect == null ? null : slot.rect.clone();
        // Capture after the badges are gone, off the main thread; the
        // snapshot is the still "face". Secure layers throw and fall
        // back to frosted glass + app name.
        Runnable capture = () -> {
            Bitmap snapshot = null;
            if (rect != null) {
                try {
                    snapshot = SwapPreview.captureRegion(ctx.getClassLoader(),
                            screenW, screenH,
                            new Rect(rect[0], rect[1], rect[2], rect[3]));
                } catch (Throwable error) {
                    log("still snapshot unavailable slot=" + slot.index
                            + ": " + error);
                }
            }
            final Bitmap shot = snapshot;
            main.post(() -> enterStill(slot, taskId, token, epoch, pkg, shot));
        };
        // Let the badge windows detach so they are not in the snapshot.
        main.postDelayed(() -> {
            if (!executeOnShell(capture)) capture.run();
        }, 90L);
    }


    // v1.0.42: per-uid audio suppression (StillAudio). Mute on enter,
    // restore on every resume/drop/release/close path; persisted list
    // lets a fresh host unmute stale entries after a SystemUI restart
    // (AppOps fallback mode would otherwise persist muted forever).
    private static final String STILL_MUTED_SETTING = "mistep_still_muted";
    // v1.0.45: unmutes not yet confirmed by system_server. Persisted
    // alongside owned mutes so a failed/lost restore is retried by
    // reconciliation instead of being forgotten (Douyin stayed
    // silent while Bilibili was fine: single-uid residue).
    private final java.util.Map<Integer, String> pendingStillUnmute =
            new java.util.HashMap<>();
    private int stillUnmuteRetries;

    private void requestStillMute(StillRecord record) {
        // v1.0.49 ban-only lease mute: in-memory banned list only,
        // no AppOps write (that persisted and stranded Douyin).
        // Heartbeat re-sends every 4s to refresh the 16s server
        // lease; if this host dies, server auto-unbans.
        if (record == null) return;
        if (record.uid <= 0) record.uid = uidOf(record.pkg);
        if (!StillAudio.muteableUid(record.uid)) return;
        record.audioMuteRequested = true;
        persistStillMuted();
        StillAudio.request(ctx, record.uid, record.pkg, true, code -> {
            record.audioRoute = code;
            // v1.0.50: keep audioMuteRequested on failure. Clearing
            // it made reconcile treat the uid as unowned residue and
            // force-unmute it, then re-suppress re-muted: brief
            // sound on swap. Heartbeat retries the mute instead.
            log("still audio suppressed state task=" + record.taskId
                    + " pkg=" + record.pkg + " uid=" + record.uid
                    + " route=" + code);
        });
    }

    private void requestStillUnmute(StillRecord record) {
        if (record == null) return;
        record.audioMuteRequested = false;
        if (record.uid <= 0) record.uid = uidOf(record.pkg);
        persistStillMuted();
        if (!StillAudio.muteableUid(record.uid)) return;
        // Another still window of the same app keeps the mute; the
        // last one out force-restores regardless of refcount pairing
        // or a lost mute result (v1.0.45: Douyin stayed silent).
        for (StillRecord other : stillByToken.values())
            if (other != record && other.uid == record.uid
                    && other.audioMuteRequested) return;
        pendingStillUnmute.put(record.uid, record.pkg);
        persistStillMuted();
        StillAudio.request(ctx, record.uid, record.pkg, false, true, true, code -> {
            if (code == StillAudio.RESULT_RESTORED) {
                pendingStillUnmute.remove(record.uid);
                persistStillMuted();
            }
            log("still audio restored state task=" + record.taskId
                    + " pkg=" + record.pkg + " uid=" + record.uid
                    + " route=" + code);
        });
    }

    /**
     * v1.0.45 residue reconciliation: any persisted muted uid that no
     * live still record owns is force-restored (including the AppOps
     * residue). Runs on host start and every workspace re-entry, so a
     * leaked mute can never outlive one workspace visit.
     */
    private void reconcileStillMuted(String reason) {
        if (!"retry".equals(reason)) stillUnmuteRetries = 0;
        try {
            java.util.Set<Integer> owned = new java.util.HashSet<>();
            // v1.0.50: a live still record owns its uid regardless of
            // the mute-request flag; reconcile must never force-unmute
            // a still app (swap/re-entry brief-sound leak).
            for (StillRecord record : stillByToken.values()) {
                if (record.uid <= 0) record.uid = uidOf(record.pkg);
                if (StillAudio.muteableUid(record.uid)) owned.add(record.uid);
            }
            pendingStillUnmute.keySet().removeAll(owned);
            // v1.0.59: clear server-side banned/AppOps residue for
            // every uid no live still record owns, including uids
            // this host no longer remembers.
            StillAudio.requestSweep(ctx, owned);
            log("still audio reconcile sweep (" + reason + ") owned=" + owned);
            String value = android.provider.Settings.Global.getString(
                    ctx.getContentResolver(), STILL_MUTED_SETTING);
            if (value != null && !value.isEmpty()) {
                for (String entry : value.split(",")) {
                    int split = entry.indexOf(':');
                    if (split <= 0) continue;
                    int uid = Integer.parseInt(entry.substring(0, split));
                    if (!owned.contains(uid))
                        pendingStillUnmute.put(uid, entry.substring(split + 1));
                }
            }
            // v1.0.46: unconditional force-restore for every visible
            // (non-still) workspace app. The banned-list residue is
            // invisible to an AppOps probe and v1.0.45 could report a
            // false RESTORED and drop the record, stranding Douyin
            // silent. A visible app must always be audible; restoring
            // an unmuted uid is a no-op server-side. Self-check log
            // per slot so a diagnostic bundle shows uid/op/route.
            try {
                android.app.AppOpsManager appOps =
                        ctx.getSystemService(android.app.AppOpsManager.class);
                for (Slot slot : slots) {
                    if (slot == null || slot.pkg == null) continue;
                    int uid = uidOf(slot.pkg);
                    int mode = -1;
                    if (appOps != null && StillAudio.muteableUid(uid)) {
                        try {
                            mode = appOps.unsafeCheckOpNoThrow(
                                    StillAudio.OPSTR_PLAY_AUDIO, uid, slot.pkg);
                        } catch (Throwable ignored) {}
                    }
                    log("still audio selfcheck (" + reason + ") slot=" + slot.index
                            + " pkg=" + slot.pkg + " uid=" + uid + " op=" + mode
                            + " still=" + slot.still
                            + " owned=" + owned.contains(uid));
                    if (!StillAudio.muteableUid(uid)
                            || owned.contains(uid)) continue;
                    pendingStillUnmute.put(uid, slot.pkg);
                }
            } catch (Throwable probeError) {
                log("still audio residue probe unavailable: " + probeError);
            }
            for (java.util.Map.Entry<Integer, String> entry
                    : new java.util.ArrayList<>(pendingStillUnmute.entrySet())) {
                if (owned.contains(entry.getKey())) continue;
                int uid = entry.getKey();
                String pkg = entry.getValue();
                log("still audio residue restore (" + reason + ") uid=" + uid
                        + " pkg=" + pkg);
                StillAudio.request(ctx, uid, pkg, false, true, true, code -> {
                    if (code == StillAudio.RESULT_RESTORED) {
                        pendingStillUnmute.remove(uid);
                        persistStillMuted();
                    } else if (stillUnmuteRetries < 3) {
                        // Broadcast may not have reached system_server
                        // yet (bridge arms on first configureSurfaces).
                        stillUnmuteRetries++;
                        main.postDelayed(() -> reconcileStillMuted("retry"),
                                1200L);
                    }
                    log("still audio residue restored uid=" + uid
                            + " pkg=" + pkg + " route=" + code);
                });
            }
            persistStillMuted();
        } catch (Throwable error) {
            log("still muted reconcile failed: " + error);
        }
    }

    private void persistStillMuted() {
        try {
            StringBuilder value = new StringBuilder();
            java.util.Set<Integer> written = new java.util.HashSet<>();
            for (StillRecord record : stillByToken.values()) {
                if (!record.audioMuteRequested || !written.add(record.uid)) continue;
                if (value.length() > 0) value.append(',');
                value.append(record.uid).append(':').append(record.pkg);
            }
            for (java.util.Map.Entry<Integer, String> entry
                    : pendingStillUnmute.entrySet()) {
                if (!written.add(entry.getKey())) continue;
                if (value.length() > 0) value.append(',');
                value.append(entry.getKey()).append(':').append(entry.getValue());
            }
            android.provider.Settings.Global.putString(ctx.getContentResolver(),
                    STILL_MUTED_SETTING, value.toString());
        } catch (Throwable error) {
            log("still muted persist failed: " + error);
        }
    }

    private void enterStill(Slot slot, int taskId, Object token, long epoch,
                            String pkg, Bitmap snapshot) {
        if (!isActive(slot) || scene != ACTIVE || slot.taskEpoch != epoch
                || slot.taskId != taskId || !java.util.Objects.equals(slot.taskToken, token)
                || !slot.occupied || slot.still || slot.promoting || slot.launching
                || slot.closing || transferBusy || promotion != null) {
            if (snapshot != null && !snapshot.isRecycled()) snapshot.recycle();
            log("still enter aborted: binding changed slot=" + slot.index);
            return;
        }
        StillRecord record = new StillRecord(taskId, pkg, appLabel(pkg));
        record.uid = uidOf(pkg);
        stillByToken.put(token, record);
        requestStillMute(record);
        boolean[] media = mediaSessionCommand(pkg, true);
        record.wasPlaying = media[0];
        record.pausedByUs = media[1];
        record.snapshot = snapshot;
        slot.still = true;
        slot.taskVisible = false;
        if (!setTaskHidden(token, true, "still-hide")) {
            requestStillUnmute(record);
            stillByToken.remove(token);
            slot.still = false;
            if (StillPolicy.shouldPlayOnResume(record.pausedByUs, record.wasPlaying))
                mediaSessionCommand(pkg, false);
            if (snapshot != null && !snapshot.isRecycled()) snapshot.recycle();
            log("still enter failed: setHidden refused slot=" + slot.index);
            updateHint(slot);
            return;
        }
        record.hiddenApplied = true;
        suppressStill(slot, "enter");
        updateHint(slot);
        updateTouchRegion(slot);
        refreshHostTouchRegion(true);
        log("still entered slot=" + slot.index + " task=" + taskId + " pkg=" + pkg
                + " snapshot=" + (snapshot != null)
                + " wasPlaying=" + record.wasPlaying
                + " pausedByUs=" + record.pausedByUs);
    }

    /**
     * Cancel still: unhide, play only a session we paused while playing,
     * keep the snapshot covering until the first live frame lands.
     */
    private void resumeStill(Slot slot, boolean play) {
        StillRecord record = stillRecord(slot);
        if (record == null) { slot.still = false; return; }
        stillByToken.remove(slot.taskToken);
        slot.still = false;
        requestStillUnmute(record);
        final Object resumeController = slot.controller;
        if (resumeController != null) executeOnShell(() -> {
            try {
                XposedHelpers.callMethod(transitions, "setTaskViewVisible",
                        resumeController, true);
            } catch (Throwable ignored) {}
        });
        setTaskHidden(slot.taskToken, false, "still-unhide");
        if (play && StillPolicy.shouldPlayOnResume(
                record.pausedByUs, record.wasPlaying))
            mediaSessionCommand(record.pkg, false);
        // Snapshot cover for ~300ms over the returning live surface.
        stillVisualSlot = slot;
        stillVisualToken = slot.taskToken;
        if (record.drawable != null && slot.hint != null) {
            slot.hint.setBackground(record.drawable);
            slot.hint.setVisibility(View.VISIBLE);
            slot.hint.setClickable(false);
        }
        final Object token = slot.taskToken;
        final Bitmap snapshot = record.snapshot;
        main.postDelayed(() -> {
            if (stillVisualSlot == slot && java.util.Objects.equals(stillVisualToken, token)) {
                stillVisualSlot = null;
                stillVisualToken = null;
                if (!slot.still) updateHint(slot);
            }
            if (snapshot != null && !snapshot.isRecycled()) snapshot.recycle();
        }, 300L);
        updateCellSurfaceVisibility(slot);
        refreshHostTouchRegion(true);
        log("still resumed slot=" + slot.index + " task=" + record.taskId
                + " pkg=" + record.pkg + " play=" + play);
    }

    /** Recovery only: unhide everything, never play, drop all records. */
    private void releaseAllStill(String reason) {
        if (stillByToken.isEmpty()) return;
        for (java.util.Map.Entry<Object, StillRecord> entry
                : new java.util.ArrayList<>(stillByToken.entrySet())) {
            requestStillUnmute(entry.getValue());
            setTaskHidden(entry.getKey(), false, "still-release");
            Bitmap snapshot = entry.getValue().snapshot;
            if (snapshot != null && !snapshot.isRecycled()) snapshot.recycle();
            log("still released (" + reason + ") task=" + entry.getValue().taskId
                    + " pkg=" + entry.getValue().pkg);
        }
        stillByToken.clear();
        stillVisualSlot = null;
        stillVisualToken = null;
        for (Slot slot : slots) {
            if (slot.still) {
                slot.still = false;
                updateHint(slot);
            }
        }
        refreshHostTouchRegion(true);
    }

    /**
     * Drop one still record for good (binding truly gone): unhide in
     * the background, never play. Prevents a hidden-task orphan when a
     * transfer/adoption recovery path abandons the slot.
     */
    private void dropStillRecord(Object token, String reason) {
        if (token == null) return;
        StillRecord record = stillByToken.remove(token);
        if (record == null) return;
        requestStillUnmute(record);
        setTaskHidden(token, false, "still-drop-" + reason);
        if (record.snapshot != null && !record.snapshot.isRecycled())
            record.snapshot.recycle();
        log("still dropped (" + reason + ") task=" + record.taskId
                + " pkg=" + record.pkg);
    }

    /** Re-hide after a transfer rebind settles (adoption needs visible). */
    private void scheduleStillReapply(Slot slot, int attempt) {
        final Object token = slot.taskToken;
        final int taskId = slot.taskId;
        main.postDelayed(() -> {
            StillRecord record = stillRecord(slot);
            if (record == null || !java.util.Objects.equals(slot.taskToken, token)
                    || slot.taskId != taskId
                    || (scene != ACTIVE && scene != RESUMING)) return;
            if (slot.promoting || slot.launching || transferBusy || promotion != null
                    || !slot.occupied) {
                if (attempt < 12) scheduleStillReapply(slot, attempt + 1);
                return;
            }
            // Adoption/re-entry may have revived audio even when the
            // hidden flag was already applied: always re-suppress.
            suppressStill(slot, "reapply");
            scheduleStillSuppress(slot, "reapply-settle");
            updateHint(slot);
            updateTouchRegion(slot);
            refreshHostTouchRegion(true);
        }, attempt == 0 ? 420L : 350L);
    }

    /**
     * v1.0.41: actively re-silence a still task. The system revives the
     * hidden task's lifecycle when the workspace re-enters (root GONE ->
     * VISIBLE re-shows TaskViews) and on left/right layout swaps, even
     * though no code unhides it: the snapshot kept the picture frozen
     * while Douyin autoplayed audio. Re-hide + TaskView invisible +
     * re-pause the session, repeated on delayed passes to catch late
     * system revives. Only an explicit user resume stops this.
     */
    private void suppressStill(Slot slot, String reason) {
        StillRecord record = stillRecord(slot);
        if (record == null || !StillPolicy.shouldReSuppress(slot.still, false)) return;
        requestStillMute(record);
        boolean[] media = mediaSessionCommand(record.pkg, true);
        if (media[1]) { record.pausedByUs = true; record.wasPlaying = true; }
        if (setTaskHidden(slot.taskToken, true, "still-resuppress-" + reason)) {
            record.hiddenApplied = true;
            record.transferring = false;
        }
        slot.taskVisible = false;
        final Object controller = slot.controller;
        if (controller != null) executeOnShell(() -> {
            try {
                XposedHelpers.callMethod(transitions, "setTaskViewVisible",
                        controller, false);
            } catch (Throwable error) {
                log("still TaskView hide failed slot=" + slot.index + ": " + error);
            }
        });
        log("still re-suppressed slot=" + slot.index + " task=" + record.taskId
                + " pkg=" + record.pkg + " reason=" + reason);
    }

    private void scheduleStillSuppress(Slot slot, String reason) {
        if (slot == null || stillRecord(slot) == null) return;
        final Object token = slot.taskToken;
        final int taskId = slot.taskId;
        for (long delay : StillPolicy.RE_SUPPRESS_DELAYS_MS) {
            main.postDelayed(() -> {
                if (stillRecord(slot) != null
                        && java.util.Objects.equals(slot.taskToken, token)
                        && slot.taskId == taskId)
                    suppressStill(slot, reason);
            }, delay);
        }
    }

    /**
     * v1.0.52: synchronous pre-suppress of every still app. Re-entry
     * used to suppress only in completeWorkspaceResume, after the
     * root was VISIBLE, surfaces pre-armed and the entry fade had
     * run -- the system revived Douyin in that window and it leaked
     * a burst on re-entry (swap leak was already fixed in v1.0.51).
     * Callers invoke this before any reveal/layout/visibility work.
     */
    private void suppressAllStill(String reason) {
        for (Slot slot : slots) if (slot != null && slot.still)
            suppressStill(slot, reason);
    }

    private void scheduleAllStillSuppress(String reason) {
        for (Slot slot : slots) if (slot != null && slot.still)
            scheduleStillSuppress(slot, reason);
    }

    /** Snapshot/fallback cover on the slot hint (already rounded-clipped). */
    private void applyStillHint(Slot slot) {
        if (slot.hint == null) return;
        StillRecord record = stillRecord(slot);
        if (record != null) {
            if (record.drawable == null)
                record.drawable = new StillDrawable(record.snapshot, record.label,
                        ctx.getResources().getDisplayMetrics().density);
            slot.hint.setBackground(record.drawable);
        }
        if (slot.hint instanceof TextView) {
            TextView label = (TextView) slot.hint;
            label.setText(" ");
            label.setTextColor(0x00000000);
            label.setContentDescription("已静止，点按继续播放");
        }
        // Side: touches fall through to the slot (tap/long-press/drag).
        // Top: host takes over (tap resumes into main); long-press and
        // drag still arrive through the spy.
        slot.hint.setClickable(slot.index == SLOT_TOP && slot.still);
        slot.hint.setVisibility(View.VISIBLE);
        LiveSwapVisualLease.writeAlpha(slot.hint,
                taskCellsCovered && slot.index != SLOT_TOP ? 0f : workspaceAlpha);
    }

    /**
     * v1.0.54 lite still cover (user: cut runtime cost): dimmed
     * snapshot + ONLY a top-centre \u5df2\u9759\u6b62 pill. Centre \u25b6 player
     * glyph and fallback label removed; long-press \u25b6/\u2715 badges are
     * separate operation buttons and unchanged. No per-draw
     * allocations (reused RectF, cached pill width).
     */
    private static final class StillDrawable extends android.graphics.drawable.Drawable {
        private final Bitmap snapshot;
        private final float density;
        private int alpha = 255;
        private final android.graphics.Paint paint =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG
                        | android.graphics.Paint.FILTER_BITMAP_FLAG);
        private final android.graphics.Paint fill =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint text =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF dst = new android.graphics.RectF();
        private float pillW;

        StillDrawable(Bitmap snapshot, String label, float density) {
            this.snapshot = snapshot;
            this.density = density;
            text.setTextSize(12f * density);
            text.setTextAlign(android.graphics.Paint.Align.CENTER);
            pillW = text.measureText("已静止") + 18f * density;
        }

        @Override public void draw(android.graphics.Canvas canvas) {
            Rect bounds = getBounds();
            int w = bounds.width(), h = bounds.height();
            if (w <= 0 || h <= 0) return;
            int checkpoint = canvas.save();
            canvas.clipRect(bounds);
            if (snapshot != null && !snapshot.isRecycled()) {
                // Center-crop: cell and top aspects differ after a swap.
                float scale = Math.max(w / (float) snapshot.getWidth(),
                        h / (float) snapshot.getHeight());
                float dw = snapshot.getWidth() * scale;
                float dh = snapshot.getHeight() * scale;
                paint.setAlpha(alpha);
                dst.set(bounds.left + (w - dw) / 2f, bounds.top + (h - dh) / 2f,
                        bounds.left + (w + dw) / 2f, bounds.top + (h + dh) / 2f);
                canvas.drawBitmap(snapshot, null, dst, paint);
                fill.setColor(0x2E000000); // ~18% dim, reads as frozen
                canvas.drawRect(bounds, fill);
            } else {
                fill.setColor(0xD92A2E33);
                canvas.drawRect(bounds, fill);
            }
            // \u5df2\u9759\u6b62 pill, top-centre inside the rounded corner.
            float pillH = 22f * density;
            float pillLeft = bounds.centerX() - pillW / 2f;
            float pillTop = bounds.top + 10f * density;
            fill.setColor(0x8C1E1E22);
            canvas.drawRoundRect(pillLeft, pillTop, pillLeft + pillW,
                    pillTop + pillH, pillH / 2f, pillH / 2f, fill);
            text.setColor(0xFFFFFFFF);
            canvas.drawText("已静止", bounds.centerX(),
                    pillTop + pillH / 2f + 4.2f * density, text);
            canvas.restoreToCount(checkpoint);
        }

        @Override public void setAlpha(int alpha) {
            if (this.alpha == alpha) return; // no needless redraw
            this.alpha = alpha;
            invalidateSelf();
        }

        @Override public void setColorFilter(android.graphics.ColorFilter colorFilter) {}

        @Override public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }

    /** Entry wedge prearm: exact backing + radius before the first frame. */
    private void prearmEntrySurfaces() {
        if (layout == null || root == null) return;
        if (wallpaperBackdrop != null && !wallpaperBackdrop.isRecycled())
            applyWallpaperBackdrops();
        for (Slot slot : slots) {
            if (slot.index <= SLOT_MAIN || !slot.occupied || slot.parked) continue;
            ensureCellBackground(slot);
            updateCellSurfaceVisibility(slot);
        }
    }

    /** Tap ✕: press bounce, then truly remove the task (kill process). */
    private void confirmCloseBadge() {
        Slot slot = closeBadgeSlot;
        View badge = closeBadgeView;
        if (slot == null || closeBadgeClosing) return;
        if (slot.taskEpoch != closeBadgeEpoch || slot.taskId != closeBadgeTaskId
                || !java.util.Objects.equals(slot.taskToken, closeBadgeToken)
                || !closeBadgeEligible(slot)) {
            hideCloseBadge(true);
            return;
        }
        closeBadgeClosing = true;
        main.removeCallbacks(closeBadgeTimeout);
        final int taskId = closeBadgeTaskId;
        final Object token = closeBadgeToken;
        final long epoch = closeBadgeEpoch;
        final String pkg = slot.pkg;
        log("close badge confirmed slot=" + slot.index + " task=" + taskId + " pkg=" + pkg);
        boolean[] done = {false};
        Runnable close = () -> {
            if (done[0]) return;
            done[0] = true;
            hideCloseBadge(false);
            closeSlotTask(slot, taskId, token, epoch, pkg);
        };
        if (badge != null) {
            badge.animate().cancel();
            badge.animate().scaleX(1.12f).scaleY(1.12f).alpha(1f).setDuration(80L)
                    .withEndAction(() -> badge.animate().scaleX(0.2f).scaleY(0.2f)
                            .alpha(0f).setDuration(130L).withEndAction(close).start())
                    .start();
            main.postDelayed(() -> { if (closeBadgeClosing) close.run(); }, 500L);
        } else close.run();
    }

    private void closeSlotTask(Slot slot, int taskId, Object token, long epoch, String pkg) {
        if (!isActive(slot) || slot.taskEpoch != epoch || slot.taskId != taskId
                || !java.util.Objects.equals(slot.taskToken, token)) return;
        // Closing a still task must restore its uid audio first: the
        // AppOps fallback mode persists beyond the killed process.
        requestStillUnmute(stillRecord(slot));
        // IActivityTaskManager.removeTask removes the task from recents
        // and kills its process: a true close, not a hand-back to the
        // background. The TaskView listener (onTaskRemovalStarted) then
        // clears the slot to the empty glass cell in place (no compaction).
        if (!executeOnShell(() -> {
            boolean removed = false;
            try {
                Object service = XposedHelpers.callStaticMethod(
                        Class.forName("android.app.ActivityTaskManager"), "getService");
                XposedHelpers.callMethod(service, "removeTask", taskId);
                removed = true;
                log("close badge removeTask task=" + taskId + " pkg=" + pkg);
            } catch (Throwable error) {
                log("close badge removeTask failed task=" + taskId + ": " + error);
            }
            final boolean called = removed;
            main.postDelayed(() -> verifyCloseBadgeTask(slot, taskId, token, epoch, pkg, called),
                    700L);
        })) {
            log("close badge: no Shell queue; task retained=" + taskId);
        }
    }

    private void verifyCloseBadgeTask(Slot slot, int taskId, Object token, long epoch,
            String pkg, boolean removeCalled) {
        executeOnShell(() -> {
            boolean taskGone = true;
            try {
                for (Object info : rootInfos()) {
                    if (XposedHelpers.getIntField(info, "taskId") == taskId
                            && token.equals(XposedHelpers.getObjectField(info, "token"))) {
                        taskGone = false;
                        break;
                    }
                }
            } catch (Throwable error) {
                log("close badge verify unavailable task=" + taskId + ": " + error);
                return;
            }
            final boolean gone = taskGone;
            log("close badge verified task=" + taskId + " pkg=" + pkg
                    + " removeCalled=" + removeCalled + " taskGone=" + gone);
            main.post(() -> {
                if (!isActive(slot) || slot.taskEpoch != epoch || slot.taskId != taskId) return;
                if (gone) {
                    // Listener normally clears first; never leave a dead
                    // binding occupying the cell.
                    clearSlot(slot);
                    compactCells();
                }
            });
        });
    }

    /** Keep tap-to-swap, transfer a drag to its real window without reinjecting coordinates. */
    private void transferTouchToTask(Slot slot, long eventTime) {
        if (root == null || slot.taskToken == null || !controllerOwns(slot, slot.taskId, slot.taskToken)) return;
        try {
            android.os.Bundle tokens = new android.os.Bundle();
            tokens.putBinder("host", root.getWindowToken());
            tokens.putBinder("task", (android.os.IBinder) XposedHelpers.callMethod(slot.taskToken, "asBinder"));
            Intent request = new Intent("com.jiusis.mistep.TRANSFER_TOUCH");
            request.setPackage("android");
            request.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
            request.putExtra("tokens", tokens);
            request.putExtra("taskId", slot.taskId);
            request.putExtra("eventTime", eventTime);
            ctx.sendBroadcast(request);
            log("side touch transfer requested slot=" + slot.index + " task=" + slot.taskId);
        } catch (Throwable t) {
            log("side touch transfer request failed slot=" + slot.index + ": " + t);
        }
    }

    private int uidOf(String pkg) {
        if (pkg == null) {
            return 0;
        }
        try {
            return ctx.getPackageManager().getApplicationInfo(pkg, 0).uid;
        } catch (Throwable t) {
            log("uidOf " + pkg + " failed: " + t);
            return 0;
        }
    }

    // ---------------------------------------------------------------- 点击 / 交换

    private void onSlotTapped(int slotIndex) {
        if(slotIndex==SLOT_TOP) {
            if (slots[SLOT_TOP].still) resumeStill(slots[SLOT_TOP], true);
            releaseTopTask(true,true,null); return;
        }
        try {
            if (slotIndex <= SLOT_MAIN || slotIndex >= slots.length) {
                return;
            }
            log("onSlotTapped slot=" + slotIndex
                    + (slots[slotIndex] != null && slots[slotIndex].carrier ? " carrier" : ""));
            if (scene != ACTIVE || transferBusy) return;
            Slot slot = slots[slotIndex];
            if (slot.closing) return;
            if (!prepareSideRowTap(slot)) return;
            slotIndex = slot.index;
            if (slot.carrier) {
                restoreCarrierToMain();
                return;
            }
            if (slot.parked && slot.occupied && !slot.frozen) {
                adoptExisting(slot, new LiveTask(slot), this::finishPendingSuspend,
                        error -> log("explicit resume retained task: " + error));
                return;
            }
            if (!slot.occupied) {
                captureMainIntoEmptySlot(slot);
                return;
            }
            if (slot.still) resumeStill(slot, true); // tap: cancel still, into main
            if (slotIndex == SLOT_MAIN) {
                return;
            }
            swapWithMain(slotIndex);
        } catch (Throwable t) {
            log("onSlotTapped FAILED: " + t);
            XposedBridge.log(t);
        }
    }

    private boolean prepareSideRowTap(Slot slot) {
        if (slot.sideRow < 0) return true;
        if (sideCompacting || sideDesktopRevealing) return false;
        if (sideCaptured || isSideMotionRunning()) finishSideScroll();
        if (slot.index < CELL_SLOT_COUNT) return true;
        if (!slot.occupied) return false;
        if (!sideScrolling) {
            returnToSystem(slot, true, () -> {
                clearSlot(slot);
                finishPendingSuspend();
            }, error -> log("open hidden side task=" + slot.taskId + ": " + error));
            return false;
        }
        // Map the slot's whole page in, not its row: using the row
        // as the offset left rows 2/3 of a page half-squeezed
        // (cross-page notification / call / bubble promotion).
        int page = SidePagePolicy.pageOfRow(slot.sideRow, layout.cellCount);
        sideOffset = Math.min(maxSideOffset(),
                SidePagePolicy.pageOffsetRows(page, layout.cellCount));
        mapSideSlots((int) sideOffset);
        layoutSideViewport(false);
        updateSidePageIndicator();
        return true;
    }

    /** Official empty-cell flow: open an app from Home, then collect that exact task. */
    private void captureMainIntoEmptySlot(Slot requestedSlot) {
        if (requestedSlot == null) return;
        final Slot slot = requestedSlot;
        if (carrierSlotIndex >= 0) {
            android.widget.Toast.makeText(ctx, "先点副格把相机放回主区",
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        if (scene != ACTIVE || !screenOn || keyguardLocked || transferBusy
                || promotion != null || swapPreview != null
                || slot.occupied || slot.launching || slot.promoting || slot.frozen
                || slot.controller == null) return;
        for (Slot other : slots) if (other.launching || other.promoting || other.closing) return;
        final long epoch = sceneEpoch;
        transferBusy = true;
        if (!executeOnShell(() -> {
            try {
                LiveTask task = findMainTask(); // Deliberately excludes Home and existing cells.
                main.post(() -> {
                    if (scene != ACTIVE || epoch != sceneEpoch || !isActive(slot)
                            || slot.occupied || promotion != null || suspendRequested) {
                        transferBusy = false;
                        finishPendingSuspend();
                        return;
                    }
                    if (task == null) {
                        transferBusy = false;
                        log("empty cell keeps Home in main; open an app there first");
                        android.widget.Toast.makeText(ctx, "先在主屏打开应用，再点此格收进来",
                                android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                    hideIme();
                    startLiveCollect(slot, task);
                });
            } catch (Throwable error) {
                main.post(() -> {
                    transferBusy = false;
                    log("collect current main admission stopped: " + error);
                    finishPendingSuspend();
                });
            }
        })) {
            transferBusy = false;
            log("no Shell queue for collecting current main");
        }
    }

    /** Collect the actual fullscreen task; no captured app or desktop participates. */
    private void startLiveCollect(Slot slot, LiveTask task) {
        final MiStepLayout geometry = layout;
        final int width = screenW, height = screenH;
        final Object hostSurface;
        try { hostSurface = liveHostRootSurface(); }
        catch (Throwable error) {
            transferBusy = false;
            log("live collect Host unavailable: " + error);
            finishPendingSuspend();
            return;
        }
        bindTask(slot, task.id, task.token);
        Promotion ticket = new Promotion(slot, slots);
        ticket.sceneEpoch = sceneEpoch;
        ticket.bindingEpoch = slot.taskEpoch;
        ticket.previousMain = task;
        ticket.previousLayout = ticket.targetLayout = geometry;
        ticket.nativeSwap = ticket.nativeCollect = true;
        slot.promoting = true;
        promotion = ticket;
        transferBusy = false;
        OwnedTask candidate = ownedTasks.computeIfAbsent(task.token, key -> new OwnedTask(task.id, key));
        candidate.recoveryController = slot.controller;
        candidate.recoveryCandidate = true;
        ticket.previousMainCandidate = candidate;
        try {
            Rect side = liveSideStrip(geometry);
            ticket.liveBackdrop = MiStepLiveBackdrop.create(hostSurface, wallpaperBackdrop, width, height,
                    side, side, canvas -> drawLiveEmptyHints(canvas, geometry, geometry,
                            1 << slot.index), MiStepHost::log);
        } catch (Throwable error) {
            failPromotion(ticket, "collect wallpaper preparation: " + error);
            return;
        }
        // Keep the empty-cell affordance until the real task occupies it.
        ticket.liveVisual = new LiveSwapVisualLease(sideBackingViews[slot.index], null);
        prepareCellSurface(slot, false);
        if (!setLiveSwapInputBlocked(true)) {
            failPromotion(ticket, "transition input window unavailable"); return;
        }
        statusBar.hideFor(ticket, () -> failPromotion(ticket, "collect status-bar lease expired"));
        LiveSwapGeometry.Task app = new LiveSwapGeometry.Task(task.id, task.token, width, height,
                liveMainRect(geometry), liveCellRect(geometry, slot.index),
                RenderGeometry.radius(RenderGeometry.CELL_RADIUS, width));
        fadeToolbarPill(false);
        statusBar.runAfterHiddenFrame(ticket, () -> afterLiveHostFrame(ticket, () -> {
            if (!executeOnShell(() -> {
                boolean accepted = false;
                try {
                    if (externalPromotionCurrent(ticket) && layout == geometry) {
                        Object shell = XposedHelpers.getObjectField(transitions, "mTransitions");
                        if (SystemClock.uptimeMillis() < zoomAnimUntil || !Boolean.TRUE.equals(
                                ShellCompat.call(shell, "isIdle")))
                            throw new IllegalStateException("workspace or native transition still animating");
                        Object info = rootInfo(task);
                        if (!ordinaryRoot(info, 1) || !mainTaskVisible(info))
                            throw new IllegalStateException("collect fullscreen identity changed");
                        candidate.userId = XposedHelpers.getIntField(info, "userId");
                        ticket.collectionHome = existingHomeForCollection(task);
                        Object homeInfo = rootInfo(ticket.collectionHome);
                        if (!isHomeRoot(homeInfo) || windowModeOf(homeInfo) != 1)
                            throw new IllegalStateException("collect Home identity changed");
                        ticket.liveMainUserId = XposedHelpers.getIntField(homeInfo, "userId");
                        resetIdleTaskView(slot);
                        accepted = MiStepLiveCollect.start(ctx.getClassLoader(), transitions,
                                slot.controller, app, ticket.collectionHome.token, candidate.userId, ticket.liveMainUserId,
                                new Rect(0, 0, width, height), hostSurface, slot.cellBackground,
                                () -> externalPromotionCurrent(ticket) && layout == geometry,
                                settled -> main.post(() -> prepareCollectHandoff(ticket, settled)),
                                result -> finishLiveResult(ticket, result), MiStepHost::log);
                        ticket.nativeSubmitted = accepted;
                    }
                } catch (Throwable error) { log("live collect refused: " + error); }
                if (!accepted) main.post(() -> finishLiveCollect(ticket, new MiStepLiveSwap.Result(false,
                        false, new IllegalStateException("live collect preflight refused"))));
            })) failPromotion(ticket, "live collect Shell queue unavailable");
        }));
    }

    private void prepareCollectHandoff(Promotion ticket, Consumer<Boolean> settled) {
        if (!externalPromotionCurrent(ticket)) { settled.accept(false); return; }
        // The real app is still above Host. Remove the opaque empty-cell drawing
        // now, commit that frame, then let Shell return the app to its TaskView.
        if (ticket.slot.hint != null) ticket.slot.hint.setVisibility(View.GONE);
        MiStepCollectFrame.await(root, () -> externalPromotionCurrent(ticket), settled);
    }

    private void finishLiveCollect(Promotion ticket, MiStepLiveSwap.Result result) {
        if (!livePromotionBound(ticket) || ticket.nativeCompleting) return;
        ticket.nativeCompleting = true;
        Slot slot = ticket.slot;
        if (result.sideOwned && result.rolesConfirmed) {
            slot.pkg = ticket.previousMain.pkg;
            slot.occupied = slot.taskVisible = true;
            slot.windowMode = 6;
            slot.promoting = slot.launching = slot.parked = slot.frozen = false;
            ticket.previousMainCandidate.recoveryCandidate = false;
            HomeTaskReturn savedHome = coveredHome;
            if (savedHome != null && savedHome.covers(ticket.taskId, ticket.token)) coveredHome = null;
        } else if (result.rolesConfirmed) {
            ownedTasks.remove(ticket.token, ticket.previousMainCandidate);
            clearSlot(slot);
        } else {
            slot.promoting = slot.launching = false;
            slot.occupied = slot.frozen = true;
        }
        if (result.sideOwned && result.rolesConfirmed) {
            finishPromotionFocus(ticket, () -> completeLiveCollect(ticket, result), 0);
        } else completeLiveCollect(ticket, result);
    }

    private void completeLiveCollect(Promotion ticket, MiStepLiveSwap.Result result) {
        if (promotion != ticket || ticket.cancelled) return;
        Slot slot = ticket.slot;
        ticket.cancelled = true;
        promotion = null;
        restoreLiveSwapVisual(ticket);
        statusBar.finish(ticket);
        updateHint(slot);
        updateTouchRegion(slot);
        publishDesktopSideTasks();
        log("live collect settled task=" + ticket.taskId + " side=" + result.sideOwned
                + " confirmed=" + result.rolesConfirmed + " animated=" + result.succeeded + " error=" + result.error);
        main.post(this::compactCellsAfterCollection);
        finishPendingSuspend();
    }

    /** Promote through the existing Shell queue; retain the slot until actual detachment. */
    private void swapWithMain(int slotIndex) {
        if(slotIndex==SLOT_TOP) { releaseTopTask(true,true,null); return; }
        swapWithMain(slotIndex, false);
    }

    private void swapWithMain(int slotIndex, boolean desktopLaunch) {
        if (slotIndex <= SLOT_MAIN || slotIndex >= SLOT_COUNT) {
            return;
        }
        Slot cellSlot = slots[slotIndex];
        if (scene != ACTIVE || !screenOn || keyguardLocked || transferBusy
                || swapPreview != null || cellSlot.parked
                || promotion != null || cellSlot.launching || cellSlot.promoting) return;
        if (cellSlot.carrier) {
            // 镜像承载的任务本身仍在主区：把画面移回来即完成“升为主区”。
            restoreCarrierToMain();
            return;
        }
        for (Slot s : slots) if (s.launching || s.closing) return;
        if (!cellSlot.occupied || cellSlot.controller == null) {
            captureMainIntoEmptySlot(cellSlot);
            return;
        }
        if (cellSlot.taskToken == null) {
            log("promote: task token not ready; keep cell" + slotIndex);
            return;
        }
        if (cellSlot.still) resumeStill(cellSlot, true);
        final Promotion ticket = new Promotion(cellSlot, slots);
        MiStepClipboard.get(ctx).close();
        ticket.sceneEpoch = sceneEpoch;
        ticket.bindingEpoch = cellSlot.taskEpoch;
        ticket.previousMainOnRight = mainOnRight;
        ticket.targetMainOnRight = mainOnRight;
        promotion = ticket;
        if (desktopLaunch) ticket.slot.promoting = true;
        statusBar.hideFor(ticket, () -> {
            if (promotion == ticket && !ticket.cancelled) {
                failPromotion(ticket, "status-bar lease expired");
            } else if (swapPreviewStatusOwner == ticket) {
                closeSwapPreview();
            }
        });
        recycleBuffered(cellSlot);
        log("promote begin: cell" + slotIndex + " task=" + ticket.taskId);
        hideIme();
        if (!executeOnShell(() -> {
            try {
                if (ticket.cancelled) return;
                Object current = XposedHelpers.getObjectField(cellSlot.controller, "mTaskToken");
                if (!ticket.token.equals(current)) throw new IllegalStateException("task token changed");
                ticket.previousMain = desktopLaunch ? null : findMainTask();
                if (ticket.previousMain == null) ticket.homeBeforeCover = existingHomeTask();
                traceSwap(ticket);
                if (ticket.previousMain == null) {
                    // Home remains anchored. Its state is retained by its original
                    // task, rather than by animating or repainting a Home snapshot.
                    ticket.targetMainOnRight = ticket.previousMainOnRight;
                    main.post(() -> {
                        if (promotion != ticket || ticket.cancelled || !screenOn
                                || keyguardLocked || scene != ACTIVE) {
                            failPromotion(ticket, "Home promotion scene changed");
                            return;
                        }
                        if (ticket.homeBeforeCover == null) {
                            failPromotion(ticket, "exact Home task unavailable");
                            return;
                        }
                        ticket.slot.promoting = true;
                        log("cover existing Home task=" + ticket.homeBeforeCover.id
                                + " with app=" + ticket.taskId + " desktop=" + desktopLaunch
                                + " keepMainSide=" + ticket.previousMainOnRight);
                        startLiveHome(ticket);
                    });
                    return;
                }
                main.post(() -> startLiveSwap(ticket));
            } catch (Throwable t) {
                main.post(() -> failPromotion(ticket, "prepare: " + t));
            }
        })) failPromotion(ticket, "Shell executor unavailable");
    }

    private boolean setLiveSwapInputBlocked(boolean on) {
        if (transitionInput == null) return !on;
        if (on) {
            boolean acquired = transitionInput.block();
            if (acquired && transitionInputStartedAt == 0L) {
                transitionInputStartedAt = SystemClock.uptimeMillis();
                log("live input acquired uptime=" + transitionInputStartedAt);
            }
            return acquired;
        }
        transitionInputReleaseRequestedAt = SystemClock.uptimeMillis();
        log("live input final frame requested uptime=" + transitionInputReleaseRequestedAt);
        transitionInput.releaseAfterFrame();
        return true;
    }

    private long transitionInputStartedAt, transitionInputReleaseRequestedAt;

    private void acquireTransitionInputWindow() {
        if (transitionInputWindow != null) return;
        View blocker = new View(ctx);
        blocker.setOnTouchListener((view, event) -> true);
        blocker.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams();
        params.copyFrom(lp);
        params.setTitle("MiStepTransitionInput");
        // A sibling window sits above the borrowed app surfaces under Host's root.
        // Merely widening Host's own touch region cannot cover its higher children.
        wm.addView(blocker, params);
        transitionInputWindow = blocker;
    }

    private void releaseTransitionInputWindow() {
        View blocker = transitionInputWindow;
        transitionInputWindow = null;
        if (blocker == null) return;
        blocker.setVisibility(View.GONE);
        try { wm.removeViewImmediate(blocker); }
        catch (Throwable error) { log("live input window release: " + error); }
        if (transitionInputStartedAt != 0L) {
            long now = SystemClock.uptimeMillis();
            log("live input released uptime=" + now + " heldMs=" + (now - transitionInputStartedAt)
                    + " finalFrameMs=" + (transitionInputReleaseRequestedAt == 0L
                            ? -1L : now - transitionInputReleaseRequestedAt));
            transitionInputStartedAt = transitionInputReleaseRequestedAt = 0L;
        }
    }

    private Object liveHostRootSurface() {
        if (root == null || !root.isAttachedToWindow() || !root.isHardwareAccelerated())
            throw new IllegalStateException("live Host window unavailable");
        Object viewRoot = XposedHelpers.callMethod(root, "getViewRootImpl");
        Object surface = viewRoot == null ? null : XposedHelpers.callMethod(viewRoot, "getSurfaceControl");
        if (surface == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid")))
            throw new IllegalStateException("live Host root surface unavailable");
        return surface;
    }

    private static LiveSwapGeometry.Rect liveMainRect(MiStepLayout geometry) {
        return new LiveSwapGeometry.Rect(geometry.mainOffsetX, geometry.mainOffsetY,
                geometry.width * geometry.mainScale, geometry.height * geometry.mainScale);
    }

    private static LiveSwapGeometry.Rect liveCellRect(MiStepLayout geometry, int index) {
        int[] bounds = geometry.cellBounds(index - 1);
        float scale = geometry.cellScale(index - 1);
        return new LiveSwapGeometry.Rect(bounds[0], bounds[1],
                geometry.width * scale, geometry.height * scale);
    }

    private static Rect liveSideStrip(MiStepLayout geometry) {
        if(geometry.tabletLandscape)return new Rect(0,geometry.toolHeight,geometry.width,geometry.topStrip);
        return new Rect(geometry.mainOnRight ? 0 : geometry.mainWidth, geometry.topStrip,
                geometry.mainOnRight ? geometry.sideWidth : geometry.width, geometry.height);
    }

    private boolean livePeerBindingsCurrent(Promotion ticket) {
        for (LivePeerBinding peer : ticket.livePeers) {
            Slot slot = peer.slot;
            if (!isActive(slot) || slot.taskEpoch != peer.epoch || slot.taskId != peer.id
                    || slot.controller != peer.controller || !peer.token.equals(slot.taskToken)
                    || !slot.occupied || slot.parked || slot.frozen || slot.promoting || slot.launching)
                return false;
        }
        return true;
    }

    /** Real A/B leashes stay in their original columns as their roles expand/shrink. */
    private void startLiveSwap(Promotion ticket) {
        if (!externalPromotionCurrent(ticket) || ticket.previousMain == null) {
            failPromotion(ticket, "live swap scene changed before preparation");
            return;
        }
        final MiStepLayout geometry = layout;
        final WorkspaceOptions options = workspaceOptions;
        final MiStepLayout target = makeAdaptiveLayout(geometry.tabletLandscape
                ? geometry.mainOnRight : options.mainOnRightAfterSwap(geometry.mainOnRight));
        log("live swap mode=" + options.swapMode + " mainRight=" + geometry.mainOnRight + " -> " + target.mainOnRight);
        final int width = screenW, height = screenH;
        final LiveTask first = ticket.previousMain;
        float swapRadius = RenderGeometry.radius(RenderGeometry.CELL_RADIUS, width);
        LiveSwapGeometry.Task a = new LiveSwapGeometry.Task(first.id, first.token, width, height,
                liveMainRect(geometry), liveCellRect(target, ticket.slot.index), swapRadius);
        LiveSwapGeometry.Task b = new LiveSwapGeometry.Task(ticket.taskId, ticket.token, width, height,
                liveCellRect(geometry, ticket.slot.index), liveMainRect(target), swapRadius);
        final Object hostSurface;
        final java.util.List<LiveTaskSwapDriver.Peer> peers = new java.util.ArrayList<>();
        final Object[] cellBackgrounds = new Object[CELL_SLOT_COUNT - 1];
        try {
            hostSurface = liveHostRootSurface();
            for (int i = 1; i < CELL_SLOT_COUNT; i++) {
                Slot peer = slots[i];
                cellBackgrounds[i - 1] = peer.cellBackground;
                if (peer == ticket.slot || !peer.occupied) continue;
                if (peer.parked || peer.frozen || peer.carrier || peer.launching || peer.promoting
                        || peer.windowMode != 6 || peer.taskToken == null || peer.controller == null)
                    throw new IllegalStateException("peer not live for flip slot=" + i);
                ticket.livePeers.add(new LivePeerBinding(peer));
                Object peerInfo = rootInfo(new LiveTask(peer));
                if (!ordinaryRoot(peerInfo, 6))
                    throw new IllegalStateException("peer user or identity changed slot=" + i);
                peers.add(new LiveTaskSwapDriver.Peer(new LiveSwapGeometry.Task(peer.taskId,
                        peer.taskToken, width, height, liveCellRect(geometry, i), liveCellRect(target, i),
                        swapRadius),
                        peer.controller, XposedHelpers.getIntField(peerInfo, "userId"),
                        peer.still));
            }
            ticket.liveBackdrop = MiStepLiveBackdrop.create(hostSurface, wallpaperBackdrop, width, height,
                    // Include the main/side gap while its normal Host backing is hidden.
                    liveSideStrip(geometry), liveSideStrip(target),
                    canvas -> drawLiveEmptyHints(canvas, geometry, target, 0), MiStepHost::log);
        } catch (Throwable error) { failPromotion(ticket, "live flip Host preparation: " + error); return; }
        // v1.0.51: re-ban + re-hide + re-pause still apps before the
        // flip borrows their leashes, and keep suppressing through
        // it; the swap WCT now also keeps still peers hidden.
        for (Slot slot : slots) if (slot != null && slot.still)
            suppressStill(slot, "live-swap-pre");
        scheduleAllStillSuppress("live-swap");
        ticket.nativeSwap = true;
        ticket.nativeFlip = true;
        ticket.previousLayout = geometry;
        ticket.targetLayout = target;
        ticket.targetMainOnRight = target.mainOnRight;
        final LiveSwapZoom.Zoom oldZoom = new LiveSwapZoom.Zoom(++zoomCommandGeneration,
                geometry.mainScale, geometry.mainOffsetX, geometry.mainOffsetY);
        final LiveSwapZoom.Zoom targetZoom = new LiveSwapZoom.Zoom(++zoomCommandGeneration,
                target.mainScale, target.mainOffsetX, target.mainOffsetY);
        ticket.slot.promoting = true;
        OwnedTask candidate = ownedTasks.computeIfAbsent(first.token, token -> new OwnedTask(first.id, token));
        candidate.recoveryController = ticket.slot.controller;
        candidate.recoveryCandidate = true;
        ticket.previousMainCandidate = candidate;
        OwnedTask oldSide = ownedTasks.get(ticket.token);
        if (oldSide != null) {
            oldSide.recoveryController = ticket.slot.controller;
            oldSide.recoveryCandidate = true;
        }
        ticket.liveVisual = new LiveSwapVisualLease(sideBackingViews[ticket.slot.index], ticket.slot.hint);
        for (int i = 1; i < CELL_SLOT_COUNT; i++) if (i != ticket.slot.index)
            ticket.peerVisuals.add(new LiveSwapVisualLease(sideBackingViews[i], slots[i].hint));
        if (!setLiveSwapInputBlocked(true)) {
            failPromotion(ticket, "transition input window unavailable"); return;
        }
        // Hold the full input region until the final Host draw. App gestures while
        // these tasks are borrowed can start another transition and overwrite their matrices.
        fadeToolbarPill(false);
        statusBar.runAfterHiddenFrame(ticket, () -> afterLiveHostFrame(ticket, () -> {
            if (!externalPromotionCurrent(ticket) || layout != geometry) {
                failPromotion(ticket, "live swap input frame scene changed");
                return;
            }
            MiStepSwapOverlayBridge.acquire(ctx,main,oldZoom,targetZoom,overlays->{
            if(!externalPromotionCurrent(ticket) || layout!=geometry) {
                overlays.close();failPromotion(ticket,"live toolbox preparation scene changed");return;
            }
            if (!executeOnShell(() -> {
                boolean accepted = false;
                try {
                    if (externalPromotionCurrent(ticket) && layout == geometry && livePeerBindingsCurrent(ticket)) {
                        Object shellTransitions = XposedHelpers.getObjectField(transitions, "mTransitions");
                        if (SystemClock.uptimeMillis() < zoomAnimUntil || !Boolean.TRUE.equals(
                                ShellCompat.call(shellTransitions, "isIdle")))
                            throw new IllegalStateException("workspace or native transition still animating");
                        Object info = rootInfo(first);
                        Object sideInfo = rootInfo(new LiveTask(ticket.slot));
                        if (!ordinaryRoot(info, 1) || !ordinaryRoot(sideInfo, 6))
                            throw new IllegalStateException("live main/side identity changed");
                        int user = XposedHelpers.getIntField(info, "userId");
                        int sideUser = XposedHelpers.getIntField(sideInfo, "userId");
                        ticket.previousMainCandidate.userId = user;
                        if (oldSide != null) oldSide.userId = sideUser;
                        ticket.liveMainUserId = sideUser;
                        traceSwapEvent("before-single-native-transition");
                        LiveTaskSwapDriver.Flip request = new LiveTaskSwapDriver.Flip(a, b, user, sideUser,
                                new Rect(0, 0, width, height), hostSurface, oldZoom, targetZoom,
                                (zoom, done) -> applyLiveZoom(ticket, zoom, done),
                                (zoom, restoring, done) -> applyLiveMainLayout(ticket, zoom, restoring, done),
                                peers.toArray(new LiveTaskSwapDriver.Peer[0]), cellBackgrounds, ticket.liveBackdrop);
                        request.overlays=overlays;
                        accepted = LiveTaskSwapDriver.startFlip(ctx.getClassLoader(), transitions,
                                ticket.slot.controller, request,
                                () -> externalPromotionCurrent(ticket) && livePeerBindingsCurrent(ticket)
                                        && (layout == geometry || layout == target),
                                frames -> { /* Native input follows these real task surfaces. */ },
                                result -> finishLiveResult(ticket, result), MiStepHost::log);
                        ticket.nativeSubmitted = accepted;
                    }
                } catch (Throwable error) { log("native live swap rejected: " + error); }
                if(!accepted)overlays.close();
                if (!accepted) main.post(() -> finishLiveSwap(ticket,
                        new MiStepLiveSwap.Result(false, false,
                                new IllegalStateException("native preflight refused; no fallback transition"))));
            })) {overlays.close();failPromotion(ticket, "live swap Shell queue unavailable");}
            },error->failPromotion(ticket,error));
        }));
    }

    /** Paint only empty Host controls; real app buffers remain the original task surfaces. */
    private void drawLiveEmptyHints(android.graphics.Canvas canvas, MiStepLayout original,
            MiStepLayout target, int revealEmptySlots) {
        // Match the resting side background, including gaps outside the hint bounds.
        canvas.drawColor(HyperOsStyle.topWallpaperTint(ctx));
        int outer = canvas.save();
        try {
            canvas.scale((float) wallpaperBackdrop.getWidth() / original.width,
                    (float) wallpaperBackdrop.getHeight() / original.height);
            for (int i = 1; i < CELL_SLOT_COUNT; i++) {
                Slot slot = slots[i];
                boolean revealed = (revealEmptySlots & (1 << i)) != 0;
                if (slot.hint == null || (!revealed
                        && (slot.occupied || slot.hint.getVisibility() != View.VISIBLE))) continue;
                // Old cells remain until naturally covered by the growing app; target
                // cells emerge below the shrinking app. Finish crops to the target side.
                // A revealed cell paints only its Host hint underneath the moving task.
                int[] before = original.cellBounds(i - 1), after = target.cellBounds(i - 1);
                int[][] positions = java.util.Arrays.equals(before, after)
                        ? new int[][]{before} : new int[][]{before, after};
                for (int[] rect : positions) {
                    int saved = canvas.save();
                    try {
                        canvas.translate(rect[0], rect[1]);
                        canvas.clipRect(0, 0, rect[2] - rect[0], rect[3] - rect[1]);
                        if (revealed) {
                            // An occupied hint may still have its pre-wallpaper fallback.
                            // Paint fresh empty chrome rather than revealing that dark tile.
                            WallpaperCropDrawable empty = new WallpaperCropDrawable(wallpaperBackdrop,
                                    original.width, original.height, rect[0], rect[1],
                                    HyperOsStyle.topWallpaperTint(ctx));
                            empty.setBounds(0, 0, rect[2] - rect[0], rect[3] - rect[1]);
                            empty.draw(canvas);
                            drawEmptyCellPlus(canvas, rect[2] - rect[0], rect[3] - rect[1],
                                    HyperOsStyle.textSecondary(ctx), new android.graphics.Paint(
                                            android.graphics.Paint.ANTI_ALIAS_FLAG));
                            continue;
                        }
                        android.graphics.drawable.Drawable background = slot.hint.getBackground();
                        if (background instanceof WallpaperCropDrawable) {
                            ((WallpaperCropDrawable) background).withScreenOrigin(rect[0], rect[1],
                                    () -> slot.hint.draw(canvas));
                        } else slot.hint.draw(canvas);
                    } finally { canvas.restoreToCount(saved); }
                }
            }
        } finally { canvas.restoreToCount(outer); }
    }

    /** B covers the existing Home; Home, Host direction and WMS Z do not participate. */
    private void startLiveHome(Promotion ticket) {
        if (!externalPromotionCurrent(ticket) || ticket.previousMain != null || ticket.homeBeforeCover == null) {
            failPromotion(ticket, "live Home scene/identity changed before preparation");
            return;
        }
        final MiStepLayout geometry = layout;
        final int width = screenW, height = screenH;
        final Object hostSurface;
        try {
            hostSurface = liveHostRootSurface();
            Rect side = liveSideStrip(geometry);
            ticket.liveBackdrop = MiStepLiveBackdrop.create(hostSurface, wallpaperBackdrop, width, height,
                    side, side, canvas -> drawLiveEmptyHints(canvas, geometry, geometry,
                            1 << ticket.slot.index), MiStepHost::log);
        }
        catch (Throwable error) { failPromotion(ticket, "live Home Host preparation: " + error); return; }
        LiveSwapGeometry.Task app = new LiveSwapGeometry.Task(ticket.taskId, ticket.token, width, height,
                liveCellRect(geometry, ticket.slot.index), liveMainRect(geometry),
                RenderGeometry.radius(RenderGeometry.CELL_RADIUS, width));
        final LiveSwapZoom.Zoom zoom = new LiveSwapZoom.Zoom(++zoomCommandGeneration,
                geometry.mainScale, geometry.mainOffsetX, geometry.mainOffsetY);
        ticket.nativeSwap = true;
        ticket.nativeHome = true;
        ticket.previousLayout = ticket.targetLayout = geometry;
        ticket.slot.promoting = true;
        OwnedTask owned = ownedTasks.get(ticket.token);
        if (owned != null) { owned.recoveryController = ticket.slot.controller; owned.recoveryCandidate = true; }
        ticket.liveVisual = new LiveSwapVisualLease(sideBackingViews[ticket.slot.index], ticket.slot.hint);
        if (!setLiveSwapInputBlocked(true)) {
            failPromotion(ticket, "transition input window unavailable"); return;
        }
        fadeToolbarPill(false);
        statusBar.runAfterHiddenFrame(ticket, () -> afterLiveHostFrame(ticket, () -> {
            if (!externalPromotionCurrent(ticket) || layout != geometry) {
                failPromotion(ticket, "live Home input frame scene changed");
                return;
            }
            if (!executeOnShell(() -> {
                boolean accepted = false;
                try {
                    if (externalPromotionCurrent(ticket) && layout == geometry) {
                        Object shell = XposedHelpers.getObjectField(transitions, "mTransitions");
                        if (SystemClock.uptimeMillis() < zoomAnimUntil || !Boolean.TRUE.equals(
                                ShellCompat.call(shell, "isIdle")))
                            throw new IllegalStateException("workspace or native transition still animating");
                        java.util.List<?> roots = rootInfos();
                        Object info = null, homeInfo = null;
                        LiveTask appIdentity = new LiveTask(ticket.slot);
                        for (Object task : roots) {
                            if (appIdentity.matches(task)) info = task;
                            else if (ticket.homeBeforeCover.matches(task)) homeInfo = task;
                        }
                        if (!ordinaryRoot(info, 6) || !isHomeRoot(homeInfo) || windowModeOf(homeInfo) != 1)
                            throw new IllegalStateException("live Home/app identity changed");
                        int user = XposedHelpers.getIntField(info, "userId");
                        int homeUser = XposedHelpers.getIntField(homeInfo, "userId");
                        ticket.liveMainUserId = user;
                        if (owned != null) owned.userId = user;
                        java.util.List<LiveTaskSwapDriver.SideRoot> sideRoots = new java.util.ArrayList<>();
                        for (Slot peer : slots) {
                            if (peer == ticket.slot || !canRender(peer) || !presentsSlot(peer)
                                    || !peer.occupied || peer.carrier || peer.frozen || peer.promoting
                                    || peer.launching || peer.closing || peer.taskToken == null || peer.controller == null
                                    || (peer.index == SLOT_TOP && !topFace)) continue;
                            LiveTask identity = new LiveTask(peer);
                            for (Object task : roots) {
                                if (identity.matches(task) && ordinaryRoot(task, 6)) {
                                    sideRoots.add(new LiveTaskSwapDriver.SideRoot(identity.id,
                                            XposedHelpers.getIntField(task, "userId"),
                                            identity.token, peer.controller, peer.still));
                                    break;
                                }
                            }
                        }
                        LiveTaskSwapDriver.Home request = new LiveTaskSwapDriver.Home(app,
                                ticket.homeBeforeCover.id, ticket.homeBeforeCover.token, user, homeUser,
                                new Rect(0, 0, width, height), hostSurface, zoom,
                                sideRoots.toArray(new LiveTaskSwapDriver.SideRoot[0]),
                                new Object[]{ticket.slot.cellBackground}, ticket.liveBackdrop);
                        accepted = LiveTaskSwapDriver.startHome(ctx.getClassLoader(), transitions,
                                ticket.slot.controller, request,
                                () -> externalPromotionCurrent(ticket) && layout == geometry,
                                frames -> { /* Real task input follows the same surface transaction. */ },
                                result -> finishLiveResult(ticket, result), MiStepHost::log);
                        ticket.nativeSubmitted = accepted;
                    }
                } catch (Throwable error) { log("native Home promotion rejected: " + error); }
                if (!accepted) main.post(() -> finishLiveHome(ticket, new MiStepLiveSwap.Result(false,
                        true, new IllegalStateException("native Home preflight refused; no fallback transition"))));
            })) failPromotion(ticket, "live Home Shell queue unavailable");
        }));
    }

    /** Commit the Host visual/input hole itself before moving real tasks below its window. */
    private void afterLiveHostFrame(Promotion ticket, Runnable action) {
        final View drawingRoot = root;
        if (!externalPromotionCurrent(ticket) || drawingRoot == null
                || !drawingRoot.isAttachedToWindow() || !drawingRoot.isHardwareAccelerated()) {
            failPromotion(ticket, "live Host draw cannot commit");
            return;
        }
        try {
            drawingRoot.getViewTreeObserver().registerFrameCommitCallback(() -> main.post(() -> {
                if (root == drawingRoot && externalPromotionCurrent(ticket)) action.run();
                else failPromotion(ticket, "live Host frame scene changed");
            }));
            drawingRoot.invalidate();
        } catch (Throwable error) { failPromotion(ticket, "live Host frame registration: " + error); }
    }

    private boolean holdsLiveFlipZoom() {
        Promotion active = promotion;
        return active != null && active.nativeFlip && !active.cancelled;
    }

    /** Recovery may run after screen-off, so this deliberately omits entry-only guards. */
    private boolean livePromotionBound(Promotion ticket) {
        return promotion == ticket && !ticket.cancelled && isActive(ticket.slot)
                && sceneEpoch == ticket.sceneEpoch && ticket.slot.taskEpoch == ticket.bindingEpoch
                && ticket.slot.taskId == ticket.taskId && ticket.token.equals(ticket.slot.taskToken);
    }

    private final class LiveZoomRequest implements Runnable {
        final Promotion ticket;
        final LiveSwapZoom.Zoom expected;
        final java.util.function.Consumer<LiveSwapZoom.Ack> completed;
        boolean delivered;
        LiveZoomRequest(Promotion ticket, LiveSwapZoom.Zoom expected,
                java.util.function.Consumer<LiveSwapZoom.Ack> completed) {
            this.ticket = ticket; this.expected = expected; this.completed = completed;
        }
        void complete(LiveSwapZoom.Ack ack) {
            if (delivered) return;
            delivered = true;
            main.removeCallbacks(this);
            if (pendingLiveZoom == this) pendingLiveZoom = null;
            completed.accept(ack);
        }
        void failed(String reason) {
            complete(new LiveSwapZoom.Ack(expected.generation, 0L,
                    expected.scale, expected.x, expected.y, false, reason));
        }
        @Override public void run() { failed("WMS live zoom commit timed out"); }
    }

    private boolean registerLiveZoomReceiver() {
        if (liveZoomReceiver != null) return true;
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                LiveZoomRequest pending = pendingLiveZoom;
                if (intent == null || !LiveSwapZoomProtocol.ACK.equals(intent.getAction())) return;
                Object replay;
                try {
                    replay = intent.getParcelableExtra(LiveSwapZoomProtocol.FINISH_REPLAY,
                            android.view.SurfaceControl.Transaction.class);
                } catch (RuntimeException unreadable) {
                    if (pending != null) pending.failed("WMS finish replay parcel unreadable");
                    return;
                }
                if (pending == null || intent == null
                        || !LiveSwapZoomProtocol.ACK.equals(intent.getAction())
                        || intent.getLongExtra(LiveSwapZoomProtocol.GENERATION, -1L)
                                != pending.expected.generation) {
                    LiveSwapZoom.closeReplay(replay); return;
                }
                if (!livePromotionBound(pending.ticket)) {
                    LiveSwapZoom.closeReplay(replay);
                    pending.failed("live zoom ticket changed before WMS commit");
                    return;
                }
                pending.complete(new LiveSwapZoom.Ack(pending.expected.generation,
                        intent.getLongExtra(LiveSwapZoomProtocol.TRANSACTION, 0L),
                        Float.intBitsToFloat(intent.getIntExtra(LiveSwapZoomProtocol.SCALE, 0)),
                        Float.intBitsToFloat(intent.getIntExtra(LiveSwapZoomProtocol.X, 0)),
                        Float.intBitsToFloat(intent.getIntExtra(LiveSwapZoomProtocol.Y, 0)),
                        intent.getBooleanExtra(LiveSwapZoomProtocol.COMMITTED, false),
                        intent.getStringExtra(LiveSwapZoomProtocol.ERROR), replay));
            }
        };
        try {
            ctx.registerReceiver(receiver, new IntentFilter(LiveSwapZoomProtocol.ACK),
                    LiveSwapZoomProtocol.PERMISSION, main, Context.RECEIVER_EXPORTED);
            liveZoomReceiver = receiver;
            return true;
        } catch (Throwable error) {
            log("live zoom receiver unavailable: " + error);
            return false;
        }
    }

    /** WMS acknowledgement only; the native driver separately awaits the Host layout frame. */
    private void applyLiveZoom(Promotion ticket, LiveSwapZoom.Zoom target,
            java.util.function.Consumer<LiveSwapZoom.Ack> completed) {
        main.post(() -> {
            LiveZoomRequest request = new LiveZoomRequest(ticket, target, completed);
            if (keyguardLocked || !screenOn || !livePromotionBound(ticket) || !ticket.nativeFlip
                    || !registerLiveZoomReceiver()) {
                request.failed("live zoom ticket/receiver unavailable");
                return;
            }
            if (pendingLiveZoom != null) pendingLiveZoom.failed("live zoom superseded by recovery");
            pendingLiveZoom = request;
            zoomCommandGeneration = Math.max(zoomCommandGeneration, target.generation);
            zoomAnimUntil = SystemClock.uptimeMillis() + LiveSwapZoomProtocol.REQUEST_TIMEOUT_MS;
            ticket.liveZoomGuardUntil = zoomAnimUntil;
            long issuedAt = System.currentTimeMillis();
            // ZOOM64 renews the WM lease itself. Ordinary transports would eagerly
            // reset the leashes while they still belong to the animation parent.
            // Publish their steady tuple only after the native finish commits.
            Intent intent = new Intent(LiveSwapZoomProtocol.APPLY).setPackage("android");
            intent.putExtra(LiveSwapZoomProtocol.GENERATION, target.generation);
            intent.putExtra(LiveSwapZoomProtocol.SCALE, Float.floatToIntBits(target.scale));
            intent.putExtra(LiveSwapZoomProtocol.X, Float.floatToIntBits(target.x));
            intent.putExtra(LiveSwapZoomProtocol.Y, Float.floatToIntBits(target.y));
            intent.putExtra(LiveSwapZoomProtocol.ISSUED, issuedAt);
            intent.addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY);
            main.postDelayed(request, LiveSwapZoomProtocol.REQUEST_TIMEOUT_MS);
            try { ctx.sendBroadcast(intent, LiveSwapZoomProtocol.PERMISSION); }
            catch (Throwable error) { request.failed("live zoom dispatch failed: " + error); }
        });
    }

    /** This callback confirms only the target Host frame, never the WMS scaling transaction. */
    private void applyLiveMainLayout(Promotion ticket, LiveSwapZoom.Zoom zoom, boolean restoring,
            java.util.function.Consumer<LiveSwapZoom.FrameAck> completed) {
        main.post(() -> {
            MiStepLayout target = restoring ? ticket.previousLayout : ticket.targetLayout;
            View drawingRoot = root;
            java.util.concurrent.atomic.AtomicBoolean delivered = new java.util.concurrent.atomic.AtomicBoolean();
            java.util.function.Consumer<String> fail = error -> {
                if (delivered.compareAndSet(false, true))
                    completed.accept(new LiveSwapZoom.FrameAck(zoom.generation, false, error));
            };
            if (!livePromotionBound(ticket) || !ticket.nativeFlip || target == null
                    || !zoom.sameTuple(target.mainScale, target.mainOffsetX, target.mainOffsetY)
                    || drawingRoot == null || !drawingRoot.isAttachedToWindow()
                    || !drawingRoot.isHardwareAccelerated()) {
                fail.accept("live Host layout generation/scene unavailable");
                return;
            }
            Runnable timeout = () -> fail.accept("live Host layout frame timed out");
            try {
                drawingRoot.getViewTreeObserver().registerFrameCommitCallback(() -> main.post(() -> {
                    if (!livePromotionBound(ticket) || root != drawingRoot || layout != target) {
                        fail.accept("live Host layout changed before frame commit");
                    } else if (delivered.compareAndSet(false, true)) {
                        main.removeCallbacks(timeout);
                        completed.accept(new LiveSwapZoom.FrameAck(zoom.generation, true, null));
                    }
                }));
                main.postDelayed(timeout, LiveSwapZoomProtocol.REQUEST_TIMEOUT_MS);
                applyMainLayout(target);
            } catch (Throwable error) {
                main.removeCallbacks(timeout);
                fail.accept("live Host layout failed: " + error);
            }
        });
    }

    /** Already on Shell's completion turn, after exact roles and the finish Surface commit. */
    private void finishLiveResult(Promotion ticket, MiStepLiveSwap.Result result) {
        boolean mainReady = result.rolesConfirmed && (ticket.nativeCollect ? result.sideOwned
                : ticket.nativeHome ? result.succeeded && !result.sideOwned : result.sideOwned);
        if (mainReady && externalPromotionCurrent(ticket)) {
            try { ticket.liveMainFocusResult = requestLiveMainFocus(ticket); }
            catch (Throwable error) {
                ticket.liveMainFocusResult = PromotionFocusTransfer.Result.UNAVAILABLE;
                log("live main focus request unavailable: " + error);
            }
            ticket.liveMainFocusPrepared = true;
            log("live main focus result=" + ticket.liveMainFocusResult + " task="
                    + (ticket.nativeCollect ? ticket.collectionHome == null ? -1
                            : ticket.collectionHome.id : ticket.taskId)
                    + " uptime=" + SystemClock.uptimeMillis());
        }
        main.post(() -> {
            if (ticket.nativeCollect) finishLiveCollect(ticket, result);
            else if (ticket.nativeHome) finishLiveHome(ticket, result);
            else finishLiveSwap(ticket, result);
        });
    }

    private PromotionFocusTransfer.Result requestLiveMainFocus(Promotion ticket) throws Exception {
        final LiveTask home = ticket.nativeCollect ? ticket.collectionHome : null;
        if (ticket.nativeCollect && home == null) return PromotionFocusTransfer.Result.UNAVAILABLE;
        final int id = home == null ? ticket.taskId : home.id;
        final Object token = home == null ? ticket.token : home.token;
        final int user = ticket.liveMainUserId;
        if (user < 0) return PromotionFocusTransfer.Result.UNAVAILABLE;
        Object service = XposedHelpers.callStaticMethod(
                Class.forName("android.app.ActivityTaskManager"), "getService");
        java.util.List<?> roots = (java.util.List<?>) XposedHelpers.callMethod(service, "getAllRootTaskInfos");
        if (home != null) for (Object info : roots) {
            if (XposedHelpers.getIntField(info, "displayId") != 0
                    || !XposedHelpers.getBooleanField(info, "isFocused")) continue;
            Object focused = XposedHelpers.getObjectField(info, "token");
            // A new main app or native freeform has priority over returning Home.
            // The collected task and other exact side tasks never own main input.
            if (!token.equals(focused) && !ticket.token.equals(focused)
                    && !ticket.otherSideTokens.contains(focused))
                return PromotionFocusTransfer.Result.UNAVAILABLE;
        }
        return PromotionFocusTransfer.request(new PromotionFocusTransfer.Tasks() {
            public PromotionFocusTransfer.State read(int taskId) {
                for (Object info : roots) {
                    if (XposedHelpers.getIntField(info, "taskId") != taskId
                            || (home == null ? !ordinaryRoot(info, 1)
                                    : !isHomeRoot(info) || windowModeOf(info) != 1)) continue;
                    return new PromotionFocusTransfer.State(XposedHelpers.getObjectField(info, "token"),
                            XposedHelpers.getIntField(info, "displayId"),
                            XposedHelpers.getIntField(info, "userId"), windowModeOf(info),
                            mainTaskVisible(info),
                            XposedHelpers.getBooleanField(info, "isFocused"));
                }
                return null;
            }
            public void focus(int taskId) { XposedHelpers.callMethod(service, "setFocusedTask", taskId); }
        }, id, token, user);
    }

    private void finishLiveSwap(Promotion ticket, MiStepLiveSwap.Result result) {
        if (promotion != ticket || ticket.cancelled || ticket.nativeCompleting || !isActive(ticket.slot)) return;
        if (sceneEpoch != ticket.sceneEpoch || ticket.slot.taskEpoch != ticket.bindingEpoch
                || ticket.slot.taskId != ticket.taskId || !ticket.token.equals(ticket.slot.taskToken)) {
            log("stale native completion rejected; scene or original slot binding changed");
            return;
        }
        ticket.nativeCompleting = true;
        // This is a confirmed native finish, after the exact WMS/Host commits.
        // REQUEST_TIMEOUT_MS is a pending-request deadline, not a tap cooldown.
        if (result.rolesConfirmed && ticket.nativeFlip && pendingLiveZoom == null
                && ticket.liveZoomGuardUntil > 0L && zoomAnimUntil == ticket.liveZoomGuardUntil) {
            zoomAnimUntil = 0L;
            // v1.0.51: no steady-zoom rewrite at settle. The live
            // zoom commit already landed the target; rewriting it
            // restarted WMS magnification for one frame (collective
            // flash after the animation, user-observed).
        }
        Slot slot = ticket.slot;
        if (result.sideOwned) {
            // Facade has retired B and bound the same controller to A already.
            // Clear only the old logical slot; never adopt/relaunch A a second time.
            ownedTasks.remove(ticket.token);
            clearSlot(slot);
            bindTask(slot, ticket.previousMain.id, ticket.previousMain.token);
            if (ticket.previousMainCandidate != null) ticket.previousMainCandidate.recoveryCandidate = false;
            slot.pkg = ticket.previousMain.pkg;
            slot.occupied = true;
            slot.taskVisible = true;
            slot.windowMode = 6;
            slot.promoting = false;
            slot.launching = false;
            slot.parked = false;
            updateHint(slot);
            finishPromotionFocus(ticket, () -> {
                if (promotion != ticket || ticket.cancelled) return;
                traceSwapEvent("single-native-finish-and-focus");
                ticket.cancelled = true;
                promotion = null;
                coveredHome = null;
                restoreLiveSwapVisual(ticket);
                statusBar.finish(ticket);
                publishDesktopSideTasks();
                log("single native swap roles settled main=" + ticket.taskId + " side="
                        + slot.taskId + " animated=" + result.succeeded + " error=" + result.error);
                finishPendingSuspend();
            }, 0);
        } else {
            ticket.cancelled = true;
            promotion = null;
            boolean original = controllerOwns(slot, ticket.taskId, ticket.token)
                    && mayWriteSideSurface(slot) && result.rolesConfirmed;
            if (original) {
                if (ticket.previousMainCandidate != null)
                    ownedTasks.remove(ticket.previousMainCandidate.token, ticket.previousMainCandidate);
                OwnedTask retained = ownedTasks.get(ticket.token);
                if (retained != null) retained.recoveryCandidate = false;
            } else if (!ticket.nativeSubmitted && ticket.previousMainCandidate != null) {
                // Facade refused before a WCT, so this fullscreen A was never ours.
                ownedTasks.remove(ticket.previousMainCandidate.token, ticket.previousMainCandidate);
            }
            slot.promoting = !original;
            slot.frozen = !original;
            restoreLiveSwapVisual(ticket);
            statusBar.finish(ticket);
            publishDesktopSideTasks();
            log("single native swap unconfirmed; original side retained=" + original + " error=" + result.error);
            finishPendingSuspend();
        }
    }

    private void finishLiveHome(Promotion ticket, MiStepLiveSwap.Result result) {
        if (!livePromotionBound(ticket) || ticket.nativeCompleting) return;
        ticket.nativeCompleting = true;
        Slot slot = ticket.slot;
        if (result.succeeded && !result.sideOwned && result.rolesConfirmed) {
            // The facade already gave B to the existing fullscreen listener and committed finishT.
            ticket.handoffAttempted = ticket.handoffComplete = true;
            ownedTasks.remove(ticket.token);
            clearSlot(slot);
            finishPromotionFocus(ticket, () -> {
                if (promotion != ticket || ticket.cancelled) return;
                restoreLiveSwapVisual(ticket);
                statusBar.finish(ticket);
                completeHomePromotion(ticket);
            }, 0);
        } else {
            boolean original = result.sideOwned && result.rolesConfirmed
                    && controllerOwns(slot, ticket.taskId, ticket.token) && mayWriteSideSurface(slot);
            OwnedTask retained = ownedTasks.get(ticket.token);
            if (retained != null && original) retained.recoveryCandidate = false;
            ticket.cancelled = true;
            promotion = null;
            slot.promoting = !original;
            slot.frozen = !original;
            restoreLiveSwapVisual(ticket);
            statusBar.finish(ticket);
            publishDesktopSideTasks();
            log("live Home promotion unconfirmed; original side retained=" + original + " error=" + result.error);
            finishPendingSuspend();
        }
    }

    /** v1.0.52: bottom toolbar pill fades out/in slowly, same
     * 280ms settle curve as the end-of-animation redraw fade. */
    private void fadeToolbarPill(boolean in) {
        if (toolbarPill == null) return;
        if (toolbarPillAnimator != null) toolbarPillAnimator.cancel();
        final float from = toolbarPillFade;
        final float to = in ? 1f : 0f;
        toolbarPillAnimator = VsyncAnim.start(
                in ? "toolbar-pill-fade-in" : "toolbar-pill-fade-out",
                LiveSwapGeometry.ANIM_MS, null,
                fraction -> {
                    toolbarPillFade = from + (to - from)
                            * LiveSwapGeometry.settleFadeAlpha(fraction);
                    if (toolbarPill != null)
                        toolbarPill.setAlpha(workspaceAlpha * toolbarPillFade);
                },
                () -> {
                    toolbarPillFade = to;
                    toolbarPillAnimator = null;
                    if (toolbarPill != null)
                        toolbarPill.setAlpha(workspaceAlpha * toolbarPillFade);
                }, MiStepHost::log);
    }

    private void restoreLiveSwapVisual(Promotion ticket) {
        LiveSwapVisualLease visual = ticket.liveVisual;
        ticket.liveVisual = null;
        // v1.0.52: still snapshot placeholder armed while leases
        // still hold alpha 0, then backing/hint fade back in slowly;
        // instant restore popped as a flash.
        for (Slot slot : slots) if (slot != null && slot.still) applyStillHint(slot);
        if (visual != null) visual.fadeRestore();
        for (LiveSwapVisualLease peer : ticket.peerVisuals) peer.fadeRestore();
        fadeToolbarPill(true);
        ticket.peerVisuals.clear();
        // v1.0.51: settle without a collective redraw. Reconciling
        // every cell + root.requestLayout/invalidate here repainted
        // all cards one frame after the finish transaction (the
        // end-of-animation collective flash; no rebound exists).
        // Only the swapped slot's presentation changed; peers kept
        // their final frame from the finish transaction. Backdrop
        // closeAfterFrame invalidates for its own removal.
        if (ticket.slot != null && ticket.slot.index > SLOT_MAIN)
            updateCellSurfaceVisibility(ticket.slot);
        // v1.0.53: do NOT alpha-reset the live cell at settle. It was
        // visible through the whole slide; setAlpha(0)+fade-in made
        // it blink out and back (the end flash). Keep steady alpha;
        // only backing/hint/toolbar (hidden during slide) fade in.
        if (ticket.slot != null && ticket.slot.view != null
                && cellPresentationVisible(ticket.slot))
            ticket.slot.view.setAlpha(workspaceAlpha);
        // Still apps: confirm suppression once after settle.
        for (Slot slot : slots) if (slot != null && slot.still)
            suppressStill(slot, "live-swap-settled");
        if (ticket.liveBackdrop != null) {
            ticket.liveBackdrop.closeAfterFrame(root); ticket.liveBackdrop = null;
        }
        if (geometryRefreshAfterLive) {
            geometryRefreshAfterLive = false;
            scheduleDisplayGeometryRefresh();
        }
        if (compactPending && sideScrolling) requestCompaction();
        // The draw also restores backing/hints and removes the wallpaper lease.
        // A gesture begun while the real tasks were borrowed remains consumed to UP.
        setLiveSwapInputBlocked(false);
        resumeNotificationLaunch(ticket);
    }

    private void enqueuePromotion(Promotion ticket) {
        if (promotion != ticket || ticket.cancelled) return;
        if (!executeOnShell(() -> {
            NativeObservation observation = null;
            try {
                if (ticket.cancelled) return;
                Object wct = fullscreenExitTransaction(ticket);
                traceSwapEvent("before-fullscreen-enqueue");
                // Our independent root is not a BubbleHelper child. Use the native queue with
                // the verified non-bubble transaction, without changing the global helper.
                // Keep the side matrix until the native mode change has settled. The actual
                // parent/matrix handoff is one atomic surface transaction in checkPromotion.
                observation = observeNativeCommit(ticket.token, () -> checkPromotion(ticket, 0));
                ShellCompat.call(transitions, "lambda$moveTaskViewToFullscreen$5",
                        wct, ticket.slot.controller);
            } catch (Throwable t) {
                cancelNativeObservation(observation);
                main.post(() -> failPromotion(ticket, "enqueue: " + t));
            }
        })) {
            failPromotion(ticket, "Shell executor unavailable");
        }
    }

    private void closeSwapPreview() {
        closeSwapPreview(null);
    }

    private void closeSwapPreview(Object fallbackStatusOwner) {
        if (promotion != null) stopLiveLift(promotion);
        if (swapPreview == null) {
            statusBar.finish(fallbackStatusOwner);
            return;
        }
        Object statusOwner = swapPreviewStatusOwner;
        SwapPreview closing = swapPreview;
        swapPreview = null;
        swapPreviewStatusOwner = null;
        // removeView can defer teardown: restore only after the matching root detaches.
        closing.close(() -> {
            statusBar.finish(statusOwner);
            statusBar.finish(fallbackStatusOwner);
        });
        if (root != null) root.requestLayout();
    }

    private void stopLiveLift(Promotion ticket) {
        if (ticket == null) return;
        if (ticket.liveLift != null) {
            if (swapPreview != null) swapPreview.seal();
            int[] current = ticket.slot.rect;
            Rect restore = current == null ? null
                    : new Rect(current[0], current[1], current[2], current[3]);
            ticket.liveLift.closeAndRestore(restore);
            ticket.liveLift = null;
        }
        if (ticket.slot.view != null) {
            ticket.slot.view.setElevation(0f);
            ticket.slot.view.requestLayout();
        }
    }

    private void closeCellMovePreview() {
        if (cellMovePreview == null) return;
        cellMovePreview.close();
        cellMovePreview = null;
        if (root != null) root.requestLayout();
    }

    private static void releaseCompactSnapshot(Promotion ticket) {
        if (ticket == null) return;
        if (ticket.compactSnapshot != null && !ticket.compactSnapshot.isRecycled()) {
            ticket.compactSnapshot.recycle();
        }
        ticket.compactSnapshot = null;
        ticket.compactSnapshotRect = null;
    }

    private void finishSwapPreview() {
        finishSwapPreview(0L);
    }

    private void finishSwapPreview(long settleMs) {
        finishSwapPreview(null, settleMs);
    }

    private void finishSwapPreview(Object statusOwner, long settleMs) {
        // Two host frames settle the replacement SurfaceView before revealing it.
        SwapPreview expected = swapPreview;
        Runnable reveal = () -> {
            // A no-preview completion also owns a lease. Old callbacks may never
            // restore a newer exchange, even when both captured a null bridge.
            if (swapPreview == expected) closeSwapPreview(statusOwner);
        };
        if (root != null) root.postOnAnimation(() -> root.postOnAnimation(() -> {
            if (settleMs <= 0L) reveal.run();
            else main.postDelayed(reveal, settleMs);
        }));
        else reveal.run();
    }

    private Object fullscreenExitTransaction(Promotion ticket) throws Exception {
        Object wct = Class.forName("android.window.WindowContainerTransaction")
                .getDeclaredConstructor().newInstance();
        Object token = ticket.token;
        XposedHelpers.callMethod(wct, "setWindowingMode", token, 0);
        XposedHelpers.callMethod(wct, "setBounds", token, new Rect());
        // A still task parked in the background stays hidden: unhiding
        // here is the exit-tap sound burst. Front returns (explicit
        // resume / desktop launch) unhide as before.
        boolean keepStillHidden = ticket.background && stillRecord(ticket.slot) != null;
        XposedHelpers.callMethod(wct, "setHidden", token, keepStillHidden);
        appendTaskViewExitOverrides(wct, ticket);
        XposedHelpers.callMethod(wct, "reorder", token, !ticket.background);
        // Side roots must remain above the opaque main task in WM's visibility traversal.
        // Their surfaces stay inside their TaskViews and do not cover the main area.
        for (Object sideToken : ticket.otherSideTokens) {
            XposedHelpers.callMethod(wct, "setForceTranslucent", sideToken, true);
            XposedHelpers.callMethod(wct, "setAlwaysOnTop", sideToken, true);
            XposedHelpers.callMethod(wct, "setFocusable", sideToken, true);
            XposedHelpers.callMethod(wct, "reorder", sideToken, true);
        }
        return wct;
    }

    private void appendTaskViewExitOverrides(Object wct, Promotion ticket) throws Exception {
        Object token = ticket.token;
        ShellCompat.transaction(XposedHelpers.getObjectField(ticket.slot.controller, "mTaskOrganizer"),
                wct, "setInterceptBackPressedOnTaskRoot", token, false);
        ShellCompat.transaction(XposedHelpers.getObjectField(ticket.slot.controller, "mTaskOrganizer"),
                wct, "setTaskForceExcludedFromRecents", token, false);
        ShellCompat.transaction(XposedHelpers.getObjectField(ticket.slot.controller, "mTaskOrganizer"),
                wct, "setDisablePip", token, false);
        ShellCompat.transaction(XposedHelpers.getObjectField(ticket.slot.controller, "mTaskOrganizer"),
                wct, "setDisableLaunchAdjacent", token, false);
        XposedHelpers.callMethod(wct, "setAlwaysOnTop", token, false);
        XposedHelpers.callMethod(wct, "setFocusable", token, true);
        if (ticket.slot.index == SLOT_TOP) {
            XposedHelpers.callMethod(wct, "setAppBounds", token, (Object) null);
            XposedHelpers.callMethod(wct, "setScreenSizeDp", token, 0, 0);
            XposedHelpers.callMethod(wct, "setSmallestScreenWidthDp", token, 0);
            XposedHelpers.callMethod(wct, "setDensityDpi", token, 0);
        }
        // Keep the actual desktop/app below visible while the returning live surface is small.
        // Surface scaling alone does not prevent WM from occluding that underlying task.
        XposedHelpers.callMethod(wct, "setForceTranslucent", token,
                ticket.liveMainReveal || ticket.restoreMainOpacityAfterHandoff);
        ShellCompat.transaction(XposedHelpers.getObjectField(ticket.slot.controller, "mTaskOrganizer"),
                wct, "setTaskTrimmableFromRecents", token, true);
        Object owner = XposedHelpers.getObjectField(ticket.slot.controller, "mCaptionInsetsOwner");
        if (owner != null) {
            XposedHelpers.callMethod(wct, "removeInsetsSource", token, owner, 0,
                    android.view.WindowInsets.Type.captionBar());
        }
    }

    private void resetTaskMatrix(Object leash) throws Exception {
        if (leash == null) return;
        if (!Boolean.TRUE.equals(XposedHelpers.callMethod(leash, "isValid"))) return;
        Object tx = Class.forName("android.view.SurfaceControl$Transaction")
                .getDeclaredConstructor().newInstance();
        try {
            XposedHelpers.callMethod(tx, "setMatrix", leash, 1f, 0f, 0f, 1f);
            XposedHelpers.callMethod(tx, "setPosition", leash, 0f, 0f);
            XposedHelpers.callMethod(tx, "setWindowCrop", leash, new Rect(0, 0, screenW, screenH));
            XposedHelpers.callMethod(tx, "apply");
        } finally {
            closeSurfaceObject(tx, "close");
        }
    }

    private void restoreTopMainOpacity(Promotion ticket) {
        restoreMainOpacity(ticket, "upper-live-main-opacity-restore", false);
    }

    private void restoreMainOpacity(Promotion ticket, String operation, boolean retainedReturn) {
        if(!executeOnShell(()->{
            try {
                if (retainedReturn && (!ticket.restoreMainOpacityAfterHandoff || !ticket.handoffComplete)) return;
                Object info=rootInfo(new LiveTask(ticket.taskId,ticket.token,ticket.slot.pkg));
                if (!ordinaryRoot(info, 1)
                        || (retainedReturn && isSideToken(ticket.token) && !returnTicketCurrent(ticket))) return;
                Object wct=Class.forName("android.window.WindowContainerTransaction")
                        .getDeclaredConstructor().newInstance();
                XposedHelpers.callMethod(wct,"setForceTranslucent",ticket.token,false);
                if (applyWct(operation, wct)) ticket.restoreMainOpacityAfterHandoff = false;
                else log(operation + " not committed task=" + ticket.taskId);
            } catch(Throwable error) {log(operation + ": " + error);}
        }))log(operation + " unavailable: no Shell queue");
    }

    /** Retire only our binding, then return its canonical task surface to the existing DA. */
    private void handoffPromotedTask(Promotion ticket) throws Throwable {
        if (ticket.handoffAttempted || ticket.cancelled) return;
        Object controller = ticket.slot.controller;
        Object organizer = XposedHelpers.getObjectField(controller, "mTaskOrganizer");
        Object lock = XposedHelpers.getObjectField(organizer, "mLock");
        synchronized (lock) {
            Object appeared = ((android.util.SparseArray<?>) XposedHelpers.getObjectField(
                    organizer, "mTasks")).get(ticket.taskId);
            if (appeared == null) return;
            Object info = XposedHelpers.callMethod(appeared, "getTaskInfo");
            Object token = XposedHelpers.getObjectField(info, "token");
            Object current = XposedHelpers.getObjectField(controller, "mTaskToken");
            if (!ticket.token.equals(token)
                    || XposedHelpers.getIntField(info, "taskId") != ticket.taskId
                    || XposedHelpers.getIntField(info, "displayId") != 0
                    || !supportsTaskUser(XposedHelpers.getIntField(info, "userId"))
                    || !Integer.valueOf(1).equals(XposedHelpers.callMethod(info, "getWindowingMode"))
                    || (!ticket.background && !XposedHelpers.getBooleanField(info, "isVisible"))
                    || Boolean.TRUE.equals(XposedHelpers.callMethod(info, "hasParentTask"))) return;
            Object assigned = XposedHelpers.callMethod(organizer, "getTaskListener", info, false);
            Object fallback = ((android.util.SparseArray<?>) XposedHelpers.getObjectField(
                    organizer, "mTaskListeners")).get(-2); // target fullscreen listener type
            TaskHandoffPolicy.Owner owner = TaskHandoffPolicy.owner(
                    ticket.token, current, assigned, controller, fallback);
            if (ticket.candidateRecovery && assigned == fallback && fallback != null
                    && fallback != controller && !ticket.token.equals(current))
                owner = TaskHandoffPolicy.Owner.NATIVE_FULLSCREEN;
            if (owner == TaskHandoffPolicy.Owner.UNAVAILABLE) {
                throw new IllegalStateException("native fullscreen route is unavailable");
            }
            Object area = ShellCompat.rootArea(organizer);
            Object areaInfo = ShellCompat.call(area, "getDisplayAreaInfo", 0);
            Object parent = ShellCompat.call(area, "getDisplayAreaLeash", 0);
            Object canonical = XposedHelpers.callMethod(appeared, "getLeash");
            Object copy = getSurfaceField(controller, "mTaskLeash");
            if (areaInfo == null || XposedHelpers.getIntField(areaInfo, "featureId") != 1
                    || XposedHelpers.getIntField(areaInfo, "displayId") != 0
                    || parent == null || canonical == null
                    || (owner == TaskHandoffPolicy.Owner.OUR_CONTROLLER
                            && (copy == null || canonical == copy))
                    || !Boolean.TRUE.equals(XposedHelpers.callMethod(parent, "isValid"))
                    || !Boolean.TRUE.equals(XposedHelpers.callMethod(canonical, "isValid"))) {
                throw new IllegalStateException("native parent/canonical surface is unavailable");
            }
            Object tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            boolean unregistered = false;
            try {
                MiStepTopTaskTransition reveal=ticket.revealTransition;
                TopTaskReturnPolicy.RevealFrame staged=ticket.liveMainReveal && reveal!=null
                        ? reveal.initialRevealFrame() : null;
                if(staged==null)ticket.liveMainReveal=false;
                TopTaskReturnPolicy.RevealFrame initial=staged!=null
                        ? staged : TopTaskReturnPolicy.RevealFrame.FULL;
                // Prepare every surface operation before changing listener ownership.
                XposedHelpers.callMethod(area, "reparentToDisplayArea", 0, canonical, tx);
                XposedHelpers.callMethod(tx, "setMatrix", canonical,
                        initial.scaleX, 0f, 0f, initial.scaleY);
                XposedHelpers.callMethod(tx, "setPosition", canonical, initial.x, initial.y);
                XposedHelpers.callMethod(tx, "setWindowCrop", canonical,
                        new Rect(0, 0, screenW, screenH));
                XposedHelpers.callMethod(tx, "setAlpha", canonical, 1f);
                // v1.0.62: side cell corner/shadow must not ride the
                // canonical leash into fullscreen.
                try { XposedHelpers.callMethod(tx, "setCornerRadius", canonical, 0f); }
                catch (Throwable ignored) {}
                try { XposedHelpers.callMethod(tx, "setShadowRadius", canonical, 0f); }
                catch (Throwable ignored) {}
                XposedHelpers.callMethod(tx, ticket.background ? "hide" : "show", canonical);
                ticket.handoffAttempted = true;
                if (owner == TaskHandoffPolicy.Owner.OUR_CONTROLLER) {
                    ShellCompat.call(transitions, "unregisterTaskView", controller);
                    unregistered = true;
                    ShellCompat.call(organizer, "removeListener", controller);
                    if (XposedHelpers.callMethod(organizer, "getTaskListener", info, false) != fallback) {
                        throw new IllegalStateException("native fullscreen listener did not take ownership");
                    }
                }
                // Copied handles still name the same native layer. OS2's vanished
                // callback detaches it, so finish old-owner cleanup before the
                // final canonical reparent transaction can become visible.
                if (owner == TaskHandoffPolicy.Owner.OUR_CONTROLLER) {
                    XposedHelpers.callMethod(controller, "onTaskVanished", info);
                    ShellCompat.call(transitions, "registerTaskView", controller);
                }
                boolean waitForCommit = ticket.restoreMainOpacityAfterHandoff;
                if (waitForCommit) {
                    try {
                        XposedHelpers.callMethod(tx, "addTransactionCommittedListener", (Executor) main::post,
                                (Runnable) () -> restoreRetainedMainOpacityAfterHandoff(ticket));
                    } catch (Throwable unavailable) {
                        waitForCommit = false;
                    }
                }
                XposedHelpers.callMethod(tx, "apply");
                if(staged!=null)reveal.setLiveSurface(canonical);
                unregistered = false;
                ticket.handoffComplete = true;
                if (ticket.restoreMainOpacityAfterHandoff && !waitForCommit)
                    main.post(() -> restoreRetainedMainOpacityAfterHandoff(ticket));
                traceSwapEvent("after-native-handoff");
                log("promote native handoff task=" + ticket.taskId + " owner="
                        + fallback.getClass().getName() + " parent=default-task-display-area");
            } catch (Throwable handoffError) {
                // v1.0.62 final fallback: once ownership may have
                // moved (handoffAttempted), never leave the canonical
                // leash alpha0/hidden/scaled/cropped. Front tasks show;
                // background tasks stay hidden (still sound lease).
                if (ticket.handoffAttempted && !ticket.handoffComplete) {
                    Object rescue = null;
                    try {
                        rescue = Class.forName("android.view.SurfaceControl$Transaction")
                                .getDeclaredConstructor().newInstance();
                        XposedHelpers.callMethod(rescue, "setMatrix", canonical,
                                1f, 0f, 0f, 1f);
                        XposedHelpers.callMethod(rescue, "setPosition", canonical, 0f, 0f);
                        XposedHelpers.callMethod(rescue, "setWindowCrop", canonical,
                                new Rect(0, 0, screenW, screenH));
                        XposedHelpers.callMethod(rescue, "setAlpha", canonical, 1f);
                        try { XposedHelpers.callMethod(rescue, "setCornerRadius", canonical, 0f); }
                        catch (Throwable ignored) {}
                        try { XposedHelpers.callMethod(rescue, "setShadowRadius", canonical, 0f); }
                        catch (Throwable ignored) {}
                        XposedHelpers.callMethod(rescue,
                                ticket.background ? "hide" : "show", canonical);
                        XposedHelpers.callMethod(rescue, "apply");
                        log("promote handoff fallback applied task=" + ticket.taskId
                                + " background=" + ticket.background
                                + " after: " + handoffError);
                    } catch (Throwable rescueError) {
                        log("promote handoff fallback failed task=" + ticket.taskId
                                + ": " + rescueError + " after: " + handoffError);
                    } finally { closeSurfaceObject(rescue, "close"); }
                }
                throw handoffError;
            } finally {
                closeSurfaceObject(tx, "close");
                // A completed native detach may leave an empty view if re-registration failed.
                // Keep it frozen for exit rather than restoring a task now owned by fullscreen.
                if (unregistered) log("promote handoff interrupted; keep target frozen until exit");
            }
        }
    }

    /** At most three observations; notification or transaction submission alone is insufficient. */
    private void checkPromotion(Promotion ticket, int attempt) {
        if (promotion != ticket || ticket.cancelled || !isActive(ticket.slot)) return;
        if (!executeOnShell(() -> {
            boolean success = false;
            String detail;
            try {
                Object current = XposedHelpers.getObjectField(ticket.slot.controller, "mTaskToken");
                Object service = XposedHelpers.callStaticMethod(
                        Class.forName("android.app.ActivityTaskManager"), "getService");
                java.util.List<?> roots = (java.util.List<?>) XposedHelpers.callMethod(
                        service, "getAllRootTaskInfos");
                detail = "detached=" + (current == null);
                int visibleSides = 0;
                for (Object info : roots) {
                    Object rootToken = XposedHelpers.getObjectField(info, "token");
                    if (ticket.otherSideTokens.contains(rootToken)
                            && XposedHelpers.getBooleanField(info, "isVisible")) visibleSides++;
                }
                detail += " otherSidesVisible=" + visibleSides + "/" + ticket.otherSideTokens.size();
                for (Object info : roots) {
                    if (XposedHelpers.getIntField(info, "taskId") != ticket.taskId) continue;
                    Object config = XposedHelpers.getObjectField(info, "configuration");
                    Object winConfig = XposedHelpers.getObjectField(config, "windowConfiguration");
                    int mode = (Integer) XposedHelpers.callMethod(winConfig, "getWindowingMode");
                    boolean visible = XposedHelpers.getBooleanField(info, "isVisible");
                    boolean ready = ticket.token.equals(XposedHelpers.getObjectField(info, "token"))
                            && mode == 1 && visible
                            && visibleSides == ticket.otherSideTokens.size();
                    if (ready && current != null && !ticket.handoffAttempted) {
                        handoffPromotedTask(ticket);
                        current = XposedHelpers.getObjectField(ticket.slot.controller, "mTaskToken");
                    }
                    success = current == null && mode == 1 && visible
                            && ready && (!ticket.handoffAttempted || ticket.handoffComplete);
                    detail += " mode=" + mode + " visible=" + visible
                            + " detachedNow=" + (current == null)
                            + " nativeHandoff=" + ticket.handoffComplete;
                    break;
                }
            } catch (Throwable t) {
                detail = "observe: " + t;
            }
            final boolean done = success;
            final String result = detail;
            main.post(() -> {
                if (promotion != ticket || ticket.cancelled || !isActive(ticket.slot)) return;
                log("promote observation task=" + ticket.taskId + " attempt=" + attempt + " " + result);
                if (done) {
                    traceSwapEvent("promotion-mode1-confirmed");
                    stopLiveLift(ticket);
                    ownedTasks.remove(ticket.token);
                    clearSlot(ticket.slot);
                    if (ticket.previousMain != null) {
                        releaseCompactSnapshot(ticket);
                        adoptExisting(ticket.slot, ticket.previousMain, () -> finishPromotionFocus(ticket, () -> {
                            traceSwapEvent("backfill-mode6-and-focus-confirmed");
                            ticket.cancelled = true;
                            promotion = null;
                            resumeNotificationLaunch(ticket);
                            // Keep the final captured frame opaque across the task-surface
                            // handoff; closing immediately exposed one black host frame.
                            coveredHome = null;
                            finishSwapPreview(ticket, 120L);
                            log("swap confirmed main=" + ticket.taskId + " side="
                                    + ticket.previousMain.id + " sameSlot=" + ticket.slot.index);
                            // 提升后的新主任务之前在副格里被设过 crop，必须清掉；否则主区顶部会残一条应用画面。
                            resetMainTaskLeash(ticket.taskId);
                            scheduleMainCropClear(400L);
                            finishPendingSuspend();
                        }, 0), error -> finishPromotionFocus(ticket, () -> {
                            ticket.cancelled = true;
                            promotion = null;
                            resumeNotificationLaunch(ticket);
                            closeSwapPreview(ticket);
                            log("swap backfill failed; both system tasks retained, no relaunch: " + error);
                            finishPendingSuspend();
                        }, 0));
                    } else {
                        finishPromotionFocus(ticket, () -> completeHomePromotion(ticket), 0);
                    }
                } else if (attempt < 2) {
                    main.postDelayed(() -> checkPromotion(ticket, attempt + 1), 700L);
                } else {
                    failPromotion(ticket, result);
                }
            });
        })) failPromotion(ticket, "Shell executor unavailable during observation");
    }

    /** The promoted binding is already retired; move the remaining owners into its gap. */
    private void completeHomePromotion(Promotion ticket) {
        if (promotion != ticket || ticket.cancelled) return;
        traceSwapEvent("Home-cover-and-focus-confirmed");
        ticket.cancelled = true;
        promotion = null;
        // The emptied cell's hide was gated during the handoff; reconcile
        // now that promotion is cleared or its square SurfaceView hole
        // stays behind the rounded empty hint (black wedges, v1.0.22).
        for (Slot cell : slots) if (cell.index > SLOT_MAIN) updateHint(cell);
        resumeNotificationLaunch(ticket);
        coveredHome = new HomeTaskReturn(ticket.taskId, ticket.token,
                ticket.homeBeforeCover.id, ticket.homeBeforeCover.token);
        releaseCompactSnapshot(ticket);
        finishSwapPreview(ticket, 0L);
        // Home and main geometry remain anchored. Only side owner positions change;
        // their controllers, task tokens and window/input state travel together.
        compactCells();
        if (root != null) root.requestLayout();
        log("home promotion confirmed task=" + ticket.taskId + "; side gap retained");
        finishPendingSuspend();
    }

    /** Backfill can take focus again; make the focus request after that last WCT. */
    private void finishPromotionFocus(Promotion ticket, Runnable complete, int attempt) {
        if (promotion != ticket || ticket.cancelled) return;
        if (ticket.liveMainFocusPrepared) {
            // The live Shell callback already requested the exact main task.
            // Restore Host now; final-frame ownership still protects the handoff.
            complete.run();
            return;
        }
        final long epoch = sceneEpoch;
        final LiveTask home = ticket.nativeCollect ? ticket.collectionHome : null;
        if (ticket.nativeCollect && home == null) { complete.run(); return; }
        final int focusId = home == null ? ticket.taskId : home.id;
        final Object focusToken = home == null ? ticket.token : home.token;
        final int focusUser = ticket.liveMainUserId >= 0 ? ticket.liveMainUserId : currentUserId();
        if (scene != ACTIVE || suspendRequested || !screenOn) {
            complete.run();
            return;
        }
        if (!executeOnShell(() -> {
            PromotionFocusTransfer.Result result = PromotionFocusTransfer.Result.UNAVAILABLE;
            try {
                if (promotion == ticket && !ticket.cancelled && sceneEpoch == epoch
                        && scene == ACTIVE && !suspendRequested && screenOn) {
                    Object service = XposedHelpers.callStaticMethod(
                            Class.forName("android.app.ActivityTaskManager"), "getService");
                    PromotionFocusTransfer.Tasks tasks = new PromotionFocusTransfer.Tasks() {
                        public PromotionFocusTransfer.State read(int id) {
                            java.util.List<?> roots = (java.util.List<?>) XposedHelpers.callMethod(
                                    service, "getAllRootTaskInfos");
                            for (Object info : roots) {
                                if (XposedHelpers.getIntField(info, "taskId") != id
                                        || (home == null ? !ordinaryRoot(info, 1)
                                                : !isHomeRoot(info) || windowModeOf(info) != 1)) continue;
                                return new PromotionFocusTransfer.State(
                                        XposedHelpers.getObjectField(info, "token"),
                                        XposedHelpers.getIntField(info, "displayId"),
                                        XposedHelpers.getIntField(info, "userId"), windowModeOf(info),
                                        mainTaskVisible(info),
                                        XposedHelpers.getBooleanField(info, "isFocused"));
                            }
                            return null;
                        }
                        public void focus(int id) {
                            XposedHelpers.callMethod(service, "setFocusedTask", id);
                        }
                    };
                    PromotionFocusTransfer.State initial = tasks.read(focusId);
                    if (initial != null) {
                        // Collection already revealed Home in its WCT. Never refocus it here:
                        // a new main app or native freeform may have taken focus during finish.
                        result = attempt == 0 && home == null
                                ? PromotionFocusTransfer.transfer(tasks, focusId,
                                        focusToken, focusUser)
                                : PromotionFocusTransfer.observe(tasks, focusId,
                                        focusToken, focusUser);
                    }
                }
            } catch (Throwable error) {
                log("promotion focus request failed task=" + focusId + ": " + error);
            }
            final PromotionFocusTransfer.Result observed = result;
            main.post(() -> {
                if (promotion != ticket || ticket.cancelled) return;
                log("promotion focus task=" + focusId + " attempt=" + attempt
                        + " result=" + observed + " afterBackfill=true");
                if (observed == PromotionFocusTransfer.Result.PENDING && attempt == 0
                        && sceneEpoch == epoch && scene == ACTIVE && !suspendRequested && screenOn) {
                    main.postDelayed(() -> finishPromotionFocus(ticket, complete, 1), 120L);
                } else complete.run();
            });
        })) {
            log("promotion focus unavailable: no Shell queue task=" + focusId);
            complete.run();
        }
    }

    private void failPromotion(Promotion ticket, String reason) {
        traceSwapEvent("promotion-failure");
        if (promotion != ticket || ticket.cancelled) return;
        if (ticket.nativeSwap) {
            requestLiveSwapCancellation(ticket, reason);
            return;
        }
        ticket.cancelled = true;
        promotion = null;
        releaseCompactSnapshot(ticket);
        if (ticket.liveBackdrop != null) { ticket.liveBackdrop.close(); ticket.liveBackdrop = null; }
        stopLiveLift(ticket);
        // 桥没有把主任务交给系统就失败时，必须把 view 级动画的变换还原，避免主窗留在格子里。
        if (ticket.mainLeash != null && !ticket.handoffAttempted) {
            try {
                if (Boolean.TRUE.equals(XposedHelpers.callMethod(ticket.mainLeash, "isValid"))) {
                    applyLeashTransform(ticket.mainLeash, 0f, 0f, 1f, 1f);
                    log("live main shrink restored after failure task=" + ticket.taskId);
                }
            } catch (Throwable error) {
                log("live main shrink restore failed: " + error);
            }
        }
        ticket.mainLeash = null;
        if (!ticket.handoffAttempted && ticket.targetMainOnRight != ticket.previousMainOnRight
                && mainOnRight != ticket.previousMainOnRight) {
            setMainSide(ticket.previousMainOnRight);
        }
        closeSwapPreview(ticket);
        Slot slot = ticket.slot;
        resumeNotificationLaunch(ticket);
        log("promote unconfirmed task=" + ticket.taskId + "; retain all slots: " + reason);
        if (ticket.externalLaunch) {
            // The native Launcher launch must never be undone by a mode6 rollback.
            // Retain the exact binding for the ordinary exit recovery path.
            slot.frozen = true;
            slot.promoting = true;
            log("external fullscreen handoff unconfirmed; retain binding for exit, no mode6 rollback");
            main.post(this::finishPendingSuspend);
            return;
        }
        if (ticket.handoffAttempted) {
            slot.frozen = true;
            log("promote native handoff was attempted; freeze until exit, without reclaiming task");
            main.post(this::finishPendingSuspend);
            return;
        }
        // Only restore a task still owned by this controller. Never remove/relaunch other cells.
        try {
            Object current = XposedHelpers.getObjectField(slot.controller, "mTaskToken");
            if (ticket.token.equals(current) && isActive(slot)) {
                Object rollback = Class.forName("android.window.WindowContainerTransaction")
                        .getDeclaredConstructor().newInstance();
                XposedHelpers.callMethod(rollback, "setWindowingMode", ticket.token, 6);
                XposedHelpers.callMethod(rollback, "setBounds", ticket.token, logicalBounds(slot));
                applyTopConfiguration(rollback, ticket.token, slot);
                XposedHelpers.callMethod(rollback, "setForceTranslucent", ticket.token, true);
                XposedHelpers.callMethod(rollback, "setAlwaysOnTop", ticket.token, true);
                XposedHelpers.callMethod(rollback, "setFocusable", ticket.token, true);
                applyWct("swap-rollback-same-task", rollback);
                slot.promoting = false;
                slot.scaleSurface = null;
                slot.scaleTaskId = Integer.MIN_VALUE;
                slot.scaleApplied = -1f;
                applyFullscreenBounds(slot);
                applySlotScale(slot);
            } else {
                log("promote task already detached; freeze cell until exit, without relaunching task");
            }
        } catch (Throwable t) {
            log("promote restore side failed: " + t);
        }
        main.post(this::finishPendingSuspend);
    }

    private void clearSlot(Slot slot) {
        if (slot.taskToken != null) {
            StillRecord record = stillByToken.get(slot.taskToken);
            if (record != null && record.transferring)
                main.postDelayed(this::sweepStillOrphans, 3000L);
            if (record != null && !record.transferring) {
                requestStillUnmute(record);
                stillByToken.remove(slot.taskToken);
                if (record.snapshot != null && !record.snapshot.isRecycled())
                    record.snapshot.recycle();
            }
        }
        slot.still = false;
        if (closeBadgeSlot == slot) hideCloseBadge(false);
        if (closeBadgePressSlot == slot) cancelCloseBadgePress();
        if(slot.index==SLOT_TOP && topTaskState.owner()!=null) {
            topTaskState.release(topTaskState.owner(),false); topOriginalSlot=null;
        }

        slot.taskEpoch++;
        slot.removalCheckTask = -1;
        slot.retiredTaskId = slot.taskId;
        slot.occupied = false;
        slot.parked = false;
        slot.frozen = false;
        slot.promoting = false;
        slot.taskVisible = false;
        slot.taskId = -1;
        slot.taskToken = null;
        slot.windowMode = -1;
        slot.nativeReleasePending = false;
        slot.pendingSidePromotion = null;
        slot.launching = false;
        slot.cellRevealGated = false;
        slot.injecting = false;
        slot.modeGuardUntil = 0L;
        if (slot.windowState != null) {
            slot.windowState.clear();
            synchronized (taskWindowStatesLock) {
                taskWindowStates.remove(slot.windowState.taskId);
            }
            slot.windowState = null;
        }
        slot.taskUid = 0;
        slot.pkg = null;
        slot.modeAdmissionPending = false;
        slot.modeRepairAttempts = 0;
        slot.scaleSurface = null;
        slot.scaleOnLeash = false;
        slot.scaleTaskId = Integer.MIN_VALUE;
        slot.scaleApplied = -1f;
        slot.scaleAttempts = 0;
        slot.reassertPending = false;
        slot.visibilityRepair.reset();
        recycleBuffered(slot);
        updateHint(slot);
        updateTouchRegion(slot);
        publishDesktopSideTasks();
        requestCompaction();
    }

    private boolean isActive(Slot slot) {
        Slot[] current = slots;
        return root != null && sInstance == this && slot.index > 0
                && slot.index < current.length && current[slot.index] == slot
                && (slot.index == SLOT_TOP || slot.index < CELL_SLOT_COUNT || slot.sideRow >= 0);
    }

    private boolean canRender(Slot slot) {
        return isActive(slot) && (slot.sideRow < 0 || slot.sidePrepared)
                && !slot.parked && screenOn && !keyguardLocked
                && (scene == ACTIVE || scene == RESUMING)
                && root.getVisibility() == View.VISIBLE;
    }

    private void postForSlot(Slot slot, Consumer<Slot> callback) {
        main.post(() -> { if (isActive(slot)) callback.accept(slot); });
    }

    /** Reject late callbacks from a task the native controller has already relinquished. */
    private boolean controllerOwns(Slot slot, int taskId, Object token) {
        try {
            Object info = XposedHelpers.getObjectField(slot.controller, "mTaskInfo");
            Object current = XposedHelpers.getObjectField(slot.controller, "mTaskToken");
            if (info != null) {
                ComponentName base = (ComponentName) XposedHelpers.getObjectField(info, "baseActivity");
                if (base != null && "com.miui.home".equals(base.getPackageName())) return false;
            }
            return info != null && current != null
                    && XposedHelpers.getIntField(info, "taskId") == taskId
                    && (token == null || token.equals(current));
        } catch (Throwable t) {
            return false;
        }
    }

    private void requestLiveSwapCancellation(Promotion ticket, String reason) {
        if (promotion != ticket || ticket.cancelled || ticket.cancelRequested || ticket.nativeCompleting) return;
        // WCT may already be applied while Shell still waits for onTransitionReady.
        // Keep this binding/ticket until the facade's unique recovery completion.
        ticket.cancelRequested = true;
        log("native swap cancellation requested; retain owner until recovery: " + reason);
        if (!executeOnShell(() -> {
            if (promotion != ticket || ticket.cancelled || ticket.nativeCompleting) return;
            if (ticket.nativeSubmitted) MiStepLiveSwap.cancel(ticket.slot.controller);
            else main.post(() -> {
                MiStepLiveSwap.Result result = new MiStepLiveSwap.Result(false, ticket.nativeHome,
                        new IllegalStateException("native swap cancelled before submission: " + reason));
                if (ticket.nativeCollect) finishLiveCollect(ticket, result);
                else if (ticket.nativeHome) finishLiveHome(ticket, result);
                else finishLiveSwap(ticket, result);
            });
        })) {
            // cancel() serializes itself on the original Shell executor.
            if (ticket.nativeSubmitted) MiStepLiveSwap.cancel(ticket.slot.controller);
            else {
                MiStepLiveSwap.Result result = new MiStepLiveSwap.Result(false, ticket.nativeHome,
                        new IllegalStateException("native cancellation Shell queue unavailable"));
                if (ticket.nativeCollect) finishLiveCollect(ticket, result);
                else if (ticket.nativeHome) finishLiveHome(ticket, result);
                else finishLiveSwap(ticket, result);
            }
        }
    }

    private void bindTask(Slot slot, int taskId, Object token) {
        if (slot.taskId != taskId || !java.util.Objects.equals(slot.taskToken, token)) {
            slot.pendingSidePromotion = null;
            slot.taskEpoch++;
            slot.removalCheckTask = -1;
            slot.visibilityRepair.reset();
            slot.scaleSurface = null;
            slot.scaleOnLeash = false;
            slot.scaleTaskId = Integer.MIN_VALUE;
            slot.scaleApplied = -1f;
            slot.scaleAttempts = 0;
            slot.taskUid = 0;
            slot.reassertPending = false;
            slot.windowMode = -1;
            slot.modeRepairAttempts = 0;
            recycleBuffered(slot);
        }
        slot.taskId = taskId;
        slot.taskToken = token;
        synchronized (taskWindowStatesLock) {
            slot.windowState = taskWindowStates.get(taskId);
            if (slot.windowState == null) {
                slot.windowState = new TaskWindowState(taskId);
                taskWindowStates.put(taskId, slot.windowState);
            }
        }
        slot.windowState.slotIndex = slot.index;
        OwnedTask retained = ownedTasks.computeIfAbsent(token, ignored -> new OwnedTask(taskId, token));
        retained.recoveryController = slot.controller;
        syncStillFlag(slot);
        if (slot.still) scheduleStillReapply(slot, 0);
    }

    private static int windowModeOf(Object info) {
        try {
            Object config = XposedHelpers.getObjectField(info, "configuration");
            Object winConfig = XposedHelpers.getObjectField(config, "windowConfiguration");
            return (Integer) XposedHelpers.callMethod(winConfig, "getWindowingMode");
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static int configurationOrientationOf(Object info) {
        try {
            Object config = XposedHelpers.getObjectField(info, "configuration");
            return XposedHelpers.getIntField(config, "orientation");
        } catch (Throwable ignored) {
            return TaskWindowState.UNKNOWN_ORIENTATION;
        }
    }

    private static int requestedOrientationOf(Object info) {
        try {
            return XposedHelpers.getIntField(info, "requestedOrientation");
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private void updateTaskWindowState(int slotIndex, Object info, int taskId, boolean active) {
        if (info == null || taskId < 0) return;
        try {
            int mode = windowModeOf(info);
            int configurationOrientation = configurationOrientationOf(info);
            int requestedOrientation = requestedOrientationOf(info);
            TaskWindowState state;
            synchronized (taskWindowStatesLock) {
                state = taskWindowStates.get(taskId);
                if (state == null) {
                    state = new TaskWindowState(taskId);
                    taskWindowStates.put(taskId, state);
                }
            }
            state.update(slotIndex, configurationOrientation, requestedOrientation,
                    TaskWindowState.UNKNOWN_ROTATION, mode, mode == 1, active);
            if (slotIndex > SLOT_MAIN && slotIndex < SLOT_COUNT) {
                slots[slotIndex].windowState = state;
            }
        } catch (Throwable error) {
            log("task window state update failed task=" + taskId + ": " + error);
        }
    }

    private void syncSlotWindowState(Slot slot) {
        if (slot != null && slot.windowState != null) {
            slot.windowState.slotIndex = slot.index;
        }
    }

    /**
     * TaskInfo 的多窗口能力标记：不支持的（例如相机）不是拒绝，而是走 mirror 承载。
     * 普通应用仍按原路线进 TaskView。
     */
    /** 规则：除桌面外都可进副格；系统标志不预拒绝，交给 native adoption 结果。 */
    private boolean launchActivitySupportsSide(Intent launch) {
        return true;
    }

    private void keepUnsupportedInMain(Slot slot, String pkg, String reason) {
        if (slot != null) {
            slot.launching = false;
            updateHint(slot);
            updateTouchRegion(slot);
        }
        log("side launch rejected slot=" + (slot == null ? -1 : slot.index)
                + " pkg=" + pkg + ": " + reason + "; task remains in main");
        android.widget.Toast.makeText(ctx, "该应用不支持副格，已在主区打开",
                android.widget.Toast.LENGTH_SHORT).show();
    }

    /**
     * TaskViewTaskController keeps mTaskNotFound after an idle task vanished without a token.
     * Reusing that controller otherwise makes the framework remove the next task immediately.
     */
    private void resetIdleTaskView(Slot slot) {
        if (slot == null || slot.controller == null) return;
        try {
            MiStepIdleTaskView.reset(slot.controller, text -> log(text + " slot=" + slot.index));
        } catch (Throwable error) {
            log("reset idle TaskView slot=" + (slot == null ? -1 : slot.index) + " failed: " + error);
        }
    }

    private void promoteExternalLaunch(Slot slot) {
        if (slot != null && retainedOnExit && scene == SUSPENDED) {
            releaseRetainedTaskToMain(slot, true);
            return;
        }
        if (slot == null || slot.index <= SLOT_MAIN || !isActive(slot)) return;
        log("external launcher launch detected slot=" + slot.index
                + " task=" + slot.taskId + " mode=" + slot.windowMode + "; promote");
        queueSidePromotion(slot, false);
    }

    private void releaseRetainedTaskToMain(Slot slot) {
        releaseRetainedTaskToMain(slot, false);
    }

    private void releaseRetainedTaskToMain(Slot slot, boolean nativeAlreadyFullscreen) {
        // v1.0.62: queue instead of dropping when a transfer is busy
        // or the exit fade is still running. Serial drain below runs
        // one release at a time; identity is rechecked at start.
        if (!retainedOnExit || (scene != SUSPENDED && scene != SUSPENDING)
                || slot == null || !slot.occupied || slot.parked
                || slot.taskId < 0 || slot.taskToken == null) return;
        MiStepExitSweep.ReleaseQueue.Entry<Slot> entry;
        if (retainedReleaseInFlight != null
                && slot.taskToken.equals(retainedReleaseInFlight.token)) {
            entry = retainedReleaseInFlight;
            entry.nativeFullscreen |= nativeAlreadyFullscreen;
        } else {
            entry = pendingRetainedReleases.offer(slot, slot.index, slot.taskId,
                    slot.taskToken, nativeAlreadyFullscreen);
        }
        if (entry == null) return;
        if (entry.nativeFullscreen && entry.removedRows == null) {
            // Already the desktop's visible app: take its sweep rows
            // out now, not when its turn comes, or a delayed sweep
            // hides it while it waits behind another transfer.
            entry.removedRows = removeExitSweepRows(slot, entry.taskId, entry.token);
            entry.sweepEpoch = exitSweepEpoch;
        }
        if (transferBusy || promotion != null || slot.promoting || scene != SUSPENDED
                || pendingRetainedReleases.size() > 1)
            log("retained release queued task=" + entry.taskId
                    + " native=" + entry.nativeFullscreen
                    + " queue=" + pendingRetainedReleases.size()
                    + " transferBusy=" + transferBusy + " scene=" + scene);
        drainRetainedReleases();
    }

    private void drainRetainedReleases() {
        while (true) {
            MiStepExitSweep.ReleaseQueue.Entry<Slot> entry =
                    pendingRetainedReleases.peek();
            if (entry == null) return;
            Slot slot = entry.slot;
            boolean identity = slot.occupied && !slot.parked
                    && slot.taskId == entry.taskId
                    && entry.token.equals(slot.taskToken);
            if (!identity || !retainedOnExit
                    || (scene != SUSPENDED && scene != SUSPENDING)) {
                pendingRetainedReleases.poll();
                restoreExitSweepRows(entry.removedRows, entry.sweepEpoch,
                        "release-abandoned");
                log("retained release abandoned task=" + entry.taskId
                        + " identity=" + identity + " scene=" + scene);
                continue;
            }
            if (scene != SUSPENDED || transferBusy || promotion != null
                    || slot.promoting || retainedReleaseInFlight != null) {
                scheduleRetainedReleaseDrain();
                return;
            }
            pendingRetainedReleases.poll();
            startRetainedRelease(entry);
            return;
        }
    }

    private void scheduleRetainedReleaseDrain() {
        if (retainedReleaseDrainScheduled) return;
        retainedReleaseDrainScheduled = true;
        main.postDelayed(() -> {
            retainedReleaseDrainScheduled = false;
            MiStepExitSweep.ReleaseQueue.Entry<Slot> head =
                    pendingRetainedReleases.peek();
            if (head != null && ++head.attempts > 250) {
                // ~30s blocked: give up loudly, rows back for ghost
                // protection, next queued release still gets its turn.
                pendingRetainedReleases.poll();
                restoreExitSweepRows(head.removedRows, head.sweepEpoch,
                        "release-timeout");
                log("retained release timed out task=" + head.taskId
                        + " transferBusy=" + transferBusy + " scene=" + scene);
            }
            drainRetainedReleases();
        }, 120L);
    }

    private void startRetainedRelease(
            MiStepExitSweep.ReleaseQueue.Entry<Slot> entry) {
        Slot slot = entry.slot;
        int taskId = entry.taskId;
        Object token = entry.token;
        retainedReleaseInFlight = entry;
        log("desktop opened retained task=" + taskId + "; keep it in the main area");
        // v1.0.61: still-suppressed TaskView stayed invisible through
        // release (isVisible gate in handoff), leaving app unopenable.
        // Desktop click is an explicit resume; audio lease untouched.
        final Object releaseController = slot.controller;
        if (releaseController != null) executeOnShell(() -> {
            try {
                XposedHelpers.callMethod(transitions, "setTaskViewVisible",
                        releaseController, true);
            } catch (Throwable ignored) {}
        });
        returnToSystem(slot, true, false, entry.nativeFullscreen, () -> {
            if (retainedReleaseInFlight == entry) retainedReleaseInFlight = null;
            if (slot.taskId == taskId && token.equals(slot.taskToken)) clearSlot(slot);
            retainedOnExit = hasBoundTasks();
            log("desktop task released from hidden workspace id=" + taskId);
            publishDesktopSideTasks();
            drainRetainedReleases();
        }, error -> {
            if (retainedReleaseInFlight == entry) retainedReleaseInFlight = null;
            restoreExitSweepRows(entry.removedRows, entry.sweepEpoch,
                    "release-failed");
            log("desktop task remains bound after handoff failure id=" + taskId + ": " + error);
            drainRetainedReleases();
        });
    }

    private void finishExternalTopLaunch(Slot upper) {
        if (scene != ACTIVE || upper == null || !upper.occupied
                || upper.taskId < 0 || upper.taskToken == null) return;
        // v1.0.62: native-fullscreen TOP release queues behind a busy
        // transfer instead of being dropped.
        if (promotion != null || transferBusy || upper.promoting
                || retainedReleaseInFlight != null) {
            if (pendingTopReleaseSlot != upper
                    || pendingTopReleaseTaskId != upper.taskId
                    || !upper.taskToken.equals(pendingTopReleaseToken)) {
                pendingTopReleaseSlot = upper;
                pendingTopReleaseTaskId = upper.taskId;
                pendingTopReleaseToken = upper.taskToken;
                pendingTopReleaseAttempts = 0;
                log("native TOP release queued task=" + upper.taskId
                        + " transferBusy=" + transferBusy);
            }
            if (!pendingTopReleaseScheduled) {
                pendingTopReleaseScheduled = true;
                main.postDelayed(() -> {
                    pendingTopReleaseScheduled = false;
                    Slot pending = pendingTopReleaseSlot;
                    if (pending == null) return;
                    if (scene != ACTIVE || !pending.occupied
                            || pending.taskId != pendingTopReleaseTaskId
                            || !java.util.Objects.equals(
                                    pending.taskToken, pendingTopReleaseToken)
                            || ++pendingTopReleaseAttempts > 250) {
                        log("native TOP release abandoned task="
                                + pendingTopReleaseTaskId + " scene=" + scene);
                        pendingTopReleaseSlot = null;
                        pendingTopReleaseToken = null;
                        pendingTopReleaseTaskId = -1;
                        return;
                    }
                    finishExternalTopLaunch(pending);
                }, 120L);
            }
            return;
        }
        if (pendingTopReleaseSlot == upper) {
            pendingTopReleaseSlot = null;
            pendingTopReleaseToken = null;
            pendingTopReleaseTaskId = -1;
        }
        returnToSystem(upper, true, false, true, () -> {
            clearSlot(upper);
            if (topFace && topRoll != null) {
                topRoll.reset(false);
                topRollSettled(false);
            }
            finishPendingSuspend();
            drainRetainedReleases();
        }, error -> {
            log("native TOP launch handback failed: " + error);
            finishPendingSuspend();
            drainRetainedReleases();
        });
    }

    /**
     * Some system apps reject WINDOWING_MODE_MULTI_WINDOW and remain fullscreen.
     * Keep their task alive by opening it in the main pane instead of forcing a mode
     * change, which makes the framework destroy the task.
     */
    private void promoteUnsupportedSide(Slot slot) {
        if (slot == null || slot.index <= SLOT_MAIN || !isActive(slot)
                || slot.promoting || promotion != null || transferBusy) return;
        String pkg = slot.pkg == null ? "" : slot.pkg;
        slot.modeAdmissionPending = false;
        log("side mode unsupported slot=" + slot.index + " task=" + slot.taskId
                + " mode=" + slot.windowMode + " pkg=" + pkg + "; open in main");
        android.widget.Toast.makeText(ctx, "该应用不支持副格，已在主区打开",
                android.widget.Toast.LENGTH_SHORT).show();
        slot.modeGuardUntil = 0L;
        onSlotTapped(slot.index);
    }

    private void scheduleSideModeResolution(Slot slot, int taskId) {
        long delay = Math.max(220L,
                slot.modeGuardUntil - SystemClock.uptimeMillis() + 150L);
        main.postDelayed(() -> {
            if (slot.still) return;
            if (!isActive(slot) || slot.taskId != taskId || slot.promoting
                    || slot.launching || slot.parked || !slot.occupied) return;
            if (slot.windowMode == 6) {
                slot.modeAdmissionPending = false;
                slot.modeRepairAttempts = 0;
                reapplyScale(slot);
            } else if (slot.windowMode == 1 && slot.modeAdmissionPending) {
                repairSideWindowMode(slot, taskId);
            }
        }, delay);
    }

    private void repairSideWindowMode(Slot slot, int taskId) {
        if (slot.still) return; // deliberately hidden; never repair visible
        if (!isActive(slot) || slot.taskId != taskId || slot.promoting
                || slot.launching || slot.parked || !slot.modeAdmissionPending) return;
        long now = SystemClock.uptimeMillis();
        if (now < slot.modeGuardUntil) return;
        if (slot.modeRepairAttempts >= 2) {
            promoteUnsupportedSide(slot);
            return;
        }
        slot.modeRepairAttempts++;
        slot.modeGuardUntil = now + 850L;
        try {
            Object wct = Class.forName("android.window.WindowContainerTransaction")
                    .getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(wct, "setWindowingMode", slot.taskToken, 6);
            XposedHelpers.callMethod(wct, "setBounds", slot.taskToken, logicalBounds(slot));
            applyTopConfiguration(wct, slot.taskToken, slot);
            XposedHelpers.callMethod(wct, "setForceTranslucent", slot.taskToken, true);
            XposedHelpers.callMethod(wct, "setAlwaysOnTop", slot.taskToken, true);
            XposedHelpers.callMethod(wct, "setFocusable", slot.taskToken, true);
            XposedHelpers.callMethod(wct, "setHidden", slot.taskToken, false);
            XposedHelpers.callMethod(wct, "reorder", slot.taskToken, true);
            boolean applied = applyWct("initial-side-mode-repair-" + slot.modeRepairAttempts, wct);
            log("initial side mode repair slot=" + slot.index + " task=" + taskId
                    + " attempt=" + slot.modeRepairAttempts + " applied=" + applied);
        } catch (Throwable error) {
            log("initial side mode repair failed slot=" + slot.index + ": " + error);
        }
        main.postDelayed(() -> scheduleSideModeResolution(slot, taskId), 900L);
    }

    /** 与气泡同原语：IStatusBarService.hideCurrentInputMethodForBubbles(displayId)（BC L776）。 */
    private void hideIme() {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Object binder = sm.getMethod("getService", String.class).invoke(null, "statusbar");
            Class<?> stub = Class.forName("com.android.internal.statusbar.IStatusBarService$Stub");
            Object svc = stub.getMethod("asInterface", android.os.IBinder.class).invoke(null, binder);
            Method m = null;
            for (Class<?> c = svc.getClass(); c != null && m == null; c = c.getSuperclass()) {
                try {
                    m = c.getDeclaredMethod("hideCurrentInputMethodForBubbles", int.class);
                } catch (NoSuchMethodException ignored) {
                    // 继续往父类找
                }
            }
            if (m == null) {
                log("hideIme: method not found");
                return;
            }
            m.setAccessible(true);
            m.invoke(svc, 0);
            log("hideIme invoked");
        } catch (Throwable t) {
            log("hideIme failed: " + t);
        }
    }

    // ---------------------------------------------------------------- 启动 / 关闭任务

    private void launchPackage(int slotIndex, String pkg) {
        if (slotIndex <= SLOT_MAIN || slotIndex >= SLOT_COUNT) {
            log("launchPackage bad slot=" + slotIndex);
            return;
        }
        Intent i = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null && pkg.contains("home")) {
            // 桌面（home）没有普通 LAUNCHER intent，用 CATEGORY_HOME 显式构造。
            i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_HOME);
            i.setPackage(pkg);
            log("launchPackage: using CATEGORY_HOME for " + pkg);
        }
        if (i == null) {
            log("launchPackage: no launcher for " + pkg);
            return;
        }
        launchIntoSlot(slotIndex, i, pkg);
    }

    private void launchComponent(int slotIndex, ComponentName cn) {
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.addCategory(Intent.CATEGORY_LAUNCHER);
        i.setComponent(cn);
        launchIntoSlot(slotIndex, i, cn.flattenToShortString());
    }

    private void launchIntoSlot(final int slotIndex, Intent launch, String label) {
        final Slot slot = slots[slotIndex];
        if (!isActive(slot) || slot.view == null || slot.launching || slot.promoting || promotion != null) {
            log("launchIntoSlot " + slotIndex + ": no view");
            return;
        }
        final String pkg = launch.getComponent() != null
                ? launch.getComponent().getPackageName() : launch.getPackage();
        if (pkg == null || "com.miui.home".equals(pkg)) return;
        for (Slot other : slots) {
            if (other != slot && pkg.equals(other.pkg)
                    && (other.launching || sideTaskMatchesEntry(other, currentUserId(), launch.getComponent()))) {
                log("launch rejected: application entry already in side slot=" + other.index);
                return;
            }
        }
        if (!boundsHooksReady || scene != ACTIVE || transferBusy) return;
        Runnable choose = () -> chooseExistingOrLaunch(slot, launch, label, pkg);
        if (slot.occupied) {
            returnToSystem(slot, false, () -> { clearSlot(slot); choose.run(); },
                    error -> log("replacement stopped; previous live task retained: " + error));
        } else choose.run();
    }

    private void chooseExistingOrLaunch(Slot slot, Intent launch, String label, String pkg) {
        if (!isActive(slot) || scene != ACTIVE) return;
        slot.launching = true;
        if (!executeOnShell(() -> {
            try {
                LiveTask existing = findPackageTask(pkg, launch.getComponent());
                main.post(() -> {
                    if (!isActive(slot) || scene != ACTIVE) { slot.launching = false; return; }
                    if (existing == null) {
                        startSlot(slot, launch, label);
                    } else {
                        slot.launching = false;
                        adoptExisting(slot, existing, this::finishPendingSuspend,
                                error -> {
                                    log("existing task admission failed; no launcher fallback: " + error);
                                    finishPendingSuspend();
                                });
                    }
                });
            } catch (Throwable error) {
                main.post(() -> { slot.launching = false; log("choose task stopped: " + error);
                    finishPendingSuspend(); });
            }
        })) { slot.launching = false; log("no Shell queue for selection"); }
    }

    private void startSlot(final Slot slot, Intent launch, String label) {
        if (!isActive(slot) || scene != ACTIVE || slot.promoting) { slot.launching = false; return; }
        final int index = slot.index;
        resetIdleTaskView(slot);
        prepareCellSurface(slot, true);
        slot.modeGuardUntil = SystemClock.uptimeMillis() + 2500L;
        slot.modeRepairAttempts = 0;
        slot.modeAdmissionPending = true;
        slot.pkg = launch.getComponent() != null
                ? launch.getComponent().getPackageName() : launch.getPackage();
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        // v0.9：任务一律按"整屏手机"起（1080×2460），完整 UI 不受窗口最小宽限制；
        // 显示时用矩阵缩放塞进格子（官方Mi Step的等比缩小语义）。
        Rect rect = new Rect(0, 0, screenW, screenH);
        ActivityOptions creator = ActivityOptions.makeBasic()
                .setPendingIntentCreatorBackgroundActivityStartMode(
                        visibleHostBackgroundStartMode());
        PendingIntent pi = PendingIntent.getActivity(ctx, 1000 + index, launch,
                PendingIntent.FLAG_IMMUTABLE, creator.toBundle());
        ActivityOptions options = ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(
                        visibleHostBackgroundStartMode());
        callHidden(options, "setLaunchWindowingMode", 6);          // WINDOWING_MODE_MULTI_WINDOW
        callHidden(options, "setRemoveWithTaskOrganizer", Boolean.FALSE);
        try {
            Method start = findStartActivity(slot.view.getClass());
            if (start == null) {
                slot.launching = false;
                updateHint(slot);
                log("startSlot " + index + ": startActivity not found");
                return;
            }
            start.setAccessible(true);
            start.invoke(slot.view, pi, launch, options, rect);
            launchCurrentSlot = slot;
            main.postDelayed(() -> {
                if (launchCurrentSlot == slot) {
                    launchCurrentSlot = null;
                    slot.launching = false;
                    updateHint(slot);
                    log("launch watchdog fired slot=" + index + " label=" + label);
                    finishPendingSuspend();
                }
            }, LAUNCH_TIMEOUT_MS);
            log("startActivity slot=" + index + " label=" + label
                    + " pkg=" + launch.getPackage() + " rect=" + rect);
        } catch (Throwable t) {
            slot.launching = false;
            updateHint(slot);
            log("startSlot " + index + " FAILED: " + t);
            XposedBridge.log(t);
        }
    }

    private static int visibleHostBackgroundStartMode() {
        // API 36 adds ALLOW_IF_VISIBLE = 4. API 35 uses the older explicit opt-in;
        // startSlot requires the visible ACTIVE workspace before creating a PI.
        return Build.VERSION.SDK_INT >= 36 ? 4
                : ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED;
    }

    private static void callHidden(Object target, String name, Object... args) {
        try {
            XposedHelpers.callMethod(target, name, args);
        } catch (Throwable t) {
            log("hidden " + name + " failed: " + t);
        }
    }

    private static Method findStartActivity(Class<?> cls) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            try {
                return c.getDeclaredMethod("startActivity",
                        PendingIntent.class, Intent.class, ActivityOptions.class, Rect.class);
            } catch (NoSuchMethodException ignored) {
                // 继续往父类找
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- 任务状态 / 密度 / 可见性

    private Object makeListener(final int slotIndex) {
        final Slot owner = slots[slotIndex];
        try {
            Class<?> iface = XposedHelpers.findClass(
                    "com.android.wm.shell.taskview.TaskView$Listener", ctx.getClassLoader());
            return Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[]{iface},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            try {
                                String name = method.getName();
                                if ("onTaskCreated".equals(name) && args != null && args.length >= 1) {
                                    final int taskId = (Integer) args[0];
                                    postForSlot(owner, s -> onTaskIdKnown(s.index, taskId));
                                } else if ("onTaskInfoChanged".equals(name)
                                        && args != null && args.length >= 1) {
                                    final Object info = args[0];
                                    postForSlot(owner, s -> onTaskInfo(s.index, info));
                                } else if ("onTaskVisibilityChanged".equals(name)
                                        && args != null && args.length >= 2) {
                                    final int taskId = (Integer) args[0];
                                    final boolean visible = (Boolean) args[1];
                                    postForSlot(owner, s -> onTaskVisibility(s.index, taskId, visible));
                                } else if ("onTaskRemovalStarted".equals(name)
                                        && args != null && args.length >= 1) {
                                    final int taskId = (Integer) args[0];
                                    postForSlot(owner, s -> onTaskRemovalStarted(s.index, taskId));
                                } else if ("onInitialized".equals(name)) {
                                    log("listener#onInitialized slot=" + owner.index);
                                    postForSlot(owner, s -> { updateHint(s); setWorkspaceAlpha(workspaceAlpha); });
                                } else {
                                    log("listener#" + name + " slot=" + slotIndex);
                                }
                            } catch (Throwable t) {
                                log("listener dispatch failed: " + t);
                            }
                            return null;
                        }
                    });
        } catch (Throwable t) {
            log("makeListener failed: " + t);
            return null;
        }
    }

    private void onTaskIdKnown(int slotIndex, int taskId) {
        Slot slot = slots[slotIndex];
        if (slot.promoting || slot.parked || slot.retiredTaskId == taskId || !controllerOwns(slot, taskId, null)) return;
        Object token = XposedHelpers.getObjectField(slot.controller, "mTaskToken");
        if (token == null || !controllerOwns(slot, taskId, token)) return;
        bindTask(slot, taskId, token);
        slot.occupied = true;
        slot.launching = false;
        if (slot == launchCurrentSlot) {
            launchCurrentSlot = null;
        }
        log("onTaskCreated slot=" + slotIndex + " taskId=" + taskId);
        if (legacyTaskInfoCallbacks) {
            Object info = ShellCompat.currentTaskInfo(slot.controller, taskId);
            if (info != null) onTaskInfo(slotIndex, info);
        }
        if(slotIndex==SLOT_TOP)MiStepTopNativeCaption.refresh();
        updateHint(slot);
        updateTouchRegion(slot);
        finishPendingSuspend();
        main.postDelayed(this::compactCellsAfterCollection, 120L);
        if (slotIndex > SLOT_MAIN) scheduleSideModeResolution(slot, taskId);
    }

    /** 目标机 TaskView 的主要状态回调：taskId / token / 可见性都从这里取。 */
    private void onTaskInfo(int slotIndex, Object info) {
        Slot slot = slots[slotIndex];
        try {
            int taskId = XposedHelpers.getIntField(info, "taskId");
            if (slot.promoting || slot.parked || slot.retiredTaskId == taskId) return;
            Object token = XposedHelpers.getObjectField(info, "token");
            if (slot.sideRow >= 0 && taskId == slot.taskId && token != null
                    && token.equals(slot.taskToken) && windowModeOf(info) == 1) {
                // A fullscreen callback can still be queued when the collect transaction
                // has already given the same task back to this TaskView.
                Object current = currentOrganizedTaskInfo(slot, taskId, token);
                if (windowModeOf(current) == 6) info = current;
            }
            boolean visible = XposedHelpers.getBooleanField(info, "isVisible");
            boolean running = XposedHelpers.getBooleanField(info, "isRunning");
            int mode = windowModeOf(info);
            if (retainedOnExit && (scene == SUSPENDING || scene == SUSPENDED) && running && mode == 1
                    && slot.occupied && taskId == slot.taskId && token != null
                    && token.equals(slot.taskToken)) {
                // Queues during SUSPENDING/transferBusy (v1.0.62).
                releaseRetainedTaskToMain(slot, true);
                return;
            }
            if(slotIndex==SLOT_TOP && mode==1 && slot.occupied && taskId==slot.taskId
                    && token!=null && token.equals(slot.taskToken)) {
                if (running && visible) finishExternalTopLaunch(slot);
                return;
            }
            if (slotIndex > SLOT_MAIN && mode == 5 && slot.occupied
                    && taskId == slot.taskId && token != null && token.equals(slot.taskToken)) {
                releaseNativeFreeformSide(slot, taskId, token);
                return;
            }
            if (token == null || !controllerOwns(slot, taskId, token)) return;
            boolean surfaceGeometryChanged = slot.taskId != taskId || slot.windowMode != mode;
            boolean changed = slot.taskId != taskId || slot.occupied != running
                    || slot.taskVisible != visible || slot.windowMode != mode;
            bindTask(slot, taskId, token);
            ComponentName actual = (ComponentName) XposedHelpers.getObjectField(info, "baseActivity");
            if (actual != null) slot.pkg = actual.getPackageName();
            slot.occupied = running;
            slot.taskVisible = visible;
            slot.windowMode = mode;
            if(slotIndex==SLOT_TOP && running && mode==6)MiStepTopNativeCaption.refresh();
            if (!running && changed) requestCompaction();
            if (slotIndex > SLOT_MAIN && mode == 6) {
                slot.modeAdmissionPending = false;
                slot.modeRepairAttempts = 0;
            }
            updateTaskWindowState(slotIndex, info, taskId, running);
            if (changed) {
                log("taskInfo slot=" + slotIndex + " task=" + taskId
                        + " running=" + running + " visible=" + visible
                        + " mode=" + mode
                        + " appBounds=" + appBoundsOf(info));
                updateHint(slot);
                updateTouchRegion(slot);
            }
            if (running) {
                // Wait for the native leash first. Early bounds writes can interrupt prepareOpen.
                reapplyScale(slot);
            }
            if (running && slotIndex > SLOT_MAIN && mode == 6 && surfaceGeometryChanged) {
                scheduleSideSurfaceRestore(slot, taskId, token, slot.taskEpoch, sceneEpoch);
            }
            // v1.0.69 external Activity arrival (call/fullscreen intent/
            // bubble): focused mode-6 side/top/retained task whose
            // topActivity just changed gets promoted/released instead
            // of trapping the new page in the cell or hidden task.
            String topActivity = null;
            try {
                ComponentName top = (ComponentName) XposedHelpers.getObjectField(info, "topActivity");
                if (top != null) topActivity = top.flattenToShortString();
            } catch (Throwable ignored) {}
            boolean topChanged = topActivity != null && slot.lastTopActivity != null
                    && !topActivity.equals(slot.lastTopActivity);
            boolean hadPreviousTop = slot.lastTopActivity != null;
            // v1.0.52: an external Activity (call/bubble/fullscreen)
            // arriving while the workspace is retained for lock must
            // not swap/promote/resume behind the keyguard -- that left
            // a visible-but-dead workspace after unlock. Hold it:
            // keep the old topActivity so the arrival re-evaluates
            // after unlock. Generic, no package is special-cased.
            boolean lockHeld = retainedForLock || keyguardLocked || !screenOn;
            if (topActivity != null && !(lockHeld && slotIndex > SLOT_MAIN))
                slot.lastTopActivity = topActivity;
            boolean focused = false;
            try { focused = XposedHelpers.getBooleanField(info, "isFocused"); }
            catch (Throwable ignored) {}
            int incoming = slotIndex > SLOT_MAIN ? IncomingActivityPolicy.decide(
                    scene == ACTIVE, retainedOnExit && scene == SUSPENDED,
                    running, visible, focused, mode, topChanged, hadPreviousTop,
                    slot.promoting || slot.launching || slot.parked || slot.frozen
                            || slot.carrier || promotion != null || transferBusy
                            || lockHeld,
                    slot.still)
                    : IncomingActivityPolicy.NONE;
            if (lockHeld && topChanged && focused && slotIndex > SLOT_MAIN)
                log("lock diag incoming-held slot=" + slotIndex
                        + " pkg=" + slot.pkg + " task=" + taskId
                        + " mode=" + mode + " still=" + slot.still);
            if (incoming == IncomingActivityPolicy.PROMOTE_TO_MAIN) {
                log("incoming external activity promotes slot=" + slotIndex
                        + " task=" + taskId + " top=" + topActivity + " still=" + slot.still);
                // Non-current page cells carry physical indices beyond
                // SLOT_COUNT; map their page in first, like a tap.
                if (slotIndex != SLOT_TOP && !prepareSideRowTap(slot)) {
                    log("incoming external activity page map refused slot=" + slotIndex);
                } else {
                    if (slot.still) resumeStill(slot, true);
                    swapWithMain(slot.index);
                }
            } else if (incoming == IncomingActivityPolicy.RELEASE_RETAINED) {
                log("incoming external activity releases retained slot=" + slotIndex
                        + " task=" + taskId + " top=" + topActivity);
                releaseRetainedTaskToMain(slot, true);
            }
            if (running && visible && slot.still && scene == ACTIVE
                    && incoming == IncomingActivityPolicy.NONE
                    && !slot.parked && !slot.promoting && mode == 6) {
                // v1.0.51: a still task reporting visible mid-swap is
                // the leak window; re-hide/re-pause immediately.
                suppressStill(slot, "taskinfo-visible");
            }
            if (running && !visible && !slot.still) scheduleSideVisibilityRepair(slot);
            if (running && mode == 1 && slot.still && scene == ACTIVE
                    && !slot.parked && !slot.promoting && !lockHeld) {
                // External launch unhid the task itself; still is over.
                // Parked/promoting mode-1 is our own exit parking (task
                // kept hidden) and must never resume or play.
                resumeStill(slot, true);
            }
            if (running && mode == 1 && slotIndex > SLOT_MAIN
                    && !slot.promoting && !slot.launching && !slot.parked
                    && !lockHeld) {
                if (slot.modeAdmissionPending) {
                    if (SystemClock.uptimeMillis() >= slot.modeGuardUntil)
                        repairSideWindowMode(slot, taskId);
                    else scheduleSideModeResolution(slot, taskId);
                } else promoteExternalLaunch(slot);
            } else if (slot.pendingSidePromotion != null
                    && !slot.pendingSidePromotion.desktopLaunch && mode != 1) {
                slot.pendingSidePromotion = null;
            }
            if (changed) publishDesktopSideTasks();
        } catch (Throwable t) {
            log("onTaskInfo slot=" + slotIndex + " failed: " + t);
        }
    }

    private Object currentOrganizedTaskInfo(Slot slot, int taskId, Object token) {
        try {
            Object organizer = XposedHelpers.getObjectField(slot.controller, "mTaskOrganizer");
            synchronized (XposedHelpers.getObjectField(organizer, "mLock")) {
                Object tasks = XposedHelpers.getObjectField(organizer, "mTasks");
                Object appeared = XposedHelpers.callMethod(tasks, "get", taskId);
                Object info = appeared == null ? null : XposedHelpers.callMethod(appeared, "getTaskInfo");
                if (info != null && XposedHelpers.getIntField(info, "taskId") == taskId
                        && token.equals(XposedHelpers.getObjectField(info, "token"))) return info;
            }
        } catch (Throwable unavailable) { /* Ignore stale or unsupported organizer state. */ }
        return null;
    }

    private void releaseNativeFreeformSide(Slot slot, int taskId, Object token) {
        if (slot.nativeReleasePending) return;
        final long binding = slot.taskEpoch;
        final Object controller = slot.controller;
        slot.nativeReleasePending = true;
        slot.frozen = true;
        slot.windowMode = 5;
        slot.pendingSidePromotion = null;
        recycleBuffered(slot);
        if (!executeOnShell(() -> {
            boolean released = false;
            try {
                if (slot.taskEpoch == binding && slot.taskId == taskId && token.equals(slot.taskToken))
                    released = MiStepNativeSideRelease.release(controller, transitions, taskId, token);
            } catch (Throwable error) { log("native side release task=" + taskId + " failed: " + error); }
            final boolean done = released;
            postForSlot(slot, owner -> {
                if (owner.taskEpoch != binding || owner.taskId != taskId
                        || !token.equals(owner.taskToken) || owner.controller != controller) return;
                owner.nativeReleasePending = false;
                owner.frozen = false;
                if (done) {
                    ownedTasks.remove(token);
                    clearSlot(owner);
                    compactCells();
                    log("native freeform released side task=" + taskId + "; slot cleared, task retained");
                }
            });
        })) {
            slot.nativeReleasePending = false;
            slot.frozen = false;
        }
    }

    private void onTaskVisibility(int slotIndex, int taskId, boolean visible) {
        Slot slot = slots[slotIndex];
        if (slot.taskId != taskId || slot.promoting || slot.parked) return;
        slot.taskVisible = visible;
        log("taskVisibility slot=" + slotIndex + " task=" + taskId + " visible=" + visible);
        if (!visible) scheduleSideVisibilityRepair(slot);
    }

    private java.util.List<MiStepSideClose> closingTasks(Object info) {
        java.util.List<MiStepSideClose> result = new java.util.ArrayList<>();
        if (scene != ACTIVE || promotion != null || transferBusy || cellMotion != null || root == null) return result;
        try {
            MiStepLiveSwapSession.ShellBackend backend = new MiStepLiveSwapSession.ShellBackend(
                    XposedHelpers.getObjectField(transitions, "mTransitions"), ctx.getClassLoader());
            backend.assertShellThread();
            for (Object change : (java.util.List<?>) XposedHelpers.callMethod(info, "getChanges")) {
                if ((Integer) XposedHelpers.callMethod(change, "getMode") != 2) continue;
                Object task = XposedHelpers.callMethod(change, "getTaskInfo");
                if (task == null) continue;
                int id = XposedHelpers.getIntField(task, "taskId");
                Object token = XposedHelpers.getObjectField(task, "token");
                for (Slot slot : slots) {
                    if (slot.index == 0 || !presentsSlot(slot) || slot.index >= SLOT_COUNT
                            || slot.taskId != id || !java.util.Objects.equals(slot.taskToken, token)
                            || !slot.occupied || slot.promoting || slot.parked || slot.closing || slot.frozen
                            || !controllerOwns(slot, id, token)) continue;
                    Object parent = getSurfaceField(slot.controller, "mSurfaceControl");
                    Object leash = XposedHelpers.callMethod(change, "getLeash");
                    if (parent == null || leash == null || slot.rect == null) continue;
                    long epoch = slot.taskEpoch;
                    FrameLayout closeRoot = root;
                    final MiStepLayout closeGeometry = layout;
                    Rect strip = liveSideStrip(closeGeometry);
                    MiStepLiveBackdrop wallpaper = MiStepLiveBackdrop.create(liveHostRootSurface(), wallpaperBackdrop,
                            screenW, screenH, strip, strip,
                            canvas -> drawLiveEmptyHints(canvas, closeGeometry, closeGeometry,
                                    1 << slot.index), MiStepHost::log);
                    slot.closing = true;
                    result.add(new MiStepSideClose(backend, slot.controller, leash, parent, slot.cellBackground, scaleFor(slot),
                            slot.rect[2] - slot.rect[0], slot.rect[3] - slot.rect[1],
                            () -> isActive(slot) && scene == ACTIVE && slot.taskId == id && slot.taskEpoch == epoch,
                            () -> { slot.closing = false; main.post(() -> {
                                if (!isActive(slot) || slot.taskId != id || slot.taskEpoch != epoch) {
                                    wallpaper.closeAfterFrame(closeRoot);
                                    return;
                                }
                                if (!executeOnShell(() -> {
                                    boolean stillOwned = controllerOwns(slot, id, token);
                                    if (!stillOwned) resetIdleTaskView(slot);
                                    main.post(() -> {
                                        if (isActive(slot) && slot.taskId == id && slot.taskEpoch == epoch) {
                                            if (stillOwned) onTaskRemovalStarted(slot.index, id);
                                            else { clearSlot(slot); compactCells(); }
                                        }
                                        wallpaper.closeAfterFrame(closeRoot);
                                    });
                                })) {
                                    onTaskRemovalStarted(slot.index, id);
                                    wallpaper.closeAfterFrame(closeRoot);
                                }
                            }); }, MiStepHost::log));
                    log("real side close task=" + id + " slot=" + slot.index);
                }
            }
        } catch (Throwable error) {
            for (MiStepSideClose close : result) close.abandon();
            result.clear();
            log("side close admission: " + error);
        }
        return result;
    }

    private void onTaskRemovalStarted(int slotIndex, int taskId) {
        Slot slot = slots[slotIndex];
        log("onTaskRemovalStarted slot=" + slotIndex + " taskId=" + taskId
                + " current=" + slot.taskId);
        if (slot.closing || slot.nativeReleasePending) return;
        if (slot.promoting || slot.parked) {
            log("early removal notification retained for promotion task=" + taskId);
            return;
        }
        if (slot.taskId != taskId || slot.removalCheckTask == taskId) return;
        slot.removalCheckTask = taskId;
        final long expectedEpoch = slot.taskEpoch;
        main.postDelayed(() -> {
            if (!isActive(slot) || slot.promoting || slot.taskId != taskId
                    || slot.taskEpoch != expectedEpoch) return;
            executeOnShell(() -> {
                boolean stillOwned = controllerOwns(slot, taskId, slot.taskToken);
                if (!stillOwned) resetIdleTaskView(slot);
                postForSlot(slot, owner -> {
                    if (owner.taskId != taskId || owner.taskEpoch != expectedEpoch || owner.promoting) return;
                    owner.removalCheckTask = -1;
                    if (stillOwned) {
                        log("removal not detached; retain task=" + taskId);
                        return;
                    }
                    clearSlot(owner);
                    compactCells();
                });
            });
        }, 250L);
    }

    private void compactCellsAfterCollection() {
        // Collection has committed its real task binding. Fill earlier empty
        // cells now instead of waiting for the next workspace resume.
        compactCells();
    }

    /**
     * v0.9.9：副格是"栈"——某个格子空了，后面的占用格子自动往上排（官方 SideAreaStackView 的紧凑排列）。
     * 平板顶排同样保持连续；独立的竖屏副窗 SLOT_TOP 位于 CELL_SLOT_COUNT 之后，
     * 不参与这条补位链。
     */
    private void compactCells() {
        if (root == null || layout == null) return;
        if (scene != ACTIVE || promotion != null || transferBusy || cellMotion != null
                || sideArmed || sideCaptured || isSideMotionRunning()) {
            compactPending = true;
            return;
        }
        // Pending callbacks and an active host gesture keep their owner geometry fixed.
        for (Slot s : slots) {
            if (s.promoting || s.launching || s.closing || s.nativeReleasePending
                    || s.bufferedDown != null || s.injecting) {
                compactPending = true;
                return;
            }
        }
        compactPending = false;
        if (compactScrollingSideRows()) {
            publishDesktopSideTasks();
            return;
        }
        publishDesktopSideTasks();
        // v1.0.23: empty cells stay in place; no upward compaction/sort.
    }

    private void requestCompaction() {
        if (scene != ACTIVE || root == null) return;
        compactPending = true;
        main.post(this::compactCells);
    }

    private void finishCellLayout() {
        updateTopTaskGeometry();
        for (int i = 1; i < SLOT_COUNT; i++) {
            Slot slot = slots[i];
            applyRect(slot);
            updateHint(slot);
            updateTouchRegion(slot);
            reapplyScale(slot);
        }
        applyWallpaperBackdrops();
        publishDesktopSideTasks();
        if (root != null) { root.requestLayout(); root.invalidate(); }
    }

    private boolean cellMoveCurrent(Slot slot, FrameLayout movingRoot, long epoch, long binding,
            int id, Object token, Object controller, View movingView, Object surface) {
        String changed = root != movingRoot ? "root" : sceneEpoch != epoch ? "scene"
                : !isActive(slot) ? "slot" : slot.taskEpoch != binding ? "binding"
                : slot.taskId != id ? "task" : !java.util.Objects.equals(slot.taskToken, token) ? "token"
                : slot.controller != controller ? "controller" : slot.view != movingView ? "view"
                : getSurfaceField(controller, "mSurfaceControl") != surface ? "surface"
                : !Boolean.TRUE.equals(XposedHelpers.callMethod(surface, "isValid")) ? "invalid surface" : null;
        if (changed != null) log("real cell motion binding changed: " + changed + " slot=" + slot.index
                + " task=" + id + " current=" + slot.taskId);
        return changed == null;
    }

    private static int compactionHintMask(int initialEmptySlots, int occupiedSlots) {
        return (initialEmptySlots | ~occupiedSlots) & ((1 << SLOT_COUNT) - 2);
    }

    private void animateCellMoves(java.util.List<CellMovePlan> plans, int initialEmptySlots) {
        final FrameLayout movingRoot = root;
        final long epoch = sceneEpoch;
        final java.util.List<MiStepCellMotion.Move> moves = new java.util.ArrayList<>();
        final java.util.List<LiveSwapVisualLease> hints = new java.util.ArrayList<>();
        MiStepLiveBackdrop wallpaper = null;
        try {
            int occupiedSlots = 0;
            for (Slot slot : slots) if (slot.index > SLOT_MAIN && slot.occupied)
                occupiedSlots |= 1 << slot.index;
            for (CellMovePlan plan : plans) {
                Slot slot = plan.slot;
                final long binding = slot.taskEpoch;
                final int id = slot.taskId;
                final Object token = slot.taskToken, controller = slot.controller;
                final Object surface = getSurfaceField(controller, "mSurfaceControl");
                if (!canRender(slot) || surface == null) continue;
                final View movingView = slot.view;
                moves.add(new MiStepCellMotion.Move(movingView, plan.from.left, plan.from.top,
                        slot.rect[0], slot.rect[1], () -> cellMoveCurrent(slot, movingRoot, epoch, binding,
                        id, token, controller, movingView, surface)));
            }
            if (moves.isEmpty()) { finishCellLayout(); return; }
            // Preserve existing empty pluses and reveal vacated sources. An occupied
            // intermediate destination never acquires a one-frame '+' during travel.
            final int revealEmptySlots = compactionHintMask(initialEmptySlots, occupiedSlots);
            final MiStepLayout motionGeometry = layout;
            Rect strip = liveSideStrip(motionGeometry);
            wallpaper = MiStepLiveBackdrop.create(liveHostRootSurface(), wallpaperBackdrop, screenW, screenH,
                    strip, strip, canvas -> drawLiveEmptyHints(canvas, motionGeometry, motionGeometry,
                            revealEmptySlots), MiStepHost::log);
            // One wallpaper/plus owner covers the complete strip during compaction.
            // Static backings otherwise cover its pluses and reappear between layouts.
            for (Slot slot : slots) if (slot.index > SLOT_MAIN && slot.index < CELL_SLOT_COUNT)
                hints.add(new LiveSwapVisualLease(sideBackingViews[slot.index], slot.hint));
            final MiStepLiveBackdrop backing = wallpaper;
            final MiStepCellMotion[] run = new MiStepCellMotion[1];
            run[0] = new MiStepCellMotion(movingRoot, moves,
                    () -> {
                        if (root != movingRoot || sceneEpoch != epoch) return;
                        finishCellLayout();
                        // Restore Host chrome in the SAME draw that retires the temporary
                        // layer, before waiting for that frame's committed callback.
                        for (LiveSwapVisualLease hint : hints) hint.restore();
                        backing.closeAfterFrame(movingRoot);
                    },
                    () -> {
                        for (LiveSwapVisualLease hint : hints) hint.restore();
                        movingRoot.invalidate();
                        backing.closeAfterFrame(movingRoot);
                        if (cellMotion != run[0]) return;
                        cellMotion = null;
                        transferBusy = false;
                        // finishCellLayout ran while cellMotion still owned visibility.
                        // Reconcile now, including the empty old source's resize background.
                        for (Slot cell : slots) updateCellSurfaceVisibility(cell);
                        if (compactPending) compactCells();
                        finishPendingSuspend();
                    }, MiStepHost::log);
            cellMotion = run[0];
            transferBusy = true;
            run[0].start();
        } catch (Throwable error) {
            for (LiveSwapVisualLease hint : hints) hint.restore();
            if (wallpaper != null) wallpaper.closeAfterFrame(movingRoot);
            cellMotion = null;
            transferBusy = false;
            finishCellLayout();
            log("real cell motion unavailable: " + error);
        }
    }

    /** 诊断用：从 RunningTaskInfo 里取 appCompatTaskInfo.topActivityAppBounds（px）。 */
    private static String appBoundsOf(Object info) {
        try {
            Object compat = XposedHelpers.getObjectField(info, "appCompatTaskInfo");
            if (compat == null) {
                return "null";
            }
            Object bounds = XposedHelpers.getObjectField(compat, "topActivityAppBounds");
            return String.valueOf(bounds);
        } catch (Throwable t) {
            return "unreadable(" + t + ")";
        }
    }

    /** An external fullscreen task can be reordered above our roots without killing them. */
    private void scheduleSideVisibilityRepair(Slot slot) {
        scheduleSideVisibilityRepair(slot, false);
    }

    private void scheduleSideVisibilityRepair(Slot slot, boolean warming) {
        if (slot.still) return; // deliberately hidden; patrol must not repair
        if (!warming && !presentsSlot(slot)) return;
        if (!canRender(slot) || scene != ACTIVE || !screenOn || keyguardLocked
                || slot.promoting || slot.launching
                || slot.frozen || !slot.occupied || slot.taskVisible || slot.reassertPending) return;
        final long epoch = sceneEpoch, binding = slot.taskEpoch;
        final int taskId = slot.taskId;
        final Object token = slot.taskToken;
        slot.reassertPending = true;
        main.postDelayed(() -> {
            slot.reassertPending = false;
            if (!visibilityRepairCurrent(slot, epoch, binding, taskId, token, warming)) return;
            for (Slot side : slots) if (side.promoting || side.launching || side.frozen) return;
            executeOnShell(() -> {
                try {
                    if (!visibilityRepairCurrent(slot, epoch, binding, taskId, token, warming)
                            || !controllerOwns(slot, taskId, token)) return;
                    Object foreground = null;
                    java.util.List<?> roots = rootInfos();
                    for (Object info : roots) {
                        if (!XposedHelpers.getBooleanField(info, "isVisible")
                                || !Integer.valueOf(1).equals(XposedHelpers.callMethod(info, "getWindowingMode"))
                                || isSideToken(XposedHelpers.getObjectField(info, "token"))) continue;
                        int type = (Integer) XposedHelpers.callMethod(info, "getActivityType");
                        if (type != 1 && type != 2) continue;
                        if (foreground != null) return; // Ambiguous split/overlay scene: do not guess.
                        foreground = XposedHelpers.getObjectField(info, "token");
                    }
                    if (!slot.visibilityRepair.admit(epoch, foreground)) return;
                    Object wct = Class.forName("android.window.WindowContainerTransaction")
                            .getDeclaredConstructor().newInstance();
                    int count = 0;
                    for (Slot side : slots) {
                        if (side.still) continue;
                        if ((!presentsSlot(side) && (!warming || side != slot))
                                || !canRender(side) || side.promoting || side.launching || side.frozen
                                || !side.occupied || !controllerOwns(side, side.taskId, side.taskToken)) continue;
                        Object core = null;
                        for (Object info : roots) if (new LiveTask(side).matches(info)) { core = info; break; }
                        if (!ordinaryRoot(core, 6)) continue;
                        XposedHelpers.callMethod(wct, "setHidden", side.taskToken, false);
                        XposedHelpers.callMethod(wct, "setForceTranslucent", side.taskToken, true);
                        XposedHelpers.callMethod(wct, "setAlwaysOnTop", side.taskToken, true);
                        XposedHelpers.callMethod(wct, "setFocusable", side.taskToken,
                                side.sideRow < 0 || side.sideShown);
                        XposedHelpers.callMethod(wct, "reorder", side.taskToken, true);
                        count++;
                    }
                    if (count == 0 || !visibilityRepairCurrent(slot, epoch, binding, taskId, token, warming)) return;
                    boolean applied = applyWct("retain-side-order", wct);
                    if (applied) {
                        for (Slot side : slots) {
                            if (!side.still && (presentsSlot(side) || (warming && side == slot))
                                    && canRender(side) && side.occupied && !side.promoting && !side.frozen
                                    && controllerOwns(side, side.taskId, side.taskToken))
                                XposedHelpers.callMethod(transitions, "setTaskViewVisible", side.controller, true);
                        }
                    }
                    log("side order repair kept live tasks=" + count + " foreground=" + foreground
                            + " applied=" + applied + "; no remove/relaunch");
                } catch (Throwable error) {
                    log("side order repair stopped; retain original task: " + error);
                }
            });
        }, warming ? 48L : 160L);
    }

    /** Idempotently show every live side TaskView after a task-set change. */
    private void reassertSideTaskViews(String reason) {
        final long epoch = sceneEpoch;
        if (!executeOnShell(() -> {
            if (!screenOn || (scene != ACTIVE && scene != RESUMING)
                    || root == null || epoch != sceneEpoch) return;
            int count = 0;
            java.util.List<RenderBinding> frames = new java.util.ArrayList<>();
            for (Slot side : slots) {
                if (side.still) {
                    main.post(() -> scheduleStillSuppress(side, "reassert"));
                    continue;
                }
                if (side.index <= SLOT_MAIN || !presentsSlot(side) || !canRender(side) || !side.occupied
                        || (side.index==SLOT_TOP && !topFace) || side.parked || side.promoting || side.launching || side.frozen
                        || side.controller == null
                        || !controllerOwns(side, side.taskId, side.taskToken)) continue;
                try {
                    XposedHelpers.callMethod(transitions, "setTaskViewVisible", side.controller, true);
                    Object leash = getSurfaceField(side.controller, "mTaskLeash");
                    Object parent = getSurfaceField(side.controller, "mSurfaceControl");
                    if (leash != null && parent != null && leash != parent)
                        frames.add(new RenderBinding(side, epoch, leash, parent));
                    count++;
                } catch (Throwable error) {
                    log("side reassert failed slot=" + side.index + ": " + error);
                }
            }
            if (!frames.isEmpty()) {
                Object tx = null;
                try {
                    tx = Class.forName("android.view.SurfaceControl$Transaction")
                            .getDeclaredConstructor().newInstance();
                    // setTaskViewVisible is a no-op for an already-visible task.
                    // A rotation finish can still have returned its canonical leash
                    // to the display. Restore the owned parent and geometry together.
                    appendRetainedSurfaces(tx, frames);
                    XposedHelpers.callMethod(tx, "apply");
                } catch (Throwable error) {
                    log("side parent reassert failed reason=" + reason + ": " + error);
                } finally { closeSurfaceObject(tx, "close"); }
            }
            final int visible = count;
            main.post(() -> {
                for (Slot side : slots) {
                    if (side.index > SLOT_MAIN && side.occupied && !side.promoting && !side.parked)
                        reapplyScale(side);
                }
                log("side TaskViews reasserted reason=" + reason + " count=" + visible);
            });
        })) log("side TaskView reassert skipped reason=" + reason + ": no Shell queue");
    }

    private boolean visibilityRepairCurrent(Slot slot, long epoch, long binding, int id, Object token,
            boolean warming) {
        return (warming || presentsSlot(slot)) && canRender(slot) && scene == ACTIVE
                && !slot.promoting && !slot.launching && !slot.frozen
                && sceneEpoch == epoch && slot.taskEpoch == binding && slot.taskId == id
                && token != null && token.equals(slot.taskToken);
    }

    private String describeTasks() {
        StringBuilder sb = new StringBuilder();
        for (Slot s : slots) {
            sb.append(" [").append(s.index).append(':')
                    .append(s.taskId).append(s.occupied ? "" : "(empty)")
                    .append(s.taskVisible ? "/vis" : "/hid");
            if (s.windowState != null) {
                sb.append("/o").append(s.windowState.configurationOrientation)
                        .append("/r").append(s.windowState.resolvedRotation)
                        .append("/m").append(s.windowState.windowingMode)
                        .append(s.windowState.fullscreen ? "/full" : "/windowed");
            }
            sb.append(']');
        }
        return sb.toString();
    }

    private boolean executeOnShell(Runnable task) {
        if (executor != null) {
            try { executor.execute(task); return true; }
            catch (Throwable error) { log("Host executor failed: " + error); }
        }
        try {
            Object shell = XposedHelpers.getObjectField(transitions, "mShellExecutor");
            if (shell instanceof Executor) {
                ((Executor) shell).execute(task);
                return true;
            }
        } catch (Throwable t) {
            log("Shell executor failed: " + t);
        }
        return false;
    }

    // ---------------------------------------------------------------- v0.9 等比缩小（自绘矩阵）

    private float mainScale() {
        return layout.mainScale;
    }

    private float cellScale() {
        return layout.cellScale(0);
    }

    /** Only side tasks are hosted; the system handles main-screen scaling. */
    private float scaleFor(Slot slot) {
        // v1.0.48: side rows always use the full seated cell scale.
        // Deriving it from slot.rect made the leash scale follow the
        // mid-slide squeezed width (double squeeze with the view
        // scaleX, uniform shrink anchored top-left), and a reapply
        // landing mid-squeeze left the task stuck narrow at settle.
        if (slot.sideRow >= 0 && layout != null)
            return layout.sideTaskScale(slot.sideRow);
        return slot.index == SLOT_TOP ? topGeometry().scale : layout.cellScale(slot.index - 1);
    }

    /**
     * 把任务内容按 k 等比缩放显示到槽位里（官方 DisplayContentSmtEx.applyZoomedMatrixSmt 的等价做法）。
     * 任务窗口保持满屏（应用按整屏手机排版），只对承载表面做矩阵缩放，视觉就是"整屏缩小"。
     */
    private void applySlotScale(Slot slot) {
        if (holdsLiveFlipZoom() || !canRender(slot) || slot.promoting || !slot.occupied || slot.view == null
                || !mayWriteSideSurface(slot)) {
            return;
        }
        float k = scaleFor(slot);
        Object liveLeash = getSurfaceField(slot.controller, "mTaskLeash");
        if (!controllerOwns(slot, slot.taskId, slot.taskToken)) return;
        if (liveLeash != null && slot.scaleSurface == liveLeash
                && slot.scaleTaskId == slot.taskId && Math.abs(slot.scaleApplied - k) < 0.0005f) {
            return;
        }
        // 顺序很重要（真机实测）：先读 leash 做缩放，再改整屏边界 —— 反过来会让
        // TaskViewTransitions 把 mTaskLeash 清空重建，900ms 内都读不到。
        if (liveLeash == null) {
            if (slot.scaleAttempts >= 8) return;
            slot.scaleAttempts++;
            log("applySlotScale slot=" + slot.index + " leash not ready, retry #" + slot.scaleAttempts);
            main.postDelayed(() -> applySlotScale(slot), 200L);
            return;
        }
        slot.scaleAttempts = 0;
        Object sc = liveLeash;
        slot.scaleOnLeash = true;
        if (applyScaleTransform(slot, sc)) {
            slot.scaleSurface = sc;
            slot.scaleTaskId = slot.taskId;
            slot.scaleApplied = k;
            OwnedTask accepted = ownedTasks.get(slot.taskToken);
            if (accepted != null) accepted.surface = sc;
            log("applySlotScale slot=" + slot.index + " task=" + slot.taskId
                    + " k=" + k + " onLeash=" + slot.scaleOnLeash + " surface=" + sc);
        }
        // TaskView 会把任务边界同步成视图大小（真机实测 DeepSeek=[0,622][807,2460]、设置=550
        // 宽右对齐）→ 改回整屏 1080×2460，应用才按"整屏手机"排版。放在缩放之后执行。
        // The opening/bounds guards already enforce logical full-screen sizing.
        // 转场/可见性变化可能覆盖矩阵：在几个延迟点重发。
        main.postDelayed(() -> reapplyScale(slot), 300L);
        main.postDelayed(() -> reapplyScale(slot), 1200L);
    }

    private void reapplyScale(Slot slot) {
        if (holdsLiveFlipZoom() || !canRender(slot) || slot.promoting || !slot.occupied || !mayWriteSideSurface(slot)) {
            return;
        }
        if (!controllerOwns(slot, slot.taskId, slot.taskToken)) return;
        Object current = getSurfaceField(slot.controller, "mTaskLeash");
        if (current == null || current != slot.scaleSurface) {
            applySlotScale(slot);
            return;
        }
        if (!applyScaleTransform(slot, slot.scaleSurface)) {
            // 表面可能已失效（任务重启/改边界后转场重建）：清缓存 + 放开去重门槛，
            // 下次 TaskInfo 变化时重新解析并整套重来。
            slot.scaleSurface = null;
            slot.scaleTaskId = Integer.MIN_VALUE;
            slot.scaleApplied = -1f;
        } else {
            // Keep the dedupe/self-heal bookkeeping honest: reapply
            // used to leave scaleApplied at the previous value.
            slot.scaleApplied = scaleFor(slot);
            slot.scaleTaskId = slot.taskId;
        }
    }

    /** 把任务边界改回整屏（0,0,1080,2460），应用即按"整屏手机"排版。 */
    private void applyFullscreenBounds(Slot slot) {
        if (holdsLiveFlipZoom() || !canRender(slot) || slot.promoting || slot.taskToken == null
                || !mayWriteSideSurface(slot)) {
            return;
        }
        if (!controllerOwns(slot, slot.taskId, slot.taskToken)
                || getSurfaceField(slot.controller, "mTaskLeash") == null) return;
        try {
            Object wct = Class.forName("android.window.WindowContainerTransaction")
                    .getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(wct, "setForceTranslucent", slot.taskToken, true);
            XposedHelpers.callMethod(wct, "setBounds", slot.taskToken,
                    logicalBounds(slot));
            applyTopConfiguration(wct, slot.taskToken, slot);
            boolean ok = applyWct("fullscreenBounds(slot=" + slot.index + ")", wct);
            log("fullscreenBounds slot=" + slot.index + " task=" + slot.taskId + " ok=" + ok);
        } catch (Throwable t) {
            log("fullscreenBounds slot=" + slot.index + " failed: " + t);
        }
    }

    private float slotCornerRadius(Slot slot) {
        if (layout == null || layout.tabletLandscape)
            return HyperOsStyle.dp(ctx, HyperOsStyle.CELL_RADIUS_DP);
        return RenderGeometry.radius(slot.index == SLOT_TOP
                ? RenderGeometry.TOP_RADIUS : RenderGeometry.CELL_RADIUS, screenW);
    }

    /** Clip in the unrotated SurfaceView's local pixels, outside the task animation. */
    private void appendSlotViewport(Object tx, Slot slot) {
        if (holdsLiveFlipZoom() || slot == null || slot.index <= SLOT_MAIN
                || slot.view == null || !canRender(slot) || slot.promoting || slot.launching
                || slot.frozen || !mayWriteSideSurface(slot)
                || !controllerOwns(slot, slot.taskId, slot.taskToken)) return;
        Object parent = getSurfaceField(slot.controller, "mSurfaceControl");
        if (parent == null || !Boolean.TRUE.equals(XposedHelpers.callMethod(parent, "isValid"))) return;
        Rect crop = new Rect(0, 0, slot.view.getWidth(), slot.view.getHeight());
        Rect viewClip = slot.view.getClipBounds();
        if (crop.isEmpty() || viewClip != null && !crop.intersect(viewClip)) return;
        // Never rotate, move or scale this parent. TaskView's own render thread
        // continues to place it, including TOP's live roll/collection clipping.
        XposedHelpers.callMethod(tx, "setWindowCrop", parent, crop);
        // Reassert rounding on every geometry write: swaps/reparents recreate
        // containers, which is why one-shot rounding missed windows.
        // No parent clip: it cuts the square backing corners to black (v1.0.15).
        try { XposedHelpers.callMethod(tx, "setCornerRadius", parent, 0f); }
        catch (Throwable ignored) {}
        try { XposedHelpers.callMethod(tx, "setShadowRadius", parent,
                0f); }
        catch (Throwable ignored) {}
    }

    /** 统一施加"缩放 + 归位"：leash 需要 setPosition(0,0)，容器表面不能动位置。 */
    private boolean applyScaleTransform(Slot slot, Object sc) {
        if (holdsLiveFlipZoom() || !canRender(slot) || slot.promoting || !mayWriteSideSurface(slot)) return false;
        float k = scaleFor(slot);
        Object tx = null;
        try {
            tx = Class.forName("android.view.SurfaceControl$Transaction")
                    .getDeclaredConstructor().newInstance();
            if (slot.scaleOnLeash) {
                XposedHelpers.callMethod(tx, "setPosition", sc, 0f, 0f);
                // v1.1.3：视口也要对齐 —— 只缩不放位置会"比例对但只显示一部分"（真机反馈）。
                try {
                    XposedHelpers.callMethod(tx, "setWindowCrop", sc,
                            logicalBounds(slot));
                } catch (Throwable ignored) {
                    // 裁剪失败也继续，位置+矩阵仍是主体
                }
            }
            XposedHelpers.callMethod(tx, "setMatrix", sc, k, 0f, 0f, k);
            // True SF clip on the task leash itself, not only its parent
            // container: radius is in unscaled leash space, hence /k.
            try { XposedHelpers.callMethod(tx, "setCornerRadius", sc,
                    slotCornerRadius(slot) / Math.max(0.05f, k)); }
            catch (Throwable ignored) {}
            try { XposedHelpers.callMethod(tx, "setShadowRadius", sc, 0f); }
            catch (Throwable ignored) {}
            appendSlotViewport(tx, slot);
            XposedHelpers.callMethod(tx, "apply");
            return true;
        } catch (Throwable t) {
            log("applyScaleTransform slot=" + slot.index + " failed: " + t);
            return false;
        } finally {
            closeSurfaceObject(tx, "close");
        }
    }

    /** A late mode6 finish must never pull a task selected by Launcher back into a cell. */
    private boolean mayWriteSideSurface(Slot slot) {
        if(slot!=null && slot.index==SLOT_TOP && !topFace
                && (topRoll==null || !topRoll.rolling()))return false;
        if (slot == null || slot.windowMode != 6 || slot.controller == null) return false;
        PendingSidePromotion pending = slot.pendingSidePromotion;
        if (pending != null && pending.desktopLaunch) return false;
        try {
            // Controller.onTaskInfoChanged forwards info without replacing its
            // mTaskInfo on this ROM. Read the organizer's current canonical info.
            Object organizer = XposedHelpers.getObjectField(slot.controller, "mTaskOrganizer");
            Object lock = XposedHelpers.getObjectField(organizer, "mLock");
            synchronized (lock) {
                Object tasks = XposedHelpers.getObjectField(organizer, "mTasks");
                Object appeared = XposedHelpers.callMethod(tasks, "get", slot.taskId);
                Object info = appeared == null ? null : XposedHelpers.callMethod(appeared, "getTaskInfo");
                return info != null && XposedHelpers.getIntField(info, "taskId") == slot.taskId
                        && slot.taskToken != null && slot.taskToken.equals(
                                XposedHelpers.getObjectField(info, "token"))
                        && Integer.valueOf(6).equals(XposedHelpers.callMethod(info, "getWindowingMode"));
            }
        } catch (Throwable unavailable) { return false; }
    }

    // A6 reflection caches, keyed by runtime class so different
    // controller/view classes never share a member. Host lives for
    // the SystemUI process lifetime; entries are framework/shell
    // classes only. Concurrent: shell thread and main thread both
    // resolve surface fields.
    // Keyed by the Class object itself (not its name): same-named
    // classes from different classloaders must never share a field.
    // Optional.empty() remembers a miss; class shape is fixed.
    private static final java.util.concurrent.ConcurrentHashMap<Class<?>,
            java.util.concurrent.ConcurrentHashMap<String,
                    java.util.Optional<Field>>> SURFACE_FIELD_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<Class<?>, Method>
            SURFACE_VALID_CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<Class<?>, Method>
            OBSCURED_REGION_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    private static Method obscuredTouchRegionMethod(Class<?> viewClass)
            throws NoSuchMethodException {
        Method cached = OBSCURED_REGION_CACHE.get(viewClass);
        if (cached != null) return cached;
        Method resolved = viewClass.getMethod("setObscuredTouchRegion", Region.class);
        OBSCURED_REGION_CACHE.putIfAbsent(viewClass, resolved);
        return resolved;
    }

    /** 按字段名取 SurfaceControl（先本类后父类；取不到返回 null）。 */
    private static Object getSurfaceField(Object target, String name) {
        if (target == null) {
            return null;
        }
        java.util.concurrent.ConcurrentHashMap<String, java.util.Optional<Field>>
                byName = SURFACE_FIELD_CACHE.computeIfAbsent(target.getClass(),
                        ignored -> new java.util.concurrent.ConcurrentHashMap<>());
        java.util.Optional<Field> cached = byName.get(name);
        if (cached != null && !cached.isPresent()) return null;
        Field field = cached == null ? null : cached.get();
        if (field == null) {
            for (Class<?> c = target.getClass(); c != null && c != Object.class;
                    c = c.getSuperclass()) {
                try {
                    Field f = c.getDeclaredField(name);
                    if (!"android.view.SurfaceControl".equals(f.getType().getName())) {
                        continue;
                    }
                    f.setAccessible(true);
                    field = f;
                    break;
                } catch (NoSuchFieldException ignored) {
                    // 继续往父类找
                } catch (Throwable t) {
                    return null;
                }
            }
            byName.putIfAbsent(name, java.util.Optional.ofNullable(field));
            if (field == null) return null;
        }
        try {
            Object surface = field.get(target);
            if (surface == null) return null;
            Method isValid = SURFACE_VALID_CACHE.get(surface.getClass());
            if (isValid == null) {
                try {
                    isValid = surface.getClass().getMethod("isValid");
                    try { isValid.setAccessible(true); }
                    catch (Throwable ignored) {}
                } catch (NoSuchMethodException notPublic) {
                    // ROM variant without a public isValid: keep the
                    // original XposedHelpers lookup, uncached.
                    return Boolean.TRUE.equals(
                            XposedHelpers.callMethod(surface, "isValid"))
                            ? surface : null;
                }
                SURFACE_VALID_CACHE.putIfAbsent(surface.getClass(), isValid);
            }
            return Boolean.TRUE.equals(isValid.invoke(surface)) ? surface : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private boolean applyWct(String what, Object wct) {
        Throwable first = null;
        // 路线 A：框架公开类 WindowOrganizer（SystemUI 里可直接 new，真机已验证）。
        try {
            Class<?> c = Class.forName("android.window.WindowOrganizer");
            Object organizer = c.getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(organizer, "applyTransaction", wct);
            log("wct(" + what + ") via WindowOrganizer");
            return true;
        } catch (Throwable t) {
            first = t;
        }
        // 路线 B：从已捕获的 Shell 对象（transitions / controller）里找能 applyTransaction 的字段。
        try {
            Object applier = findWctApplier(wct);
            if (applier != null) {
                log("wct(" + what + ") via " + applier.getClass().getName());
                return true;
            }
        } catch (Throwable t) {
            log("wct fallback failed: " + t);
        }
        log("wct(" + what + ") FAILED: " + first);
        return false;
    }

    private Object findWctApplier(Object wct) {
        Class<?> wctCls;
        try {
            wctCls = Class.forName("android.window.WindowContainerTransaction");
        } catch (Throwable t) {
            return null;
        }
        Object[] roots = new Object[SLOT_COUNT+1];
        roots[0]=transitions;
        for(int i=0;i<SLOT_COUNT;i++)roots[i+1]=slots[i].controller;
        for (Object r : roots) {
            if (r == null) {
                continue;
            }
            for (Class<?> c = r.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    try {
                        f.setAccessible(true);
                        Object v = f.get(r);
                        if (v == null || v == wct) {
                            continue;
                        }
                        Method m;
                        try {
                            m = v.getClass().getMethod("applyTransaction", wctCls);
                        } catch (NoSuchMethodException e) {
                            continue;
                        }
                        m.invoke(v, wct);
                        return v;
                    } catch (Throwable ignored) {
                        // 该字段不可读或不可用，继续找
                    }
                }
            }
        }
        return null;
    }

    // A5: rate-limit only known periodic (heartbeat-driven) log lines.
    // Identical repeats inside 30s are counted and reported on the
    // next emitted line; every other message (key events, failures)
    // always passes through untouched.
    private static final String[] PERIODIC_LOG_PREFIXES = {
            "main corner radius=",
            "cell reveal gate heartbeat",
            "hotzone heartbeat",
            "zoom trigger written:",
            "still re-suppressed",
            "still audio suppressed state",
            "carrier reassert failed",
            "updateTouchRegion slot=",
            "lock diag incoming-held",
    };
    private static final java.util.concurrent.ConcurrentHashMap<String, long[]>
            PERIODIC_LOG_STATE = new java.util.concurrent.ConcurrentHashMap<>();

    private static void log(String msg) {
        String emitted = msg;
        for (String prefix : PERIODIC_LOG_PREFIXES) {
            if (!msg.startsWith(prefix)) continue;
            // "still re-suppressed" is a key event on event paths;
            // only its heartbeat variant is periodic.
            if (prefix.equals("still re-suppressed")
                    && !msg.endsWith("reason=heartbeat")) break;
            long now = android.os.SystemClock.uptimeMillis();
            if (PERIODIC_LOG_STATE.size() > 256) PERIODIC_LOG_STATE.clear();
            long[] state = PERIODIC_LOG_STATE.computeIfAbsent(msg,
                    ignored -> new long[]{0L, 0L});
            synchronized (state) {
                if (state[0] != 0L && now - state[0] < 30000L) {
                    state[1]++;
                    return;
                }
                if (state[1] > 0L)
                    emitted = msg + " (+" + state[1] + " identical suppressed)";
                state[0] = now;
                state[1] = 0L;
            }
            break;
        }
        try { RuntimeDiagnosticEvents.fromHostLog(emitted); } catch(Throwable ignored) {}
        android.util.Log.i(TAG, emitted);
        try {
            XposedBridge.log(TAG + ": " + emitted);
        } catch (Throwable ignored) {
            // 至少保留 logcat
        }
    }
}






