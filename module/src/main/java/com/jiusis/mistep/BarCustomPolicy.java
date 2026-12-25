package com.jiusis.mistep;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Pure model for v1.0.41 bar customization: bottom tool order, centre
 * style/metrics and the top control-area widget grid. No Android types,
 * so every rule here is host-testable. Stored forms are plain strings in
 * WorkspaceOptions; unknown/corrupt entries are dropped, never fatal.
 */
final class BarCustomPolicy {
    private BarCustomPolicy() {}

    // ---- bottom tools -------------------------------------------------
    // Legacy eight keep their WorkspaceOptions ids so the existing
    // settings hide-switches keep working; new tools are string ids.
    static final String[] DEFAULT_BOTTOM = {
            "prev", "next", "torch", "record", "shot", "clipboard",
            "settings", "exit"};
    /** Tool library: legacy eight first, then the fourteen new entries
     *  (三大金刚键 counts as one entry, split into three tools). */
    static final String[] BOTTOM_LIBRARY = {
            "exit", "settings", "clipboard", "prev", "next", "torch", "shot", "record",
            "swap_side", "note", "app_search", "ringer", "dark_mode", "calculator",
            "recorder", "timer", "nav_back", "nav_home", "nav_recents", "dnd",
            "cast", "lock_screen", "custom_app", "custom_shortcut",
            // 1000439 workbench tools; 1000443 user deleted
            // screenshot_pin / ocr_translate / doc_scan /
            // calc_convert / stash_shelf -- removed ids parse as
            // unknown, so stored orders drop them (migration).
            "clip_history", "todo_timer", "qr_generate",
            "measure_tools", "network_tools"};
    /** 1000443 deleted tools: no library/default entry, stored
     *  orders drop them on parse, open() has no case for them. */
    static final String[] REMOVED_BOTTOM = {
            "screenshot_pin", "ocr_translate", "doc_scan",
            "calc_convert", "stash_shelf", "magnifier"};
    static boolean isRemovedBottom(String id) {
        if (id == null) return false;
        for (String removed : REMOVED_BOTTOM)
            if (removed.equals(id)) return true;
        return false;
    }
    static final int MAX_BOTTOM_TOOLS = 20;

    static String bottomLabel(String id) {
        if (id == null) return "";
        if (id.startsWith("app:")) return "应用";
        if (id.startsWith("shortcut:")) return "快捷方式";
        switch (id) {
            case "exit": return "退出";
            case "settings": return "系统设置";
            case "clipboard": return "剪贴板";
            case "prev": return "上一个快捷应用";
            case "next": return "下一个快捷应用";
            case "torch": return "手电筒";
            case "shot": return "截图";
            case "record": return "录屏";
            case "swap_side": return "换边";
            case "note": return "快速便签";
            case "app_search": return "应用搜索";
            case "ringer": return "静音/振动";
            case "dark_mode": return "深色模式";
            case "calculator": return "计算器";
            case "recorder": return "录音";
            case "timer": return "计时器";
            case "nav_back": return "返回";
            case "nav_home": return "主页";
            case "nav_recents": return "多任务";
            case "dnd": return "勿扰";
            case "cast": return "投屏";
            case "lock_screen": return "锁屏";
            case "custom_app": return "自定义应用";
            case "custom_shortcut": return "自定义快捷方式";
            case "clip_history": return "剪贴板历史";
            case "todo_timer": return "待办计时";
            case "qr_generate": return "二维码生成";
            case "measure_tools": return "测量工具";
            case "network_tools": return "网络检测";
            default: return id;
        }
    }

    /** Legacy WorkspaceOptions button id for a tool, or -1 for new tools. */
    static int legacyButton(String id) {
        if (id == null) return -1;
        switch (id) {
            case "exit": return WorkspaceOptions.EXIT;
            case "settings": return WorkspaceOptions.SYSTEM_SETTINGS;
            case "clipboard": return WorkspaceOptions.CLIPBOARD;
            case "prev": return WorkspaceOptions.PREVIOUS_APP;
            case "next": return WorkspaceOptions.NEXT_APP;
            case "torch": return WorkspaceOptions.TORCH;
            case "shot": return WorkspaceOptions.SCREENSHOT;
            case "record": return WorkspaceOptions.SCREEN_RECORD;
            default: return -1;
        }
    }

    static boolean isKnownBottom(String id) {
        if (id == null || id.isEmpty()) return false;
        if (id.startsWith("app:") && id.length() > 4) return true;
        if (id.startsWith("shortcut:") && id.length() > 9) return true;
        for (String known : BOTTOM_LIBRARY)
            if (known.equals(id) && !"custom_app".equals(id)
                    && !"custom_shortcut".equals(id)) return true;
        return false;
    }

    /** Parse stored order; empty/corrupt falls back to the default
     *  eight, but the explicit "none" marker is a user-emptied bar
     *  and stays empty. */
    static List<String> parseBottom(String stored) {
        List<String> out = new ArrayList<>();
        if ("none".equals(stored == null ? "" : stored.trim()))
            return out;
        if (stored != null) for (String part : stored.split(",")) {
            String id = part.trim();
            if (isKnownBottom(id) && !out.contains(id)) out.add(id);
            if (out.size() >= MAX_BOTTOM_TOOLS) break;
        }
        if (out.isEmpty()) out.addAll(Arrays.asList(DEFAULT_BOTTOM));
        return out;
    }

    static String serializeBottom(List<String> ids) {
        StringBuilder sb = new StringBuilder();
        for (String id : ids) {
            if (!isKnownBottom(id)) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(id);
        }
        return sb.length() == 0 ? "none" : sb.toString();
    }

    /** Editor save merge (v1.0.57): the bottom editor only shows
     *  visible tools, so writing its order back verbatim permanently
     *  deleted hidden legacy tools from the stored order (re-adding
     *  them then did nothing, they stayed filtered). Hidden tools
     *  the editor never saw are re-inserted at their stored
     *  position; anything the editor holds wins. */
    static List<String> mergeBottomOrder(List<String> editOrder,
            List<String> storedOrder, java.util.Set<String> hiddenIds) {
        List<String> merged = new ArrayList<>(editOrder);
        for (int i = 0; i < storedOrder.size(); i++) {
            String id = storedOrder.get(i);
            if (!hiddenIds.contains(id) || merged.contains(id)) continue;
            merged.add(Math.min(i, merged.size()), id);
        }
        return merged;
    }

    /** Display order mirrors with the main side, exactly like the fixed
     *  header did: stored order is left-to-right with main on the left. */
    static List<String> displayBottom(List<String> stored, boolean mainOnRight) {
        List<String> out = new ArrayList<>(stored);
        if (mainOnRight) java.util.Collections.reverse(out);
        return out;
    }

