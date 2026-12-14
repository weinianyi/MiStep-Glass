package com.jiusis.mistep;

/**
 * Still (静止) state machine: entry gates, dual-badge actions, tap
 * semantics, MediaSession pause/play pairing, and state-follows-task
 * carry across every drag plan / move (side<->side, side<->top,
 * drag-to-main, top face flip, main-side swap, exit, lock).
 */
public final class StillPolicyTest {
    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
    }

    public static void main(String[] args) {
        // Entry only from a settled occupied binding.
        check(StillPolicy.canEnter(true, false, false, false, false, false, false, false),
                "settled occupied can enter still");
        check(!StillPolicy.canEnter(false, false, false, false, false, false, false, false),
                "empty cannot enter");
        check(!StillPolicy.canEnter(true, true, false, false, false, false, false, false),
                "carrier cannot enter");
        check(!StillPolicy.canEnter(true, false, true, false, false, false, false, false),
                "parked cannot enter");
        check(!StillPolicy.canEnter(true, false, false, true, false, false, false, false),
                "frozen cannot enter");
        check(!StillPolicy.canEnter(true, false, false, false, true, false, false, false),
                "promoting cannot enter");
        check(!StillPolicy.canEnter(true, false, false, false, false, true, false, false),
                "launching cannot enter");
        check(!StillPolicy.canEnter(true, false, false, false, false, false, true, false),
                "closing cannot enter");
        check(!StillPolicy.canEnter(true, false, false, false, false, false, false, true),
                "already still cannot re-enter");

        // Dual badges: left toggles enter/resume, right close unchanged.
        check(StillPolicy.leftBadgeAction(false) == StillPolicy.BADGE_ENTER_STILL,
                "live long-press left badge enters still");
        check(StillPolicy.leftBadgeAction(true) == StillPolicy.BADGE_RESUME_IN_PLACE,
                "still long-press left badge resumes in place");

        // Tap: live swaps, still cancels and swaps into main.
        check(StillPolicy.tapAction(false) == StillPolicy.TAP_SWAP_TO_MAIN,
                "live tap swaps to main");
        check(StillPolicy.tapAction(true) == StillPolicy.TAP_RESUME_AND_SWAP,
                "still tap resumes and swaps to main");

        // MediaSession pairing: never start what we did not pause.
        check(StillPolicy.shouldPlayOnResume(true, true),
                "paused by us while playing -> play on resume");
        check(!StillPolicy.shouldPlayOnResume(true, false),
                "not playing at enter -> no play");
        check(!StillPolicy.shouldPlayOnResume(false, true),
                "not paused by us -> no play");
        check(!StillPolicy.shouldPlayOnResume(false, false),
                "untouched session -> no play");
        check(StillPolicy.shouldPauseOnEnter(true, true),
                "playing session with pause action -> pause");
        check(!StillPolicy.shouldPauseOnEnter(false, true),
                "already paused session -> no pause command");
        check(!StillPolicy.shouldPauseOnEnter(true, false),
                "no pause action -> no pause command");

        // Drag carry: state follows the task into any small window.
        check(StillPolicy.carryForDragPlan(DragSwapPolicy.PLAN_SIDE_SIDE)
                == StillPolicy.CARRY_KEEP_STILL, "side<->side keeps still");
        check(StillPolicy.carryForDragPlan(DragSwapPolicy.PLAN_CELL_TO_TOP_EMPTY)
                == StillPolicy.CARRY_KEEP_STILL, "cell->empty top keeps still");
        check(StillPolicy.carryForDragPlan(DragSwapPolicy.PLAN_CELL_TOP_SWAP)
                == StillPolicy.CARRY_KEEP_STILL, "cell<->top keeps still");
        check(StillPolicy.carryForDragPlan(DragSwapPolicy.PLAN_TOP_CELL_SWAP)
                == StillPolicy.CARRY_KEEP_STILL, "top<->cell keeps still");
        check(StillPolicy.carryForDragPlan(DragSwapPolicy.PLAN_TOP_TO_CELL_EMPTY)
                == StillPolicy.CARRY_KEEP_STILL, "top->empty cell keeps still");
        check(StillPolicy.carryForDragPlan(DragSwapPolicy.PLAN_CANCEL)
                == StillPolicy.CARRY_KEEP_STILL, "cancelled drop keeps still");
        check(StillPolicy.carryForDragPlan(DragSwapPolicy.PLAN_SIDE_TO_MAIN)
                == StillPolicy.CARRY_RESUME_TO_MAIN, "side->main resumes");
        check(StillPolicy.carryForDragPlan(DragSwapPolicy.PLAN_TOP_TO_MAIN)
                == StillPolicy.CARRY_RESUME_TO_MAIN, "top->main resumes");

        // Non-drag moves.
        check(StillPolicy.carryForMove(StillPolicy.MOVE_TAP_TO_MAIN)
                == StillPolicy.CARRY_RESUME_TO_MAIN, "tap to main resumes");
        check(StillPolicy.carryForMove(StillPolicy.MOVE_TOP_FACE_FLIP)
                == StillPolicy.CARRY_KEEP_STILL, "top face flip keeps still");
        check(StillPolicy.carryForMove(StillPolicy.MOVE_MAIN_SIDE_SWAP)
                == StillPolicy.CARRY_KEEP_STILL, "left/right swap keeps still");
        check(StillPolicy.carryForMove(StillPolicy.MOVE_EXIT_WORKSPACE)
                == StillPolicy.CARRY_KEEP_STILL, "exit keeps still, no sound burst");
        check(StillPolicy.carryForMove(StillPolicy.MOVE_LOCK_SCREEN)
                == StillPolicy.CARRY_KEEP_STILL, "lock keeps still, no autoplay");
        check(StillPolicy.carryForMove(StillPolicy.MOVE_TO_BACKGROUND)
                == StillPolicy.CARRY_KEEP_STILL, "parked background keeps still");
        check(StillPolicy.carryForMove(StillPolicy.MOVE_CLOSE_TASK)
                == StillPolicy.CARRY_RELEASE_NO_PLAY, "close releases without play");

        // Patrol exemption and dismiss suppression only while still.
        check(StillPolicy.visibilityRepairExempt(true), "still exempt from repair");
        check(!StillPolicy.visibilityRepairExempt(false), "live not exempt");
        check(StillPolicy.dismissSuppressed(true), "still suppresses dismiss");
        check(!StillPolicy.dismissSuppressed(false), "live dismiss unchanged");

        // v1.0.41 re-suppression: system revives hidden still tasks on
        // re-entry / left-right swap; only still + not user-resuming.
        check(StillPolicy.shouldReSuppress(true, false),
                "still task re-suppressed after re-visibility");
        check(!StillPolicy.shouldReSuppress(true, true),
                "user resume never re-suppressed");
        check(!StillPolicy.shouldReSuppress(false, false),
                "live task never suppressed");
        check(!StillPolicy.shouldReSuppress(false, true),
                "live resume untouched");
        check(StillPolicy.RE_SUPPRESS_DELAYS_MS.length >= 3
                && StillPolicy.RE_SUPPRESS_DELAYS_MS[0] == 0L,
                "re-suppress starts immediately with delayed passes");

        // v1.0.42 uid audio suppression: only application uids, and
        // AppOps restore returns exactly the previous mode (an app
        // the user already muted stays muted, untouched ops stay).
        check(StillAudio.muteableUid(10123), "app uid muteable");
        check(!StillAudio.muteableUid(1000), "system uid never muted");
        check(!StillAudio.muteableUid(0), "root uid never muted");
        check(!StillAudio.muteableUid(-1), "invalid uid never muted");
        check(StillAudio.restoreMode(0, 1) == 0,
                "allowed -> ignored restores allowed");
        check(StillAudio.restoreMode(3, 1) == 3,
                "default -> ignored restores default");
        check(StillAudio.restoreMode(1, 1) == -1,
                "already ignored stays ignored, untouched");
        check(StillAudio.restoreMode(0, 0) == -1,
                "op no longer ignored, untouched");

        // v1.0.45 vsync clock: fraction clamped, exact endpoints.
        check(VsyncAnim.fraction(1_000_000L, 1_000_000L, 420L) == 0f,
                "vsync fraction starts at 0");
        check(VsyncAnim.fraction(0L, 210_000_000L, 420L) == 0.5f,
                "vsync fraction midpoint");
        check(VsyncAnim.fraction(0L, 999_000_000L, 420L) == 1f,
                "vsync fraction clamps to 1");
        check(VsyncAnim.fraction(0L, 0L, 0L) == 1f,
                "zero duration completes immediately");

        System.out.println("StillPolicyTest OK");
    }
}
