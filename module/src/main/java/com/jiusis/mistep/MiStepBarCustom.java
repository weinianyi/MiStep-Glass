package com.jiusis.mistep;

import android.app.ActivityManager;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.TrafficStats;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * v1.0.41 bar customization views: the fixed centre info slot, shared
 * popup-glass dialogs (tool library, centre menu, widget config) and
 * the top widget grid. Edit-mode drag handling lives in MiStepTopBar,
 * which owns the buttons, centre and grid.
 */
final class MiStepBarCustom {
    private MiStepBarCustom() {}

    /** True while a bar editor overlay is up; Host expands its touch
     *  region to the full display and stops gesture trackers. */
    static volatile boolean editorOpen;

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    // ---- shared dialog ------------------------------------------------

    interface DialogBody {
        View build(Context context, Dialog dialog);
    }

    private static final java.util.WeakHashMap<Dialog, FrameLayout>
            dialogPanels = new java.util.WeakHashMap<>();
    private static final java.util.WeakHashMap<Dialog, View>
            dialogAnchors = new java.util.WeakHashMap<>();

    /** 1000431 swap dialog body in place (submenu / back), no
     *  dismiss-reopen flash; flips below anchor if it would clip. */
    static void swapDialogBody(Dialog dialog, View body) {
        FrameLayout panel = dialogPanels.get(dialog);
        if (panel == null) return;
        panel.removeAllViews();
        panel.addView(body, new FrameLayout.LayoutParams(-1, -2));
        panel.post(() -> flipDialogIfClipped(dialog));
    }

    private static void flipDialogIfClipped(Dialog dialog) {
        try {
            FrameLayout panel = dialogPanels.get(dialog);
            View anchor = dialogAnchors.get(dialog);
            Window window = dialog.getWindow();
            if (panel == null || anchor == null || window == null) return;
            Context context = panel.getContext();
            int screenH = context.getResources()
                    .getDisplayMetrics().heightPixels;
            int height = panel.getHeight();
            if (height <= 0) return;
            int[] loc = new int[2];
            anchor.getLocationOnScreen(loc);
            WindowManager.LayoutParams lp = window.getAttributes();
            if ((lp.gravity & Gravity.BOTTOM) == Gravity.BOTTOM
                    && lp.y + height > screenH - dp(context, 8)) {
                lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                lp.y = loc[1] + anchor.getHeight() + dp(context, 10);
                window.setAttributes(lp);
            }
        } catch (Throwable ignored) {}
    }

    /** Same native SystemUI dialog layer as QuickAppPicker, with the
     *  unified popup glass. Returns null when it cannot show. */
    static Dialog showDialog(Context base, DialogBody body) {
        return showDialogAnchored(base, null, body);
    }