    /** Inverse of displayBottom: an edit made while mirrored is stored
     *  back in canonical (main-left) order. */
    static List<String> canonicalBottom(List<String> display, boolean mainOnRight) {
        return displayBottom(display, mainOnRight);
    }

    static List<String> moveBottom(List<String> ids, int from, int to) {
        List<String> out = new ArrayList<>(ids);
        if (from < 0 || from >= out.size()) return out;
        String id = out.remove(from);
        out.add(Math.max(0, Math.min(out.size(), to)), id);
        return out;
    }

    // ---- centre -------------------------------------------------------
    static final int CENTER_BRAND = 0, CENTER_DUAL = 1, CENTER_ICONS = 2,
            CENTER_CURVE = 3, CENTER_BATTERY = 4;
    static final String[] CENTER_LABELS = {"品牌字", "双行信息", "图标横排", "迷你曲线", "电池环"};
    static final String[] METRIC_IDS = {"memory", "temperature", "network", "fps", "power"};
    static final String[] METRIC_LABELS = {"内存", "温度", "网速", "帧率", "功耗"};
    static final String DEFAULT_METRICS = "memory,temperature,network,fps";

    static int clampCenterStyle(int style) {
        return style >= 0 && style < CENTER_LABELS.length ? style : CENTER_BRAND;
    }

    static List<String> parseMetrics(String stored) {
        List<String> out = new ArrayList<>();
        if (stored != null) for (String part : stored.split(",")) {
            String id = part.trim();
            for (String known : METRIC_IDS)
                if (known.equals(id) && !out.contains(id)) out.add(id);
        }
        if (out.isEmpty()) out.addAll(Arrays.asList(DEFAULT_METRICS.split(",")));
        return out;
    }

    static String cleanCenterText(String text) {
        if (text == null) return "Mi Step";
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return "Mi Step";
        return trimmed.length() > 16 ? trimmed.substring(0, 16) : trimmed;
    }

    /** Dual-line centre anchors (v1.0.50): BOTH columns are
     *  left-aligned -- left column at the inset, right column at
     *  width/2 + inset -- so the two rows share two clean left
     *  edges instead of the right column hugging the right edge. */
    static float dualAnchorX(float width, boolean rightColumn, float inset) {
        float safeInset = Math.max(0f, Math.min(inset, width / 2f));
        return rightColumn ? width / 2f + safeInset : safeInset;
    }

    /** Icon-row centre: count equal-width columns across the whole
     *  slot; a column's label and value share this centre. */
    static float iconColumnCenterX(float width, int index, int count) {
        if (width <= 0f || count <= 0) return 0f;
        int clamped = Math.max(0, Math.min(count - 1, index));
        return width * (clamped + 0.5f) / count;
    }

    /** Left-aligned draw x that centres the ink bounds
     *  [boundsLeft, boundsRight] on centerX. Advance-width centring
     *  left the temperature value looking left-shifted under its
     *  label: the small degree sign pads the right side of the
     *  advance, so the digits sat left of the column centre. */
    static float inkCenteredX(float centerX, float boundsLeft,
            float boundsRight) {
        return centerX - (boundsLeft + boundsRight) / 2f;
    }

    // ---- top widget grid ---------------------------------------------
    static final int GRID_ROWS = 16;
    static final int GRID_MAX_COLS = 120;
    static final int GRID_DESIGN_COLS = 51;
    /** Every widget in two styles, paired side by side in the library:
     *  the plain type is the bubble-framed style, "<type>_bare" is the
     *  frameless transparent style (subject only, no glass panel).
     *  Exceptions: clock_minimal is a third clock style, and the
     *  original control center was always frameless, so its framed
     *  twin is "control_center_framed" and stored widgets keep their
     *  exact old look. Stored type strings are never rewritten. */
    static final String[] TOP_LIBRARY = {
            "clock", "clock_bare",
            "calendar", "calendar_bare",
            // v1.0.50: weather merged into the clock widget (a line
            // under the date), pickup-code widget removed. Stored
            // weather maps to clock, stored pickup is dropped.
            "news", "news_bare",
            "countdown", "countdown_bare",
            // v1.0.58: the three code tiles lost their bare twins in
            // the library (both styles looked the same, user call).
            // Stored bare copies still parse via isKnownTop below.
            "payment", "scanner", "transit",
            "custom_text", "custom_text_bare",
            "custom_image", "custom_image_bare",
            // The original control center split into its three groups,
            // each independently placeable; the whole thing stays below.
            "connectivity_group", "connectivity_group_bare",
            "codes_group", "codes_group_bare",
            "sliders_group", "sliders_group_bare",
            "control_center", "control_center_framed",
            // 1000439: habit reminders + daily quote, framed/bare
            "habit", "habit_bare",
            "daily_quote", "daily_quote_bare",
            // 1000451: tool grid (former bottom-bar tools in a
            // top widget), framed/bare
            "tool_grid", "tool_grid_bare",
            // 1000476: music player as a real widget (framed/bare),
            // addable/deletable on any top page; the left page
            // seeds it by default instead of a fixed native card.
            "music", "music_bare"};
            // v1.0.60: clock_minimal (大时钟) removed from the
            // library -- no content of its own; stored copies map
            // to clock_bare on parse.

    /** Behaviour identity of a widget type: both styles of a widget
     *  share the base type, so tap/config/preview handling must switch
     *  on this, never on the raw stored type. */
    static String topBaseType(String type) {
        if (type == null) return "";
        if (type.endsWith("_bare"))
            return type.substring(0, type.length() - "_bare".length());
        if ("control_center_framed".equals(type)) return "control_center";
        return type;
    }

