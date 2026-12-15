package com.jiusis.mistep;

import java.util.Arrays;
import java.util.Collections;

/** v1.0.53 desktop icon click: pop into main, NO swap, cell emptied. */
public final class DesktopIconPromotionPolicyTest {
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
        DesktopIconPromotionPolicy.Decision d = DesktopIconPromotionPolicy.decide(
                true, false, Collections.singletonList(side(2, false, 0, 0)));
        check(d.action == DesktopIconPromotionPolicy.SIDE, "current page side pops to main");
        check(!d.previousMainToCell, "no swap: previous main never enters cell");
        check(d.cellEmptied, "cell emptied after pop");

        d = DesktopIconPromotionPolicy.decide(
                true, false, Collections.singletonList(side(9, false, 2, 0)));
        check(d.action == DesktopIconPromotionPolicy.SIDE && d.candidate.needsPageSwitch()
                && !d.previousMainToCell && d.cellEmptied, "non-current page pops, no swap");

        d = DesktopIconPromotionPolicy.decide(
                true, false, Collections.singletonList(side(3, true, 1, 0)));
        check(d.action == DesktopIconPromotionPolicy.SIDE && d.candidate.still
                && !d.previousMainToCell, "still side pops, no swap");

        d = DesktopIconPromotionPolicy.decide(true, false, Collections.singletonList(
                new NotificationPromotionPolicy.Candidate(
                        5, true, true, false, false, false, true, 6,
                        true, true, true, false, -1, 0)));
        check(d.action == DesktopIconPromotionPolicy.TOP && !d.previousMainToCell
                && d.cellEmptied, "top still pops, no swap");

        check(DesktopIconPromotionPolicy.decide(false, false,
                Collections.singletonList(side(2, false, 0, 0))).action
                == DesktopIconPromotionPolicy.NONE, "exited workspace native");
        check(DesktopIconPromotionPolicy.decide(true, true,
                Collections.singletonList(side(2, false, 0, 0))).action
                == DesktopIconPromotionPolicy.NONE, "busy native");
        check(DesktopIconPromotionPolicy.decide(true, false,
                Arrays.asList(side(2, false, 0, 0), side(6, false, 1, 0))).action
                == DesktopIconPromotionPolicy.NONE, "ambiguous same package native");
        check(DesktopIconPromotionPolicy.decide(true, false, Collections.singletonList(
                new NotificationPromotionPolicy.Candidate(
                        2, false, true, false, false, true, false, 6,
                        true, true, true, true, 0, 0))).action
                == DesktopIconPromotionPolicy.NONE, "carrier native");
        check(DesktopIconPromotionPolicy.decide(true, false, Collections.singletonList(
                new NotificationPromotionPolicy.Candidate(
                        2, false, true, false, true, false, false, 6,
                        true, true, true, true, 0, 0))).action
                == DesktopIconPromotionPolicy.NONE, "frozen native");
        check(DesktopIconPromotionPolicy.decide(true, false, Collections.singletonList(
                new NotificationPromotionPolicy.Candidate(
                        2, false, true, true, false, false, false, 6,
                        true, true, true, true, 0, 0))).action
                == DesktopIconPromotionPolicy.NONE, "parked native");
        check(DesktopIconPromotionPolicy.decide(true, false, Collections.singletonList(
                new NotificationPromotionPolicy.Candidate(
                        2, false, true, false, false, false, false, 1,
                        true, true, true, true, 0, 0))).action
                == DesktopIconPromotionPolicy.NONE, "fullscreen native");
        check(DesktopIconPromotionPolicy.decide(true, false, Collections.singletonList(
                new NotificationPromotionPolicy.Candidate(
                        2, false, true, false, false, false, false, 6,
                        true, false, true, true, 0, 0))).action
                == DesktopIconPromotionPolicy.NONE, "other user native");
        check(DesktopIconPromotionPolicy.decide(true, false, Collections.emptyList()).action
                == DesktopIconPromotionPolicy.NONE, "not in cell native launch");

        System.out.println("DesktopIconPromotionPolicy: " + checks + " checks passed");
    }
}
