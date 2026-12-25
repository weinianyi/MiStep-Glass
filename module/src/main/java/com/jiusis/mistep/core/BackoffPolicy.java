package com.jiusis.mistep.core;

/**
 * Pure timing rules replacing the fixed-rate polling and the fixed
 * 3-try rotation cleanup (audit P1-4 / P2-12). Callers own the actual
 * sleeping/scheduling and the screen-state query.
 */
public final class BackoffPolicy {

    private BackoffPolicy() {}

    // ---- zoom channel safety poll (events are the primary path) ----

    public static final long POLL_MIN_MS = 250L;
    public static final long POLL_MAX_MS = 30_000L;
    /** Re-check cadence while the screen is off; no channel reads happen. */
    public static final long POLL_SCREEN_OFF_MS = 30_000L;

    /**
     * Next safety-poll delay. A changed value resets to the minimum so
     * a burst of writes is followed closely; an unchanged value doubles
     * up to the cap. Screen off parks at a slow re-check instead of
     * waking 4-5x per second all night.
     */
    public static long nextPollDelayMs(long currentDelayMs, boolean changed,
            boolean interactive) {
        if (!interactive) return POLL_SCREEN_OFF_MS;
        if (changed || currentDelayMs < POLL_MIN_MS) return POLL_MIN_MS;
        return Math.min(POLL_MAX_MS, currentDelayMs * 2L);
    }

    // ---- rotation lease orphan / inactive cleanup retry ----

    /** Total retry budget for one cleanup episode (audit: 10 seconds). */
    public static final long ROTATION_CLEANUP_BUDGET_MS = 10_000L;
    private static final long[] ROTATION_RETRY_DELAYS_MS =
            {400L, 800L, 1_600L, 3_200L, 3_200L};

    /**
     * Delay before retry {@code attempt} (0-based), or -1 when the
     * budget is exhausted. The ledger is never deleted on exhaustion;
     * the caller logs and leaves the orphan for the next episode
     * (workspace exit / refresh), it just stops waking up for it.
     */
    public static long rotationRetryDelayMs(int attempt, long elapsedMs) {
        if (attempt < 0 || elapsedMs >= ROTATION_CLEANUP_BUDGET_MS) return -1L;
        long delay = ROTATION_RETRY_DELAYS_MS[
                Math.min(attempt, ROTATION_RETRY_DELAYS_MS.length - 1)];
        return elapsedMs + delay > ROTATION_CLEANUP_BUDGET_MS
                ? ROTATION_CLEANUP_BUDGET_MS - elapsedMs
                : delay;
    }
}