    /** True when the widget draws no bubble frame of its own: every
     *  "_bare" style, the minimal clock, and the original control
     *  center (frameless since v1.0.41). */
    static boolean topIsBare(String type) {
        return type != null && (type.endsWith("_bare")
                || "clock_minimal".equals(type)
                || "control_center".equals(type));
    }
    /** v2 stored form: "v2;" prefix + widgets on the 16-row grid.
     *  Legacy (no prefix) layouts were on a 6-row grid and are
     *  edge-scaled x16/6 on parse, preserving physical size.
     *  Default spans the 51-column design width exactly. */
    /** 1000454 default pages, maintainer's 2026-12-21 19:26
     *  screenshots. Home: clock over a blue text pill | 中新时事
     *  (3 headlines) | ice-pop image over countdown. Side page
     *  (1000457, maintainer screenshot 7271): habit over daily
     *  toxic quote on the left, Ganyu kneeling transparent image
     *  in the middle, vertical 8-tool grid (2x4) on the right.
     *  Three equal columns with
     *  1-cell outer margins and 2-cell gutters on the 51x16 design
     *  grid; the grid itself scales to the real control area
     *  (gridColumns from screen aspect, font autosize per widget),
     *  so the proportions hold on other screen sizes. Stored
     *  layouts are untouched -- this only seeds fresh installs and
     *  "restore default". Every widget stays deletable/customizable. */
    static final String DEFAULT_TOP =
            "v2;clock:1,1,15,10," + encode("1,1,1,1,0")
                    + ";custom_text:1,12,15,3,"
                    + encode("一切皆有可能|1,1,1,2,-1,0")
                    + ";news:18,3,15,12," + encode("chinanews,3")
                    + ";custom_image_bare:37,1,11,6,"
                    + encode("asset:ice_popsicle.webp")
                    + ";countdown:35,8,15,7,"
                    + encode("距元旦") + "|2027-01-01";
    /** 1000476 left (music) page default: one framed music
     *  widget nearly filling the page, deletable like any other;
     *  empty stored form seeds this, explicit "v2;" stays empty. */
    static final String DEFAULT_MUSIC_TOP =
            "v2;music:1,1,49,14,";
    static final String DEFAULT_SIDE_TOP =
            "v2;habit:1,1,21,6,"
                    + ";daily_quote:1,8,21,7,"
                    + ";custom_image_bare:22,0,18,15,"
                    + encode("asset:ganyu_kneel.webp")
                    + ";tool_grid:41,1,9,14,"
                    + encode(toolGridExtra(8, Arrays.asList(
                            "torch", "shot", "record", "note",
                            "clipboard", "app_search", "swap_side",
                            "exit")));

    static String topLabel(String type) {
        if (type == null) return "";
        if ("clock_minimal".equals(type)) return "大时钟·无框";
        if ("control_center".equals(type)) return "原控制中心·无框";
        if ("control_center_framed".equals(type)) return "原控制中心·气泡框";
        String base;
        switch (topBaseType(type)) {
            case "clock": base = "时间日期"; break;
            case "calendar": base = "日历"; break;
            case "weather": base = "天气"; break;
            case "news": base = "新闻"; break;
            case "pickup": base = "取件码"; break;
            case "countdown": base = "倒计时"; break;
            case "payment": base = "付款码"; break;
            case "scanner": base = "扫一扫"; break;
            case "transit": base = "乘车码"; break;
            case "custom_text": base = "自定义文字"; break;
            case "custom_image": base = "自定义图片"; break;
            case "connectivity_group": base = "连接开关组"; break;
            case "codes_group": base = "收付款码组"; break;
            case "sliders_group": base = "音量亮度组"; break;
            case "habit": base = "习惯提醒"; break;
            case "daily_quote": base = "每日毒鸡汤"; break;
            case "tool_grid": base = "工具格"; break;
            case "music": base = "音乐播放器"; break;
            default: return type;
        }
        return type.endsWith("_bare") ? base + "·无框" : base;
    }

    /** Default footprint [w,h] in cells; aspect is locked to this ratio
     *  on resize except custom text/image, which resize freely. Both
     *  styles of a widget share one footprint. */
    static int[] topDefaultSize(String type) {
        // v1.0.50: footprints scaled x16/6 with the grid so the
        // physical size of a freshly added widget is unchanged.
        if ("clock_minimal".equals(type)) return new int[]{19, 11};
        switch (topBaseType(type)) {
            case "clock": return new int[]{19, 16};
            case "calendar": return new int[]{13, 16};
            case "news": case "countdown":
                return new int[]{13, 8};
            case "payment": case "scanner": case "transit":
                // 1000443 user: default smaller again (8x5 -> 6x4)
                // so the three code tiles pack tight side by side /
                // stacked. Stored widgets keep their geometry --
                // no parse migration shrinks a placed tile.
                return new int[]{6, 4};
            case "custom_text": return new int[]{16, 5};
            case "custom_image": return new int[]{11, 11};
            // Split control-center groups keep the original shapes:
            // the switch card was square, the code row wide, the
            // slider pair tall.
            case "connectivity_group": return new int[]{16, 16};
            case "codes_group": return new int[]{16, 8};
            case "sliders_group": return new int[]{11, 16};
            case "control_center": return new int[]{35, 16};
            case "habit": return new int[]{16, 8};
            case "daily_quote": return new int[]{19, 8};
            // 1000451: wide strip; six slots in one row by default.
            case "tool_grid": return new int[]{24, 6};
            // 1000476: wide player card (cover+title+seek+buttons).
            case "music": return new int[]{35, 16};
            default: return new int[]{11, 8};
        }
    }

    /** Narrowest width in cells, scaled with the 16-row grid
     *  (old floor 2 -> 5, switch/code groups 4 -> 11) so the
     *  physical floor is unchanged: below it the edit badges
     *  swallow the widget / group tiles get untappable. */
    static int topMinWidth(String type) {
        switch (topBaseType(type)) {
            case "connectivity_group":
            case "codes_group":
                return 11;
            case "payment":
            case "scanner":
            case "transit":
                // 1000443: code tiles may shrink to 4 wide.
                return 4;
            case "tool_grid":
                // 1000451: below 8 wide the slots get untappable.
                return 8;
            case "music":
                // 1000476: below 16 wide cover/buttons crush.
                return 16;
            default:
                return 5;
        }
    }

    /** Shortest height per type; code tiles 3 (icon+label floor). */
    static int topMinHeight(String type) {
        return TOP_MIN_HEIGHT;
    }

    /** Shortest height in cells (~3 old rows of finger room). */
    static final int TOP_MIN_HEIGHT = 3;

    /** v1.0.50: every widget resizes freely in both axes; the
     *  aspect lock is gone, only the min-width/height floors stay. */
    static boolean topFreeResize(String type) {
        return true;
    }

    /** Content font scale for a widget footprint vs its default:
     *  geometric-mean ratio, clamped so text grows/shrinks with
     *  the widget but never explodes or vanishes. */
    static float topFontScale(String type, int w, int h) {
        int[] base = topDefaultSize(type);
        double ratio = Math.sqrt((w / (double) base[0])
                * (h / (double) base[1]));
        return (float) Math.max(0.6, Math.min(1.8, ratio));
    }

    static boolean isKnownTop(String type) {
        if (type == null) return false;
        for (String known : TOP_LIBRARY) if (known.equals(type)) return true;
        // Library-removed bare code tiles: a copy already placed on
        // a grid must survive parse/serialize, not vanish on update.
        return "payment_bare".equals(type) || "scanner_bare".equals(type)
                || "transit_bare".equals(type);
    }

