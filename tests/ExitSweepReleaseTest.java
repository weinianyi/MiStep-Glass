package com.jiusis.mistep;

import java.util.ArrayList;
import java.util.List;

public final class ExitSweepReleaseTest {
    public static void main(String[] args) {
        int checks = 0;
        Object tokenA = new Object(), tokenB = new Object();
        Object leashA = new Object(), parentA = new Object(), backing = new Object();
        Object stroke = new Object(), viewport = new Object(), carrier = new Object();
        Object leashB = new Object();
        List<MiStepExitSweep.Row> rows = new ArrayList<>(List.of(
                new MiStepExitSweep.Row(1, "parent", parentA, 10, tokenA),
                new MiStepExitSweep.Row(1, "leash", leashA, 10, tokenA),
                new MiStepExitSweep.Row(1, "backing", backing, -1, null),
                new MiStepExitSweep.Row(1, "stroke", stroke, -1, null),
                new MiStepExitSweep.Row(2, "leash", leashB, 20, tokenB),
                new MiStepExitSweep.Row(2, "carrier", carrier, 20, null),
                new MiStepExitSweep.Row(-1, "viewport", viewport, -1, null)));

        // Release removes only that task's task-bound rows; backing/
        // stroke/viewport stay swept against the exit ghost.
        List<MiStepExitSweep.Row> removed =
                MiStepExitSweep.removeForRelease(rows, 1, 10, tokenA);
        check(removed.size() == 2); checks++;
        check(rows.size() == 5); checks++;
        check(rows.stream().anyMatch(r -> r.surface == backing)); checks++;
        check(rows.stream().anyMatch(r -> r.surface == viewport)); checks++;
        check(rows.stream().noneMatch(r -> r.surface == leashA)); checks++;

        // Wrong token removes nothing.
        check(MiStepExitSweep.removeForRelease(rows, 2, 20, tokenA).size() == 1);
        checks++; // carrier row of same taskId still owned by release
        check(rows.stream().anyMatch(r -> r.surface == leashB)); checks++;

        // Failure restores exactly the removed rows, once.
        check(MiStepExitSweep.restore(rows, removed) == 2); checks++;
        check(MiStepExitSweep.restore(rows, removed) == 0); checks++;
        check(rows.stream().anyMatch(r -> r.surface == leashA)); checks++;

        // stillBound: retained bound, parked bound, released/cleared not.
        MiStepExitSweep.Row leashRow = new MiStepExitSweep.Row(1, "leash", leashA, 10, tokenA);
        check(MiStepExitSweep.stillBound(leashRow, true, false, false, 10, -1,
                tokenA, tokenA, true)); checks++;
        check(MiStepExitSweep.stillBound(leashRow, true, true, false, 10, -1,
                tokenA, null, true)); checks++; // parked: controller detached on purpose
        check(!MiStepExitSweep.stillBound(leashRow, true, false, false, 10, -1,
                tokenA, null, true)); checks++; // native fullscreen took it
        check(!MiStepExitSweep.stillBound(leashRow, false, false, false, -1, -1,
                null, null, true)); checks++; // slot cleared after release
        check(!MiStepExitSweep.stillBound(leashRow, true, false, false, 11, -1,
                tokenB, tokenB, true)); checks++; // slot reused by another task
        check(MiStepExitSweep.stillBound(leashRow, true, false, false, 10, -1,
                tokenA, null, false)); checks++; // unreadable controller: ghost-safe

        // Workspace rows always bound; carrier follows carrier identity.
        check(MiStepExitSweep.stillBound(
                new MiStepExitSweep.Row(-1, "viewport", viewport, -1, null),
                false, false, false, -1, -1, null, null, true)); checks++;
        MiStepExitSweep.Row carrierRow =
                new MiStepExitSweep.Row(2, "carrier-live", carrier, 20, null);
        check(MiStepExitSweep.stillBound(carrierRow, true, false, true, 20, 20,
                null, null, true)); checks++;
        check(!MiStepExitSweep.stillBound(carrierRow, false, false, false, -1, -1,
                null, null, true)); checks++;

        // Release queue: serial order, dedupe by token, native upgrade.
        MiStepExitSweep.ReleaseQueue<String> queue = new MiStepExitSweep.ReleaseQueue<>();
        check(queue.offer("s1", 1, 10, tokenA, false) != null); checks++;
        check(queue.offer("s2", 2, 20, tokenB, false) != null); checks++;
        check(queue.offer("s1", 1, 10, tokenA, true).nativeFullscreen); checks++;
        check(queue.size() == 2); checks++;
        check(queue.containsNative(1, 10, tokenA)); checks++;
        check(!queue.containsNative(2, 20, tokenB)); checks++;
        check(queue.peek().taskId == 10); checks++;
        check(queue.poll().taskId == 10); checks++;
        check(queue.poll().taskId == 20); checks++;
        check(queue.isEmpty() && queue.poll() == null); checks++;
        check(queue.offer("s3", 3, 30, null, true) == null); checks++;

        System.out.println("ExitSweepRelease checks=" + checks + " passed");
    }
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
}
