package com.jiusis.mistep;

import java.util.Arrays;
import java.util.List;

/** v1.0.41 bar customization model: bottom order/mirroring, centre,
 *  top grid placement/resize, countdown, fold tiers, IME switch. */
public final class BarCustomPolicyTest {
    private static int checks;
    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    public static void main(String[] args) {
        // Default bottom order reproduces v1.0.40 in both orientations:
        // main-left left-to-right, main-right is the exact mirror.
        List<String> def = BarCustomPolicy.parseBottom("");
        check(def.equals(Arrays.asList("prev", "next", "torch", "record",
                "shot", "clipboard", "settings", "exit")), "default order");
        check(BarCustomPolicy.displayBottom(def, true).equals(Arrays.asList(
                "exit", "settings", "clipboard", "shot",
                "record", "torch", "next", "prev")), "mirrored order");
        check(BarCustomPolicy.canonicalBottom(
                BarCustomPolicy.displayBottom(def, true), true).equals(def),
                "mirror round trip");
        // Corrupt/unknown/duplicate entries drop, custom app/shortcut keep.
        List<String> parsed = BarCustomPolicy.parseBottom(
                "exit,bogus,exit,app:com.example,shortcut:com.example/id1,nav_back");
        check(parsed.equals(Arrays.asList("exit", "app:com.example",
                "shortcut:com.example/id1", "nav_back")), "parse filters");
        check(BarCustomPolicy.serializeBottom(parsed)
                .equals("exit,app:com.example,shortcut:com.example/id1,nav_back"),
                "serialize round trip");
        check(BarCustomPolicy.parseBottom("bogus").equals(def),
                "all-corrupt falls back to default");
        check(BarCustomPolicy.parseBottom("none").isEmpty()
                && BarCustomPolicy.serializeBottom(
                        java.util.Collections.emptyList()).equals("none"),
                "emptied bottom bar stays empty");
        check(BarCustomPolicy.moveBottom(def, 0, 2).get(2).equals("prev"),
                "move reorder");
        // Library: legacy 8 + 14 entries (nav keys split into three).
        check(BarCustomPolicy.BOTTOM_LIBRARY.length == 24, "library size");
        for (String id : new String[]{"swap_side", "note", "app_search",
                "ringer", "dark_mode", "calculator", "recorder", "timer",
                "nav_back", "nav_home", "nav_recents", "dnd", "cast",
                "lock_screen", "custom_app", "custom_shortcut"})
            check(!BarCustomPolicy.bottomLabel(id).isEmpty(), "label " + id);
        check(BarCustomPolicy.legacyButton("exit") == WorkspaceOptions.EXIT
                && BarCustomPolicy.legacyButton("dnd") == -1, "legacy mapping");

        // Centre styles/metrics/text.
        check(BarCustomPolicy.clampCenterStyle(99) == BarCustomPolicy.CENTER_BRAND
                && BarCustomPolicy.clampCenterStyle(4)
                == BarCustomPolicy.CENTER_BATTERY, "style clamp");
        check(BarCustomPolicy.parseMetrics("power,bogus,memory")
                .equals(Arrays.asList("power", "memory")), "metrics parse");
        check(BarCustomPolicy.parseMetrics("").size() == 4, "metrics default");
        check(BarCustomPolicy.cleanCenterText("  ").equals("Mi Step")
                && BarCustomPolicy.cleanCenterText(" 大石头 ").equals("大石头"),
                "brand text clean");
        // Dual-line anchors v1.0.50: BOTH columns left-aligned,
        // left at inset, right at width/2+inset.
        check(BarCustomPolicy.dualAnchorX(200f, false, 12f) == 12f
                && BarCustomPolicy.dualAnchorX(200f, true, 12f) == 112f,
                "dual anchors both left");
        check(BarCustomPolicy.dualAnchorX(200f, false, 500f) == 100f
                && BarCustomPolicy.dualAnchorX(200f, true, -5f) == 100f,
                "dual inset clamped");
        check("功耗".equals(BarCustomPolicy.METRIC_LABELS[4]),
                "power label has no approx");
        // Icon row: equal-width columns, label/value share a centre.
        check(BarCustomPolicy.iconColumnCenterX(400f, 0, 4) == 50f
                && BarCustomPolicy.iconColumnCenterX(400f, 1, 4) == 150f
                && BarCustomPolicy.iconColumnCenterX(400f, 2, 4) == 250f
                && BarCustomPolicy.iconColumnCenterX(400f, 3, 4) == 350f,
                "icon columns equal width");
        check(BarCustomPolicy.iconColumnCenterX(400f, 0, 1) == 200f
                && BarCustomPolicy.iconColumnCenterX(400f, 9, 4) == 350f
                && BarCustomPolicy.iconColumnCenterX(400f, 0, 0) == 0f,
                "icon column clamp");
        // Ink centring: bounds [2,42] drawn at x=128 span [130,170],
        // centred on 150 even though the advance starts at 0.
        check(BarCustomPolicy.inkCenteredX(150f, 2f, 42f) == 128f,
                "ink centred on column");

        // Top grid v1.0.50: 16 rows, ~51 columns at design aspect.
        check(BarCustomPolicy.GRID_ROWS == 16, "16 rows");
        check(BarCustomPolicy.gridColumns(1158, 356) >= 50
                && BarCustomPolicy.gridColumns(1158, 356) <= 53,
                "design columns ~51");
        check(BarCustomPolicy.gridColumns(1800, 356)
                > BarCustomPolicy.gridColumns(900, 356), "wide area more columns");
        check(BarCustomPolicy.gridColumns(4000, 356) == 60,
                "columns clamp 60");
        check(BarCustomPolicy.gridColumns(0, 0) == 51, "columns fallback");
        List<BarCustomPolicy.Widget> top = BarCustomPolicy.parseTop("");
        check(top.size() == 7, "default widgets v1.0.60 layout");
        for (BarCustomPolicy.Widget w : top)
            check(w.inside(51), "default inside grid " + w.type);
        for (int i = 0; i < top.size(); i++)
            for (int j = i + 1; j < top.size(); j++)
                check(!top.get(i).overlaps(top.get(j)), "defaults disjoint");
        String stored = BarCustomPolicy.serializeTop(top);
        check(stored.startsWith("v2;"), "serialize carries v2 prefix");
        List<BarCustomPolicy.Widget> again = BarCustomPolicy.parseTop(stored);
        check(again.size() == top.size()
                && again.get(2).extra.equals(top.get(2).extra)
                && again.get(0).w == top.get(0).w,
                "v2 round trip, no rescale");
        check(BarCustomPolicy.parseTop("bogus:0,0,4,3,;clock:x,0,4,3,").size() == 7,
                "corrupt top falls back");
        check(BarCustomPolicy.parseTop("v2;").isEmpty(),
                "explicit empty layout stays empty");
        // Legacy 6-row migration: edges scale x16/6, weather maps
        // to clock keeping place/size, pickup is dropped.
        List<BarCustomPolicy.Widget> legacy = BarCustomPolicy.parseTop(
                "clock:0,0,7,6,;weather:11,0,4,3,;pickup_bare:11,3,4,3,;"
                        + "payment:15,0,4,2,");
        check(legacy.size() == 3, "legacy pickup dropped");
        check(legacy.get(0).w == 19 && legacy.get(0).h == 16,
                "legacy clock scaled");
        check(legacy.get(1).type.equals("clock") && legacy.get(1).x == 29
                && legacy.get(1).w == 11 && legacy.get(1).h == 8,
                "legacy weather becomes clock in place");
        check(legacy.get(2).x == 40 && legacy.get(2).w == 11
                && legacy.get(2).h == 5, "legacy payment scaled");
        // Side page default (v1.0.60 screenshot): switch card,
        // model text, bare code row, bare sliders.
        List<BarCustomPolicy.Widget> side = BarCustomPolicy.parseTopSide("");
        check(side.size() == 4
                && side.get(0).type.equals("connectivity_group")
                && side.get(1).type.equals("custom_text_bare")
                && side.get(2).type.equals("codes_group_bare")
                && side.get(3).type.equals("sliders_group_bare"),
                "side default screenshot layout");
        for (BarCustomPolicy.Widget w : side)
            check(w.inside(51), "side inside " + w.type);
        check(BarCustomPolicy.parseTopSide("v2;").isEmpty(),
                "side explicit empty stays empty");
        // Split control-center groups: both styles known, base type
        // shared, labels carry the bare suffix, shapes match the
        // original slices, duplicates survive a storage round trip,
        // and the old whole control center is still known.
        for (String type : new String[]{"connectivity_group",
                "connectivity_group_bare", "codes_group", "codes_group_bare",
                "sliders_group", "sliders_group_bare",
                "control_center", "control_center_framed"})
            check(BarCustomPolicy.isKnownTop(type), "known group " + type);
        check(BarCustomPolicy.topBaseType("sliders_group_bare")
                .equals("sliders_group")
                && BarCustomPolicy.topIsBare("codes_group_bare")
                && !BarCustomPolicy.topIsBare("codes_group"),
                "group bare style");
        check(BarCustomPolicy.topLabel("connectivity_group")
                .equals("连接开关组")
                && BarCustomPolicy.topLabel("codes_group_bare")
                        .equals("收付款码组·无框")
                && BarCustomPolicy.topLabel("sliders_group")
                        .equals("音量亮度组"), "group labels");
        check(Arrays.equals(BarCustomPolicy.topDefaultSize(
                "connectivity_group_bare"), new int[]{16, 16})
                && Arrays.equals(BarCustomPolicy.topDefaultSize(
                        "codes_group"), new int[]{16, 8})
                && Arrays.equals(BarCustomPolicy.topDefaultSize(
                        "sliders_group"), new int[]{11, 16}),
                "group default sizes scaled");
        // Free resize both axes, min-width floor first.
        check(Arrays.equals(BarCustomPolicy.resizeTop(
                "connectivity_group", 2, 2, 51), new int[]{11, 3})
                && Arrays.equals(BarCustomPolicy.resizeTop(
                        "codes_group_bare", 30, 4, 51), new int[]{30, 4})
                && Arrays.equals(BarCustomPolicy.resizeTop(
                        "sliders_group", 5, 16, 51), new int[]{5, 16})
                && Arrays.equals(BarCustomPolicy.resizeTop(
                        "clock", 38, 5, 51), new int[]{38, 5}),
                "free resize, width floor only");
        check(BarCustomPolicy.topFontScale("clock", 19, 16) == 1f
                && BarCustomPolicy.topFontScale("clock", 38, 16) > 1.4f
                && BarCustomPolicy.topFontScale("clock", 5, 3) == 0.6f
                && BarCustomPolicy.topFontScale("clock", 51, 16) <= 1.8f,
                "font scale clamped");
        List<BarCustomPolicy.Widget> groups = BarCustomPolicy.parseTop(
                "v2;connectivity_group:0,0,16,16,;"
                        + "connectivity_group_bare:16,0,16,16,;"
                        + "codes_group:32,0,16,8,;sliders_group:32,8,11,8,");
        check(groups.size() == 4
                && BarCustomPolicy.parseTop(
                        BarCustomPolicy.serializeTop(groups)).size() == 4,
                "duplicate groups round trip");
        // No stacking, ever: an overlapping stored widget relocates
        // to free cells instead of rendering on top of its neighbour,
        // and one with nowhere to go is dropped rather than stacked.
        List<BarCustomPolicy.Widget> stacked = BarCustomPolicy.parseTop(
                "v2;clock:0,0,19,16,;calendar:0,0,13,16,");
        check(stacked.size() == 2
                && !stacked.get(0).overlaps(stacked.get(1))
                && stacked.get(1).x == 19 && stacked.get(1).w == 13,
                "stored overlap relocates");
        List<BarCustomPolicy.Widget> full = BarCustomPolicy.parseTop(
                "v2;custom_image:0,0,51,16,;custom_image:0,0,11,11,");
        check(full.size() == 1, "no room drops instead of stacking");
        // Drag/resize/add placement rules refuse overlaps outright.
        BarCustomPolicy.Widget mover =
                new BarCustomPolicy.Widget("codes_group", 0, 0, 16, 8, "");
        check(!BarCustomPolicy.canPlace(top, mover, 51),
                "group move onto occupied cells refused");
        // No music widget in the library (user removed it).
        for (String type : BarCustomPolicy.TOP_LIBRARY)
            check(!type.contains("music") && !type.contains("media"),
                    "no music widget");
        for (String type : new String[]{"clock", "calendar",
                "news", "countdown", "payment", "scanner",
                "transit", "custom_text", "custom_image"})
            check(BarCustomPolicy.isKnownTop(type), "known widget " + type);
        for (String type : BarCustomPolicy.TOP_LIBRARY)
            check(!type.startsWith("weather") && !type.startsWith("pickup"),
                    "weather/pickup out of library");
        // v1.0.60 default fills the grid (only 1-col gaps), so
        // findFree is checked on an empty page instead.
        check(BarCustomPolicy.findFree(top, 51, 5, 3) == null
                && BarCustomPolicy.findFree(
                        java.util.Collections.emptyList(), 51, 11, 5) != null,
                "findFree sane");
        int[] free = BarCustomPolicy.resizeTop("custom_text", 8, 9, 51);
        check(free[0] == 8 && free[1] == 9, "text free resize");
        BarCustomPolicy.Widget probe =
                new BarCustomPolicy.Widget("news", 0, 0, 13, 8, "");
        check(!BarCustomPolicy.canPlace(top, probe, 51), "overlap rejected");
        probe.x = 0; probe.y = 0; probe.w = 1; probe.h = 1;
        check(!BarCustomPolicy.canPlace(top, probe, 51),
                "occupied cell rejected");

        // Countdown math.
        long today = BarCustomPolicy.epochDay(2026, 12, 15);
        check(BarCustomPolicy.countdownDays("距元旦|2027-01-01", today) == 17,
                "countdown days");
        check(BarCustomPolicy.countdownDays("bad", today) == Long.MIN_VALUE,
                "countdown corrupt");
        check(BarCustomPolicy.countdownTitle("距生日|2027-05-01").equals("距生日"),
                "countdown title");
        check(BarCustomPolicy.epochDay(1970, 1, 1) == 0, "epoch day origin");
        // Weather line is icon + Chinese, never the API English.
        // v1.0.60: weather is icon only, no condition word.
        check(MiStepTopGrid.weatherLabel(113).equals("☀"), "weather sunny icon");
        check(MiStepTopGrid.weatherLabel(119).equals("☁"), "weather cloudy icon");
        check(MiStepTopGrid.weatherLabel(308).equals("🌧"), "weather rain icon");
        check(MiStepTopGrid.weatherLabel(999).equals("☁"),
                "weather fallback icon");
        // Lunar label before the weather.
        check(BarCustomPolicy.lunarName(10, 27, false).equals("十一月廿七"),
                "lunar winter month");
        check(BarCustomPolicy.lunarName(0, 1, false).equals("正月初一"),
                "lunar new year");
        check(BarCustomPolicy.lunarName(5, 15, true).equals("闰六月十五"),
                "lunar leap month");
        check(BarCustomPolicy.lunarName(12, 1, false).isEmpty(),
                "lunar corrupt empty");

        // Fold tiers by aspect only.
        check(FoldableGeometryPolicy.tier(1200, 2670)
                == FoldableGeometryPolicy.TIER_COMPACT, "phone compact");
        check(FoldableGeometryPolicy.tier(1080, 2520)
                == FoldableGeometryPolicy.TIER_COMPACT, "fold outer compact");
        check(FoldableGeometryPolicy.tier(1916, 2160)
                == FoldableGeometryPolicy.TIER_WIDE, "fold inner wide");
        check(FoldableGeometryPolicy.tier(2160, 1916)
                == FoldableGeometryPolicy.TIER_LANDSCAPE, "fold inner landscape");
        check(FoldableGeometryPolicy.tier(0, 0)
                == FoldableGeometryPolicy.TIER_COMPACT, "tier fallback");

        // IME no-scale switch point: default keeps v1.0.40 behaviour.
        check(InputMagnificationPolicy.shouldForceMagnification(2011, 0, false),
                "ime magnifies by default");
        check(!InputMagnificationPolicy.shouldForceMagnification(2011, 0, true),
                "ime no-scale on");
        check(!InputMagnificationPolicy.shouldForceMagnification(2012, 0, true),
                "ime candidate no-scale on");
        check(InputMagnificationPolicy.shouldForceMagnification(2019, 0, true),
                "2019 untouched by ime switch");

        // Options carry the new fields through every with* path.
        WorkspaceOptions options = WorkspaceOptions.DEFAULT
                .withImeNoScale(true)
                .withCenterStyle(BarCustomPolicy.CENTER_DUAL)
                .withBottomOrder("exit,prev")
                .withCenterText("大石头")
                .withTopWidgets("v2;clock:0,0,19,16,")
                .withTopWidgetsSide("v2;codes_group:0,0,16,8,")
                .withVisible(WorkspaceOptions.WIFI, false)
                .withLockHighRefresh(false);
        check(options.imeNoScale && options.centerStyle == 1
                && options.bottomOrder.equals("exit,prev")
                && options.centerText.equals("大石头")
                && options.topWidgets.startsWith("v2;clock")
                && options.topWidgetsSide.contains("codes_group")
                && !options.visible(WorkspaceOptions.WIFI)
                && !options.lockHighRefresh, "options preserve bar fields");
        WorkspaceOptions reset = options.withBarsReset();
        check(reset.bottomOrder.isEmpty() && reset.topWidgets.isEmpty()
                && reset.topWidgetsSide.isEmpty()
                && reset.centerStyle == BarCustomPolicy.CENTER_BRAND
                && reset.imeNoScale, "bars reset keeps ime switch");
        // Split resets touch only their own bar.
        WorkspaceOptions topReset = options.withTopReset();
        check(topReset.topWidgets.isEmpty()
                && topReset.topWidgetsSide.equals(options.topWidgetsSide)
                && topReset.bottomOrder.equals(options.bottomOrder)
                && topReset.centerStyle == options.centerStyle,
                "top reset only top");
        WorkspaceOptions sideReset = options.withSideReset();
        check(sideReset.topWidgetsSide.isEmpty()
                && sideReset.topWidgets.equals(options.topWidgets)
                && sideReset.bottomOrder.equals(options.bottomOrder),
                "side reset only side");
        WorkspaceOptions bottomReset = options.withBottomReset();
        check(bottomReset.bottomOrder.isEmpty()
                && bottomReset.centerStyle == BarCustomPolicy.CENTER_BRAND
                && bottomReset.centerText.equals("Mi Step")
                && bottomReset.topWidgets.equals(options.topWidgets)
                && bottomReset.topWidgetsSide.equals(options.topWidgetsSide),
                "bottom reset only bottom+centre");
        check(!WorkspaceOptions.DEFAULT.imeNoScale, "ime switch defaults off");

        // v1.0.56 edge snap: near-full-size widgets reach both edges.
        check(BarCustomPolicy.snapCell(0, 1) == 0, "wide widget reaches left");
        check(BarCustomPolicy.snapCell(1, 1) == 1, "wide widget reaches right");
        check(BarCustomPolicy.snapCell(1, 2) == 1, "14-row widget middle stays");
        check(BarCustomPolicy.snapCell(0, 2) == 0, "14-row widget reaches top");
        check(BarCustomPolicy.snapCell(2, 2) == 2, "14-row widget reaches bottom");
        check(BarCustomPolicy.snapCell(1, 40) == 0, "normal snap left");
        check(BarCustomPolicy.snapCell(39, 40) == 40, "normal snap right");
        check(BarCustomPolicy.snapCell(20, 40) == 20, "middle no snap");
        // Editor merge: picker extra lands on the exact widget only.
        java.util.List<BarCustomPolicy.Widget> liveWidgets =
                BarCustomPolicy.parseTop("v2;custom_image:0,0,11,11,;custom_image:11,0,11,11,");
        java.util.List<BarCustomPolicy.Widget> storedWidgets =
                BarCustomPolicy.parseTop("v2;custom_image:0,0,11,11,;custom_image:11,0,11,11,"
                        + BarCustomPolicy.encode("b64:picked"));
        check(BarCustomPolicy.mergeWidgetExtras(liveWidgets, storedWidgets) == 1,
                "merge one picked image");
        check(liveWidgets.get(0).extra.isEmpty()
                && "b64:picked".equals(liveWidgets.get(1).extra),
                "merge hits exact widget, not first");
        check(BarCustomPolicy.mergeWidgetExtras(liveWidgets, storedWidgets) == 0,
                "merge idempotent");
        // One original control center per page.
        check(BarCustomPolicy.parseTop(
                "v2;control_center:0,0,35,16,;control_center_framed:0,0,35,16,")
                .size() == 1, "duplicate control center dropped on parse");
        check(BarCustomPolicy.hasControlCenter(BarCustomPolicy.parseTop(
                "v2;control_center_framed:0,0,35,16,")), "has control center");
        // v1.0.57 hidden legacy tools survive editor save + reset.
        java.util.List<String> merged = BarCustomPolicy.mergeBottomOrder(
                java.util.Arrays.asList("exit", "clipboard"),
                java.util.Arrays.asList("exit", "torch", "clipboard"),
                java.util.Collections.singleton("torch"));
        check(merged.equals(java.util.Arrays.asList("exit", "torch", "clipboard")),
                "hidden tool order kept on editor save");
        check(BarCustomPolicy.mergeBottomOrder(
                java.util.Arrays.asList("torch", "exit"),
                java.util.Arrays.asList("exit", "torch"),
                java.util.Collections.singleton("torch"))
                .equals(java.util.Arrays.asList("torch", "exit")),
                "re-added hidden tool not duplicated");
        WorkspaceOptions hiddenOpts = new WorkspaceOptions(
                1 << WorkspaceOptions.TORCH, WorkspaceOptions.GROW_IN_PLACE);
        check(!hiddenOpts.visible(WorkspaceOptions.TORCH), "torch hidden");
        check(hiddenOpts.withBottomReset().visible(WorkspaceOptions.TORCH),
                "bottom reset clears hidden");
        // v1.0.57 narrow area never clips stored right-side widgets.
        java.util.List<BarCustomPolicy.Widget> design =
                BarCustomPolicy.parseTop(BarCustomPolicy.DEFAULT_TOP);
        check(BarCustomPolicy.effectiveGridColumns(27, design) == 51,
                "narrow area widens to layout span");
        check(BarCustomPolicy.effectiveGridColumns(60, design) == 60,
                "wide area keeps its columns");
        check(BarCustomPolicy.effectiveGridColumns(27,
                java.util.Collections.emptyList()) == 27,
                "empty layout keeps area columns");
        // v1.0.58 code tiles: narrower, bare twins out of library
        // but stored copies survive; old default column migrates.
        for (String type : BarCustomPolicy.TOP_LIBRARY)
            check(!type.equals("payment_bare") && !type.equals("scanner_bare")
                    && !type.equals("transit_bare"),
                    "bare code tile out of library");
        check(BarCustomPolicy.isKnownTop("payment_bare")
                && BarCustomPolicy.parseTop(
                        "v2;payment_bare:43,0,8,5,").size() == 1,
                "stored bare code tile survives");
        check(java.util.Arrays.equals(
                BarCustomPolicy.topDefaultSize("payment"), new int[]{8, 5}),
                "code tile default 8 wide");
        java.util.List<BarCustomPolicy.Widget> migrated =
                BarCustomPolicy.parseTop(
                        "v2;payment:40,0,11,5,;scanner:40,5,11,6,");
        check(migrated.get(0).x == 43 && migrated.get(0).w == 8
                && migrated.get(1).x == 43 && migrated.get(1).w == 8,
                "old code column shrinks to right edge");
        java.util.List<BarCustomPolicy.Widget> handWide =
                BarCustomPolicy.parseTop("v2;payment:20,0,11,5,");
        check(handWide.get(0).x == 20 && handWide.get(0).w == 11,
                "hand-widened code tile untouched");
        // v1.0.58 news RSS headline parsing.
        java.util.List<String> titles = MiStepTopGrid.parseNewsTitles(
                "<rss><channel><title>频道</title>"
                + "<item><title><![CDATA[第一条 &amp; 新闻]]></title></item>"
                + "<item><title>第二条</title></item></channel></rss>");
        check(titles.size() == 2 && titles.get(0).equals("第一条 & 新闻")
                && titles.get(1).equals("第二条"), "news titles parsed");
        check(MiStepTopGrid.parseNewsTitles("").isEmpty()
                && MiStepTopGrid.parseNewsTitles(null).isEmpty(),
                "news titles empty safe");
        // v1.0.59 news source/count + clock flags.
        check(BarCustomPolicy.newsSource("baidu,3").equals("baidu")
                && BarCustomPolicy.newsSource("").equals("chinanews")
                && BarCustomPolicy.newsSource("junk,2").equals("chinanews"),
                "news source parse");
        check(BarCustomPolicy.newsRowCount("baidu,3", 13, 8) == 3
                && BarCustomPolicy.newsRowCount("baidu,0", 13, 8) == 2
                && BarCustomPolicy.newsRowCount("", 13, 16) == 4
                && BarCustomPolicy.newsRowCount("", 8, 16) == 3
                && BarCustomPolicy.newsRowCount("", 13, 5) == 1
                && BarCustomPolicy.newsRowCount("weibo,9", 13, 8) == 2,
                "news row count auto/fixed");
        boolean[] clockFull = BarCustomPolicy.clockFlags("", false);
        boolean[] mini = BarCustomPolicy.clockFlags("", true);
        check(clockFull[0] && clockFull[1] && clockFull[2] && clockFull[3] && !clockFull[4]
                && !mini[0] && !mini[4], "clock flag defaults");
        boolean[] custom = BarCustomPolicy.clockFlags("1,0,0,1,1", true);
        check(custom[0] && !custom[1] && !custom[2] && custom[3]
                && custom[4]
                && BarCustomPolicy.clockExtra(custom).equals("1,0,0,1,1"),
                "clock flags roundtrip");
        check(MiStepTopGrid.parseNewsTitles("baidu", "junk").isEmpty()
                && MiStepTopGrid.parseNewsTitles("weibo", null).isEmpty()
                && MiStepTopGrid.parseNewsTitles("bilibili", "{}").isEmpty(),
                "news json parsers fail safe");
        // v1.0.60: defaults match the screenshot layout, span 51,
        // no overlaps (parse de-overlap would move things), every
        // widget a known deletable type.
        java.util.List<BarCustomPolicy.Widget> home =
                BarCustomPolicy.parseTop(BarCustomPolicy.DEFAULT_TOP);
        check(home.size() == 7 && home.get(0).type.equals("clock")
                && home.get(1).type.equals("news")
                && BarCustomPolicy.newsSource(home.get(1).extra).equals("baidu")
                && home.get(2).type.equals("custom_image_bare")
                && home.get(2).extra.equals("asset:ice_popsicle.webp")
                && home.get(3).type.equals("countdown"),
                "default home layout");
        java.util.List<BarCustomPolicy.Widget> sidePage =
                BarCustomPolicy.parseTopSide(BarCustomPolicy.DEFAULT_SIDE_TOP);
        check(sidePage.size() == 4
                && sidePage.get(0).type.equals("connectivity_group")
                && sidePage.get(1).extra.startsWith("__MODEL__")
                && sidePage.get(2).type.equals("codes_group_bare")
                && sidePage.get(3).type.equals("sliders_group_bare"),
                "default side layout");
        for (java.util.List<BarCustomPolicy.Widget> page
                : java.util.Arrays.asList(home, sidePage)) {
            int span = 0;
            for (BarCustomPolicy.Widget w : page) {
                span = Math.max(span, w.x + w.w);
                check(BarCustomPolicy.isKnownTop(w.type),
                        "default widget known " + w.type);
                for (BarCustomPolicy.Widget o : page)
                    check(o == w || !w.overlaps(o), "default no overlap");
            }
            check(span == 51, "default spans 51");
        }
        check(BarCustomPolicy.serializeTop(home).length() > 3
                && BarCustomPolicy.parseTop(
                        BarCustomPolicy.serializeTop(home)).size() == 7,
                "default home roundtrip");
        // 大时钟 out of library; stored copy maps to clock_bare.
        for (String type : BarCustomPolicy.TOP_LIBRARY)
            check(!type.equals("clock_minimal"), "big clock out of library");
        java.util.List<BarCustomPolicy.Widget> legacyClock =
                BarCustomPolicy.parseTop("v2;clock_minimal:0,0,19,11,");
        check(legacyClock.size() == 1
                && legacyClock.get(0).type.equals("clock_bare"),
                "stored big clock maps to bare clock");
        // Framed image crop region roundtrip + clamps.
        String cropped = BarCustomPolicy.imageExtraWithCrop(
                "b64:AAAA", 0.25f, 0.75f, 2f);
        float[] crop = BarCustomPolicy.imageCrop(cropped);
        check(BarCustomPolicy.imageData(cropped).equals("b64:AAAA")
                && crop[0] == 0.25f && crop[1] == 0.75f && crop[2] == 2f,
                "image crop roundtrip");
        float[] centred = BarCustomPolicy.imageCrop("b64:AAAA");
        check(centred[0] == 0.5f && centred[1] == 0.5f && centred[2] == 1f,
                "image crop default centred");
        float[] clamped = BarCustomPolicy.imageCrop("x|crop:9,-1,99");
        check(clamped[0] == 1f && clamped[1] == 0f && clamped[2] == 4f,
                "image crop clamped");
        check(BarCustomPolicy.imageCrop("x|crop:junk")[2] == 1f,
                "image crop corrupt safe");
        System.out.println("BarCustomPolicy: " + checks + " checks passed");
    }
}
