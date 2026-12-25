package com.jiusis.mistep;

/** One leased request shared by file, broadcast and Settings transports. */
final class ZoomChannelState {
    static final class Request {
        final String command;
        final long modified;
        final String animationKey;

        Request(String command, long modified, long generation) {
            this.command = command;
            this.modified = modified;
            this.animationKey = command + "@" + generation;
        }
    }

    private final long started;
    private Request latest;
    private long generation;

    ZoomChannelState(long started) {
        this.started = started;
    }

    static String encode(String command, long modified) {
        return modified + "|" + command;
    }

    synchronized boolean offerEncoded(String encoded, long now) {
        if (encoded == null) return false;
        int separator = encoded.indexOf('|');
        if (separator < 1) return false; // A persistent value without a lease is unsafe to replay.
        try {
            return offer(encoded.substring(separator + 1),
                    Long.parseLong(encoded.substring(0, separator)), now);
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    synchronized boolean offer(String command, long modified, long now) {
        if (command == null || modified < started || modified > now
                || now - modified > ZoomCommand.ACTIVE_TIMEOUT_MS) return false;
        String value = command.trim();
        if (!valid(value, modified, now)) return false;
        if (latest != null && modified <= latest.modified) return false;
        if (latest == null || !latest.command.equals(value)
                || now - latest.modified > ZoomCommand.ACTIVE_TIMEOUT_MS) generation++;
        latest = new Request(value, modified, generation);
        return true;
    }

    synchronized Request current(long now) {
        if (latest == null || now < latest.modified
                || now - latest.modified > ZoomCommand.ACTIVE_TIMEOUT_MS) {
            return new Request("1 0 0", now, generation);
        }
        return latest;
    }

    private boolean valid(String value, long modified, long now) {
        if (value.startsWith("anim")) {
            return ZoomAnimCommand.parse(value, modified, started, now) != null;
        }
        String[] parts = value.split("\\s+");
        // 4th token is the main width factor (1000416+); rejecting
        // it here dropped every steady zoom lease, so magnification
        // expired 15s after entry and the main app enlarged/cropped
        // with the status bar exposed (1000419 K50 repro).
        // 5th token "force" (1000470) must pass: rejecting it
        // here meant the forced corner reassert never became
        // latest, WM dedupe swallowed the plain tuple, and the
        // shade-stomped radius was never rewritten (1000471).
        if (parts.length < 1 || parts.length > 5) return false;
        if (parts.length == 5 && !"force".equals(parts[4])) return false;
        try {
            float scale = Float.parseFloat(parts[0]);
            float y = parts.length > 1 ? Float.parseFloat(parts[1]) : 0f;
            float x = parts.length > 2 ? Float.parseFloat(parts[2]) : 0f;
            float wf = parts.length > 3 ? Float.parseFloat(parts[3]) : 1f;
            return Float.isFinite(scale) && scale > 0f && scale <= 1f
// ★重要代码（2026-12-25 大石头定）：zoom校验放行负offset（主窗在左推全屏跟手，1000638黑带修复），删改前必须提醒他
                    // 1000638: offsets may be negative. Main-on-left
                    // push -1 -> -2 seam-anchors the fitted picture
                    // to the right edge while fitScale blends to 1,
                    // so mainOffsetX goes negative mid-gesture
                    // (1200px panel: -30..-6 at stage -1.2..-1.9)
                    // while the mirrored main-on-right face stays
                    // positive. Requiring x >= 0 rejected every
                    // bad-face motion frame here: content froze at
                    // the six-cell geometry and jumped at settle
                    // (offsetX back to 0). Mirror face followed.
                    && Float.isFinite(y) && y >= -10000f && y <= 10000f
                    && Float.isFinite(x) && x >= -10000f && x <= 10000f
                    && Float.isFinite(wf) && wf >= 1f && wf <= 1.6f;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }
}
