package com.jiusis.mistep;

import java.util.Arrays;
import java.util.List;

import com.jiusis.mistep.core.BackoffPolicy;
import com.jiusis.mistep.core.HostCorePolicy;
import com.jiusis.mistep.core.MainTaskRegistry;
import com.jiusis.mistep.core.TaskIdentityPolicy;

/**
 * Pure-JVM behaviour self-check (gate D, 2026-12-20 audit P3-2).
 * No Android, no JUnit: tools/selfcheck.sh compiles every pure-logic
 * source (no android/androidx/xposed imports, incl. any future
 * *Policy/*Geometry/core classes) together with this file and runs it
 * before the APK build. A failure exits non-zero and stops the build.
 * Assertions pin user-decided semantics (paging wrap, still carry,
 * swipe regions, mirror geometry), not implementation details.
 */
public final class SelfCheckMain {
    private static int checks;

    private SelfCheckMain() {}

    public static void main(String[] args) {
        buildInfo();
        sidePaging();
        renderGeometry();
        sideDockGeometry();
        floatingBall();
        foldableGeometry();
        swipeRegions();
        stillPolicy();
        cornerGrab();
        dragSwap();
        taskAndDisplayPolicies();
        miscPolicies();
        corePolicies();
        workbenchTools();
        toolGrid();
        pushPullMotion1000473();
        audit1000481();
        incomingBaseline1000483();
        System.out.println("SELFCHECK OK checks=" + checks);
    }

    /** 1000483 self-swapping loop: after our own main/side
     *  swap the cell's new occupant must be a fresh baseline,
     *  never an external arrival; a top change inside the
     *  same task still counts. */
    private static void incomingBaseline1000483() {
        isTrue("1000483 occupant change not external",
                !IncomingActivityPolicy.topChangedForSameTask(
                        11, 22, "a/.Main", "b/.Main")
                        && !IncomingActivityPolicy.hadPreviousTopForSameTask(
                                11, 22, "a/.Main"));
        isTrue("1000483 same task top change external",
                IncomingActivityPolicy.topChangedForSameTask(
                        11, 11, "a/.Main", "a/.Call")
                        && IncomingActivityPolicy.hadPreviousTopForSameTask(
                                11, 11, "a/.Main"));
        isTrue("1000483 no baseline no arrival",
                !IncomingActivityPolicy.topChangedForSameTask(
                        -1, 11, null, "a/.Main")
                        && !IncomingActivityPolicy.topChangedForSameTask(
                                11, 11, "a/.Main", "a/.Main"));
        eq("1000483 occupant change no promote",
                IncomingActivityPolicy.NONE,
                IncomingActivityPolicy.decide(true, false, true, true,
                        true, 6,
                        IncomingActivityPolicy.topChangedForSameTask(
                                11, 22, "a/.Main", "b/.Main"),
                        IncomingActivityPolicy.hadPreviousTopForSameTask(
                                11, 22, "a/.Main"),
                        false, false));
    }

    private static void buildInfo() {
        // Build-injected constant must be the shipped versionCode;
        // tools/selfcheck.sh regenerates it from the manifest and
        // cross-checks the two, so drift fails before packaging.
        eq("versionCode", 1000652, BuildInfo.VERSION_CODE);
        // 1000648 user: app-icon rail must not change -- rail
        // height fixed from base notch at every panel height,
        // only the widget area above grows/shrinks.
        {
            TopBarGeometry railSix = new TopBarGeometry(1200, 410, 0,
                    2.75f, false, 0, false, true, 558);
            TopBarGeometry railFour = new TopBarGeometry(1200, 558, 0,
                    2.75f, false, 0, false, true, 558);
            TopBarGeometry railTwo = new TopBarGeometry(1200, 906, 0,
                    2.75f, false, 0, false, true, 558);
            isTrue("1000648 rail height fixed",
                    railSix.railHeight == railFour.railHeight
                            && railTwo.railHeight == railFour.railHeight);
            isTrue("1000648 rail bottom margin fixed",
                    410 - railSix.railTop - railSix.railHeight
                            == 906 - railTwo.railTop - railTwo.railHeight);
            // 1000648 Kuwo lyricInfo JSON unwrap (official
            // player lyrics, no online lookup).
            isTrue("1000648 lyricInfo json lyric field",
                    MediaLyrics.parse("{\"songName\":\"x\","
                            + "\"lyric\":\"[00:01.00]hello\\n"
                            + "[00:03.00]world\"}").hasLyrics());
            isTrue("1000648 lyricInfo json lineAt",
                    "hello".equals(MediaLyrics.parse(
                            "{\"lyric\":\"[00:01.00]hello\"}")
                            .lineAt(1500)));
            isTrue("1000648 lyricInfo no-lyric empty",
                    !MediaLyrics.parse(
                            "{\"noLyric\":true}").hasLyrics());
            // 1000650 Kuwo online source primary: rid pick
            // by title+artist+duration, lrclist to LRC.
            String kwSearch = "{\"abslist\":["
                    + "{\"ARTIST\":\"露可安\",\"DURATION\":\"181\","
                    + "\"MUSICRID\":\"MUSIC_500546627\","
                    + "\"SONGNAME\":\"尾巴\"},"
                    + "{\"ARTIST\":\"别人\",\"DURATION\":\"240\","
                    + "\"MUSICRID\":\"MUSIC_111\","
                    + "\"SONGNAME\":\"尾巴\"}]}";
            isTrue("1000650 kuwo rid pick",
                    "500546627".equals(MediaLyrics.kuwoPickRid(
                            kwSearch, "尾巴", "露可安", 181000)));
            isTrue("1000650 kuwo duration reject",
                    MediaLyrics.kuwoPickRid(kwSearch, "尾巴",
                            "露可安", 300000).isEmpty());
            isTrue("1000650 kuwo title mismatch empty",
                    MediaLyrics.kuwoPickRid(kwSearch, "不存在的歌",
                            "露可安", 181000).isEmpty());
            // 1000651 lyric source config + match scoring.
            LyricSourceConfig lc = new LyricSourceConfig();
            lc.enabled = false; lc.offsetMs = 1500;
            lc.customName = "我的源";
            lc.customUrl = "https://example.com/lrc?title={title}&artist={artist}";
            java.util.Collections.swap(lc.order, 0, 1);
            java.util.Collections.swap(lc.on, 0, 1);
            lc.on.set(lc.order.indexOf("lrclib"), false);
            LyricSourceConfig lc2 = LyricSourceConfig.parse(lc.serialize());
            isTrue("1000651 lyric config roundtrip",
                    !lc2.enabled && lc2.offsetMs == 1500
                    && "netease".equals(lc2.order.get(0))
                    && !lc2.on.get(lc2.order.indexOf("lrclib"))
                    && "我的源".equals(lc2.customName)
                    && lc2.activeOrder().isEmpty());
            lc2.enabled = true;
            isTrue("1000651 lyric active order",
                    "netease".equals(lc2.activeOrder().get(0))
                    && !lc2.activeOrder().contains("lrclib")
                    && lc2.activeOrder().contains("custom"));
            isTrue("1000651 custom url https gate",
                    !LyricSourceConfig.validCustomUrl("http://x.com/?t={title}")
                    && LyricSourceConfig.validCustomUrl("https://x.com/?t={title}"));
            isTrue("1000651 match clean title variants",
                    "尾巴".equals(MediaLyricMatch.cleanTitle("尾巴 (Live版)"))
                    && "露可安".equals(MediaLyricMatch.firstArtist("露可安/某人")));
            isTrue("1000651 match score version penalty",
                    MediaLyricMatch.score("尾巴", "露可安", "", 181000,
                            "尾巴", "露可安", "", 181000) >= 90
                    && MediaLyricMatch.score("尾巴", "露可安", "", 181000,
                            "尾巴 (伴奏)", "露可安", "", 181000) < 60
                    && MediaLyricMatch.score("尾巴", "露可安", "", 181000,
                            "别的歌", "露可安", "", 181000) < 0);
            String kwLrc = MediaLyrics.kuwoLrc(
                    "{\"data\":{\"lrclist\":["
                    + "{\"lineLyric\":\"摇摇晃晃\",\"time\":\"6.99\"},"
                    + "{\"lineLyric\":\"一不留神\",\"time\":\"13.05\"}]}}");
            isTrue("1000650 kuwo lrclist to lrc",
                    "摇摇晃晃".equals(
                            MediaLyrics.parse(kwLrc).lineAt(7000))
                            && "一不留神".equals(MediaLyrics
                                    .parse(kwLrc).lineAt(14000)));
            isTrue("1000650 kuwo empty lyric",
                    MediaLyrics.kuwoLrc("{\"data\":{}}").isEmpty());
            isTrue("1000648 widget area absorbs notch change",
                    railTwo.blankBottom - railTwo.blankTop
                            > railFour.blankBottom - railFour.blankTop
                            && railFour.blankBottom - railFour.blankTop
                            > railSix.blankBottom - railSix.blankTop);
        }
        // 1000647: grid rows scale with notch panel height
        // (16 base, computed from real params, no hard-coded
        // device values); width invariant, no transform
        // stretch, fonts refit to the real box.
        {
            int gap47 = MiStepLayout.of(1200, 2670, false,
                    2.75f, false, true).gap;
            int base47 = MiStepLayout.of(1200, 2670, false,
                    2.75f, false, true).withPushPull(0f)
                    .panelBottom() - gap47;
            int six47 = BarCustomPolicy.gridRowsForPanel(
                    MiStepLayout.of(1200, 2670, false,
                            2.75f, false, true).withPushPull(-1f)
                            .panelBottom() - gap47, base47);
            int four47 = BarCustomPolicy.gridRowsForPanel(
                    base47, base47);
            int three47 = BarCustomPolicy.gridRowsForPanel(
                    MiStepLayout.of(1200, 2670, false,
                            2.75f, false, true).withPushPull(1f)
                            .panelBottom() - gap47, base47);
            int two47 = BarCustomPolicy.gridRowsForPanel(
                    MiStepLayout.of(1200, 2670, false,
                            2.75f, false, true).withPushPull(2f)
                            .panelBottom() - gap47, base47);
            isTrue("1000647 base rows 16", four47 == 16);
            isTrue("1000647 six rows fewer " + six47,
                    six47 >= 10 && six47 < 16);
            isTrue("1000647 three rows more " + three47,
                    three47 > 16 && three47 <= 24);
            isTrue("1000647 two rows most " + two47,
                    two47 > three47 && two47 <= 32);
            // Formula is param-driven: same ratio on another
            // screen size gives the same rows.
            isTrue("1000647 rows param-driven",
                    BarCustomPolicy.gridRowsForPanel(906, 558)
                            == BarCustomPolicy.gridRowsForPanel(
                                    1812, 1116));
            isTrue("1000647 rows clamp",
                    BarCustomPolicy.gridRowsForPanel(100, 1000) == 8
                            && BarCustomPolicy.gridRowsForPanel(
                                    10000, 100) == 40);
        }
        isTrue("versionName set", BuildInfo.VERSION_NAME != null
                && !BuildInfo.VERSION_NAME.isEmpty());
        // 1000638: negative zoom offsets are legitimate
        // (main-on-left push -1 -> -2); validators bound
        // magnitude only, both faces isomorphic.
        long now38 = System.currentTimeMillis();
        float[] neg38 = ZoomCommand.read("0.9454 246 -29 1", now38, 0L, now38);
        isTrue("1000638 negative offsetX accepted",
                neg38[0] > 0.9f && neg38[2] == -29f);
        ZoomChannelState ch38 = new ZoomChannelState(0L);
        isTrue("1000638 channel accepts negative offsetX",
                ch38.offerEncoded(
                        ZoomChannelState.encode("0.9454 246 -29 1", now38),
                        now38)
                        && ch38.current(now38).command.contains("-29"));
        isTrue("1000638 anim accepts negative offsetX",
                ZoomAnimCommand.parse("anim 0.9454 246 -29 1 300",
                        now38, 0L, now38) != null);
        isTrue("1000638 live-swap accepts negative offsetX",
                LiveSwapZoomProtocol.valid(1L, 0.9454f, -29f, 246f,
                        now38, now38));
        isTrue("1000638 offset magnitude still bounded",
                ZoomCommand.read("0.9 0 -10001 1", now38, 0L, now38)[0] == 1f
                        && !LiveSwapZoomProtocol.valid(
                                1L, 0.9f, -10001f, 0f, now38, now38));
        // 1000638 margins: visible outer content margin equals
        // the one fixed gap on both faces at every notch
        // (fullscreen -2 excepted: content fills the display).
        for (boolean right38 : new boolean[]{false, true}) {
            for (float stage38 : new float[]{-1f, 0f, 1f, 2f}) {
                MiStepLayout l38 = MiStepLayout.of(1200, 2670, right38,
                        2.75f, false, true).withPushPull(stage38);
                int outer38 = right38
                        ? 1200 - (l38.mainOffsetX + l38.mainDispWidth)
                        : l38.mainOffsetX;
                isTrue("1000638 outer margin stage " + stage38
                                + " right=" + right38,
                        outer38 == l38.gap);
                int[] cell38 = l38.cellBounds(0);
                int cellOuter38 = right38 ? cell38[0]
                        : 1200 - cell38[2];
                isTrue("1000638 cell outer margin stage " + stage38
                                + " right=" + right38,
                        Math.abs(cellOuter38 - l38.gap) <= 1);
            }
        }
        // 1000639: EVERY visible margin equals the one fixed
        // gap at every notch, both faces: outer, middle
        // (content), panel-to-main, panel-to-cell, inter-cell
        // and bottom. Fractional motion stages keep the
        // middle/top gaps exact too (continuous, no jump).
        for (boolean right39 : new boolean[]{false, true}) {
            for (float stage39 : new float[]{-1f, -0.5f, 0f,
                    0.5f, 1f, 1.5f, 2f}) {
                MiStepLayout l39 = MiStepLayout.of(1200, 2670,
                        right39, 2.75f, false, true)
                        .withPushPull(stage39);
                int[] mb39 = l39.mainBounds();
                int[] cb39 = l39.cellBounds(0);
                int mid39 = right39
                        ? l39.mainOffsetX - cb39[2]
                        : cb39[0] - (l39.mainOffsetX
                                + l39.mainDispWidth);
                isTrue("1000639 middle margin stage " + stage39
                                + " right=" + right39,
                        mid39 == l39.gap);
                isTrue("1000639 top margins stage " + stage39
                                + " right=" + right39,
                        mb39[1] - l39.panelBottom() == l39.gap
                                && cb39[1] - l39.panelBottom()
                                        == l39.gap
                                && l39.dotsReserve == 0);
                boolean settled39 = stage39 == Math.round(stage39);
                if (settled39) {
                    int[] last39 = l39.cellBounds(
                            l39.visibleCellCount - 1);
                    isTrue("1000639 bottom margins stage " + stage39
                                    + " right=" + right39,
                            2670 - mb39[3] == l39.gap
                                    && 2670 - last39[3] == l39.gap);
                    for (int i39 = 1; i39 < l39.visibleCellCount;
                            i39++) {
                        isTrue("1000639 cell gap stage " + stage39
                                        + " row " + i39
                                        + " right=" + right39,
                                l39.cellBounds(i39)[1]
                                        - l39.cellBounds(i39 - 1)[3]
                                        == l39.gap);
                    }
                }
            }
        }
        // 1000639 anti-clip coverage proof, six-cell bottom
        // row: frameMaskForSlot gives the bottom row the
        // screen-corner mask (BR main-left, BL mirror) and
        // pushCoverRadiiPx floors ONLY that corner; hint and
        // occupied frame share cellGlass/frameRadiiForSlot.
        RenderGeometry.setPhysicalCornerRadius(100);
        float[] br39 = RenderGeometry.pushCoverRadiiPx(
                RenderGeometry.CELL_RADIUS, 1200,
                RenderGeometry.CORNER_BR, 161, 358, 14);
        float[] bl39 = RenderGeometry.pushCoverRadiiPx(
                RenderGeometry.CELL_RADIUS, 1200,
                RenderGeometry.CORNER_BL, 161, 358, 14);
        isTrue("1000639 six-cell bottom BR anti-clip floored",
                br39[4] > br39[6]);
        isTrue("1000639 six-cell bottom BL mirror floored",
                bl39[6] > bl39[4]);
        // 1000640 (user approved): masked screen corner takes
        // the FULL anti-clip floor (physical 100 - gap 14 =
        // 86), past the old 40% cap (64.4); every other
        // corner keeps the 36% base (1000643 user approved), mask=0 unchanged, and
        // hint (frameRadiiForSlot) / occupied frame share
        // this one function. Top TL/TR and main BL screen
        // corners follow the same rule via cornerRadiiPx.
        close("1000640 six-cell BR full floor", 86f, br39[4]);
        close("1000640 six-cell BL mirror full floor", 86f, bl39[6]);
        isTrue("1000643 other corners keep 36pct base",
                br39[0] <= 161 * 0.36f + 0.01f
                        && br39[2] <= 161 * 0.36f + 0.01f
                        && br39[6] <= 161 * 0.36f + 0.01f
                        && bl39[4] <= 161 * 0.36f + 0.01f);
        isTrue("1000640 bottom straight segment survives",
                br39[6] + br39[4] < 161f
                        && br39[2] + br39[4] < 358f);
        float[] noMask40 = RenderGeometry.pushCoverRadiiPx(
                RenderGeometry.CELL_RADIUS, 1200, 0, 161, 358, 14);
        isTrue("1000640 unmasked window unchanged",
                noMask40[4] <= 161 * 0.36f + 0.01f);
        float[] top40 = RenderGeometry.cornerRadiiPx(
                RenderGeometry.TOP_RADIUS, 1200,
                RenderGeometry.CORNER_TL | RenderGeometry.CORNER_TR,
                1172, 424, 14, true);
        isTrue("1000640 top screen corners floored only",
                top40[0] >= 86f && top40[2] >= 86f
                        && top40[4] == top40[0]
                        && top40[6] == top40[0]);
        float[] main40 = RenderGeometry.cornerRadiiPx(
                RenderGeometry.MAIN_RADIUS, 1200,
                RenderGeometry.CORNER_BL, 997, 2200, 14, true);
        isTrue("1000640 main screen corner same rule",
                main40[6] >= 86f && main40[0] == main40[6]);
        RenderGeometry.setAntiClipEnabled(false);
        float[] off40 = RenderGeometry.pushCoverRadiiPx(
                RenderGeometry.CELL_RADIUS, 1200,
                RenderGeometry.CORNER_BR, 161, 358, 14);
        isTrue("1000640 anti-clip off keeps base",
                off40[4] <= 161 * 0.36f + 0.01f);
        RenderGeometry.setAntiClipEnabled(true);
        RenderGeometry.setPhysicalCornerRadius(0);
        // 1000499: radius proportional to window width --
        // six-cell narrow window gets a naturally smaller
        // radius (no capsule), design width keeps slider.
        float cellDesign = RenderGeometry.proportionalRadiusPx(
                RenderGeometry.CELL_RADIUS, 1080,
                RenderGeometry.x(RenderGeometry.CELL_WIDTH_FIT, 1080));
        float cellNarrow = RenderGeometry.proportionalRadiusPx(
                RenderGeometry.CELL_RADIUS, 1080, 156);
        isTrue("1000499 narrow radius scales down",
                cellNarrow < cellDesign * 0.75f);
        isTrue("1000499 narrow radius not capsule",
                cellNarrow < 156 / 2f - 20f);
        // 1000633 cap, 1000643 user approved relax 22% -> 36%
        // short side on every owner (22% locked slider 90).
        isTrue("1000643 content cap 36pct",
                RenderGeometry.contentRadiusPx(
                        RenderGeometry.CELL_RADIUS, 1200, 0, 200, 600)
                        <= 200 * 0.36f + 0.01f);
        float[] cover = RenderGeometry.pushCoverRadiiPx(
                RenderGeometry.CELL_RADIUS, 1200, 0, 200, 600, 14);
        isTrue("1000643 cover cap 36pct",
                cover[0] <= 200 * 0.36f + 0.01f);
        // 1000643: side slider 90 in a 161px six-cell must
        // beat the old 22% ceiling (~35px) yet stay under
        // half the short side (capsule) and within 36% cap.
        RenderGeometry.setUserRadii(70, 70, 90);
        float[] narrow90 = RenderGeometry.pushCoverRadiiPx(
                RenderGeometry.CELL_RADIUS, 1200, 0, 161, 358, 14);
        isTrue("1000643 slider90 narrow beats old cap not capsule",
                narrow90[0] > 161 * 0.22f
                        && narrow90[0] <= 161 * 0.36f + 0.01f
                        && narrow90[0] < 161 / 2f);
        float content90 = RenderGeometry.contentRadiusPx(
                RenderGeometry.CELL_RADIUS, 1200, 0, 161, 358);
        isTrue("1000643 content same cap as frame",
                Math.abs(content90 - narrow90[0]) < 0.01f);
        RenderGeometry.setUserRadii(70, 70, 58);
        float mainDesign = RenderGeometry.proportionalRadiusPx(
                RenderGeometry.MAIN_RADIUS, 1080,
                RenderGeometry.x(657, 1080));
        float mainWide = RenderGeometry.proportionalRadiusPx(
                RenderGeometry.MAIN_RADIUS, 1080, 1080);
        isTrue("1000499 main radius scales up",
                mainWide > mainDesign);
    }