    // ---- 1000451 tool grid ------------------------------------------
    /** Extra form: "<count>|<id0>,<id1>,...,<id8>" -- always nine
     *  slots stored (empty slot = empty field), count only picks how
     *  many of them show, so shrinking 9 -> 4 and back restores the
     *  hidden five. Slot ids are bottom-tool ids (isKnownBottom);
     *  anything else reads as an empty slot, never fatal. */
    static final int TOOL_GRID_SLOTS = 9;
    static final int TOOL_GRID_DEFAULT_COUNT = 6;

    private static int toolGridCountValue(int count) {
        return count == 4 || count == 6 || count == 8 || count == 9
                ? count : TOOL_GRID_DEFAULT_COUNT;
    }

    /** Shown slot count from extra; only 4/6/8/9 are legal, any
     *  other/missing/garbage value falls back to 6. */
    static int toolGridCount(String extra) {
        if (extra == null) return TOOL_GRID_DEFAULT_COUNT;
        String head = extra.trim();
        int bar = head.indexOf('|');
        if (bar >= 0) head = head.substring(0, bar).trim();
        try {
            return toolGridCountValue(Integer.parseInt(head));
        } catch (NumberFormatException bad) {
            return TOOL_GRID_DEFAULT_COUNT;
        }
    }

    /** All nine slots from extra, in order; unknown ids become ""
     *  (empty), missing slots pad with "", extras past nine drop.
     *  Duplicates are kept: slots are positions, not a set. A bare
     *  id list without the "<count>|" head still parses its slots. */
    static List<String> toolGridSlots(String extra) {
        List<String> out = new ArrayList<>(TOOL_GRID_SLOTS);
        String body = extra == null ? "" : extra.trim();
        int bar = body.indexOf('|');
        if (bar >= 0) body = body.substring(bar + 1);
        else if (body.matches("[0-9]+")) body = ""; // count only
        if (!body.isEmpty()) for (String part : body.split(",", -1)) {
            if (out.size() >= TOOL_GRID_SLOTS) break;
            String id = part.trim();
            out.add(isKnownBottom(id) ? id : "");
        }
        while (out.size() < TOOL_GRID_SLOTS) out.add("");
        return out;
    }

    /** Canonical extra: legal count + exactly nine validated slots. */
    static String toolGridExtra(int count, List<String> slots) {
        StringBuilder sb = new StringBuilder()
                .append(toolGridCountValue(count)).append('|');
        for (int i = 0; i < TOOL_GRID_SLOTS; i++) {
            if (i > 0) sb.append(',');
            String id = slots != null && i < slots.size()
                    ? slots.get(i) : null;
            if (id != null) id = id.trim();
            if (isKnownBottom(id)) sb.append(id);
        }
        return sb.toString();
    }

    /** Canonicalize a stored extra (count + slots re-validated). */
    static String toolGridExtra(String extra) {
        return toolGridExtra(toolGridCount(extra), toolGridSlots(extra));
    }

    /** Columns for count slots in a wPx x hPx box: the layout whose
     *  cells are closest to square, penalized by the empty-cell
     *  fraction of the last row (score = |ln(cellW/cellH)| +
     *  waste/count), so a much squarer cell may leave one blank
     *  (8 in a square box -> 3x3) but a half-empty row never wins.
     *  Ties follow the box orientation (wide/square -> more columns,
     *  tall -> fewer): 6 slots at 24x6 -> 6, square -> 3, tall -> 2.
     *  Non-positive sizes read as a square box. */
    static int toolGridColumns(int count, int wPx, int hPx) {
        int slots = toolGridCountValue(count);
        double width = wPx > 0 && hPx > 0 ? wPx : 1;
        double height = wPx > 0 && hPx > 0 ? hPx : 1;
        int best = 1;
        double bestScore = Double.MAX_VALUE;
        for (int cols = 1; cols <= slots; cols++) {
            int rows = (slots + cols - 1) / cols;
            double cellAspect = (width / cols) / (height / rows);
            double score = Math.abs(Math.log(cellAspect))
                    + (cols * rows - slots) / (double) slots;
            boolean tie = Math.abs(score - bestScore) < 1e-9;
            if (score < bestScore - 1e-9
                    || (tie && width >= height && cols > best)) {
                best = cols;
                bestScore = score;
            }
        }
        return best;
    }

    /** 1000442: 16 x n grid, n from the real control-area aspect
     *  (screen params), so cells stay near-square and the grid
     *  fills the area edge to edge on phones, foldables, tablets. */
    /** 1000647 user correction: grid rows follow the notch
     *  panel height (16 at the base notch, more rows on taller
     *  notches, fewer on shorter), computed from the real
     *  screen/panel params -- never hard-coded per device.
     *  rows = round(16 * panelH / basePanelH), so each row
     *  keeps near the base row pixel height on any screen,
     *  foldable or tablet. Widgets span rows proportionally
     *  (height stretches), width/columns never change, fonts
     *  refit to the real box (never transform-stretched). */
    static int gridRowsForPanel(int panelHeight, int basePanelHeight) {
        if (panelHeight <= 0 || basePanelHeight <= 0) return GRID_ROWS;
        int rows = Math.round(GRID_ROWS * panelHeight
                / (float) basePanelHeight);
        return Math.max(8, Math.min(40, rows));
    }

    static int gridColumns(int areaWidth, int areaHeight) {
        if (areaWidth <= 0 || areaHeight <= 0) return GRID_DESIGN_COLS;
        float aspect = areaWidth / (float) areaHeight;
        int cols = Math.round(GRID_ROWS * aspect);
        return Math.max(16, Math.min(GRID_MAX_COLS, cols));
    }

    /** Columns actually used to lay out a stored layout (v1.0.57):
     *  never fewer than the layout spans. On a narrow/tall area
     *  (foldable outer screen, tablet) gridColumns can drop below
     *  the 51-column design span, which clipped right-side widgets
     *  off-screen where they could not even be dragged back.
     *  Widening the column count squeezes cells narrower instead,
     *  keeping every widget visible and reachable. */
    static int effectiveGridColumns(int areaColumns,
            List<Widget> widgets) {
        int cols = areaColumns;
        if (widgets != null) for (Widget widget : widgets)
            cols = Math.max(cols, widget.x + widget.w);
        return Math.max(1, Math.min(GRID_MAX_COLS, cols));
    }

    static final class Widget {
        final String type;
        int x, y, w, h;
        String extra;
        Widget(String type, int x, int y, int w, int h, String extra) {
            this.type = type; this.x = x; this.y = y;
            this.w = Math.max(1, w); this.h = Math.max(1, h);
            this.extra = extra == null ? "" : extra;
        }
        Widget copy() { return new Widget(type, x, y, w, h, extra); }
        boolean overlaps(Widget other) {
            return x < other.x + other.w && other.x < x + w
                    && y < other.y + other.h && other.y < y + h;
        }
        boolean inside(int cols) {
            return x >= 0 && y >= 0 && x + w <= cols && y + h <= GRID_ROWS;
        }
    }

