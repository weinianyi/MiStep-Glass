package com.jiusis.mistep;

public final class LockLogHistoryTest {
    private static int checks;

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
    }

    public static void main(String[] args) {
        long now = 1_800_000_000_000L;
        long day = 24L * 3600 * 1000;
        String text = "header without timestamp\n"
                + "epochMs=" + (now - 8 * day) + " elapsedMs=1 lock diag stage=screen-off\n"
                + "epochMs=" + (now - day) + " elapsedMs=2 lock diag stage=screen-on\n"
                + "epochMs=" + now + " elapsedMs=3 side page diag offset=1\n";
        String pruned = LockLogHistory.prune(text, now, LockLogHistory.MAX_AGE_MS, 1 << 20);
        check(!pruned.contains("screen-off"), "older than 7 days pruned");
        check(pruned.contains("screen-on"), "recent line kept");
        check(!pruned.contains("header"), "stale header dropped");
        check(pruned.endsWith("\n"), "prune keeps line endings");

        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 2000; i++)
            big.append("epochMs=").append(now).append(" line-").append(i).append('\n');
        String capped = LockLogHistory.prune(big.toString(), now,
                LockLogHistory.MAX_AGE_MS, 4096);
        check(capped.length() <= 4096, "size cap honoured");
        check(capped.contains("line-1999"), "newest survives cap");
        check(capped.startsWith("epochMs="), "cap aligns to line start");

        check(LockLogHistory.prune("", now, 1, 10).isEmpty(), "empty prune");
        check(LockLogHistory.epochMs("epochMs=123 x") == 123, "epoch parse");
        check(LockLogHistory.epochMs("nope") == -1, "epoch missing");

        String mixed = "epochMs=1 zoom trigger written: x\n"
                + "epochMs=2 lock diag stage=user-present retained=true\n"
                + "epochMs=3 LIFECYCLE action=android.intent.action.SCREEN_ON\n"
                + "epochMs=4 pill touch down\n"
                + "epochMs=5 unlock chrome restored reason=force\n";
        String filtered = LockLogHistory.filterLockLines(mixed, 1 << 20);
        check(filtered.contains("lock diag"), "lock diag kept in filter");
        check(filtered.contains("LIFECYCLE"), "lifecycle kept in filter");
        check(filtered.contains("chrome restored"), "chrome kept in filter");
        check(!filtered.contains("pill touch"), "noise dropped from filter");
        check(LockLogHistory.filterLockLines(mixed, 40).length() <= 40,
                "filter bounded for clipboard");
        System.out.println("LockLogHistory: " + checks + " checks passed");
    }
}