    /** 1000481 full-audit 43-item batch: pure-logic pins for
     *  the fixes that have a JVM-testable core (A2 close-page
     *  clamp, C9 v2-empty stays empty, D4 content radius cap,
     *  D6 physical 5/6 drag swap). */
    private static void audit1000481() {
        // A2: deleting the current last page lands on the new
        // last page, never a non-existent offset.
        eq("A2 close current last", 1,
                SidePagePolicy.pageAfterClose(2, 2, 3));
        eq("A2 close after current", 0,
                SidePagePolicy.pageAfterClose(0, 2, 3));
        eq("A2 close before current", 1,
                SidePagePolicy.pageAfterClose(2, 0, 3));
        eq("A2 close only page", 0,
                SidePagePolicy.pageAfterClose(0, 0, 1));
        // C9: explicit empty v2 layout stays empty on every
        // page; only a missing/legacy value seeds the default.
        isTrue("C9 v2 empty stays empty",
                BarCustomPolicy.parseTop("v2;").isEmpty()
                        && BarCustomPolicy.parseTopSide("v2;").isEmpty()
                        && BarCustomPolicy.parseTopMusic("v2;").isEmpty());
        isTrue("C9 missing seeds default",
                !BarCustomPolicy.parseTop("").isEmpty());
        // D4: content radius capped at half the short side
        // minus 3, same rule as the frame.
        isTrue("D4 content radius capped",
                RenderGeometry.contentRadiusPx(
                        RenderGeometry.CELL_RADIUS, 1200, 0, 156, 346)
                        <= 75f);
        // 1000499: wider window, proportionally larger
        // radius (natural uniform scale, no capsule cap).
        isTrue("1000499 content radius proportional",
                RenderGeometry.contentRadiusPx(
                        RenderGeometry.CELL_RADIUS, 1200, 0, 600, 600)
                        > RenderGeometry.contentRadiusPx(
                                RenderGeometry.CELL_RADIUS, 1200, 0));
        // D6: physical cells 5/6 swap in fixed mode when the
        // limit is SLOT_TOP (7); the old limit 5 cancelled.
        eq("D6 physical 5/6 swap",
                DragSwapPolicy.SIDE_SIDE_PHYSICAL,
                DragSwapPolicy.sideSideMode(false, false, 5, 6, 7));
        eq("D6 old limit cancelled",
                DragSwapPolicy.PLAN_CANCEL,
                DragSwapPolicy.sideSideMode(false, false, 5, 6, 5));
    }

    /** 1000473 six-item batch: motion-frame continuity with
     *  frozen pagination, radius fitting on narrow cells,
     *  fullscreen anti-clip mask/floor, shade exclusion. */
    private static void pushPullMotion1000473() {
        RenderGeometry.setPhysicalCornerRadius(140);
        try {
            float[] six = RenderGeometry.cornerRadiiPx(
                    RenderGeometry.CELL_RADIUS, 1200,
                    RenderGeometry.CORNER_BR, 156, 346, 19, true);
            // [TL,TL,TR,TR,BR,BR,BL,BL]: straight segment must
            // survive on bottom (BL+BR<156) and right (TR+BR<346).
            // 1000640: masked corner = full floor (140-19=121,
            // slider-max capped at x(90,1200)=117), no 40% cap.
            close("1000640 six-cell BR full floor extreme",
                    117f, six[4]);
            isTrue("six-cell radii fit width",
                    six[6] + six[4] < 156f && six[2] + six[4] < 346f);
            float[] sixL = RenderGeometry.cornerRadiiPx(
                    RenderGeometry.CELL_RADIUS, 1200,
                    RenderGeometry.CORNER_BL, 156, 346, 19, true);
            close("1000640 six-cell BL full floor extreme",
                    117f, sixL[6]);
            isTrue("six-cell radii fit mirrored",
                    sixL[6] + sixL[4] < 156f && sixL[0] + sixL[6] < 346f);
            isTrue("anti-clip flush floor reaches physical",
                    RenderGeometry.antiClipFloorPx(1200, 0, false) == 140
                            && RenderGeometry.antiClipFloorPx(1200, 14, true)
                                    == RenderGeometry.x(90, 1200));
            isTrue("main mask fullscreen four corners",
                    RenderGeometry.mainFrameMask(-2f, false)
                            == (RenderGeometry.CORNER_TL
                                    | RenderGeometry.CORNER_TR
                                    | RenderGeometry.CORNER_BR
                                    | RenderGeometry.CORNER_BL)
                            && RenderGeometry.mainFrameMask(0f, false)
                                    == RenderGeometry.CORNER_BL
                            && RenderGeometry.mainFrameMask(0f, true)
                                    == RenderGeometry.CORNER_BR
                            && RenderGeometry.mainFrameMask(2f, true)
                                    == RenderGeometry.CORNER_BR);
            // 1000474 user: shade only inside the main window,
            // radius per settings -- NOT native full-width.
            isTrue("shade magnifies into main, not excluded",
                    InputMagnificationPolicy.isShadeWindow(2040,
                            "com.android.systemui", "NotificationShade")
                            && !InputMagnificationPolicy
                                    .shouldExcludeFromMagnification(2040,
                                            "com.android.systemui",
                                            "NotificationShade")
                            && !InputMagnificationPolicy.isShadeWindow(
                                    2040, "com.android.systemui", "Other")
                            && !InputMagnificationPolicy.isShadeWindow(
                                    2000, "com.android.systemui",
                                    "NotificationShade"));
            // 1000475: key tap over a stage-2 direct cell must
            // not select focus. Full-display IME frame clamps to
            // 0.78x width; visible workspace above keys is free.
            isTrue("ime contains key over side cell",
                    InputMagnificationPolicy.imeContainsPoint(
                            0, 0, 1200, 2670, 1000f, 2400f)
                            && InputMagnificationPolicy.imeContainsPoint(
                                    0, 0, 1200, 2670, 100f, 2400f));
            isTrue("ime contains leaves workspace above keys",
                    !InputMagnificationPolicy.imeContainsPoint(
                            0, 0, 1200, 2670, 1000f, 1200f)
                            && !InputMagnificationPolicy.imeContainsPoint(
                                    0, 1734, 1200, 2670, 1000f, 1700f)
                            && InputMagnificationPolicy.imeContainsPoint(
                                    0, 1734, 1200, 2670, 1000f, 1800f));
            isTrue("ime contains empty frame free",
                    !InputMagnificationPolicy.imeContainsPoint(
                            0, 0, 0, 0, 10f, 10f));
            // 1000476: music widget framed/bare in library,
            // default music page seeds it, explicit empty stays
            // empty, duplicate per page dropped, loop wrap.
            isTrue("music widget library pair",
                    BarCustomPolicy.isKnownTop("music")
                            && BarCustomPolicy.isKnownTop("music_bare")
                            && "music".equals(BarCustomPolicy
                                    .topBaseType("music_bare"))
                            && BarCustomPolicy.topIsBare("music_bare")
                            && !BarCustomPolicy.topIsBare("music"));
            isTrue("music default page seeds player",
                    BarCustomPolicy.hasMusic(
                            BarCustomPolicy.parseTopMusic(""))
                            && BarCustomPolicy.parseTopMusic("v2;")
                                    .isEmpty());
            eq("music duplicate dropped", 1,
                    BarCustomPolicy.parseTopMusic(
                            "v2;music:1,1,35,16,;music_bare:1,1,35,16,")
                            .size());
            isTrue("top pager loop wrap pages",
                    BarCustomPolicy.wrapTopPage(-2) == 1
                            && BarCustomPolicy.wrapTopPage(2) == -1
                            && BarCustomPolicy.wrapTopPage(-1) == -1
                            && BarCustomPolicy.wrapTopPage(0) == 0
                            && BarCustomPolicy.wrapTopPage(1) == 1);
            isTrue("top pager loop wrap translation",
                    Math.abs(BarCustomPolicy.wrapTopTranslation(
                            1, -2f * 100f, 100f)) < 0.01f
                            && Math.abs(BarCustomPolicy
                                    .wrapTopTranslation(
                                            -1, 2f * 100f, 100f)) < 0.01f
                            && Math.abs(BarCustomPolicy
                                    .wrapTopTranslation(
                                            -1, -100f, 100f)) < 0.01f);
            // Motion sweep: frozen pagination keeps every row's
            // Y continuous across the +-0.5/1.5 thresholds
            // (unfrozen, row 3 teleported a full column).
            for (boolean right : new boolean[]{false, true}) {
                MiStepLayout base = MiStepLayout.of(1200, 2670, right,
                        2.75f, false, true);
                int prevY = Integer.MIN_VALUE;
                boolean continuous = true;
                for (float stage = -1.4f; stage <= 1.901f; stage += 0.01f) {
                    MiStepLayout l = base.withPushPull(stage);
                    l.freezePageCellCount(4);
                    l.sidePageCount = 2;
                    int y = l.sideScrollBounds(3, 0f)[1];
                    if (prevY != Integer.MIN_VALUE
                            && Math.abs(y - prevY) > 60)
                        continuous = false;
                    prevY = y;
                }
                isTrue("push motion row Y continuous right=" + right,
                        continuous);
            }
        } finally {
            RenderGeometry.setPhysicalCornerRadius(0);
        }
    }

