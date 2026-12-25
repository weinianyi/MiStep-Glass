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
            "prev", "next", "torch", "record", "shot", "clipboard", "settings", "exit"};
    /** Tool library: legacy eight first, then the fourteen new entries
     *  (三大金刚键 counts as one entry, split into three tools). */
    static final String[] BOTTOM_LIBRARY = {
            "exit", "settings", "clipboard", "prev", "next", "torch", "shot", "record",
            "swap_side", "note", "app_search", "ringer", "dark_mode", "calculator",
            "recorder", "timer", "nav_back", "nav_home", "nav_recents", "dnd",
            "cast", "lock_screen", "custom_app", "custom_shortcut"};
    static final int MAX_BOTTOM_TOOLS = 12;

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
    static final int GRID_MAX_COLS = 60;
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
            "control_center", "control_center_framed"};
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
    /** v1.0.60 default home page, matching the maintainer's layout
     *  (2026-12-17 screenshot): clock | 百度热搜 | ice-pop image over
     *  countdown | payment/scan/transit column. Every widget stays
     *  deletable/customizable like any other. */
    static final String DEFAULT_TOP =
            "v2;clock:0,0,17,16," + encode("1,1,1,0,0")
                    + ";news:17,0,13,16," + encode("baidu,3")
                    + ";custom_image_bare:30,0,13,8,"
                    + encode("asset:ice_popsicle.webp")
                    + ";countdown:31,8,11,8,"
                    + encode("距元旦") + "|2027-01-01"
                    + ";payment:43,0,8,5,;scanner:43,5,8,6,"
                    + ";transit:43,11,8,5,";
    /** v1.0.60 side page default (2026-12-17 screenshot): switch
     *  card | device-model text over bare code row | bare sliders.
     *  __MODEL__ renders as the real device model. */
    static final String DEFAULT_SIDE_TOP =
            "v2;connectivity_group:0,0,16,16,"
                    + ";custom_text_bare:16,1,19,5,"
                    + encode("__MODEL__|0,0,1,2,-1,0")
                    + ";codes_group_bare:17,7,17,8,"
                    + ";sliders_group_bare:35,0,16,16,";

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
                // v1.0.58: narrower footprint (was 11 wide); the
                // icon+label column never needed that much room.
                return new int[]{8, 5};
            case "custom_text": return new int[]{16, 5};
            case "custom_image": return new int[]{11, 11};
            // Split control-center groups keep the original shapes:
            // the switch card was square, the code row wide, the
            // slider pair tall.
            case "connectivity_group": return new int[]{16, 16};
            case "codes_group": return new int[]{16, 8};
            case "sliders_group": return new int[]{11, 16};
            case "control_center": return new int[]{35, 16};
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
            default:
                return 5;
        }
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

    /** Columns keep cells near-square: ~51 at the design control-area
     *  aspect on the 16-row grid, scaling with the real area aspect
     *  (foldables included), clamped to 60. */
    static int gridColumns(int areaWidth, int areaHeight) {
        if (areaWidth <= 0 || areaHeight <= 0) return GRID_DESIGN_COLS;
        float aspect = areaWidth / (float) areaHeight;
        int cols = Math.round(GRID_ROWS * aspect);
        return Math.max(27, Math.min(GRID_MAX_COLS, cols));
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
        if (out.isEmpty() && !fallback.equals(source))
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
        int h = Math.max(Math.min(TOP_MIN_HEIGHT, GRID_ROWS),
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
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            if (i > 0) sb.append(',');
            sb.append(flags != null && i < flags.length && flags[i] ? '1' : '0');
        }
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