    /** Dialog centred horizontally over the anchor (the step centre),
     *  sitting just above it instead of clipped inside the main window. */
    static Dialog showDialogAnchored(Context base, View anchor, DialogBody body) {
        // 1000443 crash guard: null base/body (host mid-teardown)
        // used to NPE inside the try and vanish silently.
        if (base == null || body == null) return null;
        try {
            Context windowContext = base.createDisplayContext(base.getDisplay())
                    .createWindowContext(2017, null);
            Context context = new ContextThemeWrapper(windowContext,
                    HyperOsStyle.dark(base)
                            ? android.R.style.Theme_Material_Dialog_NoActionBar
                            : android.R.style.Theme_Material_Light_Dialog_NoActionBar);
            Dialog dialog = new Dialog(context);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setCanceledOnTouchOutside(true);
            FrameLayout panel = new FrameLayout(context);
            panel.setBackground(HyperOsStyle.popupGlass(context, 28f));
            int pad = dp(context, 18);
            panel.setPadding(pad, pad, pad, pad);
            panel.addView(body.build(context, dialog),
                    new FrameLayout.LayoutParams(-1, -2));
            dialog.setContentView(panel);
            dialogPanels.put(dialog, panel);
            if (anchor != null) dialogAnchors.put(dialog, anchor);
            Window window = dialog.getWindow();
            if (window != null) {
                window.setType(2017);
                window.setBackgroundDrawable(
                        new android.graphics.drawable.ColorDrawable(0));
                int width = Math.min(dp(context, 360),
                        context.getResources().getDisplayMetrics().widthPixels
                                - dp(context, 32));
                window.setLayout(width, -2);
                // Exclude from magnification or the dialog is scaled
                // and clipped inside the main window.
                try {
                    WindowManager.LayoutParams lp = window.getAttributes();
                    lp.dimAmount = 0.28f;
                    window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                    window.setSoftInputMode(WindowManager.LayoutParams
                            .SOFT_INPUT_ADJUST_RESIZE);
                    HostWindowPolicy.configure(lp);
                    window.setAttributes(lp);
                } catch (Throwable ignored) { }
                if (anchor != null && anchor.getWidth() > 0) {
                    int[] loc = new int[2];
                    anchor.getLocationOnScreen(loc);
                    int screenW = context.getResources()
                            .getDisplayMetrics().widthPixels;
                    int screenH = context.getResources()
                            .getDisplayMetrics().heightPixels;
                    WindowManager.LayoutParams lp = window.getAttributes();
                    lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
                    lp.x = loc[0] + anchor.getWidth() / 2 - screenW / 2;
                    lp.y = Math.max(dp(context, 8),
                            screenH - loc[1] + dp(context, 10));
                    window.setAttributes(lp);
                }
            }
            dialog.show();
            panel.post(() -> flipDialogIfClipped(dialog));
            return dialog;
        } catch (Throwable error) {
            MiStepLog.w( "bar dialog unavailable", error);
            try {
                android.widget.Toast.makeText(base, "面板暂时打不开",
                        android.widget.Toast.LENGTH_SHORT).show();
            } catch (Throwable ignored) {}
            return null;
        }
    }

