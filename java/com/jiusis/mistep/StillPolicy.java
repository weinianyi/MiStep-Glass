package com.jiusis.mistep;

/**
 * Pure state-machine rules for the small-window "still" (静止) feature
 * (v1.0.39). The host owns tasks, snapshots and MediaSessions; this class
 * only decides, so every transition is unit-testable without Android.
 *
 * Still = snapshot cover + MediaSession pause (when a session exists) +
 * setHidden(true) so the task truly goes to background like a recents
 * card. State follows the application/task, never the cell: every drag
 * plan that lands the task in another small window (side cell or top
 * window) keeps it still, landing in the main window resumes it, and
 * leaving the workspace / locking keeps it still too (v1.0.40: exit
 * must not unhide into a burst of sound, re-entry must not autoplay;
 * only an explicit tap / resume badge / desktop launch resumes it).
 * v1.0.41: the system itself revives the hidden task's lifecycle on
 * workspace re-entry and left/right layout swaps (picture stayed
 * frozen under the snapshot, Douyin audio autoplayed), so every
 * re-visibility settle must actively re-suppress: re-hide, TaskView
 * invisible, re-pause the session. Picture and sound stay in sync.
 * v1.0.42: re-suppression alone did not hold on device, so still
 * also mutes the application's uid in system_server (StillAudio:
 * disableAudioForUid, AppOps OP_PLAY_AUDIO fallback). Lifecycle
 * revives can then never be heard; only explicit resume unmutes.
 * Recovery paths that truly drop the binding unhide without playing,
 * so no hidden task is ever left behind.
 */
final class StillPolicy {
    /** Left badge action while the window is live: enter still. */
    static final int BADGE_ENTER_STILL = 1;
    /** Left badge action while still: resume in place (▶继续). */
    static final int BADGE_RESUME_IN_PLACE = 2;

    /** Light tap on a live window: existing swap-to-main behaviour. */
    static final int TAP_SWAP_TO_MAIN = 1;
    /** Light tap on a still window: cancel still, then swap to main. */
    static final int TAP_RESUME_AND_SWAP = 2;

    /** After a move the task stays still in its new small window. */
    static final int CARRY_KEEP_STILL = 1;
    /** After a move to the main window the task resumes and plays. */
    static final int CARRY_RESUME_TO_MAIN = 2;
    /** The move ends still without playing (binding dropped for good). */
    static final int CARRY_RELEASE_NO_PLAY = 3;

    private StillPolicy() {}

    /** A window may enter still only from a settled, occupied binding. */
    static boolean canEnter(boolean occupied, boolean carrier, boolean parked,
                            boolean frozen, boolean promoting, boolean launching,
                            boolean closing, boolean alreadyStill) {
        return occupied && !carrier && !parked && !frozen && !promoting
                && !launching && !closing && !alreadyStill;
    }

    /** Long-press badges: right ✕ never changes, left toggles ❚❚/▶. */
    static int leftBadgeAction(boolean still) {
        return still ? BADGE_RESUME_IN_PLACE : BADGE_ENTER_STILL;
    }

    static int tapAction(boolean still) {
        return still ? TAP_RESUME_AND_SWAP : TAP_SWAP_TO_MAIN;
    }

    /**
     * Play is sent only to a session we paused ourselves while it was
     * playing. A session the user had already paused, or one we never
     * touched, must never be started by cancelling still.
     */
    static boolean shouldPlayOnResume(boolean pausedByUs, boolean wasPlaying) {
        return pausedByUs && wasPlaying;
    }

    /** Pause is sent only to a session that is actually playing. */
    static boolean shouldPauseOnEnter(boolean sessionPlaying, boolean pauseActionSupported) {
        return sessionPlaying && pauseActionSupported;
    }

    /**
     * How still state carries across a drag-swap plan (DragSwapPolicy
     * plan constants). Side<->side moves the Slot owner whole, cell<->top
     * and top->empty-cell rebind through return+adopt; in every case the
     * destination is a small window, so still follows the task. Dropping
     * on the main window resumes it. A cancelled drop changes nothing:
     * still stays exactly as it was, which is also KEEP for a still task
     * and a no-op for a live one (callers only ask for still tasks).
     */
    static int carryForDragPlan(int plan) {
        switch (plan) {
            case DragSwapPolicy.PLAN_SIDE_TO_MAIN:
            case DragSwapPolicy.PLAN_TOP_TO_MAIN:
                return CARRY_RESUME_TO_MAIN;
            case DragSwapPolicy.PLAN_SIDE_SIDE:
            case DragSwapPolicy.PLAN_CELL_TO_TOP_EMPTY:
            case DragSwapPolicy.PLAN_CELL_TOP_SWAP:
            case DragSwapPolicy.PLAN_TOP_CELL_SWAP:
            case DragSwapPolicy.PLAN_TOP_TO_CELL_EMPTY:
            case DragSwapPolicy.PLAN_CANCEL:
            default:
                return CARRY_KEEP_STILL;
        }
    }

    /**
     * Non-drag moves of a still task: swapping with main (tap) resumes;
     * flipping the top face, swapping the main side, exiting the
     * workspace, locking, and parking the task in the system
     * background all keep still (silent, no autoplay on return).
     * Only closing the task releases still without playing.
     */
    static final int MOVE_TAP_TO_MAIN = 1;
    static final int MOVE_TOP_FACE_FLIP = 2;
    static final int MOVE_MAIN_SIDE_SWAP = 3;
    static final int MOVE_EXIT_WORKSPACE = 4;
    static final int MOVE_LOCK_SCREEN = 5;
    static final int MOVE_TO_BACKGROUND = 6;
    static final int MOVE_CLOSE_TASK = 7;

    static int carryForMove(int move) {
        switch (move) {
            case MOVE_TAP_TO_MAIN:
                return CARRY_RESUME_TO_MAIN;
            case MOVE_TOP_FACE_FLIP:
            case MOVE_MAIN_SIDE_SWAP:
            case MOVE_EXIT_WORKSPACE:
            case MOVE_LOCK_SCREEN:
            case MOVE_TO_BACKGROUND:
                return CARRY_KEEP_STILL;
            case MOVE_CLOSE_TASK:
            default:
                return CARRY_RELEASE_NO_PLAY;
        }
    }

    /** Visibility patrols must never "repair" a deliberately hidden task. */
    static boolean visibilityRepairExempt(boolean still) {
        return still;
    }

    /**
     * Re-suppression after any transaction that can make the task
     * visible again (re-entry, main-side swap, face flip, drag settle,
     * adoption, heartbeat). Only a still task that the user is not
     * explicitly resuming gets re-hidden/re-paused; a live task and a
     * user resume must never be suppressed.
     */
    static boolean shouldReSuppress(boolean still, boolean userResuming) {
        return still && !userResuming;
    }

    /** Delayed re-suppress passes catching late system unhide/revive. */
    static final long[] RE_SUPPRESS_DELAYS_MS = {0L, 150L, 400L, 900L, 1800L};

    /** Outward dismiss / top horizontal dismiss are suppressed while still. */
    static boolean dismissSuppressed(boolean still) {
        return still;
    }
}
