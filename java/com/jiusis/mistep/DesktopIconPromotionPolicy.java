package com.jiusis.mistep;

import java.util.List;

/**
 * Desktop icon click (v1.0.53): the app hanging in a side cell (any
 * page), the top window, or a still cell pops straight into main.
 * There is NO swap: the previous main (Home/launcher) does not enter
 * the cell, the cell is emptied. This differs from a notification
 * click, which keeps swapping the previous main into the cell.
 */
final class DesktopIconPromotionPolicy {
    static final int NONE = 0, SIDE = 1, TOP = 2;

    static final class Decision {
        final int action;
        final NotificationPromotionPolicy.Candidate candidate;
        /** Always false: desktop icon promotion never swaps main into the cell. */
        final boolean previousMainToCell = false;
        /** The cell the app came from is emptied. */
        final boolean cellEmptied;

        Decision(int action, NotificationPromotionPolicy.Candidate candidate) {
            this.action = action;
            this.candidate = candidate;
            this.cellEmptied = action != NONE;
        }
    }

    private DesktopIconPromotionPolicy() {}

    /** Exactly one eligible task or no interception (ambiguous stays native). */
    static Decision decide(boolean sceneActive, boolean busy,
                           List<NotificationPromotionPolicy.Candidate> candidates) {
        NotificationPromotionPolicy.Decision base =
                NotificationPromotionPolicy.decide(sceneActive, busy, candidates);
        if (base.action == NotificationPromotionPolicy.NONE) return new Decision(NONE, null);
        return new Decision(base.action == NotificationPromotionPolicy.TOP ? TOP : SIDE,
                base.candidate);
    }
}