    static List<Widget> parseTop(String stored) {
        return parseTop(stored, DEFAULT_TOP);
    }

    /** Side (left-swipe) page grid: same form, its own default. */
    static List<Widget> parseTopSide(String stored) {
        return parseTop(stored, DEFAULT_SIDE_TOP);
    }

    /** Left (music) page grid: same form, music-widget default. */
    static List<Widget> parseTopMusic(String stored) {
        return parseTop(stored, DEFAULT_MUSIC_TOP);
    }

    private static int scaleLegacyEdge(int edge) {
        return Math.round(edge * GRID_ROWS / 6f);
    }

    private static List<Widget> parseTop(String stored, String fallback) {
        List<Widget> out = new ArrayList<>();
        String source = stored == null || stored.trim().isEmpty()
                ? fallback : stored.trim();
        boolean v2 = source.startsWith("v2;") || source.equals("v2");
        String body = v2 ? source.substring(Math.min(3, source.length()))
                : source;
        // Explicit empty layout ("v2;" with nothing after): the user
        // deleted every widget; never resurrect the default.
        if (v2 && body.trim().isEmpty()) return out;
        for (String part : body.split(";")) {
            if (part.trim().isEmpty()) continue;
            int colon = part.indexOf(':');
            if (colon <= 0) continue;
            String type = part.substring(0, colon).trim();
            // v1.0.50 removals: weather lives in the clock now,
            // pickup-code widget is gone.
            String base = topBaseType(type);
            if ("pickup".equals(base)) continue;
            if ("weather".equals(base))
                type = type.endsWith("_bare") ? "clock_bare" : "clock";
            // v1.0.60: 大时钟 deleted; a stored copy becomes the
            // frameless clock, keeping its geometry and flags.
            if ("clock_minimal".equals(type)) type = "clock_bare";
            if (!isKnownTop(type)) continue;
            // One original control center per page (shared singleton
            // view); a stored duplicate would blank the first copy.
            if ("control_center".equals(topBaseType(type))
                    && hasControlCenter(out)) continue;
            // One music player per page (one shared native view
            // per grid); a duplicate would blank the first copy.
            if ("music".equals(topBaseType(type))
                    && hasMusic(out)) continue;
            String[] fields = part.substring(colon + 1).split(",", 5);
            if (fields.length < 4) continue;
            try {
                int x = Integer.parseInt(fields[0].trim());
                int y = Integer.parseInt(fields[1].trim());
                int w = Integer.parseInt(fields[2].trim());
                int h = Integer.parseInt(fields[3].trim());
                String extra = fields.length > 4 ? decode(fields[4]) : "";
                if (!v2) {
                    // Legacy 6-row layout: scale both edges so
                    // neighbours that touched still touch.
                    int x2 = scaleLegacyEdge(x + w);
                    int y2 = scaleLegacyEdge(y + h);
                    x = scaleLegacyEdge(x);
                    y = scaleLegacyEdge(y);
                    w = Math.max(1, x2 - x);
                    h = Math.max(1, y2 - y);
                }
                x = Math.max(0, x);
                y = Math.max(0, y);
                // v1.0.58 migration: code tiles stored at the old
                // 11-wide default column shrink to 8, right edge
                // kept. A hand-widened tile elsewhere is untouched.
                if (v2 && x == 40 && w == 11 && ("payment".equals(base)
                        || "scanner".equals(base)
                        || "transit".equals(base))) {
                    x = 43;
                    w = 8;
                }
                w = Math.min(w, GRID_MAX_COLS - x);
                h = Math.min(h, GRID_ROWS - y);
                if (w < 1 || h < 1) continue;
                Widget widget = new Widget(type, x, y, w, h, extra);
                if (widget.inside(GRID_MAX_COLS)) out.add(widget);
            } catch (NumberFormatException ignored) { }
        }
        // 1000481 C9: a v2 stored layout that parses to empty
        // (all deleted/invalid) stays empty; only legacy
        // formats fall back to the default page.
        if (out.isEmpty() && !v2 && !fallback.equals(source))
            return parseTop(fallback, fallback);
        return deOverlap(out);
    }

    /** Stored layouts never stack: drag/resize/add already refuse
     *  overlaps, but a layout written by anything else (older build,
     *  corrupt store) must not render two widgets on top of each
     *  other. The first widget keeps its cell; a later overlapping
     *  one moves to the first free slot at its own size, shrinking
     *  step by step if needed, and is dropped only when the grid
     *  has no non-overlapping room for it at any size. Relocation
     *  stays within the columns the stored layout already spans
     *  (at least the 51-column design grid), so a wide foldable
     *  layout is not squeezed and a phone layout is not scattered
     *  off-screen. */
    static List<Widget> deOverlap(List<Widget> widgets) {
        int cols = GRID_DESIGN_COLS;
        for (Widget widget : widgets)
            cols = Math.max(cols,
                    Math.min(GRID_MAX_COLS, widget.x + widget.w));
        List<Widget> kept = new ArrayList<>();
        for (Widget widget : widgets) {
            boolean overlaps = false;
            for (Widget other : kept)
                if (widget.overlaps(other)) { overlaps = true; break; }
            if (!overlaps) {
                kept.add(widget);
                continue;
            }
            int w = widget.w, h = widget.h;
            int[] spot = null;
            while (spot == null) {
                spot = findFree(kept, cols, w, h);
                if (spot != null) break;
                // Free resize: shrink width to its floor first,
                // then height, before giving up on the widget.
                int[] shrunk = w > topMinWidth(widget.type)
                        ? resizeTop(widget.type, w - 1, h, cols)
                        : resizeTop(widget.type, w, h - 1, cols);
                if (shrunk[0] == w && shrunk[1] == h) break;
                w = shrunk[0];
                h = shrunk[1];
            }
            if (spot == null) continue; // no room: drop, never stack
            widget.x = spot[0];
            widget.y = spot[1];
            widget.w = w;
            widget.h = h;
            kept.add(widget);
        }
        return kept;
    }

