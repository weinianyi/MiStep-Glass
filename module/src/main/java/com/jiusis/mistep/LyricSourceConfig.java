package com.jiusis.mistep;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/** 1000651 lyric source choices: master switch, per-source
 *  enable + priority order, one custom HTTPS source and a
 *  user timing offset. Stored as one string in the module's
 *  own settings store (the old Settings.Global write silently
 *  failed without WRITE_SECURE_SETTINGS -- the switch could
 *  never turn off). Pure logic, self-checked. */
final class LyricSourceConfig {
    static final String[] IDS = {"kuwo", "netease", "kugou", "qishui", "qq", "lrclib", "custom"};
    static final String[] LABELS = {"酷我", "网易云", "酷狗", "汽水", "QQ直达", "LRCLIB", "自定义源"};
    boolean enabled = true;
    int offsetMs = 0;
    final List<String> order = new ArrayList<>();
    final List<Boolean> on = new ArrayList<>();
    String customName = "";
    String customUrl = "";

    LyricSourceConfig() {
        for (String id : IDS) { order.add(id); on.add(true); }
    }

    static String label(String id) {
        for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(id)) return LABELS[i];
        return id;
    }

    boolean sourceOn(String id) {
        int i = order.indexOf(id);
        return enabled && i >= 0 && on.get(i)
                && (!"custom".equals(id) || validCustomUrl(customUrl));
    }

    List<String> activeOrder() {
        List<String> out = new ArrayList<>();
        if (!enabled) return out;
        for (int i = 0; i < order.size(); i++)
            if (on.get(i) && sourceOn(order.get(i))) out.add(order.get(i));
        return out;
    }

    String summary() {
        if (!enabled) return "已关闭";
        List<String> active = activeOrder();
        if (active.isEmpty()) return "已开 · 未选源";
        StringBuilder sb = new StringBuilder("已开 · ");
        for (int i = 0; i < Math.min(3, active.size()); i++) {
            if (i > 0) sb.append(" > ");
            sb.append("custom".equals(active.get(i)) && !customName.isEmpty()
                    ? customName : label(active.get(i)));
        }
        if (active.size() > 3) sb.append(" 等");
        return sb.toString();
    }

    static boolean validCustomUrl(String url) {
        return url != null && url.startsWith("https://") && url.length() > 10
                && (url.contains("{title}") || url.contains("{artist}"));
    }

    String serialize() {
        StringBuilder sb = new StringBuilder("v1;");
        sb.append(enabled ? 1 : 0).append(';').append(offsetMs).append(';');
        for (int i = 0; i < order.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(order.get(i)).append(':').append(on.get(i) ? 1 : 0);
        }
        sb.append(';').append(b64(customName)).append('|').append(b64(customUrl));
        return sb.toString();
    }

    static LyricSourceConfig parse(String raw) {
        LyricSourceConfig c = new LyricSourceConfig();
        if (raw == null || !raw.startsWith("v1;")) return c;
        try {
            String[] parts = raw.split(";", -1);
            c.enabled = !"0".equals(parts[1]);
            c.offsetMs = clampOffset(Integer.parseInt(parts[2]));
            List<String> order = new ArrayList<>();
            List<Boolean> on = new ArrayList<>();
            for (String item : parts[3].split(",")) {
                String[] kv = item.split(":");
                boolean known = false;
                for (String id : IDS) if (id.equals(kv[0])) known = true;
                if (known && !order.contains(kv[0])) {
                    order.add(kv[0]);
                    on.add(kv.length < 2 || !"0".equals(kv[1]));
                }
            }
            for (String id : IDS) if (!order.contains(id)) { order.add(id); on.add(true); }
            c.order.clear(); c.order.addAll(order);
            c.on.clear(); c.on.addAll(on);
            if (parts.length > 4) {
                String[] custom = parts[4].split("\\|", -1);
                if (custom.length == 2) {
                    c.customName = unb64(custom[0]);
                    c.customUrl = unb64(custom[1]);
                }
            }
        } catch (RuntimeException ignored) { return new LyricSourceConfig(); }
        return c;
    }

    static int clampOffset(int ms) { return Math.max(-10000, Math.min(10000, ms)); }

    private static String b64(String s) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString((s == null ? "" : s).getBytes(StandardCharsets.UTF_8));
    }
    private static String unb64(String s) {
        return new String(Base64.getUrlDecoder().decode(s), StandardCharsets.UTF_8);
    }
}
