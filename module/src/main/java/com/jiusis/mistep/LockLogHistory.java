package com.jiusis.mistep;

/** v1.0.52: persistent diagnostic history. The in-memory event ring
 * died with the SystemUI/system_server process, so an occasional
 * lock-screen freeze left nothing to capture after a reboot. History
 * lines are appended to disk (rotated, age-pruned) and survive process
 * death and reboot; they contain state flags only, never app content,
 * credentials or input. Pure text logic so it is unit-testable. */
final class LockLogHistory {
    private LockLogHistory() {}

    static final long MAX_AGE_MS = 7L * 24 * 3600 * 1000;
    static final int MAX_CHARS = 512 * 1024;

    /** Drop lines older than maxAge (by their epochMs= prefix; lines
     * without a parseable timestamp are kept only if a newer kept line
     * precedes them, so headers do not resurrect ancient history),
     * then keep at most the newest maxChars, aligned to a line start. */
    static String prune(String text, long nowMs, long maxAgeMs, int maxChars) {
        if (text == null || text.isEmpty()) return "";
        long cutoff = nowMs - maxAgeMs;
        StringBuilder kept = new StringBuilder();
        boolean seenFresh = false;
        for (String line : text.split("\n", -1)) {
            if (line.isEmpty()) continue;
            long epoch = epochMs(line);
            if (epoch >= 0 && epoch < cutoff) continue;
            if (epoch >= 0) seenFresh = true;
            else if (!seenFresh) continue;
            kept.append(line).append('\n');
        }
        String result = kept.toString();
        if (result.length() > maxChars) {
            int start = result.length() - maxChars;
            int newline = result.indexOf('\n', start);
            result = newline < 0 ? "" : result.substring(newline + 1);
        }
        return result;
    }

    static long epochMs(String line) {
        if (!line.startsWith("epochMs=")) return -1;
        int end = line.indexOf(' ', 8);
        if (end < 0) return -1;
        try { return Long.parseLong(line.substring(8, end)); }
        catch (NumberFormatException bad) { return -1; }
    }

    /** Lines worth handing to the user for a lock freeze: lock diag,
     * lifecycle, process starts and unlock reconcile, newest last,
     * bounded so clipboard/share intents stay small. */
    static String filterLockLines(String text, int maxChars) {
        if (text == null || text.isEmpty()) return "";
        StringBuilder kept = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            String low = line.toLowerCase(java.util.Locale.ROOT);
            if (low.contains("lock diag") || low.contains("lifecycle")
                    || low.contains("process_context_ready")
                    || low.contains("retained") || low.contains("unlock")
                    || low.contains("keyguard") || low.contains("reconcile")
                    || low.contains("chrome restored")
                    || low.contains("side page diag") || low.contains("lock segment")
                    || low.contains("stuck")) {
                kept.append(line).append('\n');
            }
        }
        String result = kept.toString();
        if (result.length() > maxChars) {
            int start = result.length() - maxChars;
            int newline = result.indexOf('\n', start);
            result = newline < 0 ? "" : result.substring(newline + 1);
        }
        return result;
    }
}
