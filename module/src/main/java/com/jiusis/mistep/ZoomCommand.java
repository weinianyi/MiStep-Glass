package com.jiusis.mistep;

/** Reject stale active requests after boot or loss of the SystemUI host. */
final class ZoomCommand {
    static final long ACTIVE_TIMEOUT_MS = 15_000L;

    private ZoomCommand() {}

    static float[] read(String line, long modified, long started, long now) {
        if (line == null || line.trim().isEmpty()) return identity();
        try {
            String[] parts = line.trim().split("\\s+");
            float scale = Float.parseFloat(parts[0]);
            float offsetY = parts.length > 1 ? Float.parseFloat(parts[1]) : 0f;
            float offsetX = parts.length > 2 ? Float.parseFloat(parts[2]) : 0f;
            // Optional 4th token: main logical-width factor (>1
            // only in the side-docked adaptive state). The status
            // bar surface is stretched by it so its right cluster
            // lands on the widened frame edge instead of leaving
            // a gap. Older 3-token commands mean factor 1.
            float widthFactor = parts.length > 3 ? Float.parseFloat(parts[3]) : 1f;
            if (!Float.isFinite(scale) || !Float.isFinite(offsetY) || !Float.isFinite(offsetX)
                    || !Float.isFinite(widthFactor)
                    || scale <= 0f || scale > 1f
                    // 1000638: negative offsets are legitimate
                    // (main-on-left push to fullscreen, see
                    // ZoomChannelState); bound magnitude only.
// ★重要代码（2026-12-25 大石头定）：zoom校验放行负offset（主窗在左推全屏跟手，1000638黑带修复），删改前必须提醒他
                    || offsetY < -10000f || offsetY > 10000f
                    || offsetX < -10000f || offsetX > 10000f
                    || widthFactor < 1f || widthFactor > 1.6f) {
                return identity();
            }
            if (scale == 1f) return identity();
            if (modified < started || now - modified > ACTIVE_TIMEOUT_MS) {
                return identity();
            }
            boolean force = parts.length > 4 && "force".equals(parts[4]);
            return force ? new float[]{scale, offsetY, offsetX, widthFactor, 1f}
                    : new float[]{scale, offsetY, offsetX, widthFactor};
        } catch (NumberFormatException invalid) {
            return identity();
        }
    }

    private static float[] identity() {
        return new float[]{1f, 0f, 0f, 1f};
    }
}