    private static void workbenchTools() {
        // 1000443: surviving workbench tools known + labelled.
        String[] tools = {"clip_history", "todo_timer",
                "qr_generate", "measure_tools", "network_tools"};
        for (String tool : tools) {
            isTrue("tool known " + tool, BarCustomPolicy.isKnownBottom(tool));
            isTrue("tool labelled " + tool,
                    !BarCustomPolicy.bottomLabel(tool).equals(tool));
        }
        eq("tool order round trip", "clip_history,qr_generate,network_tools",
                BarCustomPolicy.serializeBottom(BarCustomPolicy.parseBottom(
                        "clip_history,qr_generate,network_tools")));
        // 1000443 deleted tools: not in library, not known, stored
        // orders drop them (migration), serialize never re-emits.
        for (String removed : BarCustomPolicy.REMOVED_BOTTOM) {
            isTrue("removed not known " + removed,
                    !BarCustomPolicy.isKnownBottom(removed));
            boolean inLibrary = false;
            for (String id : BarCustomPolicy.BOTTOM_LIBRARY)
                if (id.equals(removed)) inLibrary = true;
            isTrue("removed not in library " + removed, !inLibrary);
            isTrue("removed flagged " + removed,
                    BarCustomPolicy.isRemovedBottom(removed));
        }
        eq("stored order drops removed tools",
                "clip_history,todo_timer",
                BarCustomPolicy.serializeBottom(BarCustomPolicy.parseBottom(
                        "clip_history,screenshot_pin,todo_timer,"
                                + "ocr_translate,doc_scan,calc_convert,"
                                + "stash_shelf,magnifier")));
        isTrue("magnifier not in default bar",
                !BarCustomPolicy.parseBottom("").contains("magnifier"));
        // Code tiles: default 6x4, min width 4, stored size kept.
        for (String code : new String[]{"payment", "scanner", "transit"}) {
            int[] size = BarCustomPolicy.topDefaultSize(code);
            isTrue("code default 6x4 " + code, size[0] == 6 && size[1] == 4);
            eq("code min width " + code, 4,
                    BarCustomPolicy.topMinWidth(code));
            int[] shrunk = BarCustomPolicy.resizeTop(code, 1, 1, 51);
            isTrue("code resize floor " + code,
                    shrunk[0] == 4 && shrunk[1] == 3);
        }
        boolean storedKept = false;
        for (BarCustomPolicy.Widget w : BarCustomPolicy.parseTop(
                "v2;payment:42,0,8,5,"))
            if ("payment".equals(w.type))
                storedKept = w.x == 42 && w.w == 8 && w.h == 5;
        isTrue("stored code tile not shrunk by migration", storedKept);
        // Habit rows: columns by width, aligned row count.
        eq("habit cols narrow", 1, BarCustomPolicy.habitColumns(8));
        eq("habit cols medium", 2, BarCustomPolicy.habitColumns(16));
        eq("habit cols wide", 3, BarCustomPolicy.habitColumns(24));
        eq("habit rows wrap", 3, BarCustomPolicy.habitRows(5, 16));
        eq("habit rows wide", 2, BarCustomPolicy.habitRows(5, 24));
        // Daily quote save semantics: preview != shown; saved wins;
        // no save = daily rotation.
        eq("quote daily when unsaved", 3,
                BarCustomPolicy.quoteShownIndex(-1, 3, 31));
        eq("quote saved wins over daily", 7,
                BarCustomPolicy.quoteShownIndex(7, 3, 31));
        eq("quote saved wraps safely", 0,
                BarCustomPolicy.quoteShownIndex(31, 3, 31));
        // Custom timer: inputs, clamp, steppers.
        eq("custom timer 15m30s", 930,
                BarCustomPolicy.customTimerSeconds("15", "30"));
        eq("custom timer empty zero", 0,
                BarCustomPolicy.customTimerSeconds("", ""));
        eq("custom timer garbage zero", 0,
                BarCustomPolicy.customTimerSeconds("x", null));
        eq("custom timer capped 12h", 12 * 3600,
                BarCustomPolicy.customTimerSeconds("9999", "9999"));
        eq("timer stepper floor", 0,
                BarCustomPolicy.stepTimerField(3, -10));
        eq("timer stepper up", 20,
                BarCustomPolicy.stepTimerField(15, 5));
        isTrue("max tools raised for multi-row capsule",
                BarCustomPolicy.MAX_BOTTOM_TOOLS >= 18);
        // Top habit + daily quote, framed and bare.
        for (String type : new String[]{"habit", "habit_bare",
                "daily_quote", "daily_quote_bare"}) {
            isTrue("top known " + type, BarCustomPolicy.isKnownTop(type));
            isTrue("top labelled " + type,
                    !BarCustomPolicy.topLabel(type).equals(type));
        }
        isTrue("habit bare", BarCustomPolicy.topIsBare("habit_bare"));
        isTrue("quote framed", !BarCustomPolicy.topIsBare("daily_quote"));
        eq("habit base", "habit", BarCustomPolicy.topBaseType("habit_bare"));
        // 1000442 user: control area fills to the top, 16 x n grid
        // adaptive to screen params; no status-bar blank band.
        TopBarGeometry geo = new TopBarGeometry(1080, 448, 96, 2.75f, false, 0, false, true);
        isTrue("grid fills to top edge", geo.blankTop <= geo.edge);
        isTrue("grid fills height", geo.blankBottom - geo.blankTop >= 250);
        TopBarGeometry geo0 = new TopBarGeometry(1080, 448, 0, 2.75f, false, 0, false, true);
        eq("inset no blank band", geo0.blankTop, geo.blankTop);
        int cols = BarCustomPolicy.gridColumns(geo.controlWidth,
                geo.blankBottom - geo.blankTop);
        eq("16xn cols from aspect", cols, Math.round(16f * geo.controlWidth
                / (geo.blankBottom - geo.blankTop)));
        double cellW = geo.controlWidth / (double) cols;
        double cellH = (geo.blankBottom - geo.blankTop) / 16.0;
        isTrue("cells near square", Math.abs(cellW - cellH) < 2.0);
        // Wider/shorter area -> more columns; taller -> fewer.
        isTrue("wide area more cols", BarCustomPolicy.gridColumns(1600, 300)
                > BarCustomPolicy.gridColumns(800, 300));
        isTrue("tall area fewer cols", BarCustomPolicy.gridColumns(800, 600)
                < BarCustomPolicy.gridColumns(800, 300));
        // Font scale follows widget size (habit/quote/etc).
        isTrue("font grows with widget",
                BarCustomPolicy.topFontScale("daily_quote", 32, 16)
                        > BarCustomPolicy.topFontScale("daily_quote", 16, 8));
        // 1000446 top drag: diagonal target reached, vertical
        // not eaten by horizontal; blocked axis still slides.
        java.util.List<BarCustomPolicy.Widget> noOthers =
                new java.util.ArrayList<>();
        BarCustomPolicy.Widget dragW =
                new BarCustomPolicy.Widget("clock", 0, 0, 6, 4, "");
        int[] at = BarCustomPolicy.dragStepToward(
                noOthers, dragW, 51, 10, 8);
        isTrue("drag diagonal reaches", at[0] == 10 && at[1] == 8);
        int[] down = BarCustomPolicy.dragStepToward(
                noOthers, dragW, 51, 0, 12);
        isTrue("drag vertical reaches", down[0] == 0 && down[1] == 12);
        java.util.List<BarCustomPolicy.Widget> blocker =
                new java.util.ArrayList<>();
        blocker.add(new BarCustomPolicy.Widget("news", 0, 4, 6, 4, ""));
        int[] slid = BarCustomPolicy.dragStepToward(
                blocker, dragW, 51, 10, 8);
        isTrue("drag slides around blocker", slid[1] == 8);
        // Resize: neighbour below blocks height, width still grows.
        int[] grown = BarCustomPolicy.resizeToward(
                blocker, dragW, 51, 12, 8);
        isTrue("resize width grows when height blocked",
                grown[0] == 12 && grown[1] == 4);
        // Screen-corner anti-clip floor: panel/main floored, cells not.
        RenderGeometry.setUserRadii(0, 0, 0);
        RenderGeometry.setPhysicalCornerRadius(200);
        eq("anti-clip floor capped", 90, RenderGeometry.antiClipFloorPx(920));
        // Slider exact, anti-clip only masked screen corners.
        eq("panel slider exact", 0, RenderGeometry.radius(RenderGeometry.PANEL_RADIUS, 920));
        float[] topRadii = RenderGeometry.cornerRadiiPx(RenderGeometry.PANEL_RADIUS, 920,
                RenderGeometry.CORNER_TL | RenderGeometry.CORNER_TR);
        isTrue("top TL floored", topRadii[0] == 90f);
        isTrue("top TR floored", topRadii[2] == 90f);
        isTrue("top BR slider", topRadii[4] == 0f);
        isTrue("top BL slider", topRadii[6] == 0f);
        float[] cellRadii = RenderGeometry.cornerRadiiPx(RenderGeometry.CELL_RADIUS, 920,
                RenderGeometry.CORNER_BR);
        isTrue("bottom cell BR floored", cellRadii[4] == 90f);
        isTrue("bottom cell other slider", cellRadii[0] == 0f && cellRadii[6] == 0f);
        // 1000450: mirrored layout (side column on right) floors
        // BL only; the wedge mask must flip with the side swap.
        float[] cellRadiiL = RenderGeometry.cornerRadiiPx(RenderGeometry.CELL_RADIUS, 920,
                RenderGeometry.CORNER_BL);
        isTrue("bottom cell BL floored mirror", cellRadiiL[6] == 90f);
        isTrue("bottom cell mirror other slider",
                cellRadiiL[0] == 0f && cellRadiiL[4] == 0f);
        // 1000449: content radius is the exact slider value on
        // EVERY corner (SF radius is uniform; flooring it
        // clipped the other corners too). Anti-clip covers
        // only the masked screen corner via the frame wedge.
        isTrue("bottom cell content slider exact",
                RenderGeometry.contentRadiusPx(RenderGeometry.CELL_RADIUS,
                        920, RenderGeometry.CORNER_BR) == 0f);
        isTrue("interior cell content slider",
                RenderGeometry.contentRadiusPx(RenderGeometry.CELL_RADIUS,
                        920, 0) == 0f);
        RenderGeometry.setAntiClipEnabled(false);
        isTrue("content anti-clip off slider",
                RenderGeometry.contentRadiusPx(RenderGeometry.CELL_RADIUS,
                        920, RenderGeometry.CORNER_BR) == 0f);
        isTrue("anti-clip off no floor",
                RenderGeometry.cornerRadiiPx(RenderGeometry.CELL_RADIUS, 920,
                        RenderGeometry.CORNER_BR)[4] == 0f);
        RenderGeometry.setAntiClipEnabled(true);
        RenderGeometry.setPhysicalCornerRadius(60);
        isTrue("panel floor physical-gap", RenderGeometry.cornerRadiiPx(
                RenderGeometry.PANEL_RADIUS, 920, RenderGeometry.CORNER_TL)[0] == 49f);
        RenderGeometry.setPhysicalCornerRadius(0);
        RenderGeometry.setUserRadiiRestoring(-1, -1, -1);
        eq("default slider exact", 70, RenderGeometry.radius(RenderGeometry.PANEL_RADIUS, 920));
        isTrue("font shrinks with widget",
                BarCustomPolicy.topFontScale("habit", 8, 4)
                        < BarCustomPolicy.topFontScale("habit", 16, 8));
        // QR generator: size, finder pattern, capacity guard.
        boolean[][] qr = QrCodeGen.encode("MiStep");
        isTrue("qr generated", qr != null && qr.length >= 21);
        isTrue("qr finder", qr[0][0] && qr[0][6] && qr[6][0] && !qr[1][1]);
        isTrue("qr too long null", QrCodeGen.encode(
                "x".repeat(300)) == null);
    }