    /** Copy widget extras (picked image, countdown, text) from a
     *  freshly stored layout into the editor's live widgets, matched
     *  by exact type+geometry in order. The editor keeps its own
     *  widget objects while editing, so an external write (photo
     *  picker) used to be overwritten by the editor's whole-table
     *  save on Done. Returns how many extras changed. */
    static int mergeWidgetExtras(List<Widget> current, List<Widget> incoming) {
        boolean[] used = new boolean[incoming.size()];
        int changed = 0;
        for (Widget widget : current) {
            for (int i = 0; i < incoming.size(); i++) {
                Widget other = incoming.get(i);
                if (used[i] || !widget.type.equals(other.type)
                        || widget.x != other.x || widget.y != other.y
                        || widget.w != other.w || widget.h != other.h)
                    continue;
                used[i] = true;
                if (!widget.extra.equals(other.extra)) {
                    widget.extra = other.extra;
                    changed++;
                }
                break;
            }
        }
        return changed;
    }

    /** True when a grid already holds the singleton original
     *  control center (either style): it is one shared view, so a
     *  second copy on the same page steals it and leaves the
     *  first widget blank. */
    static boolean hasMusic(List<Widget> widgets) {
        for (Widget widget : widgets)
            if ("music".equals(topBaseType(widget.type)))
                return true;
        return false;
    }

    static boolean hasControlCenter(List<Widget> widgets) {
        for (Widget widget : widgets)
            if ("control_center".equals(topBaseType(widget.type)))
                return true;
        return false;
    }

    /** Edge snap for widget drags: within one cell of an edge
     *  counts as the edge, but only when that edge is the nearer
     *  one. A near-full-width widget (max cell 1) or a 14-15 row
     *  tall one used to snap right/bottom unconditionally and
     *  could never reach the left/top edge. */
    static int snapCell(int cell, int max) {
        if (max <= 0) return 0;
        if (cell <= 0) return 0;
        if (cell >= max) return max;
        if (max <= 2) return cell;
        if (cell <= 1) return 0;
        if (cell >= max - 1) return max;
        return cell;
    }

    /** 1000476 top pager loop: raw page -2..2 wraps to the
     *  three real pages (music -1, home 0, controls +1), so
     *  swiping past either end enters the far page. */
    static int wrapTopPage(int raw) {
        int page = ((raw + 1) % 3 + 3) % 3 - 1;
        return page;
    }

    /** Translation of a page at shift, wrapped into
     *  (-1.5span, 1.5span] so the wrap page sits adjacent
     *  during an end-crossing drag instead of teleporting. */
    static float wrapTopTranslation(int page, float shift, float span) {
        float base = page * span - shift;
        float period = 3f * span;
        while (base <= -1.5f * span) base += period;
        while (base > 1.5f * span) base -= period;
        return base;
    }

    static String serializeTop(List<Widget> widgets) {
        StringBuilder sb = new StringBuilder("v2;");
        for (Widget w : widgets) {
            if (!isKnownTop(w.type)) continue;
            if (sb.length() > 3) sb.append(';');
            sb.append(w.type).append(':').append(w.x).append(',').append(w.y)
                    .append(',').append(w.w).append(',').append(w.h)
                    .append(',').append(encode(w.extra));
        }
        return sb.toString();
    }

    /** First free slot for a footprint, scanning row-major; null if full. */
    static int[] findFree(List<Widget> widgets, int cols, int w, int h) {
        for (int y = 0; y + h <= GRID_ROWS; y++)
            for (int x = 0; x + w <= cols; x++) {
                Widget probe = new Widget("clock", x, y, w, h, "");
                boolean free = true;
                for (Widget other : widgets) if (probe.overlaps(other)) { free = false; break; }
                if (free) return new int[]{x, y};
            }
        return null;
    }

    /** 1000446 top-editor drag: step cell-by-cell toward the
     *  target, trying diagonal, then the axis with more cells
     *  remaining, then the other axis. The old try order
     *  (full, horizontal-only, vertical-only) let a diagonal
     *  drag's horizontal slide succeed first and eat the whole
     *  vertical move, so widgets read as left/right-only. */
    static int[] dragStepToward(List<Widget> others, Widget moving,
            int cols, int targetX, int targetY) {
        int x = moving.x, y = moving.y;
        int tx = Math.max(0, Math.min(cols - moving.w, targetX));
        int ty = Math.max(0, Math.min(GRID_ROWS - moving.h, targetY));
        while (x != tx || y != ty) {
            int sx = Integer.signum(tx - x), sy = Integer.signum(ty - y);
            int[][] steps = Math.abs(ty - y) >= Math.abs(tx - x)
                    ? new int[][]{{sx, sy}, {0, sy}, {sx, 0}}
                    : new int[][]{{sx, sy}, {sx, 0}, {0, sy}};
            boolean moved = false;
            for (int[] step : steps) {
                if (step[0] == 0 && step[1] == 0) continue;
                Widget probe = moving.copy();
                probe.x = x + step[0];
                probe.y = y + step[1];
                if (canPlace(others, probe, cols)) {
                    x = probe.x; y = probe.y; moved = true; break;
                }
            }
            if (!moved) break;
        }
        return new int[]{x, y};
    }

    /** 1000446 resize: largest placeable size at/below wanted,
     *  trying full, then width-only and height-only growth, so
     *  a neighbour blocking one axis no longer cancels growth
     *  on the other (drag-to-enlarge read as stuck). */
    static int[] resizeToward(List<Widget> others, Widget moving,
            int cols, int wantW, int wantH) {
        int[] wanted = resizeTop(moving.type, wantW, wantH, cols);
        int[][] tries = {{wanted[0], wanted[1]},
                {wanted[0], moving.h}, {moving.w, wanted[1]}};
        for (int[] size : tries) {
            Widget probe = moving.copy();
            probe.w = size[0]; probe.h = size[1];
            if (canPlace(others, probe, cols)) return size;
        }
        int w = wanted[0], h = wanted[1];
        while (w > moving.w || h > moving.h) {
            if (w - moving.w >= h - moving.h && w > moving.w) w--;
            else if (h > moving.h) h--;
            else w--;
            int[] size = resizeTop(moving.type, w, h, cols);
            Widget probe = moving.copy();
            probe.w = size[0]; probe.h = size[1];
            if (canPlace(others, probe, cols)) return size;
            w = size[0]; h = size[1];
            if (w <= moving.w && h <= moving.h) break;
        }
        return new int[]{moving.w, moving.h};
    }

    static boolean canPlace(List<Widget> widgets, Widget moving, int cols) {
        if (!moving.inside(cols)) return false;
        for (Widget other : widgets)
            if (other != moving && moving.overlaps(other)) return false;
        return true;
    }

    /** Free resize (v1.0.50): width and height move independently,
     *  no aspect lock. Only floors remain: min width per type
     *  (badges/tiles stay grabbable) and TOP_MIN_HEIGHT. */
    static int[] resizeTop(String type, int wantW, int wantH, int cols) {
        int w = Math.max(Math.min(topMinWidth(type), cols),
                Math.min(cols, wantW));
        int h = Math.max(Math.min(topMinHeight(type), GRID_ROWS),
                Math.min(GRID_ROWS, wantH));
        return new int[]{w, h};
    }

