package com.jiusis.mistep;

import java.util.Arrays;
import java.util.Collections;

/** v1.0.50 notification-click promotion target selection. */
public final class NotificationPromotionPolicyTest {
    private static int checks;

    private static void check(boolean v, String n) {
        if (!v) throw new AssertionError(n);
        checks++;
    }

    private static NotificationPromotionPolicy.Candidate side(
            int index, boolean still, int page, int currentPage) {
        return new NotificationPromotionPolicy.Candidate(
                index, false, true, false, false, false, still, 6,
                true, true, true, !still, page, currentPage);
    }

    public static void main(String[] args) {
        // Current-page side cell promotes.
        NotificationPromotionPolicy.Decision d = NotificationPromotionPolicy.decide(
                true, false, Collections.singletonList(side(2, false, 0, 0)));
        check(d.action == NotificationPromotionPolicy.SIDE && !d.candidate.needsPageSwitch(),
                "current page side promotes");

        // Non-current page (physical index beyond the viewport) promotes
        // and flags the page switch.
        d = NotificationPromotionPolicy.decide(
                true, false, Collections.singletonList(side(9, false, 2, 0)));
        check(d.action == NotificationPromotionPolicy.SIDE && d.candidate.needsPageSwitch(),
                "non-current page promotes with page switch");

        // Still cell: hidden surface is normal, still promotes.
        d = NotificationPromotionPolicy.decide(
                true, false, Collections.singletonList(side(3, true, 1, 0)));
        check(d.action == NotificationPromotionPolicy.SIDE && d.candidate.still
                && d.candidate.needsPageSwitch(), "still non-current promotes");

        // Top window, including still / hidden face.
        d = NotificationPromotionPolicy.decide(true, false, Collections.singletonList(
                new NotificationPromotionPolicy.Candidate(
                        5, true, true, false, false, false, true, 6,
                        true, true, true, false, -1, 0)));
        check(d.action == NotificationPromotionPolicy.TOP && !d.candidate.needsPageSwitch(),
                "top still promotes");

        // Exited workspace / busy: native dispatch untouched.
        check(NotificationPromotionPolicy.decide(
                false, false, Collections.singletonList(side(2, false, 0, 0))).action
                == NotificationPromotionPolicy.NONE, "exited workspace bypass");
        check(NotificationPromotionPolicy.decide(
                true, true, Collections.singletonList(side(2, false, 0, 0))).action
                == NotificationPromotionPolicy.NONE, "busy bypass");

        // Ambiguous same-package tasks stay native.
        check(NotificationPromotionPolicy.decide(true, false,
                Arrays.asList(side(2, false, 0, 0), side(6, false, 1, 0))).action
                == NotificationPromotionPolicy.NONE, "ambiguous bypass");

        // Wrong package / user / parked / frozen / carrier / mode1 bypass.
        check(NotificationPromotionPolicy.decide(true, false, Collections.singletonList(
                new NotificationPromotionPolicy.Candidate(
                        2, false, true, false, false, false, false, 6,
                        false, true, true, true, 0, 0))).action
                == NotificationPromotionPolicy.NONE, "other package bypass");
        check(NotificationPromotionPolicy.decide(true, false, Collections.singletonList(
                new NotificationPromotionPolicy.Candidate(
                        2, false, true, false, false, false, false, 6,
                        true, false, true, true, 0, 0))).action
                == NotificationPromotionPolicy.NONE, "other user bypass");
        check(NotificationPromotionPolicy.decide(true, false, Collections.singletonList(
                new NotificationPromotionPolicy.Candidate(
                        2, false, true, true, false, false, false, 6,
                        true, true, true, true, 0, 0))).action
                == NotificationPromotionPolicy.NONE, "parked bypass");
        check(NotificationPromotionPolicy.decide(true, false, Collections.singletonList(
                new NotificationPromotionPolicy.Candidate(
                        2, false, true, false, true, false, false, 6,
                        true, true, true, true, 0, 0))).action
                == NotificationPromotionPolicy.NONE, "frozen bypass");
        check(NotificationPromotionPolicy.decide(true, false, Collections.singletonList(
                new NotificationPromotionPolicy.Candidate(
                        2, false, true, false, false, true, false, 6,
                        true, true, true, true, 0, 0))).action
                == NotificationPromotionPolicy.NONE, "carrier bypass");
        check(NotificationPromotionPolicy.decide(true, false, Collections.singletonList(
                new NotificationPromotionPolicy.Candidate(
                        2, false, true, false, false, false, false, 1,
                        true, true, true, true, 0, 0))).action
                == NotificationPromotionPolicy.NONE, "fullscreen bypass");
        check(NotificationPromotionPolicy.decide(true, false, Collections.emptyList()).action
                == NotificationPromotionPolicy.NONE, "no candidate bypass");

        System.out.println("NotificationPromotionPolicy: " + checks + " checks passed");
    }
}