    private static void toolGrid() {
        // 1000451 tool grid: library pair, label, default 24x6,
        // min width 8, bare twin shares the base type.
        for (String type : new String[]{"tool_grid", "tool_grid_bare"}) {
            isTrue("tool grid known " + type,
                    BarCustomPolicy.isKnownTop(type));
            int[] size = BarCustomPolicy.topDefaultSize(type);
            isTrue("tool grid default 24x6 " + type,
                    size[0] == 24 && size[1] == 6);
            eq("tool grid min width " + type, 8,
                    BarCustomPolicy.topMinWidth(type));
            eq("tool grid base " + type, "tool_grid",
                    BarCustomPolicy.topBaseType(type));
        }
        eq("tool grid label", "工具格",
                BarCustomPolicy.topLabel("tool_grid"));
        eq("tool grid bare label", "工具格·无框",
                BarCustomPolicy.topLabel("tool_grid_bare"));
        isTrue("tool grid bare", BarCustomPolicy.topIsBare("tool_grid_bare"));
        isTrue("tool grid framed", !BarCustomPolicy.topIsBare("tool_grid"));
        // Count: only 4/6/8/9 legal, everything else back to 6.
        eq("tool grid count 4", 4, BarCustomPolicy.toolGridCount("4|torch"));
        eq("tool grid count 8", 8, BarCustomPolicy.toolGridCount("8|"));
        eq("tool grid count 9", 9, BarCustomPolicy.toolGridCount("9|"));
        eq("tool grid count illegal 5", 6,
                BarCustomPolicy.toolGridCount("5|torch"));
        eq("tool grid count illegal 0", 6,
                BarCustomPolicy.toolGridCount("0|torch"));
        eq("tool grid count garbage", 6,
                BarCustomPolicy.toolGridCount("x|torch"));
        eq("tool grid count empty", 6, BarCustomPolicy.toolGridCount(""));
        eq("tool grid count null", 6, BarCustomPolicy.toolGridCount(null));
        // Slots: always nine, unknown -> empty, pad and truncate,
        // app:/shortcut: kept, picker placeholders and removed
        // tools rejected, duplicates kept (positions, not a set).
        eq("tool grid slots pad 9",
                Arrays.asList("torch", "shot", "", "", "", "", "", "", ""),
                BarCustomPolicy.toolGridSlots("6|torch,shot"));
        eq("tool grid slots illegal empty",
                Arrays.asList("", "torch", "", "", "", "", "", "", ""),
                BarCustomPolicy.toolGridSlots(
                        "6|magnifier,torch,custom_app,nope"));
        eq("tool grid slots app shortcut",
                Arrays.asList("app:com.example", "shortcut:com.example/id",
                        "", "", "", "", "", "", ""),
                BarCustomPolicy.toolGridSlots(
                        "4|app:com.example,shortcut:com.example/id"));
        eq("tool grid slots truncate 9", 9,
                BarCustomPolicy.toolGridSlots(
                        "9|torch,torch,torch,torch,torch,torch,torch,"
                                + "torch,torch,shot").size());
        eq("tool grid slots duplicates kept", "torch",
                BarCustomPolicy.toolGridSlots("6|torch,torch").get(1));
        eq("tool grid slots bare list",
                Arrays.asList("torch", "", "", "", "", "", "", "", ""),
                BarCustomPolicy.toolGridSlots("torch"));
        eq("tool grid slots count only", 9,
                BarCustomPolicy.toolGridSlots("4").size());
        eq("tool grid slots null", 9,
                BarCustomPolicy.toolGridSlots(null).size());
        // Extra: canonical form always stores nine slots; shrinking
        // the count keeps the hidden slots for when it grows back.
        eq("tool grid extra canonical", "6|torch,shot,,,,,,,",
                BarCustomPolicy.toolGridExtra(6,
                        Arrays.asList("torch", "shot")));
        eq("tool grid extra illegal count", "6|,,,,,,,,",
                BarCustomPolicy.toolGridExtra(7, null));
        eq("tool grid extra canonicalize", "6|torch,,,,,,,,",
                BarCustomPolicy.toolGridExtra("5|torch,bogus"));
        String nine = BarCustomPolicy.toolGridExtra(9, Arrays.asList(
                "torch", "shot", "record", "note", "timer", "dnd",
                "cast", "ringer", "dark_mode"));
        String four = BarCustomPolicy.toolGridExtra(4,
                BarCustomPolicy.toolGridSlots(nine));
        eq("tool grid shrink keeps slots",
                BarCustomPolicy.toolGridSlots(nine),
                BarCustomPolicy.toolGridSlots(four));
        eq("tool grid shrink count", 4, BarCustomPolicy.toolGridCount(four));
        // Columns: squarest cells, least last-row waste.
        eq("tool grid cols 6 wide 24x6", 6,
                BarCustomPolicy.toolGridColumns(6, 2400, 600));
        eq("tool grid cols 6 square", 3,
                BarCustomPolicy.toolGridColumns(6, 1200, 1200));
        eq("tool grid cols 6 tall", 2,
                BarCustomPolicy.toolGridColumns(6, 600, 1200));
        eq("tool grid cols 6 very tall", 1,
                BarCustomPolicy.toolGridColumns(6, 600, 2400));
        eq("tool grid cols 4 wide", 4,
                BarCustomPolicy.toolGridColumns(4, 2400, 600));
        eq("tool grid cols 4 square", 2,
                BarCustomPolicy.toolGridColumns(4, 1200, 1200));
        eq("tool grid cols 8 square squarer wins", 3,
                BarCustomPolicy.toolGridColumns(8, 1200, 1200));
        eq("tool grid cols 8 wide tie more cols", 8,
                BarCustomPolicy.toolGridColumns(8, 2400, 600));
        eq("tool grid cols 8 aspect2", 4,
                BarCustomPolicy.toolGridColumns(8, 1600, 800));
        eq("tool grid cols 9 square", 3,
                BarCustomPolicy.toolGridColumns(9, 1200, 1200));
        eq("tool grid cols 9 wide", 5,
                BarCustomPolicy.toolGridColumns(9, 2400, 600));
        eq("tool grid cols illegal count", 6,
                BarCustomPolicy.toolGridColumns(5, 2400, 600));
        eq("tool grid cols bad size square", 3,
                BarCustomPolicy.toolGridColumns(6, 0, 0));
        // Stored widget round trip: type + extra survive
        // parse/serialize (extra rides the URL encoding).
        String stored = "v2;tool_grid:0,0,24,6,"
                + BarCustomPolicy.encode(nine)
                + ";tool_grid_bare:0,7,8,6,"
                + BarCustomPolicy.encode("4|torch,,,");
        List<BarCustomPolicy.Widget> parsed =
                BarCustomPolicy.parseTop(stored);
        eq("tool grid stored count", 2, parsed.size());
        eq("tool grid stored extra", nine, parsed.get(0).extra);
        eq("tool grid stored bare type", "tool_grid_bare",
                parsed.get(1).type);
        isTrue("tool grid serialize keeps type",
                BarCustomPolicy.serializeTop(parsed)
                        .contains("tool_grid:0,0,24,6,"));
        // 1000451 hide-borders: default off, survives copy/with.
        isTrue("hide borders default off",
                !WorkspaceOptions.DEFAULT.hideBorders);
        isTrue("hide borders on",
                WorkspaceOptions.DEFAULT.withHideBorders(true).hideBorders);
        isTrue("hide borders kept by ball state",
                WorkspaceOptions.DEFAULT.withHideBorders(true)
                        .withBallState("x").hideBorders);
        isTrue("hide borders kept by anti-clip toggle",
                WorkspaceOptions.DEFAULT.withHideBorders(true)
                        .withAntiClip(false).hideBorders);
        // 1000454 default pages (maintainer screenshots): home =
        // clock/pill/news/ice-pop/countdown, side = habit/ice-pop/
        // quote/tool-grid-8; both inside the 51x16 design grid,
        // no overlaps (parse deOverlap would move a widget, so
        // exact geometry below also proves none overlapped).
        List<BarCustomPolicy.Widget> home =
                BarCustomPolicy.parseTop("");
        eq("default home count", 5, home.size());
        eq("default home clock", "clock:1,1,15,10",
                home.get(0).type + ":" + home.get(0).x + ","
                        + home.get(0).y + "," + home.get(0).w + ","
                        + home.get(0).h);
        isTrue("default home pill text",
                home.get(1).extra.startsWith("一切皆有可能|"));
        eq("default home news source", "chinanews",
                BarCustomPolicy.newsSource(home.get(2).extra));
        eq("default home news rows", 3,
                BarCustomPolicy.newsCountSetting(home.get(2).extra));
        eq("default home countdown", "距元旦",
                BarCustomPolicy.countdownTitle(home.get(4).extra));
        List<BarCustomPolicy.Widget> side =
                BarCustomPolicy.parseTopSide("");
        eq("default side count", 4, side.size());
        eq("default side habit", "habit", side.get(0).type);
        eq("default side quote", "daily_quote", side.get(1).type);
        eq("default side habit geometry", "habit:1,1,21,6",
                side.get(0).type + ":" + side.get(0).x + ","
                        + side.get(0).y + "," + side.get(0).w + ","
                        + side.get(0).h);
        eq("default side ganyu", "asset:ganyu_kneel.webp",
                side.get(2).extra);
        eq("default side tool geometry", "tool_grid:41,1,9,14",
                side.get(3).type + ":" + side.get(3).x + ","
                        + side.get(3).y + "," + side.get(3).w + ","
                        + side.get(3).h);
        eq("default side tool columns vertical", 2,
                BarCustomPolicy.toolGridColumns(8, 9, 14));
        eq("default side tool count", 8,
                BarCustomPolicy.toolGridCount(side.get(3).extra));
        eq("default side tools",
                Arrays.asList("torch", "shot", "record", "note",
                        "clipboard", "app_search", "swap_side",
                        "exit", ""),
                BarCustomPolicy.toolGridSlots(side.get(3).extra));
        for (List<BarCustomPolicy.Widget> page
                : Arrays.asList(home, side))
            for (BarCustomPolicy.Widget w : page)
                isTrue("default inside design grid " + w.type,
                        w.x >= 0 && w.y >= 0 && w.x + w.w <= 51
                                && w.y + w.h <= 16);
        isTrue("anti-clip kept by ball state",
                !WorkspaceOptions.DEFAULT.withAntiClip(false)
                        .withBallState("x").antiClip);
    }

    private static void sidePaging() {
        eq("clampPage low", 0, SidePagePolicy.clampPage(-3));
        eq("clampPage high", 11, SidePagePolicy.clampPage(99));
        eq("pageCount floor", 1, SidePagePolicy.pageCount(0));
        eq("pageCount cap", 12, SidePagePolicy.pageCount(99));
        // Wrap-around paging never creates a page.
        eq("next wraps last->first", 0, SidePagePolicy.targetPage(2, 1, 3));
        eq("prev wraps first->last", 2, SidePagePolicy.targetPage(0, -1, 3));
        eq("no direction stays", 1, SidePagePolicy.targetPage(1, 0, 3));
        eq("virtual wrap forward", 3, SidePagePolicy.virtualTargetPage(2, 0, 1, 3));
        eq("virtual wrap backward", -1, SidePagePolicy.virtualTargetPage(0, 2, -1, 3));
        eq("pageAfterClose shifts", 1, SidePagePolicy.pageAfterClose(2, 0, 3));
        eq("pageAfterClose last", 1, SidePagePolicy.pageAfterClose(2, 2, 3));
        eq("pageOfRow", 2, SidePagePolicy.pageOfRow(7, 3));
        // Drag: one page width of finger travel = one page, clamped.
        close("drag left = next page", 3f,
                SidePagePolicy.dragOffsetRows(0f, -300f, 300f, 3));
        close("drag clamped to neighbour", 3f,
                SidePagePolicy.dragOffsetRows(0f, -900f, 300f, 3));
    }

    private static void renderGeometry() {
        int[][] sizes = {{1080, 2400}, {1200, 2670}, {1440, 3200}, {800, 1280}};
        for (int[] s : sizes) {
            int w = s[0], h = s[1];
            int[] mainR = RenderGeometry.mainBounds(w, h, true);
            int[] mainL = RenderGeometry.mainBounds(w, h, false);
            // Left/right mirror: same width, mirrored x.
            eq("mirror main width " + w, mainR[2] - mainR[0], mainL[2] - mainL[0]);
            eq("mirror main x " + w, w - mainR[2], mainL[0]);
            eq("main top same " + w, mainR[1], mainL[1]);
            isTrue("main inside screen " + w,
                    mainR[0] >= 0 && mainR[2] <= w && mainR[3] <= h);
            int[] pill = RenderGeometry.pillBounds(w, h);
            int[] touch = RenderGeometry.pillTouchableBounds(w, h);
            // Icon centre alignment: touch band centred on the pill,
            // and always contains the whole visual pill.
            eq("pill touch centre " + w, pill[1] + pill[3], touch[1] + touch[3]);
            isTrue("pill touch contains pill " + w,
                    touch[1] <= pill[1] && touch[3] >= pill[3]);
            isTrue("pill touch not into main " + w, touch[1] >= mainR[3] - 1);
            // Three side cells: equal height, stacked without overlap,
            // on the side opposite the main window.
            int[] c0 = RenderGeometry.cellBounds(w, h, true, 0);
            int[] c1 = RenderGeometry.cellBounds(w, h, true, 1);
            int[] c2 = RenderGeometry.cellBounds(w, h, true, 2);
            eq("cell heights equal " + w, c0[3] - c0[1], c2[3] - c2[1]);
            isTrue("cells stacked " + w, c0[3] <= c1[1] && c1[3] <= c2[1]);
            isTrue("cells opposite main " + w, c0[2] <= mainR[0]);
            int[] c0m = RenderGeometry.cellBounds(w, h, false, 0);
            isTrue("cells mirror side " + w, c0m[0] >= mainL[2]);
        }
        eq("radius floor", 1, RenderGeometry.radius(1, 100));
        int[] crop = RenderGeometry.gestureCrop(1000, 2000, 0.5f, 100f, 200f);
        isTrue("gestureCrop expands left", crop[0] < 0);
        isTrue("gestureCrop expands bottom", crop[3] > 2000);
    }

