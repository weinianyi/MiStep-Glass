package com.jiusis.mistep;

import java.util.List;

/**
 * Notification target selection (v1.0.50): a notification click whose app
 * task lives in a side cell (any page), the top window, or a still cell
 * promotes that exact task to main and only then delivers the original
 * PendingIntent, so the deep link (chat/call page) is not lost. Anything
 * else keeps the native dispatch.
 */
final class NotificationPromotionPolicy {
    static final int NONE = 0, SIDE = 1, TOP = 2;

    static final class Candidate {
        final int slotIndex;
        final boolean top;
        final boolean occupied;
        final boolean parked;
        final boolean frozen;
        final boolean carrier;
        final boolean still;
        final int windowMode;
        final boolean pkgMatch;
        final boolean userMatch;
        final boolean controllerOwns;
        final boolean surfaceWritable;
        final int page;
        final int currentPage;

        Candidate(int slotIndex, boolean top, boolean occupied, boolean parked,
                  boolean frozen, boolean carrier, boolean still, int windowMode,
                  boolean pkgMatch, boolean userMatch, boolean controllerOwns,
                  boolean surfaceWritable, int page, int currentPage) {
            this.slotIndex = slotIndex;
            this.top = top;
            this.occupied = occupied;
            this.parked = parked;
            this.frozen = frozen;
            this.carrier = carrier;
            this.still = still;
            this.windowMode = windowMode;
            this.pkgMatch = pkgMatch;
            this.userMatch = userMatch;
            this.controllerOwns = controllerOwns;
            this.surfaceWritable = surfaceWritable;
            this.page = page;
            this.currentPage = currentPage;
        }

        boolean eligible() {
            // Still cells are deliberately hidden, so surfaceWritable may
            // legitimately be false; promotion resumes still first.
            // Top likewise may sit on the hidden face.
            return slotIndex > 0 && occupied && !parked && !frozen && !carrier
                    && windowMode == 6 && pkgMatch && userMatch && controllerOwns
                    && (surfaceWritable || still || top);
        }

        boolean needsPageSwitch() {
            return !top && page >= 0 && currentPage >= 0 && page != currentPage;
        }
    }

    static final class Decision {
        final int action;
        final Candidate candidate;

        Decision(int action, Candidate candidate) {
            this.action = action;
            this.candidate = candidate;
        }
    }

    private NotificationPromotionPolicy() {}

    /** Exactly one eligible task or no interception (ambiguous stays native). */
    static Decision decide(boolean sceneActive, boolean busy, List<Candidate> candidates) {
        if (!sceneActive || busy || candidates == null) return new Decision(NONE, null);
        Candidate match = null;
        for (Candidate candidate : candidates) {
            if (candidate == null || !candidate.eligible()) continue;
            if (match != null) return new Decision(NONE, null);
            match = candidate;
        }
        if (match == null) return new Decision(NONE, null);
        return new Decision(match.top ? TOP : SIDE, match);
    }
}
