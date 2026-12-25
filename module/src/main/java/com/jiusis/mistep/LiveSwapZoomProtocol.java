package com.jiusis.mistep;

/** Exact, permission-protected SystemUI/WMS handshake for one live layout handoff. */
final class LiveSwapZoomProtocol {
    static final String APPLY = "com.jiusis.mistep.ZOOM64";
    static final String ACK = "com.jiusis.mistep.ZOOM64_ACK";
    static final String PERMISSION = "android.permission.WRITE_SECURE_SETTINGS";
    static final String GENERATION = "generation";
    static final String SCALE = "scaleBits", X = "xBits", Y = "yBits";
    static final String ISSUED = "issuedAt";
    /** Unapplied current WMS magnification operations to merge last into Shell finish. */
    static final String FINISH_REPLAY = "finishReplay";
    static final String TRANSACTION = "transactionId", COMMITTED = "committed", ERROR = "error";
    static final long REQUEST_TIMEOUT_MS = 1500L;

    static boolean valid(long generation, float scale, float x, float y, long issued, long now) {
        return generation > 0L && Float.isFinite(scale) && scale > 0f && scale <= 1f
// ★重要代码（2026-12-25 大石头定）：zoom校验放行负offset（主窗在左推全屏跟手，1000638黑带修复），删改前必须提醒他
                // 1000638: negative offsets legitimate (see
                // ZoomChannelState); bound magnitude only.
                && Float.isFinite(x) && x >= -10000f && x <= 10000f
                && Float.isFinite(y) && y >= -10000f && y <= 10000f
                && issued > 0L && issued <= now && now - issued <= REQUEST_TIMEOUT_MS;
    }

    private LiveSwapZoomProtocol() {}
}