    /** 1000427 side-dock layout: wide top, windows eat the pill
     *  row, handle/dock mirror, old layout unchanged when off. */
    private static void sideDockGeometry() {
        int[][] sizes = {{1080, 2400}, {1200, 2670}, {1440, 3200}};
        float[] densities = {2.625f, 2.75f, 3.5f};
        for (int k = 0; k < sizes.length; k++) {
            int w = sizes[k][0], h = sizes[k][1];
            float d = densities[k];
            int[] panelOld = RenderGeometry.panelBounds(w, h, false);
            int[] panelNew = RenderGeometry.panelBounds(w, h, true);
            int[] topNew = RenderGeometry.topBounds(w, h, true);
            int gap = SideDockPolicy.gapPx(w);
            // 1000435 user: two top interfaces same vertical
            // height -- panel rect == top window rect exactly.
            isTrue("panel == top window " + w,
                    Arrays.equals(panelNew, topNew));
            isTrue("top inset/top = uniform gap " + w,
                    panelNew[0] == gap && panelNew[1] == gap
                            && w - panelNew[2] == gap);
            isTrue("panel bottom one gap above main " + w,
                    panelNew[3] == RenderGeometry.y(460, h) - gap);
            isTrue("gap smaller than old margins/gaps " + w,
                    gap < RenderGeometry.x(RenderGeometry.MAIN_MARGIN, w)
                            && gap <= RenderGeometry.x(
                                    RenderGeometry.CELL_GAP, w));
            eq("main top stays 460 design " + w,
                    460, SideDockPolicy.mainTopDesign(true));
            eq("top bottom design shared " + w,
                    SideDockPolicy.panelBottomDesign(true),
                    SideDockPolicy.topWindowBottomDesign(true));
            isTrue("two finger intent ok",
                    SidePagePolicy.twoFingerIntent(0, 100, 160f,
                            -90f, 5f, -95f, -5f, 2.75f));
            isTrue("two finger late second rejected",
                    !SidePagePolicy.twoFingerIntent(0, 600, 160f,
                            -90f, 5f, -95f, -5f, 2.75f));
            isTrue("two finger opposite rejected",
                    !SidePagePolicy.twoFingerIntent(0, 100, 160f,
                            -90f, 5f, 95f, -5f, 2.75f));
            isTrue("two finger short rejected",
                    !SidePagePolicy.twoFingerIntent(0, 100, 160f,
                            -30f, 5f, -95f, -5f, 2.75f));
            MiStepLayout oldL = MiStepLayout.of(w, h, false, d, false, false);
            MiStepLayout newL = MiStepLayout.of(w, h, false, d, false, true);
            MiStepLayout newR = MiStepLayout.of(w, h, true, d, false, true);
            isTrue("old layout fillsScreen " + w, oldL.fillsScreen());
            isTrue("new layout fillsScreen " + w, newL.fillsScreen());
            isTrue("new layout mirror fillsScreen " + w, newR.fillsScreen());
            isTrue("bottom reserve shrinks " + w,
                    newL.bottomReserve < oldL.bottomReserve);
            isTrue("main frame taller " + w,
                    newL.mainHeight > oldL.mainHeight);
            isTrue("every spacing = uniform gap " + w,
                    newL.gap == gap && newL.marginX == gap
                            && newL.marginTop == gap
                            && newL.bottomReserve == gap
                            && newL.cellGapY == gap
                            && h - (newL.mainY + newL.mainHeight) == gap);
            isTrue("cells equal height new " + w,
                    Math.abs((newL.cellBounds(0)[3] - newL.cellBounds(0)[1])
                            - (newL.cellBounds(3)[3]
                                    - newL.cellBounds(3)[1])) <= 1);
            isTrue("cell gaps = uniform gap " + w,
                    newL.cellBounds(1)[1] - newL.cellBounds(0)[3] == gap
                            && newL.cellBounds(2)[1]
                                    - newL.cellBounds(1)[3] == gap
                            && newL.cellBounds(3)[1]
                                    - newL.cellBounds(2)[3] == gap);
            // 1000639: stage-0 notch solved for uniform
            // margins; column may differ from 175 design by
            // rounding, main top from 460 design by design.
            isTrue("main/side column solved " + w,
                    Math.abs((newL.sideWidth - gap)
                            - RenderGeometry.x(175, w)) <= 2
                            && newL.mainY == newL.topStrip);
            isTrue("four cells " + w, newL.cellCount == 4);
            isTrue("cells taller new " + w,
                    newL.cellBounds(0)[3] - newL.cellBounds(0)[1]
                            > oldL.cellBounds(0)[3] - oldL.cellBounds(0)[1]);
            // 1000438: dots strip above the side windows is
            // gap+reserve=10dp (dots smaller, cells up a little more);
            // bottom/inter-cell gaps stay uniform.
            // 1000639: dots live in the uniform gap strip;
            // panel-to-cell == gap like every other margin.
            isTrue("dots in uniform gap, cells aligned " + w,
                    newL.dotsReserve == 0
                            && newL.cellBounds(0)[1]
                                    == newL.topStrip
                            && newL.cellBounds(0)[1]
                                    - newL.panelBottom() == gap
                            && newL.sideViewportTop
                                    == newL.cellBounds(0)[1]
                            && newL.cellBounds(3)[3] == h - gap
                            && newL.sideViewportBottom == h - gap);
            isTrue("default corner radii 70/70/58 " + w,
                    RenderGeometry.DEFAULT_TOP_RADIUS == 70
                            && RenderGeometry.DEFAULT_MAIN_RADIUS == 70
                            && RenderGeometry.DEFAULT_CELL_RADIUS == 58
                            && RenderGeometry.TOP_RADIUS
                                    == RenderGeometry.PANEL_RADIUS);
            // Main-to-side visual gap within fit-inset tolerance.
            int[] mb = newL.mainBounds();
            int[] cb = newL.cellBounds(0);
            // Cell width follows the shrunken cell height at screen
            // aspect and centres in its column, so both side gaps
            // grow by the fit inset (<=8px); main margin stays gap.
            isTrue("main-side gap uniform " + w,
                    cb[0] - (newL.mainOffsetX + newL.mainDispWidth)
                            == gap
                            && w - cb[2] == gap
                            && mb[0] == gap);
        }
        // Switch default on; toggling preserves other choices.
        isTrue("capsule tools narrower",
                FloatingBallPolicy.CAPSULE_SLOT_DP <= 44f);
        isTrue("capsule auto-hide at least 10s",
                SideDockPolicy.AUTO_HIDE_MS >= 10000L);
        // 1000437: per-window corner radii, auto by default.
        isTrue("corner radii auto default",
                WorkspaceOptions.DEFAULT.topRadius == -1
                        && WorkspaceOptions.DEFAULT.mainRadius == -1
                        && WorkspaceOptions.DEFAULT.cellRadius == -1);
        WorkspaceOptions radii = WorkspaceOptions.DEFAULT
                .withCornerRadii(10, 20, 5);
        isTrue("corner radii separate + preserved",
                radii.topRadius == 10 && radii.mainRadius == 20
                        && radii.cellRadius == 5
                        && radii.withSideDock(false).topRadius == 10
                        && radii.withBallState("x").cellRadius == 5);
        isTrue("1000642 side radius max 90 default 58",
                RenderGeometry.CELL_RADIUS_MAX == 90
                        && RenderGeometry.TOP_RADIUS_MAX == 90
                        && RenderGeometry.MAIN_RADIUS_MAX == 90
                        && RenderGeometry.DEFAULT_CELL_RADIUS == 58
                        && WorkspaceOptions.DEFAULT
                                .withCornerRadii(0, 0, 85).cellRadius == 85);
        isTrue("corner radii clamped",
                WorkspaceOptions.DEFAULT.withCornerRadii(999, 999, 999)
                        .topRadius == RenderGeometry.TOP_RADIUS_MAX
                        && WorkspaceOptions.DEFAULT
                                .withCornerRadii(999, 999, 999).cellRadius
                                == RenderGeometry.CELL_RADIUS_MAX);
        RenderGeometry.setUserRadii(10, 20, 5);
        isTrue("user radii map per window",
                RenderGeometry.radius(RenderGeometry.PANEL_RADIUS, 920) == 10
                        && RenderGeometry.radius(RenderGeometry.TOP_RADIUS, 920) == 10
                        && RenderGeometry.radius(RenderGeometry.MAIN_RADIUS, 920) == 20
                        && RenderGeometry.radius(RenderGeometry.CELL_RADIUS, 920) == 5
                        && RenderGeometry.radius(RenderGeometry.PILL_RADIUS, 920) == 41);
        // 1000491 gate: -1/missing never steals explicit radii;
        // only explicit restore writes defaults back.
        RenderGeometry.setUserRadii(-1, -1, -1);
        isTrue("guard -1 keeps explicit radii",
                RenderGeometry.radius(RenderGeometry.PANEL_RADIUS, 920) == 10
                        && RenderGeometry.radius(RenderGeometry.MAIN_RADIUS, 920) == 20
                        && RenderGeometry.radius(RenderGeometry.CELL_RADIUS, 920) == 5);
        RenderGeometry.setUserRadii(0, 0, 0);
        RenderGeometry.setUserRadii(-2, -2, -2);
        isTrue("guard missing keeps square",
                RenderGeometry.radius(RenderGeometry.MAIN_RADIUS, 920) == 0
                        && RenderGeometry.radius(RenderGeometry.CELL_RADIUS, 920) == 0);
        RenderGeometry.setUserRadiiRestoring(-1, -1, -1);
        isTrue("auto radii restore defaults 70/70/58",
                RenderGeometry.radius(RenderGeometry.PANEL_RADIUS, 920) == 70
                        && RenderGeometry.radius(RenderGeometry.TOP_RADIUS, 920) == 70
                        && RenderGeometry.radius(RenderGeometry.MAIN_RADIUS, 920) == 70
                        && RenderGeometry.radius(RenderGeometry.CELL_RADIUS, 920) == 58);
        isTrue("editor popups centre-aligned",
                FloatingBallPolicy.centeredLeft(1200, 344) == 428
                        && FloatingBallPolicy.centeredLeft(1200, 364) == 418
                        && FloatingBallPolicy.centeredLeft(1200, 344) + 172
                                == FloatingBallPolicy.centeredLeft(1200, 364) + 182);
        isTrue("sideDock default on", WorkspaceOptions.DEFAULT.sideDock);
        isTrue("sideDock off restores flag",
                !WorkspaceOptions.DEFAULT.withSideDock(false).sideDock);
        isTrue("other options preserve sideDock",
                !WorkspaceOptions.DEFAULT.withSideDock(false)
                        .withAntiBurn(false).sideDock);
        // Dots equidistant and centered for every page count.
        for (int count = 1; count <= 6; count++) {
            float gap = SidePagePolicy.dotGap(90f);
            boolean equal = true;
            for (int i = 2; i < count; i++)
                equal &= Math.abs((SidePagePolicy.dotCenterX(400f, count, i, gap)
                        - SidePagePolicy.dotCenterX(400f, count, i - 1, gap))
                        - gap) < 0.001f;
            isTrue("dots equidistant count=" + count, equal);
            isTrue("dots centered count=" + count, Math.abs(
                    SidePagePolicy.dotCenterX(400f, count, 0, gap)
                    + SidePagePolicy.dotCenterX(400f, count, count - 1, gap)
                    - 400f) < 0.001f);
        }
        // Side push stopped 2026-12-20: nobody stretches.
        isTrue("registered main no stretch while stopped",
                !TaskIdentityPolicy.canStretchRegisteredMain(1, true));
        isTrue("unregistered never stretches",
                !TaskIdentityPolicy.canStretchRegisteredMain(1, false));
        isTrue("registered non-fullscreen no stretch",
                !TaskIdentityPolicy.canStretchRegisteredMain(6, true));
        // 1000458 push/pull stages + anti burn-in.
        MiStepLayout push0 = MiStepLayout.of(1080, 2400, false, 2.75f, false, true);
        MiStepLayout push1 = push0.withPushPull(1f);
        MiStepLayout push2 = push0.withPushPull(2f);
        MiStepLayout push1R = MiStepLayout.of(1080, 2400, true, 2.75f, false, true)
                .withPushPull(1f);
        isTrue("push visible cells 4/3/2", push0.visibleCellCount == 4
                && push1.visibleCellCount == 3 && push2.visibleCellCount == 2);
        isTrue("push1 cells bigger main smaller down",
                push1.cellWidth > push0.cellWidth
                        && push1.cellBounds(0)[3] - push1.cellBounds(0)[1]
                                > push0.cellBounds(0)[3] - push0.cellBounds(0)[1]
                        && push1.mainWidth < push0.mainWidth
                        && push1.mainY > push0.mainY
                        && push1.mainScale < push0.mainScale);
        isTrue("push2 cells bigger main smaller panel fills",
                push2.cellWidth > push1.cellWidth
                        && push2.mainWidth < push1.mainWidth
                        && push2.mainY > push1.mainY);
        isTrue("push visible cells fill to bottom",
                Math.abs(push1.cellBounds(2)[3] - (2400 - push1.bottomReserve)) <= 2
                        && Math.abs(push2.cellBounds(1)[3]
                                - (2400 - push2.bottomReserve)) <= 2);
        // 1000459 user: two side windows at stage 2 measured
        // unequal on device. Visible cells must be exactly equal
        // height at every settled notch, every size/density, and
        // the last visible cell must land on the bottom reserve.
        for (int[] sz : new int[][]{{1080, 2400}, {1200, 2670},
                {1220, 2712}, {1440, 3200}, {720, 1600}}) {
            for (float d : new float[]{2f, 2.75f, 3f, 3.5f}) {
                MiStepLayout base = MiStepLayout.of(sz[0], sz[1],
                        false, d, false, true);
                for (float st : new float[]{1f, 2f}) {
                    MiStepLayout p = base.withPushPull(st);
                    int vis = p.visibleCellCount;
                    int h0 = p.cellBounds(0)[3] - p.cellBounds(0)[1];
                    boolean equal = true;
                    // 1000639: remainder px to first cells so
                    // bottom margin == gap exactly; heights
                    // differ by at most 1px (invisible).
                    for (int i = 1; i < vis; i++)
                        equal &= Math.abs(p.cellBounds(i)[3]
                                - p.cellBounds(i)[1] - h0) <= 1;
                    isTrue("push settled cells equal height "
                            + sz[0] + "x" + sz[1] + " d=" + d + " st=" + st,
                            equal);
                    isTrue("push settled last cell bottom "
                            + sz[0] + "x" + sz[1] + " d=" + d + " st=" + st,
                            p.cellBounds(vis - 1)[3]
                                    == sz[1] - p.bottomReserve);
                    // 1000639: dots in the uniform gap strip,
                    // first cell top == topStrip (panel gap).
                    isTrue("push settled first cell at topStrip "
                            + sz[0] + "x" + sz[1] + " d=" + d + " st=" + st,
                            p.cellBounds(0)[1] == p.topStrip
                                    && p.dotsReserve == 0);
                }
            }
        }
        isTrue("push hidden cells below screen",
                push1.cellBounds(3)[1] >= 2400 - push1.bottomReserve
                        && push2.cellBounds(2)[1] >= 2400 - push2.bottomReserve);
        // Stage 2: main picture and two side windows equal
        // height, tops/bottoms aligned; panel fills above.
        MiStepLayout push2R = MiStepLayout.of(1080, 2400, true, 2.75f,
                false, true).withPushPull(2f);
        isTrue("stage2 main side equal aligned panel fills",
                Math.abs(push2.mainOffsetY - push2.cellBounds(0)[1]) <= 2
                        && Math.abs(push2.mainOffsetY + push2.mainDispHeight
                                - push2.cellBounds(1)[3]) <= 2
                        && Math.abs(push2.mainDispHeight
                                - (push2.cellBounds(1)[3]
                                        - push2.cellBounds(0)[1])) <= 2
                        && push2.panelBottom() == push2.topStrip - push2.gap
                        && push2.topStrip > push0.topStrip);
        isTrue("stage2 mirrored equal aligned",
                Math.abs(push2R.mainOffsetY - push2R.cellBounds(0)[1]) <= 2
                        && Math.abs(push2R.mainDispHeight
                                - push2.mainDispHeight) <= 2
                        && push2R.panelBottom() == push2.panelBottom());
        isTrue("push mirror main width same",
                push1R.mainWidth == push1.mainWidth
                        && push1R.cellWidth == push1.cellWidth);
        isTrue("push drag direction mirrored",
                PushPullPolicy.dragDelta(90f * 2.75f, false, 2.75f) == -1f
                        && PushPullPolicy.dragDelta(90f * 2.75f, true, 2.75f) == 1f);
        isTrue("push snap nearest + fling",
                PushPullPolicy.snapTarget(0.6f, 0f, 0f) == 1f
                        && PushPullPolicy.snapTarget(0.4f, 0f, 0f) == 0f
                        && PushPullPolicy.snapTarget(1.2f, 2f, 1f) == 2f
                        && PushPullPolicy.snapTarget(1.8f, -2f, 2f) == 1f);
        isTrue("antiBurn default on + preserved",
                WorkspaceOptions.DEFAULT.antiBurn
                        && !WorkspaceOptions.DEFAULT.withAntiBurn(false).antiBurn
                        && !WorkspaceOptions.DEFAULT.withAntiBurn(false)
                                .withSideDock(false).antiBurn);
        isTrue("burn offset orbit 1-2px",
                PushPullPolicy.burnOffset(0)[0] == 0
                        && PushPullPolicy.burnOffset(1)[0] == 2
                        && PushPullPolicy.burnOffset(9)[0] == 2
                        && Math.abs(PushPullPolicy.burnOffset(5)[0]) <= 2);
        MiStepLayout pushM1 = push0.withPushPull(-1f);
        MiStepLayout pushM2 = push0.withPushPull(-2f);
        isTrue("push-1 icons main bigger top retracts",
                pushM1.visibleCellCount == 6
                        && pushM1.cellWidth < push0.cellWidth
                        && pushM1.cellBounds(0)[3] - pushM1.cellBounds(0)[1]
                                < push0.cellBounds(0)[3] - push0.cellBounds(0)[1]
                        && pushM1.mainWidth > push0.mainWidth
                        && pushM1.mainY < push0.mainY
                        && pushM1.mainScale > push0.mainScale);
        // Fullscreen notch: 20dp key seam (55px @2.75), no
        // icons, other windows pressed underneath live; main
        // flush bottom and filling the top (full-height scale,
        // seam side cropped under the key seam).
        isTrue("push-2 seam fullscreen narrow key",
                pushM2.visibleCellCount == 0
                        && pushM2.topStrip == 0
                        && pushM2.mainOffsetX == 0
                        && pushM2.mainOffsetY == 0
                        && pushM2.mainDispWidth == 1080
                        && pushM2.mainDispHeight == 2400
                        && pushM2.mainWidth == 1025
                        && pushM2.mainHeight == 2400
                        && pushM2.cellWidth <= 1);
        MiStepLayout pushM2R = MiStepLayout.of(1080, 2400, true, 2.75f,
                false, true).withPushPull(-2f);
        isTrue("push-2 seam fullscreen mirrored",
                pushM2R.mainOffsetX == 0 && pushM2R.mainDispWidth == 1080
                        && pushM2R.mainDispHeight == 2400
                        && pushM2R.mainOffsetY == 0);
        // Six-cell dots seam kept, panel fills the blank band
        // at -1/0/1/2 (bottom = main top - gap).
        for (MiStepLayout p : new MiStepLayout[]{pushM1, push0, push1}) {
            isTrue("panel fills to dots seam stage=" + p.pushStage,
                    p.panelBottom() == p.topStrip - p.gap
                            && p.cellBounds(0)[1] > p.panelBottom());
            TopTaskGeometry tg = new TopTaskGeometry(1080, 2400,
                    p.topStrip, 0, 2.75f, true);
            isTrue("top window height == panel height stage="
                            + p.pushStage,
                    tg.bounds()[3] == p.panelBottom());
        }
        isTrue("six cells equal, column not taller than main",
                pushM1.cellBounds(5)[3] - pushM1.cellBounds(0)[1]
                        <= pushM1.mainHeight
                        && pushM1.cellBounds(0)[1] > pushM1.panelBottom());
        isTrue("stage2 panel fills upper block",
                push2.panelBottom() == push2.topStrip - push2.gap
                        && push2.panelBottom() > push0.panelBottom());
        isTrue("push snap reverse fling",
                PushPullPolicy.snapTarget(-0.6f, 0f, 0f) == -1f
                        && PushPullPolicy.snapTarget(-1.2f, -2f, -1f) == -2f
                        && PushPullPolicy.snapTarget(-1.8f, 2f, -2f) == -1f
                        && PushPullPolicy.clampStage(-9f) == -2f);
        // 1000459 overflow repagination: 4 -> 3/2 windows sends
        // overflow rows to page 2 (pinned to first cells of the
        // next page), back to 4 returns them to page 1.
        // 1000464: add/close one page at every notch moves the
        // dot count by one; default 4 rows = 1 page 1 dot.
        for (int cells : new int[]{6, 4, 3, 2}) {
            int rows = cells * 2;
            isTrue("page add notch cells=" + cells,
                    SidePagePolicy.effectivePages(
                            SidePagePolicy.rowsAfterAdd(rows, cells, 24),
                            cells) == 3);
            isTrue("page close notch cells=" + cells,
                    SidePagePolicy.effectivePages(
                            SidePagePolicy.rowsAfterClose(rows, cells),
                            cells) == 1);
        }
        isTrue("default one page one dot",
                SidePagePolicy.effectivePages(4, 4) == 1
                        && SidePagePolicy.rowsAfterClose(4, 4) == 4);
        isTrue("pageCells 4/3/2/6", push0.pageCellCount == 4
                && push1.pageCellCount == 3 && push2.pageCellCount == 2
                && pushM1.pageCellCount == 6 && pushM2.pageCellCount == 4);
        // 1000461 user: -1 six cells equal height, column top
        // below main top and bottom on main bottom (never
        // taller than main), top retracts less than before.
        {
            int h0 = pushM1.cellBounds(0)[3] - pushM1.cellBounds(0)[1];
            boolean equal6 = true;
            for (int i = 1; i < 6; i++)
                equal6 &= Math.abs(pushM1.cellBounds(i)[3]
                        - pushM1.cellBounds(i)[1] - h0) <= 1;
            // 1000639 uniform margins: cell column top aligns
            // with main top, bottoms align exactly.
            isTrue("push-1 six cells equal height fill main", equal6
                    && pushM1.cellBounds(0)[1] == pushM1.mainY
                    && pushM1.cellBounds(5)[3]
                            == pushM1.mainY + pushM1.mainHeight);
            // 1000639: solved notch retracts the panel more
            // (window block grows so middle gap == gap).
            isTrue("push-1 top retracts solved",
                    push0.mainY - pushM1.mainY <= Math.round(0.07f * 2400));
            MiStepLayout pushM1R = MiStepLayout.of(1080, 2400, true,
                    2.75f, false, true).withPushPull(-1f);
            isTrue("push-1 mirrored six cells",
                    pushM1R.visibleCellCount == 6
                            && pushM1R.cellBounds(5)[3]
                                    == pushM1.cellBounds(5)[3]
                            && pushM1R.mainWidth == pushM1.mainWidth);
        }
        // 1000461 OS1..OS4 compat generation detection.
        isTrue("os compat generations",
                OsCompatPolicy.generation(34, "OS1.0.5.0") == 1
                        && OsCompatPolicy.generation(35, "OS2.0") == 2
                        && OsCompatPolicy.generation(36, "OS3.0.301") == 3
                        && OsCompatPolicy.generation(37, "OS4.0.5.0") == 4
                        && OsCompatPolicy.generation(34, "") == 1
                        && OsCompatPolicy.generation(35, null) == 2
                        && OsCompatPolicy.generation(36, "V816") == 3
                        && OsCompatPolicy.generation(37, "") == 4
                        && OsCompatPolicy.generation(33, "") == 0
                        && OsCompatPolicy.supported(1)
                        && OsCompatPolicy.supported(4)
                        && !OsCompatPolicy.supported(0));
        push2.sidePageCount = 2;
        int[] row2 = push2.sideScrollBounds(2, 0f);
        int[] row3 = push2.sideScrollBounds(3, 0f);
        isTrue("stage2 overflow rows pinned page2 cells",
                row2[1] == push2.cellBounds(0)[1]
                        && row3[1] == push2.cellBounds(1)[1]
                        && row2[3] - row2[1]
                                == push2.cellBounds(0)[3] - push2.cellBounds(0)[1]);
        isTrue("stage2 overflow page delta next page",
                Math.abs(SidePagePolicy.pageDelta(2, 0f,
                                push2.pageCellCount, 2)) == 1f
                        && SidePagePolicy.pageDelta(2, 2f,
                                push2.pageCellCount, 2) == 0f);
        push1.sidePageCount = 2;
        int[] row3s1 = push1.sideScrollBounds(3, 0f);
        isTrue("stage1 overflow row pinned page2 first cell",
                row3s1[1] == push1.cellBounds(0)[1]
                        && Math.abs(SidePagePolicy.pageDelta(3, 0f,
                                push1.pageCellCount, 2)) == 1f);
        isTrue("stage0 overflow back on page1",
                SidePagePolicy.pageDelta(3, 0f, push0.pageCellCount, 1) == 0f
                        && push0.sideScrollBounds(3, 0f)[1]
                                == push0.cellBounds(3)[1]);
        // 1000460 crash regression (K50 2026-12-21): 4 rows in
        // a 6-slot array (main+4 cells+top at index 5), push
        // to 3/2 windows overflowed rows past the array end.
        // Positions must stay in bounds, unique, never top.
        for (int[] cfg : new int[][]{{4, 0, 3}, {4, 0, 2},
                {4, 3, 3}, {4, 2, 2}, {4, 0, 4}, {8, 0, 2},
                {8, 6, 2}, {8, 4, 4}, {24, 22, 2}, {6, 0, 6}, {8, 0, 6}, {12, 6, 6}}) {
            int rows = cfg[0], first = cfg[1], cells = cfg[2];
            int slotCount = rows + 2;
            int topIndex = cells > 4 ? 7 : 5; // 1000461 six cells
            int[] pos = SidePagePolicy.slotPositions(
                    rows, first, cells, slotCount, topIndex);
            boolean[] seen = new boolean[slotCount];
            boolean ok = pos.length == rows;
            for (int p : pos) {
                if (p < 1 || p >= slotCount || p == topIndex || seen[p])
                    ok = false;
                else seen[p] = true;
            }
            for (int i = 0; i < rows; i++) {
                int vr = i - first;
                if (vr >= 0 && vr < cells && pos[i] != 1 + vr)
                    ok = false;
            }
            isTrue("slotPositions rows=" + rows + " first=" + first
                    + " cells=" + cells, ok);
        }
        // Overflow rows never take the top slot (7).
        for (int[] cfg : new int[][]{{8,0,2},{12,0,2},{24,22,2},{8,0,6},{12,6,3}}) {
            int rows=cfg[0], first=cfg[1], cells=cfg[2];
            int slotCount=rows+2;
            int[] pos=SidePagePolicy.slotPositions(rows,first,cells,slotCount,7);
            boolean[] seen=new boolean[slotCount]; boolean ok=pos.length==rows;
            for (int q:pos) {
                if (q<1||q>=slotCount||q==7||seen[q]) ok=false; else seen[q]=true;
            }
            isTrue("slotPositions top-reserve rows="+rows+" cells="+cells, ok);
        }
        {
            int[] region=new int[]{100,200,700,500};
            TopTaskGeometry orig=new TopTaskGeometry(region,2.75f);
            isTrue("top dpi 320", TopTaskGeometry.DISPLAY_DPI==320);
            isTrue("top bounds same rect", java.util.Arrays.equals(orig.bounds(),region));
        }
        // Tablet landscape ignores the switch (no pill row there).
        MiStepLayout tablet = MiStepLayout.of(2560, 1600, false, 2f, true, true);
        isTrue("tablet ignores sideDock", !tablet.sideDock
                || !tablet.tabletLandscape);
    }