    static TextView label(Context context, String text, float sp, boolean medium) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(sp);
        view.setTextColor(HyperOsStyle.textPrimary(context));
        if (medium) view.setTypeface(Typeface.create("sans-serif-medium", 0));
        view.setIncludeFontPadding(false);
        return view;
    }

    static TextView chip(Context context, String text, boolean selected,
            Runnable action) {
        TextView view = label(context, text, 13, selected);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(context, 12), dp(context, 9), dp(context, 12), dp(context, 9));
        setChipSelected(view, selected);
        view.setClickable(true);
        view.setOnClickListener(v -> action.run());
        return view;
    }

    /** Single source for chip selected look (blue bubble + stroke +
     *  medium type). Click handlers must refresh the whole group
     *  through this, not alpha alone, or the blue bubble stays on
     *  the previously selected chip. */
    static void setChipSelected(TextView view, boolean selected) {
        Context context = view.getContext();
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(dp(context, 16));
        bg.setColor(selected ? 0x33347ff4
                : HyperOsStyle.dark(context) ? 0x26ffffff : 0x14000000);
        if (selected) bg.setStroke(Math.max(1, dp(context, 1)), 0x66347ff4);
        view.setBackground(bg);
        view.setTypeface(selected
                ? Typeface.create("sans-serif-medium", Typeface.NORMAL)
                : Typeface.DEFAULT);
        view.setAlpha(selected ? 1f : 0.55f);
    }

    static TextView rowButton(Context context, String text, String detail,
            Runnable action) {
        TextView view = label(context,
                detail == null || detail.isEmpty() ? text : text + "  ·  " + detail,
                15, false);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setPadding(dp(context, 14), dp(context, 13), dp(context, 14), dp(context, 13));
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(dp(context, 16));
        bg.setColor(HyperOsStyle.dark(context) ? 0x26ffffff : 0x14000000);
        view.setBackground(bg);
        view.setClickable(true);
        view.setOnClickListener(v -> action.run());
        return view;
    }

    static LinearLayout column(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    static void addSpaced(LinearLayout parent, View child, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(parent.getContext(), topDp);
        parent.addView(child, lp);
    }

    static ScrollView scroll(Context context, View content, int maxHeightDp) {
        ScrollView scroll = new ScrollView(context);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        scroll.setLayoutParams(new LinearLayout.LayoutParams(-1,
                dp(context, maxHeightDp)));
        return scroll;
    }

    static EditText input(Context context, String value, String hint) {
        EditText edit = new EditText(context);
        edit.setText(value == null ? "" : value);
        edit.setHint(hint);
        edit.setSingleLine(true);
        edit.setTextSize(15);
        edit.setTextColor(HyperOsStyle.textPrimary(context));
        edit.setPadding(dp(context, 14), dp(context, 11), dp(context, 14), dp(context, 11));
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(dp(context, 16));
        bg.setColor(HyperOsStyle.dark(context) ? 0x26ffffff : 0x14000000);
        edit.setBackground(bg);
        edit.setSelectAllOnFocus(true);
        return edit;
    }

    // ---- centre info slot ---------------------------------------------

    /**
     * Fixed centre of the bottom pill. Tap toggles the top window and
     * long-press opens the style menu (wired by MiStepTopBar); this
     * view only renders. Metrics sample once a second and only while
     * the workspace actually shows the pill.
     */
    /**
     * Shared metric sampler (centre slot + floating ball): memory %,
     * network rate, battery temperature / approx power / level.
     * netState carries {lastBytes, lastAtMs} across calls for the
     * rate delta. Power is the vendor current x voltage product and
     * is only ever shown as an approximate value.
     */
    static java.util.Map<String, String> sampleMetricValues(Context context,
            java.util.Set<String> want, long[] netState) {
        java.util.Map<String, String> values = new java.util.HashMap<>();
        if (want.contains("memory")) try {
            ActivityManager am = (ActivityManager)
                    context.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            if (am != null) {
                am.getMemoryInfo(info);
                float used = info.totalMem > 0
                        ? 1f - info.availMem / (float) info.totalMem : 0f;
                values.put("memory", Math.round(used * 100f) + "%");
            }
        } catch (Throwable ignored) { }
        if (want.contains("temperature") || want.contains("power")
                || want.contains("battery")) try {
            Intent battery = context.registerReceiver(null,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (battery != null) {
                int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                if (level >= 0 && scale > 0)
                    values.put("battery",
                            String.valueOf(level / (float) scale));
                int temp = battery.getIntExtra(
                        BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                if (temp != Integer.MIN_VALUE)
                    values.put("temperature",
                            String.format(Locale.US, "%.0f°", temp / 10f));
                BatteryManager bm = (BatteryManager)
                        context.getSystemService(Context.BATTERY_SERVICE);
                int currentUa = bm == null ? 0 : bm.getIntProperty(
                        BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                int voltageMv = battery.getIntExtra(
                        BatteryManager.EXTRA_VOLTAGE, 0);
                if (currentUa != 0 && voltageMv > 0) {
                    float watts = Math.abs(currentUa) / 1_000_000f
                            * voltageMv / 1000f;
                    values.put("power",
                            String.format(Locale.US, "%.1fW", watts));
                }
            }
        } catch (Throwable ignored) { }
        if (want.contains("network")) try {
            long bytes = TrafficStats.getTotalRxBytes()
                    + TrafficStats.getTotalTxBytes();
            long now = SystemClock.uptimeMillis();
            if (netState[0] >= 0 && now > netState[1]
                    && bytes >= netState[0]) {
                float kbps = (bytes - netState[0]) * 1000f
                        / (now - netState[1]) / 1024f;
                values.put("network", kbps >= 1024f
                        ? String.format(Locale.US, "%.1fM/s", kbps / 1024f)
                        : Math.round(kbps) + "K/s");
            }
            netState[0] = bytes;
            netState[1] = now;
        } catch (Throwable ignored) { }
        return values;
    }

    static final class CenterView extends View {
        private final Handler main = new Handler(Looper.getMainLooper());
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int style = BarCustomPolicy.CENTER_BRAND;
        private String brandText = "Mi Step";
        private List<String> metrics =
                BarCustomPolicy.parseMetrics(BarCustomPolicy.DEFAULT_METRICS);
        private final java.util.Map<String, String> values = new java.util.HashMap<>();
        private final ArrayList<Float> history = new ArrayList<>();
        private float batteryLevel = -1f;
        private long lastNetBytes = -1, lastNetAt;
        private int frameCount;
        private boolean sampling;
        private final Choreographer.FrameCallback frameTick =
                new Choreographer.FrameCallback() {
                    @Override public void doFrame(long frameTimeNanos) {
                        if (!sampling) return;
                        frameCount++;
                        Choreographer.getInstance().postFrameCallback(this);
                    }
                };
        private final Runnable sampler = new Runnable() {
            @Override public void run() {
                if (!sampling) return;
                if (!isShown()) { sampling = false; return; }
                sample();
                invalidate();
                // v1.0.50 power: 2.5s cadence is plenty for centre
                // metrics; 1s sampling + a per-frame callback kept
                // the pill (and vsync) busy for no visible gain.
                main.postDelayed(this, 2500L);
            }
        };

        private boolean needsMetric(String id) {
            return style == BarCustomPolicy.CENTER_CURVE
                    ? !metrics.isEmpty() && id.equals(metrics.get(0))
                            || "memory".equals(id)
                    : metrics.contains(id);
        }

        CenterView(Context context) {
            super(context);
            setClickable(true);
            setLongClickable(true);
            setContentDescription("Mi Step，点按打开或关闭顶部窗口，长按选择样式");
        }

        void applyOptions(WorkspaceOptions options) {
            style = options.centerStyle;
            brandText = options.centerText;
            metrics = BarCustomPolicy.parseMetrics(options.centerMetrics);
            setContentDescription(brandText
                    + "，点按打开或关闭顶部窗口，长按选择样式");
            if (sampling) { // metric set may have changed fps need
                sampling = false;
                main.removeCallbacks(sampler);
                Choreographer.getInstance().removeFrameCallback(frameTick);
            }
            updateSampling();
            invalidate();
        }

        private void updateSampling() {
            boolean want = isShown() && style != BarCustomPolicy.CENTER_BRAND;
            if (want == sampling) return;
            sampling = want;
            if (sampling) {
                frameCount = 0;
                // Frame counting only when an fps value is actually
                // displayed; otherwise no per-frame callback at all.
                if (needsMetric("fps"))
                    Choreographer.getInstance().postFrameCallback(frameTick);
                main.post(sampler);
            } else {
                main.removeCallbacks(sampler);
                Choreographer.getInstance().removeFrameCallback(frameTick);
            }
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            updateSampling();
        }

        @Override protected void onDetachedFromWindow() {
            sampling = false;
            main.removeCallbacks(sampler);
            Choreographer.getInstance().removeFrameCallback(frameTick);
            super.onDetachedFromWindow();
        }

        @Override protected void onVisibilityChanged(View changed, int visibility) {
            super.onVisibilityChanged(changed, visibility);
            post(this::updateSampling);
        }

        @Override public void setPressed(boolean pressed) {
            super.setPressed(pressed);
            invalidate();
        }

        private void sample() {
            java.util.Set<String> want = new java.util.HashSet<>();
            if (needsMetric("memory") || style == BarCustomPolicy.CENTER_CURVE)
                want.add("memory");
            if (needsMetric("temperature") || needsMetric("power")
                    || style == BarCustomPolicy.CENTER_BATTERY) {
                want.add("temperature");
                want.add("power");
                want.add("battery");
            }
            if (needsMetric("network")) want.add("network");
            long[] net = {lastNetBytes, lastNetAt};
            java.util.Map<String, String> sampled =
                    sampleMetricValues(getContext(), want, net);
            lastNetBytes = net[0];
            lastNetAt = net[1];
            values.putAll(sampled);
            String level = sampled.get("battery");
            if (level != null) {
                try { batteryLevel = Float.parseFloat(level); }
                catch (Throwable ignored) { }
            }
            String memory = sampled.get("memory");
            if (memory != null && memory.endsWith("%")) {
                try {
                    history.add(Integer.parseInt(
                            memory.substring(0, memory.length() - 1)) / 100f);
                    while (history.size() > 40) history.remove(0);
                } catch (Throwable ignored) { }
            }
            if (needsMetric("fps")) {
                // frameCount accumulated over the 2.5s sample window.
                values.put("fps", Math.round(frameCount / 2.5f) + "");
            }
            frameCount = 0;
        }

        private String metricLabel(String id) {
            for (int i = 0; i < BarCustomPolicy.METRIC_IDS.length; i++)
                if (BarCustomPolicy.METRIC_IDS[i].equals(id))
                    return BarCustomPolicy.METRIC_LABELS[i];
            return id;
        }

        private String metricValue(String id) {
            String value = values.get(id);
            return value == null ? "--" : value;
        }

        /** Shrink text size until it fits maxWidth; returns size used. */
        private float fitText(String text, float preferred, float maxWidth) {
            paint.setTextSize(preferred);
            float width = paint.measureText(text);
            if (width > maxWidth && width > 0)
                paint.setTextSize(Math.max(6f, preferred * maxWidth / width));
            return paint.getTextSize();
        }

        /** Draw text with its ink bounds centred on centerX, not its
         *  advance width (see BarCustomPolicy.inkCenteredX). */
        private void drawInkCentered(Canvas canvas, String text,
                float centerX, float y) {
            paint.setTextAlign(Paint.Align.LEFT);
            Rect bounds = new Rect();
            paint.getTextBounds(text, 0, text.length(), bounds);
            canvas.drawText(text, BarCustomPolicy.inkCenteredX(
                    centerX, bounds.left, bounds.right), y, paint);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (isPressed()) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x33ffffff);
                canvas.drawRoundRect(2f, h * 0.14f, w - 2f, h * 0.86f,
                        h * 0.36f, h * 0.36f, paint);
            }
            paint.setColor(0xffffffff);
            paint.setTypeface(Typeface.create("sans-serif-medium", 0));
            float density = getResources().getDisplayMetrics().density;
            switch (style) {
                case BarCustomPolicy.CENTER_DUAL: {
                    // v1.0.50: both columns left-aligned (left at
                    // inset, right at width/2+inset), one size
                    // smaller. A lone metric stays centred.
                    List<String> shown = metrics.subList(0, Math.min(4, metrics.size()));
                    float inset = dp(getContext(), 4);
                    for (int i = 0; i < shown.size(); i++) {
                        boolean right = i % 2 == 1;
                        float cy = shown.size() <= 2 ? h * 0.58f
                                : (i < 2 ? h * 0.36f : h * 0.76f);
                        String cell = metricLabel(shown.get(i)) + " "
                                + metricValue(shown.get(i));
                        fitText(cell, 8.5f * density,
                                shown.size() == 1 ? w * 0.92f : w * 0.44f);
                        if (shown.size() == 1) {
                            paint.setTextAlign(Paint.Align.CENTER);
                            canvas.drawText(cell, w * 0.5f, cy, paint);
                        } else {
                            paint.setTextAlign(Paint.Align.LEFT);
                            canvas.drawText(cell, BarCustomPolicy
                                    .dualAnchorX(w, right, inset), cy, paint);
                        }
                    }
                    break;
                }
                case BarCustomPolicy.CENTER_ICONS: {
                    // Equal-width columns; label and value ink-centred
                    // on the same column centre, so the temperature
                    // value no longer sits left of its label.
                    List<String> shown = metrics.subList(0, Math.min(4, metrics.size()));
                    float cellW = w / Math.max(1, shown.size());
                    for (int i = 0; i < shown.size(); i++) {
                        float cx = BarCustomPolicy.iconColumnCenterX(
                                w, i, shown.size());
                        paint.setColor(0xb3ffffff);
                        fitText(metricLabel(shown.get(i)), 7.5f * density,
                                cellW * 0.92f);
                        drawInkCentered(canvas, metricLabel(shown.get(i)),
                                cx, h * 0.40f);
                        paint.setColor(0xffffffff);
                        fitText(metricValue(shown.get(i)), 9.5f * density,
                                cellW * 0.92f);
                        drawInkCentered(canvas, metricValue(shown.get(i)),
                                cx, h * 0.74f);
                    }
                    break;
                }
                case BarCustomPolicy.CENTER_CURVE: {
                    paint.setTextAlign(Paint.Align.CENTER);
                    String first = metrics.isEmpty() ? "memory" : metrics.get(0);
                    fitText(metricLabel(first) + " " + metricValue(first),
                            9.5f * density, w * 0.92f);
                    canvas.drawText(metricLabel(first) + " " + metricValue(first),
                            w / 2f, h * 0.38f, paint);
                    if (history.size() <= 1) {
                        paint.setTextAlign(Paint.Align.CENTER);
                        canvas.drawText("采样中", w / 2f, h * 0.72f, paint);
                    }
                    if (history.size() > 1) {
                        paint.setStyle(Paint.Style.STROKE);
                        paint.setStrokeWidth(Math.max(1.5f, density));
                        paint.setStrokeCap(Paint.Cap.ROUND);
                        android.graphics.Path path = new android.graphics.Path();
                        float left = dp(getContext(), 8), right = w - dp(getContext(), 8);
                        float top = h * 0.48f, bottom = h * 0.86f;
                        float lo = 1f, hi = 0f;
                        for (float v : history) {
                            lo = Math.min(lo, v);
                            hi = Math.max(hi, v);
                        }
                        float span = Math.max(0.05f, hi - lo);
                        for (int i = 0; i < history.size(); i++) {
                            float x = left + (right - left) * i / (history.size() - 1f);
                            float norm = (history.get(i) - lo) / span;
                            float y = bottom - (bottom - top)
                                    * (0.12f + 0.76f * Math.max(0f,
                                            Math.min(1f, norm)));
                            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
                        }
                        canvas.drawPath(path, paint);
                        paint.setStyle(Paint.Style.FILL);
                    }
                    break;
                }
                case BarCustomPolicy.CENTER_BATTERY: {
                    float r = Math.min(w, h) * 0.36f;
                    float cx = w / 2f, cy = h / 2f;
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(Math.max(2f, 2.5f * density));
                    paint.setStrokeCap(Paint.Cap.ROUND);
                    paint.setColor(0x40ffffff);
                    canvas.drawCircle(cx, cy, r, paint);
                    paint.setColor(0xffffffff);
                    float level = batteryLevel < 0 ? 0f : batteryLevel;
                    canvas.drawArc(new RectF(cx - r, cy - r, cx + r, cy + r),
                            -90f, 360f * level, false, paint);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setTextAlign(Paint.Align.CENTER);
                    fitText("100%", 9.5f * density, r * 1.7f);
                    canvas.drawText(batteryLevel < 0 ? "--"
                            : Math.round(batteryLevel * 100f) + "%",
                            cx, cy + 4f * density, paint);
                    break;
                }
                default: { // brand
                    paint.setTextAlign(Paint.Align.CENTER);
                    float preferred = 14.5f
                            * getResources().getDisplayMetrics().scaledDensity;
                    paint.setTextSize(preferred);
                    float textWidth = paint.measureText(brandText);
                    Paint.FontMetrics fm = paint.getFontMetrics();
                    float fit = Math.min(w / Math.max(1f, textWidth),
                            h / Math.max(1f, fm.descent - fm.ascent));
                    paint.setTextSize(preferred * Math.min(1f, fit));
                    fm = paint.getFontMetrics();
                    canvas.drawText(brandText, w / 2f,
                            h / 2f - (fm.ascent + fm.descent) / 2f, paint);
                    break;
                }
            }
            paint.setTextAlign(Paint.Align.LEFT);
        }
    }
}