    /** Height-driven drag entry point; free resize makes it the
     *  same clamp as resizeTop. */
    static int[] resizeTopFromHeight(String type, int wantW, int wantH,
            int cols) {
        return resizeTop(type, wantW, wantH, cols);
    }

    /** Largest size at or below the wanted one that actually fits,
     *  stepping down cell by cell, for the bottom-left resize handle:
     *  the right edge (rightEdge, captured when the drag starts) and
     *  the top edge stay put, the left/bottom edges follow the
     *  finger. Growing into a neighbour used to reject the whole
     *  resize, which read as "shrunk once, can never grow back";
     *  now it grows as far as the free space allows. Returns
     *  {x, w, h}; x is derived from the fixed right edge. */
    static int[] placeableResizeFromLeft(List<Widget> widgets,
            Widget moving, int cols, int rightEdge, int wantW, int wantH) {
        List<Widget> others = new ArrayList<>(widgets);
        others.remove(moving); // identity: the probe replaces it
        widgets = others;
        int[] wanted = resizeTop(moving.type,
                Math.min(wantW, rightEdge), wantH, cols);
        for (int w = wanted[0]; w >= Math.min(topMinWidth(moving.type), cols); w--) {
            int[] size = resizeTop(moving.type, w, wanted[1], cols);
            if (size[0] != w && w < wanted[0]) break; // hit the minimum
            Widget probe = moving.copy();
            probe.x = rightEdge - size[0];
            probe.w = size[0];
            probe.h = size[1];
            if (canPlace(widgets, probe, cols))
                return new int[]{probe.x, size[0], size[1]};
        }
        {
            for (int h = wanted[1] - 1; h >= TOP_MIN_HEIGHT; h--) {
                Widget probe = moving.copy();
                probe.x = rightEdge - wanted[0];
                probe.w = wanted[0];
                probe.h = h;
                if (canPlace(widgets, probe, cols))
                    return new int[]{probe.x, wanted[0], h};
            }
        }
        return new int[]{moving.x, moving.w, moving.h};
    }

    /** Edit-mode badge touch target: 48dp squares on diagonal
     *  corners (delete top-right, resize bottom-left), not the
     *  26dp glyph, so the two never sit on top of each other. */
    static final int TOP_EDIT_BADGE_DP = 48;

    /** Which edit gesture a point starts on one widget: 2 delete-tap,
     *  1 resize, 3 move/tap-config, -1 miss. The badges are diagonal
     *  (delete top-right, resize bottom-left) and their squares are
     *  clipped at the widget's vertical midline, so the hot zones
     *  cannot overlap at any widget size: on a minimum-size widget
     *  each still owns its own half plus slop outside its corner.
     *  Containment grows by a quarter badge on every side so a small
     *  widget can be grabbed from just outside its corner. Callers
     *  with several widgets should prefer an exact-rect hit over a
     *  slop-only hit on a neighbour. */
    static int topEditHitMode(int left, int top, int right, int bottom,
            float rawX, float rawY, int badgePx) {
        int slop = badgePx / 4;
        if (rawX < left - slop || rawX >= right + slop
                || rawY < top - slop || rawY >= bottom + slop) return -1;
        float midX = (left + right) / 2f;
        boolean delete = rawX >= Math.max(right - badgePx, midX)
                && rawY < top + badgePx;
        boolean resize = rawX < Math.min(left + badgePx, midX)
                && rawY >= bottom - badgePx;
        if (delete) return 2;
        if (resize) return 1;
        return 3;
    }

    /** Days from today (epoch day) to a yyyy-MM-dd target; NaN-safe. */
    static long countdownDays(String extra, long todayEpochDay) {
        if (extra == null) return Long.MIN_VALUE;
        int bar = extra.lastIndexOf('|');
        String date = bar >= 0 ? extra.substring(bar + 1).trim() : extra.trim();
        try {
            String[] p = date.split("-");
            if (p.length != 3) return Long.MIN_VALUE;
            long target = epochDay(Integer.parseInt(p[0]),
                    Integer.parseInt(p[1]), Integer.parseInt(p[2]));
            return target - todayEpochDay;
        } catch (NumberFormatException bad) {
            return Long.MIN_VALUE;
        }
    }

    /** Chinese lunar month/day names; month 0-11, day 1-30. */
    static String lunarName(int month, int day, boolean leap) {
        String[] months = {"正月", "二月", "三月", "四月", "五月", "六月",
                "七月", "八月", "九月", "十月", "十一月", "十二月"};
        String[] days = {"初一", "初二", "初三", "初四", "初五", "初六",
                "初七", "初八", "初九", "初十", "十一", "十二", "十三",
                "十四", "十五", "十六", "十七", "十八", "十九", "二十",
                "廿一", "廿二", "廿三", "廿四", "廿五", "廿六", "廿七",
                "廿八", "廿九", "三十"};
        if (month < 0 || month >= months.length
                || day < 1 || day > days.length) return "";
        return (leap ? "闰" : "") + months[month] + days[day - 1];
    }

    static String countdownTitle(String extra) {
        if (extra == null || extra.trim().isEmpty()) return "倒计时";
        int bar = extra.lastIndexOf('|');
        String title = bar >= 0 ? extra.substring(0, bar).trim() : "";
        return title.isEmpty() ? "倒计时" : title;
    }


    // ---- news / clock widget settings (v1.0.59) ----------------------
    /** News extra form: "source,count"; count 0 = auto by widget
     *  size. Empty/unknown keeps the old behaviour (中新时事, auto). */
    static final String[] NEWS_SOURCES = {"chinanews", "baidu", "weibo", "bilibili"};
    static final String[] NEWS_SOURCE_LABELS = {"中新时事", "百度热搜", "微博热搜", "B站热门"};

    static String newsSource(String extra) {
        if (extra != null) {
            String source = extra.split(",")[0].trim();
            for (String known : NEWS_SOURCES)
                if (known.equals(source)) return source;
        }
        return "chinanews";
    }

    static String newsSourceLabel(String source) {
        for (int i = 0; i < NEWS_SOURCES.length; i++)
            if (NEWS_SOURCES[i].equals(source)) return NEWS_SOURCE_LABELS[i];
        return NEWS_SOURCE_LABELS[0];
    }

    /** Requested headline count from extra; 0 = auto. */
    static int newsCountSetting(String extra) {
        if (extra == null) return 0;
        String[] parts = extra.split(",");
        if (parts.length < 2) return 0;
        try {
            int count = Integer.parseInt(parts[1].trim());
            return count >= 1 && count <= 5 ? count : 0;
        } catch (NumberFormatException bad) {
            return 0;
        }
    }