    private static void floatingBall() {
        // Ball >= 48dp touch target at any density, snapped to edge.
        isTrue("ball default 56dp", FloatingBallPolicy.ballPx(2.75f) == Math.round(56 * 2.75f));
        eq("ball size slider round trip", 48,
                FloatingBallPolicy.sizeForSlider(FloatingBallPolicy.sliderForSize(48)));
        eq("ball size clamp low", 40, FloatingBallPolicy.clampSizeDp(20));
        eq("ball size clamp high", 64, FloatingBallPolicy.clampSizeDp(99));
        FloatingBallPolicy.State sized = FloatingBallPolicy.parse(
                FloatingBallPolicy.serialize(new FloatingBallPolicy.State()));
        eq("ball size default persisted", 56, sized.sizeDp);
        sized.sizeDp = 40;
        eq("ball size persisted", 40, FloatingBallPolicy.parse(
                FloatingBallPolicy.serialize(sized)).sizeDp);
        isTrue("smaller ball smaller rect",
                FloatingBallPolicy.ballRect(1200, 2670, 2.75f, true, 0.5f,
                        false, 0, 40)[0]
                > FloatingBallPolicy.ballRect(1200, 2670, 2.75f, true, 0.5f,
                        false, 0, 64)[0]);
        int[] right = FloatingBallPolicy.ballRect(1200, 2670, 2.75f,
                true, 0.62f, false, 0);
        int[] left = FloatingBallPolicy.ballRect(1200, 2670, 2.75f,
                false, 0.62f, false, 0);
        eq("ball right edge", 1200 - Math.round(6f * 2.75f), right[2]);
        eq("ball left edge", Math.round(6f * 2.75f), left[0]);
        eq("ball mirror same y", right[1], left[1]);
        // Half-hide slides out by half the disc, touch rect stays full.
        int[] half = FloatingBallPolicy.ballRect(1200, 2670, 2.75f,
                true, 0.62f, true, 0);
        eq("half-hide shift 32%", right[0] + Math.round(
                (right[2] - right[0])
                        * FloatingBallPolicy.HALF_HIDE_SHIFT_FRACTION),
                half[0]);
        isTrue("half-hide visible >=44dp",
                1200 - half[0] >= 44 * 2.75f);
        int[] touch = FloatingBallPolicy.ballTouchRect(1200, 2670, 2.75f,
                true, 0.62f, 0);
        eq("touch rect full", right[0], touch[0]);
        // Keyboard lifts the ball above the IME top.
        int[] lifted = FloatingBallPolicy.ballRect(1200, 2670, 2.75f,
                true, 0.92f, false, 1600);
        isTrue("ball above keyboard", lifted[3] <= 1600);
        // Snap picks nearest edge; height fraction clamps.
        isTrue("snap right", FloatingBallPolicy.snapRight(900f, 1200));
        isTrue("snap left", !FloatingBallPolicy.snapRight(300f, 1200));
        close("frac clamp hi", 0.92f, FloatingBallPolicy.clampFrac(2f));
        close("frac clamp lo", 0.08f, FloatingBallPolicy.clampFrac(-1f));
        // Capsule anchored inward from the ball, on-screen, scroll cap.
        int[] capsule = FloatingBallPolicy.capsuleRect(1200, 2670, 2.75f,
                true, 0.62f, 8, 0);
        isTrue("capsule left of ball", capsule[2] <= right[0]);
        isTrue("capsule on screen", capsule[0] >= 0 && capsule[2] <= 1200);
        int[] capsuleLeft = FloatingBallPolicy.capsuleRect(1200, 2670,
                2.75f, false, 0.62f, 8, 0);
        isTrue("capsule right of left ball", capsuleLeft[0] >= left[2]);
        // 1000449: ball in top panel -> capsule stays anchored to
        // ball (horizontal, covering beneath), not shifted below panel.
        int[] capsuleTop = FloatingBallPolicy.capsuleRect(1200, 2670,
                2.75f, true, 0.1468f, 8, 0);
        isTrue("capsule anchored at top-panel ball",
                capsuleTop[1] < 600 && capsuleTop[3] > capsuleTop[1]);
        int[] capsuleTopLeft = FloatingBallPolicy.capsuleRect(1200, 2670,
                2.75f, false, 0.1468f, 8, 0);
        isTrue("capsule anchored at top-panel ball left mirror",
                capsuleTopLeft[1] == capsuleTop[1]
                        && capsuleTopLeft[0] >= 0);
        int[] many = FloatingBallPolicy.capsuleRect(1080, 2400, 2.625f,
                true, 0.5f, 30, 0);
        isTrue("capsule capped to screen", many[0] >= 0 && many[2] <= 1080);
        // 1000438: multi-row wrap, no scrolling: 30 tools grow
        // taller than one row, all rows accounted for.
        int manyCols = FloatingBallPolicy.capsuleColumns(
                many[2] - many[0], 2.625f);
        isTrue("capsule multi-row height",
                FloatingBallPolicy.capsuleRows(30, manyCols) > 1
                        && many[3] - many[1] == FloatingBallPolicy
                                .capsuleHeightPx(FloatingBallPolicy
                                        .capsuleRows(30, manyCols), 2.625f)
                        && many[3] - many[1] > Math.round(64f * 2.625f));
        int[] few = FloatingBallPolicy.capsuleRect(1200, 2670, 2.75f,
                true, 0.62f, 4, 0);
        isTrue("capsule one row height unchanged",
                few[3] - few[1]
                        == FloatingBallPolicy.capsuleHeightPx(1, 2.75f)
                        && FloatingBallPolicy.capsuleRows(8,
                                FloatingBallPolicy.capsuleColumns(
                                        capsule[2] - capsule[0], 2.75f)) >= 1);
        // 1000443 two-row capsule touch: height follows rows and
        // the 2D hit test lands on the lower-row tool, not the
        // same-column upper one (root cause was X-only hit test).
        float dens = 2.75f;
        int capW = 2 * Math.round(6f * dens)
                + 8 * Math.round(44f * dens);
        eq("capsule cols 8", 8,
                FloatingBallPolicy.capsuleColumns(capW, dens));
        eq("capsule touch height two rows",
                FloatingBallPolicy.capsuleHeightPx(2, dens),
                FloatingBallPolicy.capsuleTouchHeightPx(12, capW, dens));
        isTrue("two-row touch taller than one row",
                FloatingBallPolicy.capsuleTouchHeightPx(12, capW, dens)
                        > FloatingBallPolicy.capsuleTouchHeightPx(
                                8, capW, dens));
        float pad = 6f * dens, slot = 44f * dens, rowH = 52f * dens;
        eq("capsule hit upper-left", 0,
                FloatingBallPolicy.capsuleHitIndex(12, capW, dens,
                        pad + slot / 2f, pad + rowH / 2f));
        eq("capsule hit lower-left is row2 not row1", 8,
                FloatingBallPolicy.capsuleHitIndex(12, capW, dens,
                        pad + slot / 2f, pad + rowH + rowH / 2f));
        eq("capsule hit lower third", 10,
                FloatingBallPolicy.capsuleHitIndex(12, capW, dens,
                        pad + slot * 2 + slot / 2f,
                        pad + rowH + rowH / 2f));
        eq("capsule hit empty lower slot", -1,
                FloatingBallPolicy.capsuleHitIndex(12, capW, dens,
                        pad + slot * 5 + slot / 2f,
                        pad + rowH + rowH / 2f));
        eq("capsule hit pad misses", -1,
                FloatingBallPolicy.capsuleHitIndex(12, capW, dens,
                        1f, pad + rowH / 2f));
        // Metric rotation pairs + fixed modes.
        eq("rotate even", "memory",
                FloatingBallPolicy.metricPair(0, 0)[0]);
        eq("rotate odd", "power",
                FloatingBallPolicy.metricPair(0, 1)[0]);
        eq("fixed mem/temp", "temperature",
                FloatingBallPolicy.metricPair(3, 7)[1]);
        // State round-trip + garbage tolerance.
        FloatingBallPolicy.State state = FloatingBallPolicy.parse(
                "0,0.5,80,3,1");
        isTrue("state left", !state.rightEdge);
        close("state yFrac", 0.5f, state.yFrac);
        eq("state alpha", 80, state.alphaPercent);
        eq("state mode", 3, state.metricsMode);
        isTrue("state fixed", state.fixed);
        eq("old state capsule alpha default", 100,
                state.capsuleAlphaPercent);
        eq("old state showGen default", 0, state.showGen);
        state.capsuleAlphaPercent = 60;
        state.showGen = 7;
        eq("state round trip", "0,0.5,80,3,1,60,7,1,56",
                FloatingBallPolicy.serialize(state));
        FloatingBallPolicy.State reparsed = FloatingBallPolicy.parse(
                FloatingBallPolicy.serialize(state));
        eq("capsule alpha round trip", 60, reparsed.capsuleAlphaPercent);
        eq("showGen round trip", 7, reparsed.showGen);
        // Editor menu: above capsule by default, below when tight.
        int menuH = Math.round(52f * 2.75f);
        isTrue("editor menu above",
                FloatingBallPolicy.editorMenuTop(1000, 1176, menuH,
                        2670, 2.75f) + menuH < 1000);
        isTrue("editor menu below when no room above",
                FloatingBallPolicy.editorMenuTop(100, 276, menuH,
                        2670, 2.75f) >= 276);
        int clamped = FloatingBallPolicy.editorMenuTop(2600, 2670,
                menuH, 2670, 2.75f);
        isTrue("editor menu clamped on screen",
                clamped >= 0 && clamped + menuH <= 2670);
        FloatingBallPolicy.State fallback =
                FloatingBallPolicy.parse("garbage,,");
        isTrue("state fallback right", fallback.rightEdge);
        eq("alpha slider max", 12, FloatingBallPolicy.sliderForAlpha(100));
        eq("alpha slider 80", 8, FloatingBallPolicy.sliderForAlpha(80));
        eq("alpha slider min", 0, FloatingBallPolicy.sliderForAlpha(40));
        eq("alpha from slider 85", 85, FloatingBallPolicy.alphaForSlider(9));
        eq("alpha slider clamp lo", 40, FloatingBallPolicy.alphaForSlider(-1));
        eq("alpha slider clamp hi", 100, FloatingBallPolicy.alphaForSlider(99));
        eq("alpha 85 round trip", 85, FloatingBallPolicy.parse(
                "1,0.62,85,0,0,45,0").alphaPercent);
        isTrue("old state auto edge default", state.autoHalfHide);
        eq("auto edge off parse", false, FloatingBallPolicy.parse(
                "1,0.62,100,0,0,100,0,0").autoHalfHide);
        FloatingBallPolicy.State edge = new FloatingBallPolicy.State();
        isTrue("half hide auto+unfixed",
                FloatingBallPolicy.shouldHalfHide(edge));
        edge.fixed = true;
        isTrue("half hide fixed wins",
                !FloatingBallPolicy.shouldHalfHide(edge));
        edge.fixed = false; edge.autoHalfHide = false;
        isTrue("half hide off", !FloatingBallPolicy.shouldHalfHide(edge));
        // Close zone: bottom centre only.
        isTrue("close zone centre", FloatingBallPolicy.inCloseZone(
                600f, 2670f - 72f * 2.75f, 1200, 2670, 2.75f));
        isTrue("close zone not corner", !FloatingBallPolicy.inCloseZone(
                60f, 2600f, 1200, 2670, 2.75f));
    }

    private static void foldableGeometry() {
        eq("phone compact", FoldableGeometryPolicy.TIER_COMPACT,
                FoldableGeometryPolicy.tier(1080, 2400));
        eq("fold inner wide", FoldableGeometryPolicy.TIER_WIDE,
                FoldableGeometryPolicy.tier(1812, 2176));
        eq("landscape", FoldableGeometryPolicy.TIER_LANDSCAPE,
                FoldableGeometryPolicy.tier(2176, 1812));
        eq("degenerate compact", FoldableGeometryPolicy.TIER_COMPACT,
                FoldableGeometryPolicy.tier(0, 0));
        int[] dp = FoldableGeometryPolicy.configDp(1080, 2400, 420);
        eq("configDp w", 411, dp[0]);
        eq("configDp smallest", Math.min(dp[0], dp[1]), dp[2]);
        float tile = FoldableGeometryPolicy.railTileWidth(1000f, 20f, 2.625f);
        int count = FoldableGeometryPolicy.railTileCount(1000f, 20f, 2.625f);
        close("rail fills exactly", 960f, tile * count);
    }

    private static void swipeRegions() {
        int h = 2670;
        float density = 2.75f;
        int stripTop = SwipeRegionPolicy.systemStripTop(h, density);
        isTrue("system strip at physical bottom", stripTop < h && stripTop > h - 200);
        // Physical bottom = system, white-bar band = main, pill = pill.
        eq("bottom is system", SwipeRegionPolicy.REGION_SYSTEM,
                SwipeRegionPolicy.classify(600f, h - 5f, 300, 1170, h, density, false));
        eq("pill band is pill", SwipeRegionPolicy.REGION_PILL,
                SwipeRegionPolicy.classify(600f, stripTop - 10f, 300, 1170, h, density, true));
        int whiteTop = SwipeRegionPolicy.whiteBarStripTop(h);
        isTrue("white bar above system strip", whiteTop < stripTop);
    }

    private static void stillPolicy() {
        isTrue("settled occupied may enter still",
                StillPolicy.canEnter(true, false, false, false, false, false, false, false));
        isTrue("empty may not enter still",
                !StillPolicy.canEnter(false, false, false, false, false, false, false, false));
        isTrue("already still may not re-enter",
                !StillPolicy.canEnter(true, false, false, false, false, false, false, true));
        // Never autoplay a session we did not pause ourselves.
        isTrue("resume plays only ours", StillPolicy.shouldPlayOnResume(true, true));
        isTrue("user-paused stays paused", !StillPolicy.shouldPlayOnResume(false, true));
        isTrue("was-not-playing stays", !StillPolicy.shouldPlayOnResume(true, false));
        // Still follows the task into small windows, resumes on main.
        eq("drag to main resumes", StillPolicy.CARRY_RESUME_TO_MAIN,
                StillPolicy.carryForDragPlan(DragSwapPolicy.PLAN_SIDE_TO_MAIN));
        eq("side-side keeps still", StillPolicy.CARRY_KEEP_STILL,
                StillPolicy.carryForDragPlan(DragSwapPolicy.PLAN_SIDE_SIDE));
        eq("cancel keeps still", StillPolicy.CARRY_KEEP_STILL,
                StillPolicy.carryForDragPlan(DragSwapPolicy.PLAN_CANCEL));
        eq("exit keeps still", StillPolicy.CARRY_KEEP_STILL,
                StillPolicy.carryForMove(StillPolicy.MOVE_EXIT_WORKSPACE));
        eq("lock keeps still", StillPolicy.CARRY_KEEP_STILL,
                StillPolicy.carryForMove(StillPolicy.MOVE_LOCK_SCREEN));
        eq("close releases no-play", StillPolicy.CARRY_RELEASE_NO_PLAY,
                StillPolicy.carryForMove(StillPolicy.MOVE_CLOSE_TASK));
        isTrue("re-suppress still", StillPolicy.shouldReSuppress(true, false));
        isTrue("never suppress user resume", !StillPolicy.shouldReSuppress(true, true));
        isTrue("delays start at 0", StillPolicy.RE_SUPPRESS_DELAYS_MS[0] == 0L);
    }

    private static void cornerGrab() {
        close("clamp01 low", 0f, CornerGrabPolicy.clamp01(-1f));
        close("clamp01 high", 1f, CornerGrabPolicy.clamp01(2f));
        // Mirror: outward is -dx when main is on the right, +dx on left.
        close("drag mirror", CornerGrabPolicy.dragDelta(-100f, -50f, true, 2.75f),
                CornerGrabPolicy.dragDelta(100f, -50f, false, 2.75f));
        // Split axes: outward moves side only, up moves top only.
        close("side axis outward only",
                CornerGrabPolicy.dragDeltaSide(-100f, true, 2.75f),
                100f / (CornerGrabPolicy.TRAVEL_DP * 2.75f));
        close("top axis up only",
                CornerGrabPolicy.dragDeltaTop(-100f, 2.75f),
                100f / (CornerGrabPolicy.TRAVEL_DP * 2.75f));
        close("top axis ignores dx sign",
                CornerGrabPolicy.dragDeltaTop(0f, 2.75f), 0f);
        close("snap past threshold", 1f, CornerGrabPolicy.snapTarget(0.4f, 0f, 0f));
        close("snap short returns", 0f, CornerGrabPolicy.snapTarget(0.2f, 0f, 0f));
        close("hysteresis stays docked", 1f, CornerGrabPolicy.snapTarget(0.8f, 0f, 1f));
        close("hysteresis restores", 0f, CornerGrabPolicy.snapTarget(0.6f, 0f, 1f));
        close("fling docks", 1f, CornerGrabPolicy.snapTarget(0.1f, 2f, 0f));
        isTrue("tap within window", CornerGrabPolicy.tapToggle(1000L, 1300L));
        isTrue("long press not tap", !CornerGrabPolicy.tapToggle(1000L, 2000L));
        close("alpha inverse", 1f,
                CornerGrabPolicy.liveAlpha(0.7f) + CornerGrabPolicy.stripAlpha(0.7f));
    }