    /** Headlines that fit: a fixed choice wins, auto derives from
     *  the footprint — height is the budget (each headline wraps to
     *  up to two lines), a narrow widget wraps more so it shows one
     *  fewer. Font autosize in the view does the rest. */
    static int newsRowCount(String extra, int w, int h) {
        int fixed = newsCountSetting(extra);
        if (fixed > 0) return fixed;
        int rows = h >= 14 ? 4 : h >= 11 ? 3 : h >= 7 ? 2 : 1;
        if (w < 11 && rows > 1) rows--;
        if (w >= 20 && h >= 11) rows++;
        return Math.max(1, Math.min(5, rows));
    }

    /** Clock extra form: five 0/1 flags "date,weekday,lunar,
     *  weather,seconds". Empty keeps the old look: full clock shows
     *  date/weekday/lunar/weather, minimal shows time only. */
    static boolean[] clockFlags(String extra, boolean minimal) {
        boolean[] flags = minimal
                ? new boolean[]{false, false, false, false, false}
                : new boolean[]{true, true, true, true, false};
        if (extra == null || extra.trim().isEmpty()) return flags;
        String[] parts = extra.split(",");
        for (int i = 0; i < flags.length && i < parts.length; i++)
            flags[i] = "1".equals(parts[i].trim());
        return flags;
    }

    static String clockExtra(boolean[] flags) {
        return clockExtra(flags, 45);
    }

    /** Sixth field: grey level 0(black)-100(white) for the lines
     *  below the time (date/weekday/lunar/weather). Old 5-field
     *  extras keep the previous secondary tone (~45). */
    static int clockGray(String extra) {
        if (extra == null) return 45;
        String[] parts = extra.split(",");
        if (parts.length < 6) return 45;
        try {
            return Math.max(0, Math.min(100,
                    Integer.parseInt(parts[5].trim())));
        } catch (NumberFormatException bad) {
            return 45;
        }
    }

    static String clockExtra(boolean[] flags, int gray) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            if (i > 0) sb.append(',');
            sb.append(flags != null && i < flags.length && flags[i] ? '1' : '0');
        }
        sb.append(',').append(Math.max(0, Math.min(100, gray)));
        return sb.toString();
    }

    // ---- framed image crop region (v1.0.60) -----------------------
    /** Framed custom-image extra: "<data>|crop:cx,cy,zoom" where
     *  cx/cy is the chosen centre (0-1 of the picture) and zoom>=1
     *  magnifies past the cover fit. No suffix = centred cover,
     *  exactly the old look. Bare images ignore it (whole picture). */
    static String imageData(String extra) {
        if (extra == null) return "";
        int bar = extra.lastIndexOf("|crop:");
        return (bar >= 0 ? extra.substring(0, bar) : extra).trim();
    }

    static float[] imageCrop(String extra) {
        float[] crop = {0.5f, 0.5f, 1f};
        if (extra == null) return crop;
        int bar = extra.lastIndexOf("|crop:");
        if (bar < 0) return crop;
        String[] parts = extra.substring(bar + 6).split(",");
        try {
            if (parts.length > 0) crop[0] = Float.parseFloat(parts[0]);
            if (parts.length > 1) crop[1] = Float.parseFloat(parts[1]);
            if (parts.length > 2) crop[2] = Float.parseFloat(parts[2]);
        } catch (NumberFormatException bad) {
            return new float[]{0.5f, 0.5f, 1f};
        }
        crop[0] = Math.max(0f, Math.min(1f, crop[0]));
        crop[1] = Math.max(0f, Math.min(1f, crop[1]));
        crop[2] = Math.max(1f, Math.min(4f, crop[2]));
        return crop;
    }

    static String imageExtraWithCrop(String extra, float cx, float cy,
            float zoom) {
        float[] crop = imageCrop("|crop:" + cx + "," + cy + "," + zoom);
        return imageData(extra) + "|crop:"
                + crop[0] + "," + crop[1] + "," + crop[2];
    }

    /** Howard Hinnant days-from-civil; pure, no java.time dependency. */
    static long epochDay(int year, int month, int day) {
        int y = month <= 2 ? year - 1 : year;
        int era = Math.floorDiv(y, 400);
        int yoe = y - era * 400;
        int mp = Math.floorMod(month + 9, 12);
        int doy = (153 * mp + 2) / 5 + day - 1;
        int doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        return era * 146097L + doe - 719468L;
    }

    // ---- 1000443 habit / quote / timer pure rules -------------------
    /** Habit chips per row from widget width in cells: wide shows
     *  three across, medium two, narrow one -- rows stay aligned
     *  (equal-weight chips) instead of one ragged centred line. */
    static int habitColumns(int widgetWidthCells) {
        if (widgetWidthCells >= 24) return 3;
        if (widgetWidthCells >= 13) return 2;
        return 1;
    }

    static int habitRows(int habitCount, int widgetWidthCells) {
        int cols = habitColumns(widgetWidthCells);
        return Math.max(1, (Math.max(1, habitCount) + cols - 1) / cols);
    }

    /** Daily-quote save semantics: previewing ("换一句") never
     *  changes the widget; only the saved index does. -1 = follow
     *  the daily rotation. */
    static int quoteShownIndex(int savedIndex, int dailyIndex,
            int quoteCount) {
        if (quoteCount <= 0) return 0;
        int index = savedIndex >= 0 ? savedIndex : dailyIndex;
        return Math.floorMod(index, quoteCount);
    }

    /** Custom timer: minutes+seconds inputs -> total seconds,
     *  clamped to 1s..12h; invalid/empty fields count as 0. */
    static int customTimerSeconds(String minutes, String seconds) {
        int m = parseTimerField(minutes);
        int sec = parseTimerField(seconds);
        long total = m * 60L + sec;
        if (total < 1) return 0;
        return (int) Math.min(total, 12L * 3600L);
    }

    static int parseTimerField(String value) {
        if (value == null) return 0;
        try {
            return Math.max(0, Math.min(9999,
                    Integer.parseInt(value.trim())));
        } catch (NumberFormatException bad) {
            return 0;
        }
    }

    /** Stepper for the custom-timer preset (+/- minutes or seconds),
     *  never below zero. */
    static int stepTimerField(int current, int delta) {
        return Math.max(0, Math.min(9999, current + delta));
    }

    static String encode(String value) {
        if (value == null || value.isEmpty()) return "";
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException impossible) {
            return "";
        }
    }

    static String decode(String value) {
        if (value == null || value.isEmpty()) return "";
        try {
            return URLDecoder.decode(value, "UTF-8");
        } catch (Exception bad) {
            return "";
        }
    }
}