    private static void dragSwap() {
        eq("side to main plan", DragSwapPolicy.PLAN_SIDE_TO_MAIN,
                DragSwapPolicy.plan(false, DragSwapPolicy.MAIN, false, false));
        eq("top to main plan", DragSwapPolicy.PLAN_TOP_TO_MAIN,
                DragSwapPolicy.plan(true, DragSwapPolicy.MAIN, false, false));
        eq("cell to empty top", DragSwapPolicy.PLAN_CELL_TO_TOP_EMPTY,
                DragSwapPolicy.plan(false, DragSwapPolicy.TOP, false, false));
        eq("cell top swap", DragSwapPolicy.PLAN_CELL_TOP_SWAP,
                DragSwapPolicy.plan(false, DragSwapPolicy.TOP, false, true));
        eq("no target cancels", DragSwapPolicy.PLAN_CANCEL,
                DragSwapPolicy.plan(false, DragSwapPolicy.NONE, false, false));
        isTrue("arm expiry", DragSwapPolicy.armExpired(0L,
                DragSwapPolicy.ARM_TIMEOUT_MS + 1));
        isTrue("contains inside", DragSwapPolicy.contains(
                new int[]{0, 0, 100, 100}, 50f, 50f));
        isTrue("contains outside", !DragSwapPolicy.contains(
                new int[]{0, 0, 100, 100}, 150f, 50f));
        // Any-window drag: top=7, side=1..6, empty included.
        eq("any side->empty top claims", DragSwapPolicy.PLAN_CELL_TO_TOP_EMPTY,
                DragSwapPolicy.planAny(3,DragSwapPolicy.SIDE,7,7,true,false));
        eq("any top->side occupied", DragSwapPolicy.PLAN_TOP_CELL_SWAP,
                DragSwapPolicy.planAny(7,DragSwapPolicy.SIDE,3,7,true,true));
        eq("any top->empty side", DragSwapPolicy.PLAN_TOP_TO_CELL_EMPTY,
                DragSwapPolicy.planAny(7,DragSwapPolicy.SIDE,3,7,true,false));
        eq("any side->top occupied", DragSwapPolicy.PLAN_CELL_TOP_SWAP,
                DragSwapPolicy.planAny(3,DragSwapPolicy.SIDE,7,7,true,true));
        eq("any side->side", DragSwapPolicy.PLAN_SIDE_SIDE,
                DragSwapPolicy.planAny(2,DragSwapPolicy.SIDE,5,7,true,true));
        eq("any side->empty side", DragSwapPolicy.PLAN_SIDE_SIDE,
                DragSwapPolicy.planAny(2,DragSwapPolicy.SIDE,5,7,true,false));
        eq("any empty source cancels", DragSwapPolicy.PLAN_CANCEL,
                DragSwapPolicy.planAny(3,DragSwapPolicy.SIDE,5,7,false,true));
        eq("any self cancels", DragSwapPolicy.PLAN_CANCEL,
                DragSwapPolicy.planAny(3,DragSwapPolicy.SIDE,3,7,true,true));
        eq("any top->main", DragSwapPolicy.PLAN_TOP_TO_MAIN,
                DragSwapPolicy.planAny(7,DragSwapPolicy.MAIN,-1,7,true,false));
        eq("any side->main", DragSwapPolicy.PLAN_SIDE_TO_MAIN,
                DragSwapPolicy.planAny(4,DragSwapPolicy.MAIN,-1,7,true,false));
        eq("side side keeps still", StillPolicy.CARRY_KEEP_STILL,
                StillPolicy.carryForDragPlan(DragSwapPolicy.PLAN_SIDE_SIDE));
        eq("top to main resumes", StillPolicy.CARRY_RESUME_TO_MAIN,
                StillPolicy.carryForDragPlan(DragSwapPolicy.PLAN_TOP_TO_MAIN));
        int[] clipped = DragSwapPolicy.clip(new int[]{-10, -10, 200, 200},
                new int[]{0, 0, 100, 100});
        isTrue("clip inside bounds", Arrays.equals(clipped, new int[]{0, 0, 100, 100}));
    }

    private static void taskAndDisplayPolicies() {
        isTrue("current user allowed",
                TaskUserPolicy.allows(0, 0, List.of(10)));
        isTrue("profile user allowed",
                TaskUserPolicy.allows(10, 0, List.of(10)));
        isTrue("other user rejected",
                !TaskUserPolicy.allows(11, 0, List.of(10)));
        isTrue("phone not tablet", !WorkspaceDisplayPolicy.isTablet(1080, 2400, 420));
        eq("phone rotation forced portrait", 0,
                WorkspaceDisplayPolicy.rotation(false, 1));
        eq("tablet rotation kept", 1, WorkspaceDisplayPolicy.rotation(true, 1));
        isTrue("zoom reassert only when live",
                ZoomLifecyclePolicy.shouldReassertGeometry(true, true, true));
        isTrue("zoom no reassert screen off",
                !ZoomLifecyclePolicy.shouldReassertGeometry(true, true, false));
        // Bottom-centre entry needs the gesture line hidden, else it
        // falls back to the status-bar entry.
        eq("entry fallback", WorkspaceOptions.STATUS_BAR_INWARD,
                EntryGesturePolicy.effectiveMode(
                        WorkspaceOptions.BOTTOM_CENTER_OUTWARD, false));
        eq("entry kept when line hidden", WorkspaceOptions.BOTTOM_CENTER_OUTWARD,
                EntryGesturePolicy.effectiveMode(
                        WorkspaceOptions.BOTTOM_CENTER_OUTWARD, true));
    }

    private static void miscPolicies() {
        // Clipboard history: newest first, de-duplicated, capped.
        ClipboardHistory history = new ClipboardHistory();
        history.add("a", false);
        history.add("b", false);
        history.add("a", false);
        history.add("secret", true);
        List<String> items = history.snapshot();
        eq("clipboard dedup size", 2, items.size());
        eq("clipboard newest first", "a", items.get(0));
        // Reflection probe: unknown package probes nothing, never throws.
        isTrue("probe unknown pkg",
                ReflectionProbe.probe("com.example.none", null).contains("ok=0/0"));
        isTrue("probe missing class reported",
                ReflectionProbe.probe("android", SelfCheckMain.class.getClassLoader())
                        .contains("miss="));
    }

    /** New core logic (rewrite A/B): identity guards + backoff. */
    private static void corePolicies() {
        // P1-1: mode=fullscreen alone never stretches Home, and the
        // registry alone never suffices either.
        isTrue("ordinary registered main may stretch",
                TaskIdentityPolicy.canStretchMain(1, 1, "com.example.app",
                        "com.miui.home", true));
        isTrue("home never stretches (empty main)",
                !TaskIdentityPolicy.canStretchMain(1, 2, "com.miui.home",
                        "com.miui.home", true));
        isTrue("third-party home never stretches",
                !TaskIdentityPolicy.canStretchMain(1, 1, "com.example.launcher",
                        "com.example.launcher", true));
        isTrue("unregistered never stretches",
                !TaskIdentityPolicy.canStretchMain(1, 1, "com.example.app",
                        "com.miui.home", false));
        // P1-2 central gate: capture writes fail closed, restore passes.
        eq("capture on home blocked", TaskIdentityPolicy.WctDecision.BLOCK_HOME,
                TaskIdentityPolicy.wctDecision(true, true, 2, "com.miui.home", "com.miui.home"));
        eq("capture unknown blocked",
                TaskIdentityPolicy.WctDecision.BLOCK_UNKNOWN_IDENTITY,
                TaskIdentityPolicy.wctDecision(true, false, 1, "com.example.app", "com.miui.home"));
        eq("capture ordinary allowed", TaskIdentityPolicy.WctDecision.ALLOW,
                TaskIdentityPolicy.wctDecision(true, true, 1, "com.example.app", "com.miui.home"));
        eq("restore always allowed", TaskIdentityPolicy.WctDecision.ALLOW,
                TaskIdentityPolicy.wctDecision(false, true, 2, "com.miui.home", "com.miui.home"));
        isTrue("bounds capture", TaskIdentityPolicy.isCaptureWrite("setBounds", 0, false, false));
        isTrue("empty bounds restore", !TaskIdentityPolicy.isCaptureWrite("setBounds", 0, true, false));
        isTrue("inherit mode restore",
                !TaskIdentityPolicy.isCaptureWrite("setWindowingMode", 0, true, false));
        isTrue("unhide restore", !TaskIdentityPolicy.isCaptureWrite("setHidden", 0, true, false));
        isTrue("appBounds capture", TaskIdentityPolicy.isCaptureWrite("setAppBounds", 0, false, false));
        isTrue("screenDp capture", TaskIdentityPolicy.isCaptureWrite("setScreenSizeDp", 400, true, false));
        isTrue("alwaysOnTop capture", TaskIdentityPolicy.isCaptureWrite("setAlwaysOnTop", 0, true, true));
        isTrue("focusable false capture", TaskIdentityPolicy.isCaptureWrite("setFocusable", 0, true, false));
        isTrue("mode -1 not gated", !new HostCorePolicy.WctChange(false,false,-1,0,false,false,false).gated());
        isTrue("unknown gated blocked", !HostCorePolicy.wctChangeAllowed(new HostCorePolicy.WctChange(true,false,6,0,false,false,false), false, -1, null, "com.miui.home"));
        // Registry: exact match only, stale sequence rejected, dead
        // owner matches nothing, empty registration clears.
        MainTaskRegistry registry = new MainTaskRegistry();
        Object owner = new Object();
        Object token = new Object();
        isTrue("registry offer", registry.offer(owner, 1L, token, 42, 0, 0));
        isTrue("registry exact match", registry.matches(true, token, 42, 0, 0));
        isTrue("registry recycled id no match",
                !registry.matches(true, new Object(), 42, 0, 0));
        isTrue("registry dead owner no match", !registry.matches(false, token, 42, 0, 0));
        isTrue("registry stale rejected", !registry.offer(owner, 1L, token, 43, 0, 0));
        isTrue("registry clear on empty", registry.offer(owner, 2L, null, -1, 0, 0));
        isTrue("registry cleared", registry.snapshot(true) == null);
        // Backoff: change resets, unchanged doubles to cap, screen
        // off parks; rotation retry stays inside its budget.
        eq("poll reset on change", BackoffPolicy.POLL_MIN_MS,
                BackoffPolicy.nextPollDelayMs(8000L, true, true));
        eq("poll doubles", 1000L, BackoffPolicy.nextPollDelayMs(500L, false, true));
        eq("poll capped", BackoffPolicy.POLL_MAX_MS,
                BackoffPolicy.nextPollDelayMs(29000L, false, true));
        eq("poll screen off parks", BackoffPolicy.POLL_SCREEN_OFF_MS,
                BackoffPolicy.nextPollDelayMs(250L, true, false));
        isTrue("rotation retry in budget",
                BackoffPolicy.rotationRetryDelayMs(0, 0L) > 0L);
        eq("rotation retry exhausted", -1L,
                BackoffPolicy.rotationRetryDelayMs(9, 10000L));
        // HostCorePolicy: bounds writes need canonical identity,
        // Home is refused even when the slot claims it.
        Object slotToken = new Object();
        isTrue("open bounds ordinary bound slot",
                HostCorePolicy.mayWriteOpenBounds(true, 7, slotToken, "com.example.app",
                        false, 7, slotToken, "com.example.app", 1, 6, false, 0,
                        "com.miui.home"));
        isTrue("open bounds home refused",
                !HostCorePolicy.mayWriteOpenBounds(true, 7, slotToken, "com.miui.home",
                        false, 7, slotToken, "com.miui.home", 2, 1, false, 0,
                        "com.miui.home"));
        isTrue("open bounds token mismatch refused",
                !HostCorePolicy.mayWriteOpenBounds(true, 7, slotToken, "com.example.app",
                        false, 7, new Object(), "com.example.app", 1, 6, false, 0,
                        "com.miui.home"));
        isTrue("epoch stale refused", !HostCorePolicy.epochCurrent(1L, 2L, 3L, 3L));
        isTrue("epoch current ok", HostCorePolicy.epochCurrent(2L, 2L, 3L, 3L));
        // Push/pull dedupe must include the width factor (mirror bug).
        isTrue("motion dedupe wf change not unchanged",
                !HostCorePolicy.motionZoomUnchanged(1f, 0f, 0f, 1.2f, 1f, 0f, 0f, 1.0f));
        // 1000477 opt4: quantised dedupe skips <2px steps only.
        isTrue("motion dedupe quantize small step skipped",
                HostCorePolicy.motionZoomUnchanged(1.001f, 1.5f, 0f, 1.001f,
                        1f, 0f, 0f, 1f, true));
        isTrue("motion dedupe quantize big step sent",
                !HostCorePolicy.motionZoomUnchanged(1.01f, 0f, 0f, 1f,
                        1f, 0f, 0f, 1f, true));
        isTrue("motion dedupe unquantized small step sent",
                !HostCorePolicy.motionZoomUnchanged(1.001f, 1.5f, 0f, 1.001f,
                        1f, 0f, 0f, 1f, false));
        close("width factor rest", 1f, HostCorePolicy.widthFactor(800, 800, 700, 0f));
        isTrue("width factor grows", HostCorePolicy.widthFactor(900, 800, 700, 1f) > 1f);
        eq("heartbeat idle backoff", HostCorePolicy.IDLE_BACKOFF_MS,
                HostCorePolicy.heartbeatDelayMs(false, false));
        eq("heartbeat still renews", HostCorePolicy.LEASE_MS,
                HostCorePolicy.heartbeatDelayMs(false, true));
        eq("heartbeat active lease cadence", HostCorePolicy.LEASE_MS,
                HostCorePolicy.heartbeatDelayMs(true, false));

        // 1000631 WindowGeometry: one ratio law, capsule cap,
        // anti-clip only masked screen corner, mirror, uniform gap.
        close("wg ratio scales", 36f, WindowGeometry.radiusPx(80f, 200f, 100, 400)); // 1000643 cap 36% user approved
        close("wg capsule cap", 56.16f, WindowGeometry.radiusPx(100f, 100f, 156, 346)); // 156*0.36, under half-side
        float[] wg = WindowGeometry.cornerRadiiPx(30f, 300f, 300, 600,
                RenderGeometry.CORNER_BR, 140, 14, true);
        close("wg base corner", 30f, wg[0]);
        // 1000640: full floor 140-14=126, no 40% cap (120).
        close("wg screen corner floored", 126f, wg[4]);
        float[] wgOff = WindowGeometry.cornerRadiiPx(30f, 300f, 300, 600,
                RenderGeometry.CORNER_BR, 140, 14, false);
        close("wg anti-clip off", 30f, wgOff[4]);
        int[] mir = WindowGeometry.mirrorX(new int[]{14, 0, 300, 600}, 1200);
        eq("wg mirror left", 900, mir[0]);
        eq("wg mirror right", 1186, mir[2]);
        int gap = WindowGeometry.gapPx(1200);
        isTrue("wg uniform gaps", WindowGeometry.uniformGaps(1200,
                new int[]{gap, 0, 800, 600, 800 + gap, 0, 1200 - gap, 600}));
        int[][] zones = WindowGeometry.cornerMaskZones(0, 0, 300, 600,
                new float[]{30,30,30,30,30,30,30,30});
        eq("wg mask zone tl", 30, zones[0][2]);
        eq("wg mask zone br", 270, zones[2][0]);
        isTrue("recovery write once", !HostCorePolicy.recoveryWriteAllowed(true, true, 0));
    }

    private static void eq(String name, Object expected, Object actual) {
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(name + ": expected=" + expected + " actual=" + actual);
        }
    }

    private static void close(String name, float expected, float actual) {
        checks++;
        if (Math.abs(expected - actual) > 0.001f) {
            throw new AssertionError(name + ": expected=" + expected + " actual=" + actual);
        }
    }

    private static void isTrue(String name, boolean value) {
        checks++;
        if (!value) throw new AssertionError(name + ": expected true");
    }
}
