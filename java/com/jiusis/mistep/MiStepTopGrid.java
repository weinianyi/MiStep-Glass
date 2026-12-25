package com.jiusis.mistep;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.net.Uri;
import android.provider.CalendarContract;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * Top control-area widget grid: 16 rows, columns from the area aspect
 * (~51 at the design aspect). The app rail below is untouched. Widgets
 * are self-drawn; the original control center survives as one widget
 * type so nothing from v1.0.40 is lost. Edit drag/resize is driven by
 * MiStepTopBar's overlay through the package-private hooks here.
 */
final class MiStepTopGrid extends FrameLayout {
    interface Callbacks {
        void onWidgetTap(BarCustomPolicy.Widget widget, View anchor);
        void onEnterEdit();
    }

    private final Callbacks callbacks;
    private final View controlCenter;
    private boolean controlCenterClaimed;
    private List<BarCustomPolicy.Widget> widgets = new ArrayList<>();
    private final java.util.Map<BarCustomPolicy.Widget, FrameLayout> views =
            new java.util.IdentityHashMap<>();
    private boolean editing;
    private boolean secondsClockShown;
    private int columns = BarCustomPolicy.GRID_DESIGN_COLS;
    /** Font scale of the widget currently being built. */
    private float buildScale = 1f;
    private final android.os.Handler main =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            // Power: an off-page grid (side page hidden) does no
            // periodic work at all; visibility re-arms the ticker.
            if (!isShown()) return;
            refreshDynamic();
            // A clock showing seconds ticks every second; everything
            // else keeps the power-friendly 30s cadence.
            main.postDelayed(this, secondsClockShown ? 1_000L : 30_000L);
        }
    };

    MiStepTopGrid(Context context, View controlCenter, Callbacks callbacks) {
        super(context);
        this.controlCenter = controlCenter;
        this.callbacks = callbacks;
        longPressCheck = () -> {
            if (!editing && isShown()) callbacks.onEnterEdit();
        };
        setClipChildren(true);
        setLongClickable(true);
        setOnLongClickListener(v -> {
            callbacks.onEnterEdit();
            return true;
        });
    }

    // Long-press anywhere on the grid enters the editor, even on
    // self-contained group/control-center widgets whose tiles
    // consume the touch (the side page is all groups by default).
    private float longDownX, longDownY;
    private final Runnable longPressCheck;

    @Override public boolean dispatchTouchEvent(
            android.view.MotionEvent event) {
        if (!editing) {
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    longDownX = event.getRawX();
                    longDownY = event.getRawY();
                    main.removeCallbacks(longPressCheck);
                    main.postDelayed(longPressCheck, 450L);
                    break;
                case android.view.MotionEvent.ACTION_MOVE:
                    int slop = MiStepBarCustom.dp(getContext(), 10);
                    if (Math.abs(event.getRawX() - longDownX) > slop
                            || Math.abs(event.getRawY() - longDownY) > slop)
                        main.removeCallbacks(longPressCheck);
                    break;
                default:
                    main.removeCallbacks(longPressCheck);
                    break;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    List<BarCustomPolicy.Widget> widgets() { return widgets; }
    int columns() { return columns; }
    boolean editing() { return editing; }

    void setWidgets(List<BarCustomPolicy.Widget> next) {
        widgets = new ArrayList<>(next);
        rebuild();
    }

    void setEditing(boolean value) {
        editing = value;
        // Edit badges float half outside their widget; only the
        // editor may draw past widget/grid bounds.
        setClipChildren(!editing);
        rebuild();
    }

    /** Screen rect of a widget container, for editor hit-testing. */
    int[] widgetScreenRect(BarCustomPolicy.Widget widget) {
        FrameLayout view = views.get(widget);
        if (view == null) return null;
        int[] loc = new int[2];
        view.getLocationOnScreen(loc);
        return new int[]{loc[0], loc[1],
                loc[0] + view.getWidth(), loc[1] + view.getHeight()};
    }

    float cellWidthPx() { return getWidth() / (float) Math.max(1, columns); }
    float cellHeightPx() {
        return getHeight() / (float) BarCustomPolicy.GRID_ROWS;
    }

    void refreshDynamic() {
        for (FrameLayout view : views.values()) refreshView(view);
    }

    private void refreshView(View view) {
        Object tag = view.getTag();
        if (tag instanceof Runnable) ((Runnable) tag).run();
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
                refreshView(group.getChildAt(i));
        }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        main.removeCallbacks(ticker);
        main.post(ticker);
    }

    @Override protected void onDetachedFromWindow() {
        main.removeCallbacks(ticker);
        super.onDetachedFromWindow();
    }

    @Override protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);
        if (isShown()) {
            main.removeCallbacks(ticker);
            main.post(ticker);
        } else {
            main.removeCallbacks(ticker);
        }
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int height = MeasureSpec.getSize(heightSpec);
        columns = BarCustomPolicy.effectiveGridColumns(
                BarCustomPolicy.gridColumns(width, height), widgets);
        super.onMeasure(widthSpec, heightSpec);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        float cellW = cellWidthPx(), cellH = cellHeightPx();
        int gap = Math.max(1, MiStepBarCustom.dp(getContext(), 1));
        for (BarCustomPolicy.Widget widget : widgets) {
            FrameLayout view = views.get(widget);
            if (view == null) continue;
            int left = Math.round(widget.x * cellW) + gap;
            int top = Math.round(widget.y * cellH) + gap;
            int right = Math.round((widget.x + widget.w) * cellW) - gap;
            int bottom = Math.round((widget.y + widget.h) * cellH) - gap;
            view.measure(MeasureSpec.makeMeasureSpec(
                            Math.max(1, right - left), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(
                            Math.max(1, bottom - top), MeasureSpec.EXACTLY));
            view.layout(left, top, right, bottom);
            layoutBadges(view, right - left, bottom - top);
        }
    }

    /** Keep the edit badges from overlapping on a small widget:
     *  delete pinned top-right, resize bottom-right (same corners
     *  as the 48dp hot zones in MiStepTopBar), each capped at half
     *  the widget height so they can never meet vertically. */
    private void layoutBadges(FrameLayout container, int width, int height) {
        if (!editing) return;
        int full = MiStepBarCustom.dp(getContext(), 18);
        int size = Math.max(1,
                Math.min(full, Math.max(1, height / 2)));
        for (int i = 0; i < container.getChildCount(); i++) {
            View child = container.getChildAt(i);
            Object tag = child.getTag();
            boolean close = "edit-close".equals(tag);
            if (!close && !"edit-resize".equals(tag)) continue;
            if (child instanceof TextView) {
                float wantText = size * 0.5f;
                TextView badge = (TextView) child;
                if (Math.abs(badge.getTextSize() - wantText) > 0.5f)
                    badge.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                            wantText);
            }
            child.measure(MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY));
            // Badges sit fully inside their corner (v1.0.53): the
            // half-outside straddle made stacked widgets' badges
            // overlap into big black discs and read as blocking the
            // edge. Inside, they occupy no cells and never meet a
            // neighbour; the 48dp hot zones in MiStepTopBar still
            // reach outside for grabbing.
            int inset = Math.max(1, MiStepBarCustom.dp(getContext(), 2));
            if (close)
                child.layout(width - inset - size, inset,
                        width - inset, inset + size);
            else
                child.layout(width - inset - size, height - inset - size,
                        width - inset, height - inset);
        }
    }

    private void rebuild() {
        // Detach the embedded control center before clearing children.
        if (controlCenter.getParent() instanceof android.view.ViewGroup)
            ((android.view.ViewGroup) controlCenter.getParent())
                    .removeView(controlCenter);
        removeAllViews();
        views.clear();
        secondsClockShown = false;
        controlCenterClaimed = false;
        for (BarCustomPolicy.Widget widget : widgets) {
            FrameLayout container = buildWidget(widget);
            views.put(widget, container);
            addView(container, new FrameLayout.LayoutParams(1, 1));
        }
        requestLayout();
        refreshDynamic();
    }

    private FrameLayout buildWidget(BarCustomPolicy.Widget widget) {
        Context context = getContext();
        FrameLayout container = new FrameLayout(context);
        // Frameless styles draw the subject only: no glass panel, no
        // border. The three code tiles carry their own glass circle
        // in the framed style, so their container stays transparent
        // either way; the bare style swaps in a circle-free glyph.
        String base = BarCustomPolicy.topBaseType(widget.type);
        boolean codeTile = "payment".equals(base) || "scanner".equals(base)
                || "transit".equals(base);
        boolean bare = BarCustomPolicy.topIsBare(widget.type);
        if (!bare && !codeTile)
            container.setBackground(HyperOsStyle.glassPanel(context, 18f));
        else if (editing && bare)
            // Nothing to aim a drag at on a transparent widget: show
            // its bounds while editing, gone again afterwards.
            container.setBackground(editOutline(context));
        container.setClipChildren(!editing);
        container.setContentDescription(BarCustomPolicy.topLabel(widget.type));
        View content = buildContent(widget);
        if (content != null)
            container.addView(content, new FrameLayout.LayoutParams(-1, -1));
        if (editing) {
            // Split corners, never stacked: delete top-right, resize
            // bottom-right (matches the hot zones in MiStepTopBar,
            // which split the right edge at the widget midline).
            TextView close = badge("✕");
            close.setTag("edit-close");
            close.setContentDescription("删除" + BarCustomPolicy.topLabel(widget.type));
            FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                    MiStepBarCustom.dp(context, 18), MiStepBarCustom.dp(context, 18),
                    Gravity.TOP | Gravity.RIGHT);
            container.addView(close, cp);
            TextView handle = badge("⤡");
            handle.setTag("edit-resize");
            handle.setContentDescription("拖动缩放");
            FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(
                    MiStepBarCustom.dp(context, 18), MiStepBarCustom.dp(context, 18),
                    Gravity.BOTTOM | Gravity.RIGHT);
            container.addView(handle, hp);
            // Jiggle like the bottom editor; centre/top badges stay put
            // in spirit: only widgets move.
            jiggle(container);
        } else {
            container.setClickable(true);
            container.setLongClickable(true);
            container.setOnClickListener(v -> callbacks.onWidgetTap(widget, v));
            container.setOnLongClickListener(v -> {
                callbacks.onEnterEdit();
                return true;
            });
        }
        return container;
    }

    private void jiggle(View view) {
        if (!editing) return;
        view.animate().rotation(-1.2f).setDuration(110)
                .withEndAction(() -> {
                    if (editing) view.animate().rotation(1.2f)
                            .setDuration(220)
                            .withEndAction(() -> jiggle(view)).start();
                }).start();
    }

    private TextView badge(String glyph) {
        TextView view = new TextView(getContext());
        view.setText(glyph);
        view.setTextSize(10);
        view.setTextColor(0xffffffff);
        view.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        bg.setColor(0x661e1e22);
        view.setBackground(bg);
        return view;
    }

    /** Stroke-only rounded outline for frameless widgets in edit mode. */
    private android.graphics.drawable.Drawable editOutline(Context context) {
        android.graphics.drawable.GradientDrawable outline =
                new android.graphics.drawable.GradientDrawable();
        outline.setCornerRadius(MiStepBarCustom.dp(context, 18));
        outline.setColor(0x14ffffff);
        outline.setStroke(Math.max(1, MiStepBarCustom.dp(context, 1)),
                0x66ffffff);
        return outline;
    }

    private View buildContent(BarCustomPolicy.Widget widget) {
        Context context = getContext();
        boolean bare = BarCustomPolicy.topIsBare(widget.type);
        buildScale = BarCustomPolicy.topFontScale(widget.type,
                widget.w, widget.h);
        // Both styles render the same subject; only the frame differs.
        switch (BarCustomPolicy.topBaseType(widget.type)) {
            case "control_center":
                // Shared singleton: a second copy must not steal it
                // and blank the first (parse/library already refuse
                // duplicates; this is the in-memory backstop).
                if (controlCenterClaimed)
                    return titledView("原控制中心", "这一页已有一个");
                controlCenterClaimed = true;
                return controlCenter;
            case "connectivity_group":
                return new MiStepControlGroup(context,
                        MiStepControlGroup.CONNECTIVITY, bare, !editing, buildScale);
            case "codes_group":
                return new MiStepControlGroup(context,
                        MiStepControlGroup.CODES, bare, !editing, buildScale);
            case "sliders_group":
                return new MiStepControlGroup(context,
                        MiStepControlGroup.SLIDERS, bare, !editing, buildScale);
            case "payment":
                return codeTile(widget, bare, MiStepGlassTile.PAY, "付款码");
            case "scanner":
                return codeTile(widget, bare, MiStepGlassTile.SCAN, "扫一扫");
            case "transit":
                return codeTile(widget, bare, MiStepGlassTile.TRANSIT, "乘车码");
            case "clock":
                return clockView(widget);
            case "calendar": return new CalendarView(context);
            case "custom_image": return imageView(widget);
            case "custom_text": return customTextView(widget);
            case "countdown": return countdownView(widget);
            case "news":
                return newsView(widget);
            default:
                return titledView(BarCustomPolicy.topLabel(widget.type), "");
        }
    }

    private View codeTile(BarCustomPolicy.Widget widget, boolean bare,
            int kind, String label) {
        if (bare) return new BareCodeView(getContext(), kind, label,
                    buildScale);
        MiStepGlassTile tile = new MiStepGlassTile(getContext(), kind,
                label, false, () -> callbacks.onWidgetTap(widget, this));
        tile.setMaxCircleDp(52f);
        tile.setFontScale(buildScale);
        return tile;
    }

    /** Text that really fits its measured box: Android autosize can
     *  keep a stale size when text arrives after layout (countdown
     *  days, weather line), truncating instead of shrinking. */
    private static final class FitTextView extends TextView {
        private float maxPx;
        FitTextView(Context context, float maxSp) {
            super(context);
            maxPx = maxSp * context.getResources()
                    .getDisplayMetrics().scaledDensity;
            setSingleLine(true);
            setEllipsize(null);
        }
        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            fit();
        }
        @Override protected void onTextChanged(CharSequence text, int start,
                int before, int after) {
            super.onTextChanged(text, start, before, after);
            fit();
        }
        private void fit() {
            int width = getWidth() - getPaddingLeft() - getPaddingRight();
            int height = getHeight() - getPaddingTop() - getPaddingBottom();
            CharSequence value = getText();
            if (width <= 0 || value == null || value.length() == 0) return;
            Paint paint = new Paint(getPaint());
            paint.setTextSize(maxPx);
            float measured = paint.measureText(value.toString());
            float size = measured > width
                    ? maxPx * (width * 0.98f) / measured
                    : maxPx;
            // Height too: a short widget shrinks its font instead of
            // cropping the line top/bottom (countdown days).
            if (height > 0) size = Math.min(size, height * 0.92f);
            size = Math.max(5f * getResources().getDisplayMetrics().density,
                    size);
            if (Math.abs(getTextSize() - size) > 0.5f)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size);
        }
    }

    private TextView fitText(String value, float sp, boolean medium, int color) {
        TextView view = new FitTextView(getContext(), sp * buildScale);
        view.setText(value);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER);
        view.setIncludeFontPadding(false);
        if (medium) view.setTypeface(Typeface.create("sans-serif-medium", 0));
        return view;
    }

    private TextView text(String value, float sp, boolean medium, int color) {
        TextView view = new TextView(getContext());
        view.setText(value);
        view.setTextSize(sp * buildScale);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER);
        view.setIncludeFontPadding(false);
        if (medium) view.setTypeface(Typeface.create("sans-serif-medium", 0));
        return view;
    }

    private View titledView(String title, String body) {
        LinearLayout layout = new LinearLayout(getContext());
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        layout.setPadding(MiStepBarCustom.dp(getContext(), 8),
                MiStepBarCustom.dp(getContext(), 6),
                MiStepBarCustom.dp(getContext(), 8),
                MiStepBarCustom.dp(getContext(), 6));
        layout.addView(text(title, 15, true, HyperOsStyle.textPrimary(getContext())));
        if (body != null && !body.isEmpty())
            layout.addView(text(body, 11, false,
                    HyperOsStyle.textSecondary(getContext())));
        return layout;
    }

    /** Clock with user-chosen lines (v1.0.59): date / weekday /
     *  lunar / weather / seconds toggles in widget.extra. Every
     *  line autosizes to the widget box, so a small clock shrinks
     *  its fonts instead of clipping (font follows widget size). */
    private View clockView(BarCustomPolicy.Widget widget) {
        boolean minimal = "clock_minimal".equals(widget.type);
        boolean[] flags = BarCustomPolicy.clockFlags(widget.extra, minimal);
        if (flags[4]) secondsClockShown = true;
        LinearLayout layout = new LinearLayout(getContext());
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        // FitTextView, not autosize: with seconds on, HH:mm:ss is
        // a third wider and autosize kept the stale size, cropping
        // the seconds (2026-12-17). FitText measures the real text
        // against the real box and shrinks the whole time to fit.
        TextView time = fitText("", minimal ? 44 : 34, true,
                HyperOsStyle.textPrimary(getContext()));
        layout.addView(time, new LinearLayout.LayoutParams(-1, 0, 2f));
        TextView date = null;
        if (flags[0] || flags[1]) {
            date = text("", 12, false,
                    HyperOsStyle.textSecondary(getContext()));
            date.setSingleLine(true);
            date.setAutoSizeTextTypeUniformWithConfiguration(
                    Math.max(6, Math.round(8 * buildScale)),
                    Math.round(12 * buildScale), 1,
                    android.util.TypedValue.COMPLEX_UNIT_SP);
            layout.addView(date, new LinearLayout.LayoutParams(-1, 0, 1f));
        }
        TextView weather = null;
        if (flags[2] || flags[3]) {
            weather = fitText("", 12, false,
                    HyperOsStyle.textSecondary(getContext()));
            weather.setMinHeight(MiStepBarCustom.dp(getContext(),
                    Math.round(15 * buildScale)));
            layout.addView(weather, new LinearLayout.LayoutParams(-1, 0, 1f));
        }
        final TextView dateLine = date;
        final TextView weatherLine = weather;
        layout.setTag((Runnable) () -> {
            Calendar now = Calendar.getInstance();
            String timeText = new SimpleDateFormat(
                    flags[4] ? "HH:mm:ss" : "HH:mm", Locale.CHINA)
                    .format(now.getTime());
            if (!timeText.equals(time.getText().toString()))
                time.setText(timeText);
            if (dateLine != null) {
                String pattern = flags[0] && flags[1] ? "M月d日 EEEE"
                        : flags[0] ? "M月d日" : "EEEE";
                String dateText = new SimpleDateFormat(pattern,
                        Locale.CHINA).format(now.getTime());
                if (!dateText.equals(dateLine.getText().toString()))
                    dateLine.setText(dateText);
            }
            if (weatherLine != null)
                refreshWeatherLine(weatherLine, flags[2], flags[3]);
        });
        return layout;
    }

    private void refreshWeatherLine(TextView weather,
            boolean showLunar, boolean showWeather) {
        // Lunar date first, then weather icon + temp only (user
        // call 2026-12-17: no condition word);
        // either half can be switched off in the clock settings.
        String lunar = showLunar ? lunarToday() : "";
        String wx = showWeather && weatherCache != null ? weatherCache : "";
        String line = lunar.isEmpty() ? wx
                : wx.isEmpty() ? lunar : lunar + " " + wx;
        if (!line.equals(weather.getText().toString()))
            weather.setText(line);
        if (showWeather) ensureWeather(this::refreshDynamic);
    }

    private static String lunarToday() {
        try {
            android.icu.util.ChineseCalendar lunar =
                    new android.icu.util.ChineseCalendar();
            lunar.setTimeInMillis(System.currentTimeMillis());
            return BarCustomPolicy.lunarName(
                    lunar.get(android.icu.util.Calendar.MONTH),
                    lunar.get(android.icu.util.Calendar.DAY_OF_MONTH),
                    lunar.get(android.icu.util.ChineseCalendar
                            .IS_LEAP_MONTH) == 1);
        } catch (Throwable unavailable) {
            return "";
        }
    }

    private View countdownView(BarCustomPolicy.Widget widget) {
        LinearLayout layout = new LinearLayout(getContext());
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        TextView title = fitText(BarCustomPolicy.countdownTitle(widget.extra), 12,
                false, HyperOsStyle.textSecondary(getContext()));
        TextView days = fitText("", 26, true,
                HyperOsStyle.textPrimary(getContext()));
        int padV = MiStepBarCustom.dp(getContext(), 2);
        layout.setPadding(MiStepBarCustom.dp(getContext(), 6), padV,
                MiStepBarCustom.dp(getContext(), 6), padV);
        // Weighted rows: title/days split the widget height, so
        // FitTextView can shrink each font to its real budget
        // instead of the pair overflowing a short widget.
        layout.addView(title, new LinearLayout.LayoutParams(-1, 0, 1f));
        layout.addView(days, new LinearLayout.LayoutParams(-1, 0, 2f));
        layout.setTag((Runnable) () -> {
            Calendar now = Calendar.getInstance();
            long today = BarCustomPolicy.epochDay(now.get(Calendar.YEAR),
                    now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH));
            long left = BarCustomPolicy.countdownDays(widget.extra, today);
            days.setText(left == Long.MIN_VALUE ? "点按设置日期"
                    : left > 0 ? "还有 " + left + " 天"
                    : left == 0 ? "就是今天" : "已过 " + (-left) + " 天");
        });
        return layout;
    }



    /** News widget: headlines in small type from a user-chosen
     *  source (v1.0.59: 中新时事/百度热搜/微博热搜/B站热门) with a
     *  fixed count or auto. Auto count and font both follow the
     *  widget footprint: taller/wider shows more, every headline
     *  wraps and autosizes instead of clipping. Tap opens the
     *  settings (source/count) with a jump to the source page. */
    private View newsView(BarCustomPolicy.Widget widget) {
        String source = BarCustomPolicy.newsSource(widget.extra);
        LinearLayout layout = new LinearLayout(getContext());
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = MiStepBarCustom.dp(getContext(), 8);
        layout.setPadding(pad, pad / 2, pad, pad / 2);
        TextView head = text(BarCustomPolicy.newsSourceLabel(source),
                12, true, HyperOsStyle.textPrimary(getContext()));
        head.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        head.setSingleLine(true);
        head.setAutoSizeTextTypeUniformWithConfiguration(8,
                Math.max(9, Math.round(12 * buildScale)), 1,
                android.util.TypedValue.COMPLEX_UNIT_SP);
        layout.addView(head, new LinearLayout.LayoutParams(-1, -2));
        int lines = BarCustomPolicy.newsRowCount(
                widget.extra, widget.w, widget.h);
        // More headlines in the same box = smaller font ceiling;
        // autosize then fits each wrapped headline to its row.
        int maxSp = Math.max(9, Math.round(
                (lines >= 4 ? 11 : lines == 3 ? 12 : 13) * buildScale));
        TextView[] rows = new TextView[lines];
        for (int i = 0; i < lines; i++) {
            TextView row = new TextView(getContext());
            row.setTextColor(HyperOsStyle.textSecondary(getContext()));
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            row.setIncludeFontPadding(false);
            row.setMaxLines(2);
            row.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.setAutoSizeTextTypeUniformWithConfiguration(8, maxSp, 1,
                    android.util.TypedValue.COMPLEX_UNIT_SP);
            rows[i] = row;
            layout.addView(row, new LinearLayout.LayoutParams(-1, 0, 1f));
        }
        layout.setTag((Runnable) () -> {
            java.util.List<String> titles = newsCache.get(source);
            for (int i = 0; i < rows.length; i++) {
                String value = titles != null && i < titles.size()
                        ? (i + 1) + ". " + titles.get(i)
                        : i == 0 ? "加载中…" : "";
                if (!value.equals(rows[i].getText().toString()))
                    rows[i].setText(value);
            }
            ensureNews(source, this::refreshDynamic);
        });
        return layout;
    }

    private static final java.util.Map<String, java.util.List<String>>
            newsCache = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, Long> newsAt =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static String newsUrl(String source) {
        switch (source) {
            case "baidu":
                return "https://top.baidu.com/api/board?platform=wise&tab=realtime";
            case "weibo":
                return "https://weibo.com/ajax/side/hotSearch";
            case "bilibili":
                return "https://api.bilibili.com/x/web-interface/popular?ps=10&pn=1";
            default:
                return "https://www.chinanews.com.cn/rss/scroll-news.xml";
        }
    }

    /** Headlines per source, cached 30min and shared by widgets
     *  using that source. All endpoints are keyless domestic hosts
     *  (verified 2026-12-17). Failure keeps the last titles and
     *  the next ticker retries. */
    private void ensureNews(String source, Runnable onLoaded) {
        long at = newsAt.getOrDefault(source, 0L);
        if (System.currentTimeMillis() - at < 30 * 60_000L) return;
        newsAt.put(source, System.currentTimeMillis());
        new Thread(() -> {
            try {
                java.net.HttpURLConnection conn =
                        (java.net.HttpURLConnection) new java.net.URL(
                                newsUrl(source)).openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                conn.setRequestProperty("User-Agent",
                        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36"
                                + " Chrome/120 Mobile Safari/537.36");
                if ("weibo".equals(source))
                    conn.setRequestProperty("Referer", "https://weibo.com/");
                StringBuilder sb = new StringBuilder();
                try (java.io.BufferedReader reader =
                        new java.io.BufferedReader(
                                new java.io.InputStreamReader(
                                        conn.getInputStream(),
                                        java.nio.charset.StandardCharsets.UTF_8))) {
                    char[] buf = new char[4096];
                    int n;
                    while ((n = reader.read(buf)) > 0 && sb.length() < 400_000)
                        sb.append(buf, 0, n);
                }
                java.util.List<String> titles =
                        parseNewsTitles(source, sb.toString());
                if (!titles.isEmpty()) {
                    newsCache.put(source, titles);
                    main.post(onLoaded);
                } else {
                    newsAt.put(source, 0L);
                }
            } catch (Throwable error) {
                newsAt.put(source, 0L);
            }
        }, "mistep-news").start();
    }

    static java.util.List<String> parseNewsTitles(String source, String body) {
        if ("baidu".equals(source)) return parseBaiduTitles(body);
        if ("weibo".equals(source)) return parseWeiboTitles(body);
        if ("bilibili".equals(source)) return parseBilibiliTitles(body);
        return parseNewsTitles(body);
    }

    /** Baidu board: data.cards[].content[].content[].word. */
    static java.util.List<String> parseBaiduTitles(String json) {
        java.util.List<String> out = new ArrayList<>();
        try {
            org.json.JSONArray cards = new org.json.JSONObject(json)
                    .getJSONObject("data").getJSONArray("cards");
            for (int i = 0; i < cards.length() && out.size() < 10; i++) {
                org.json.JSONArray content = cards.getJSONObject(i)
                        .optJSONArray("content");
                if (content == null) continue;
                for (int j = 0; j < content.length() && out.size() < 10; j++) {
                    org.json.JSONObject item = content.getJSONObject(j);
                    org.json.JSONArray inner = item.optJSONArray("content");
                    if (inner != null) {
                        for (int k = 0; k < inner.length() && out.size() < 10; k++) {
                            String word = inner.getJSONObject(k)
                                    .optString("word", "").trim();
                            if (!word.isEmpty()) out.add(word);
                        }
                    } else {
                        String word = item.optString("word", "").trim();
                        if (!word.isEmpty()) out.add(word);
                    }
                }
            }
        } catch (Throwable bad) { }
        return out;
    }

    /** Weibo hot search: data.realtime[].word (hotgov pinned first
     *  entry skipped, it is not part of the ranked list). */
    static java.util.List<String> parseWeiboTitles(String json) {
        java.util.List<String> out = new ArrayList<>();
        try {
            org.json.JSONArray realtime = new org.json.JSONObject(json)
                    .getJSONObject("data").getJSONArray("realtime");
            for (int i = 0; i < realtime.length() && out.size() < 10; i++) {
                String word = realtime.getJSONObject(i)
                        .optString("word", "").trim();
                if (!word.isEmpty()) out.add(word);
            }
        } catch (Throwable bad) { }
        return out;
    }

    /** Bilibili popular: data.list[].title. */
    static java.util.List<String> parseBilibiliTitles(String json) {
        java.util.List<String> out = new ArrayList<>();
        try {
            org.json.JSONArray list = new org.json.JSONObject(json)
                    .getJSONObject("data").getJSONArray("list");
            for (int i = 0; i < list.length() && out.size() < 10; i++) {
                String title = list.getJSONObject(i)
                        .optString("title", "").trim();
                if (!title.isEmpty()) out.add(title);
            }
        } catch (Throwable bad) { }
        return out;
    }

    /** First few <item><title> values, CDATA and entities unwrapped. */
    static java.util.List<String> parseNewsTitles(String rss) {
        java.util.List<String> out = new ArrayList<>();
        if (rss == null) return out;
        int at = 0;
        while (out.size() < 10) {
            int item = rss.indexOf("<item>", at);
            if (item < 0) break;
            int open = rss.indexOf("<title>", item);
            int close = open < 0 ? -1 : rss.indexOf("</title>", open);
            if (close < 0) break;
            String title = rss.substring(open + 7, close).trim();
            if (title.startsWith("<![CDATA[") && title.endsWith("]]>"))
                title = title.substring(9, title.length() - 3).trim();
            title = title.replace("&amp;", "&").replace("&lt;", "<")
                    .replace("&gt;", ">").replace("&quot;", "\"")
                    .replace("&#39;", "'");
            if (!title.isEmpty()) out.add(title);
            at = close + 8;
        }
        return out;
    }

    private static volatile String weatherCache;
    private static volatile long weatherAt;

    /** Direct weather via wttr.in (IP location, no key), cached
     *  30min, shared by every clock widget. Failure leaves the
     *  weather line blank; the next ticker retries. */
    private void ensureWeather(Runnable onLoaded) {
        if (System.currentTimeMillis() - weatherAt < 30 * 60_000L) return;
        weatherAt = System.currentTimeMillis();
        new Thread(() -> {
            try {
                java.net.HttpURLConnection conn =
                        (java.net.HttpURLConnection) new java.net.URL(
                                "https://wttr.in/?format=j1&lang=zh")
                                .openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                conn.setRequestProperty("User-Agent", "curl/8");
                StringBuilder sb = new StringBuilder();
                try (java.io.BufferedReader reader =
                        new java.io.BufferedReader(
                                new java.io.InputStreamReader(
                                        conn.getInputStream(),
                                        java.nio.charset.StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null)
                        sb.append(line);
                }
                org.json.JSONObject root =
                        new org.json.JSONObject(sb.toString());
                org.json.JSONObject current = root
                        .getJSONArray("current_condition").getJSONObject(0);
                String temp = current.optString("temp_C", "--");
                int code = current.optInt("weatherCode", 0);
                weatherCache = weatherLabel(code) + " " + temp + "℃";
                main.post(onLoaded);
            } catch (Throwable error) {
                weatherAt = 0;
            }
        }, "mistep-weather").start();
    }

    /** wttr.in weatherCode -> icon only. The condition word is
     *  deliberately not shown (user call 2026-12-17); the line is
     *  icon + temperature. */
    static String weatherLabel(int code) {
        switch (code) {
            case 113: return "☀";
            case 116: return "⛅";
            case 119: return "☁";
            case 122: return "☁";
            case 143: case 248: return "🌫";
            case 260: return "🌫";
            case 176: case 263: case 266: case 293: case 296:
            case 353: return "🌦";
            case 299: case 302: case 356: return "🌧";
            case 305: case 308: case 359: return "🌧";
            case 182: case 185: case 281: case 284: case 311:
            case 314: case 317: case 320: case 362: case 365:
                return "🌨";
            case 179: case 323: case 326: case 368:
                return "❄";
            case 227: case 329: case 332: case 371:
                return "❄";
            case 230: case 335: case 338: return "❄";
            case 350: case 374: case 377: return "❄";
            case 200: case 386: case 389: case 392: case 395:
                return "⛈";
            default: return "☁";
        }
    }

    /** Extra form: text|style where style = bold,colorIndex,align,sizeIndex. */
    private View customTextView(BarCustomPolicy.Widget widget) {
        String extra = widget.extra == null ? "" : widget.extra;
        int bar = extra.lastIndexOf('|');
        String value = bar >= 0 ? extra.substring(0, bar) : extra;
        String style = bar >= 0 ? extra.substring(bar + 1) : "";
        String[] parts = style.split(",");
        boolean bold = parts.length > 0 && "1".equals(parts[0]);
        int colorIndex = parts.length > 1 ? parseInt(parts[1], 0) : 0;
        int align = parts.length > 2 ? parseInt(parts[2], 1) : 1;
        int sizeIndex = parts.length > 3 ? parseInt(parts[3], 1) : 1;
        // v1.0.58 sliders append hue (0-360, -1 = preset colour) and
        // sizeSp (10-40, 0 = preset size); old 4-field extras keep
        // rendering exactly as before.
        int hue = parts.length > 4 ? parseInt(parts[4], -1) : -1;
        int sizeSp = parts.length > 5 ? parseInt(parts[5], 0) : 0;
        int[] colors = {HyperOsStyle.textPrimary(getContext()),
                0xff347ff4, 0xffff9500, 0xff34c759, 0xffff3b30};
        float[] sizes = {13f, 17f, 22f, 28f};
        float size = sizeSp >= 10 && sizeSp <= 40 ? sizeSp
                : sizes[Math.max(0, Math.min(sizes.length - 1, sizeIndex))];
        int color = hue >= 0 && hue <= 360
                ? android.graphics.Color.HSVToColor(
                        new float[]{hue, 0.75f, 0.92f})
                : colors[Math.max(0, Math.min(colors.length - 1, colorIndex))];
        if ("__MODEL__".equals(value)) value = android.os.Build.MODEL;
        TextView view = text(value.isEmpty() ? "自定义文字" : value,
                size, bold, color);
        view.setGravity(align == 0 ? Gravity.CENTER_VERTICAL | Gravity.START
                : align == 2 ? Gravity.CENTER_VERTICAL | Gravity.END
                : Gravity.CENTER);
        int pad = MiStepBarCustom.dp(getContext(), 10);
        view.setPadding(pad, pad / 2, pad, pad / 2);
        // Shrink to fit the widget instead of clipping.
        view.setAutoSizeTextTypeUniformWithConfiguration(8,
                Math.round(size * buildScale), 1,
                android.util.TypedValue.COMPLEX_UNIT_SP);
        return view;
    }

    private View imageView(BarCustomPolicy.Widget widget) {
        boolean bare = BarCustomPolicy.topIsBare(widget.type);
        String uri = BarCustomPolicy.imageData(widget.extra);
        if (uri.isEmpty()) {
            return titledView("自定义图片", "点按选择图片");
        }
        CropImageView view = new CropImageView(getContext());
        view.setBackgroundColor(0x00000000);
        if (bare) {
            // Frameless: whole picture, aspect-preserved, never
            // cropped, truly transparent around a cut-out.
            view.setScaleType(ImageView.ScaleType.FIT_CENTER);
            view.setClipToOutline(false);
        } else {
            // Framed: cover the frame showing the user-chosen
            // region (drag/pinch in the crop dialog, v1.0.60);
            // corners clipped to the glass.
            float[] crop = BarCustomPolicy.imageCrop(widget.extra);
            view.setCrop(crop[0], crop[1], crop[2]);
            final float radius = MiStepBarCustom.dp(getContext(), 18);
            view.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v,
                        android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(),
                            radius);
                }
            });
            view.setClipToOutline(true);
        }
        loadWidgetBitmap(getContext(), uri, view::setImageBitmap);
        return view;
    }

    /** Decode a widget image extra (b64 / bundled asset / file /
     *  content uri) off the main thread; callback on main. */
    static void loadWidgetBitmap(Context context, String uri,
            java.util.function.Consumer<Bitmap> done) {
        String data = BarCustomPolicy.imageData(uri);
        if (data.isEmpty()) return;
        android.os.Handler main = new android.os.Handler(
                android.os.Looper.getMainLooper());
        new Thread(() -> {
            Bitmap bitmap = null;
            try {
                if (data.startsWith("b64:")) {
                    byte[] bytes = android.util.Base64.decode(
                            data.substring(4), android.util.Base64.NO_WRAP);
                    bitmap = BitmapFactory.decodeByteArray(
                            bytes, 0, bytes.length);
                } else if (data.startsWith("asset:")) {
                    Context module = context.createPackageContext(
                            "com.jiusis.mistep", 0);
                    try (java.io.InputStream in = module.getAssets()
                            .open(data.substring(6))) {
                        bitmap = BitmapFactory.decodeStream(in);
                    }
                } else if (data.startsWith("/")) {
                    bitmap = BitmapFactory.decodeFile(data);
                } else {
                    bitmap = BitmapFactory.decodeStream(context
                            .getContentResolver()
                            .openInputStream(Uri.parse(data)));
                }
            } catch (Throwable ignored) { }
            if (bitmap != null) {
                Bitmap ready = bitmap;
                main.post(() -> done.accept(ready));
            }
        }, "mistep-widget-image").start();
    }

    /** ImageView that covers its frame around a chosen centre at
     *  a chosen zoom, and (in the crop dialog) lets the user drag
     *  the picture and pinch to pick the region shown. Matrix
     *  scale type; translation clamped so no edge gap appears. */
    static final class CropImageView extends ImageView {
        private float cx = 0.5f, cy = 0.5f, zoom = 1f;
        private float aspect = 0f; // w/h when >0 (dialog preview)
        private boolean editable;
        private float lastX, lastY;
        private final android.view.ScaleGestureDetector pinch;

        CropImageView(Context context) {
            super(context);
            setScaleType(ScaleType.MATRIX);
            pinch = new android.view.ScaleGestureDetector(context,
                    new android.view.ScaleGestureDetector
                            .SimpleOnScaleGestureListener() {
                        @Override public boolean onScale(
                                android.view.ScaleGestureDetector d) {
                            zoom = Math.max(1f, Math.min(4f,
                                    zoom * d.getScaleFactor()));
                            applyMatrix();
                            return true;
                        }
                    });
        }

        void setCrop(float cx, float cy, float zoom) {
            this.cx = cx; this.cy = cy; this.zoom = zoom;
            applyMatrix();
        }

        void setEditable(float aspect) {
            this.editable = true;
            this.aspect = aspect;
        }

        float[] crop() {
            // Report the effective centre after edge clamping, so
            // what was previewed is exactly what gets stored.
            float[] m = matrixValues();
            if (m == null) return new float[]{cx, cy, zoom};
            float bw = getDrawable().getIntrinsicWidth();
            float bh = getDrawable().getIntrinsicHeight();
            float ecx = (getWidth() / 2f - m[2]) / (bw * m[0]);
            float ecy = (getHeight() / 2f - m[5]) / (bh * m[0]);
            return new float[]{ecx, ecy, zoom};
        }

        private float[] matrixValues() {
            if (getDrawable() == null || getWidth() <= 0
                    || getHeight() <= 0) return null;
            float[] values = new float[9];
            getImageMatrix().getValues(values);
            return values[0] > 0 ? values : null;
        }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            super.onMeasure(wSpec, hSpec);
            if (aspect > 0 && getMeasuredWidth() > 0)
                setMeasuredDimension(getMeasuredWidth(),
                        Math.round(getMeasuredWidth() / aspect));
        }

        @Override protected void onSizeChanged(int w, int h,
                int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            applyMatrix();
        }

        @Override public void setImageBitmap(Bitmap bitmap) {
            super.setImageBitmap(bitmap);
            applyMatrix();
        }

        private void applyMatrix() {
            if (getDrawable() == null || getWidth() <= 0
                    || getHeight() <= 0) return;
            float bw = getDrawable().getIntrinsicWidth();
            float bh = getDrawable().getIntrinsicHeight();
            if (bw <= 0 || bh <= 0) return;
            float scale = Math.max(getWidth() / bw, getHeight() / bh)
                    * zoom;
            float dx = getWidth() / 2f - cx * bw * scale;
            float dy = getHeight() / 2f - cy * bh * scale;
            dx = Math.max(getWidth() - bw * scale, Math.min(0f, dx));
            dy = Math.max(getHeight() - bh * scale, Math.min(0f, dy));
            android.graphics.Matrix matrix = new android.graphics.Matrix();
            matrix.setScale(scale, scale);
            matrix.postTranslate(dx, dy);
            setImageMatrix(matrix);
        }

        @Override public boolean onTouchEvent(
                android.view.MotionEvent event) {
            if (!editable) return super.onTouchEvent(event);
            pinch.onTouchEvent(event);
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    lastX = event.getX();
                    lastY = event.getY();
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (event.getPointerCount() == 1
                            && getDrawable() != null) {
                        float[] m = matrixValues();
                        if (m != null) {
                            float bw = getDrawable().getIntrinsicWidth();
                            float bh = getDrawable().getIntrinsicHeight();
                            cx -= (event.getX() - lastX) / (bw * m[0]);
                            cy -= (event.getY() - lastY) / (bh * m[0]);
                            cx = Math.max(0f, Math.min(1f, cx));
                            cy = Math.max(0f, Math.min(1f, cy));
                            applyMatrix();
                        }
                    }
                    lastX = event.getX();
                    lastY = event.getY();
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    getParent().requestDisallowInterceptTouchEvent(false);
                    return true;
                default:
                    return true;
            }
        }
    }

    private static int parseInt(String value, int fallback) {
        try { return Integer.parseInt(value.trim()); }
        catch (Exception bad) { return fallback; }
    }

    /** Frameless payment/scan/transit: the glyph and label only, no
     *  glass circle. Not clickable itself, so the container tap (and
     *  its long-press to edit) keeps working exactly like the framed
     *  tile. Icon ink follows the theme text colour, since there is
     *  no dark circle to carry a white glyph on a light wallpaper. */
    private final class BareCodeView extends View {
        private final int kind;
        private final String label;
        private final float fontScale;
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rect = new android.graphics.RectF();
        private final android.graphics.Path path = new android.graphics.Path();

        BareCodeView(Context context, int kind, String label,
                float fontScale) {
            super(context);
            this.kind = kind;
            this.label = label;
            this.fontScale = fontScale;
            setContentDescription(label);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeJoin(Paint.Join.ROUND);
            text.setTextAlign(Paint.Align.CENTER);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            int ink = HyperOsStyle.textPrimary(getContext());
            float labelH = Math.min(h * 0.30f,
                    MiStepBarCustom.dp(getContext(), 16) * fontScale);
            float box = Math.min(Math.min(w * 0.82f, (h - labelH) * 0.92f),
                    Math.min(MiStepBarCustom.dp(getContext(), 48),
                            Math.min(w, h) * 0.72f));
            float cx = w / 2f;
            float groupTop = Math.max(0f, (h - box - labelH) / 2f);
            float cy = groupTop + box / 2f;
            int save = canvas.save();
            canvas.translate(cx - box / 2f, cy - box / 2f);
            canvas.scale(box / 24f, box / 24f);
            line.setColor(ink);
            line.setStrokeWidth(1.6f);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(ink);
            if (kind == MiStepGlassTile.SCAN) {
                path.reset();
                path.moveTo(4, 8); path.lineTo(4, 5.5f);
                path.quadTo(4, 4, 5.5f, 4); path.lineTo(8, 4);
                path.moveTo(16, 4); path.lineTo(18.5f, 4);
                path.quadTo(20, 4, 20, 5.5f); path.lineTo(20, 8);
                path.moveTo(20, 16); path.lineTo(20, 18.5f);
                path.quadTo(20, 20, 18.5f, 20); path.lineTo(16, 20);
                path.moveTo(8, 20); path.lineTo(5.5f, 20);
                path.quadTo(4, 20, 4, 18.5f); path.lineTo(4, 16);
                canvas.drawPath(path, line);
                canvas.drawLine(7, 12, 17, 12, line);
            } else {
                // QR glyph: finder squares plus a module field, denser
                // for transit than payment, same language as the tile.
                float[][] finders = {{4f, 4f}, {14.5f, 4f}, {4f, 14.5f}};
                for (float[] f : finders) {
                    rect.set(f[0], f[1], f[0] + 5.5f, f[1] + 5.5f);
                    canvas.drawRoundRect(rect, 1.4f, 1.4f, line);
                    rect.set(f[0] + 1.9f, f[1] + 1.9f,
                            f[0] + 3.6f, f[1] + 3.6f);
                    canvas.drawRoundRect(rect, 0.5f, 0.5f, fill);
                }
                float[][] modules = kind == MiStepGlassTile.TRANSIT
                        ? new float[][]{{12, 12}, {15, 12}, {18, 12},
                                {12, 15}, {18, 15}, {15, 18}, {18, 18},
                                {12, 18}, {15, 15}}
                        : new float[][]{{12, 12}, {18, 12}, {15, 15},
                                {12, 18}, {18, 18}};
                for (float[] m : modules) {
                    rect.set(m[0], m[1], m[0] + 2f, m[1] + 2f);
                    canvas.drawRoundRect(rect, 0.4f, 0.4f, fill);
                }
                canvas.drawCircle(12, 6.75f, 0.8f, fill);
                canvas.drawCircle(6.75f, 12, 0.8f, fill);
            }
            canvas.restoreToCount(save);
            text.setColor(ink);
            text.setTextSize(Math.min(labelH * 0.82f,
                    MiStepBarCustom.dp(getContext(), 11) * fontScale));
            canvas.drawText(label, cx, groupTop + box + labelH * 0.82f,
                    text);
        }
    }

    /** Mini month calendar, today highlighted. */
    private final class CalendarView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        CalendarView(Context context) {
            super(context);
            setContentDescription("日历");
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            Calendar now = Calendar.getInstance();
            int year = now.get(Calendar.YEAR), month = now.get(Calendar.MONTH);
            int today = now.get(Calendar.DAY_OF_MONTH);
            Calendar first = Calendar.getInstance();
            first.set(year, month, 1);
            int lead = (first.get(Calendar.DAY_OF_WEEK) + 5) % 7; // Monday first
            int days = first.getActualMaximum(Calendar.DAY_OF_MONTH);
            float w = getWidth(), h = getHeight();
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(Typeface.create("sans-serif-medium", 0));
            paint.setColor(HyperOsStyle.textPrimary(getContext()));
            paint.setTextSize(Math.min(w, h) * 0.13f);
            canvas.drawText((month + 1) + "月", w / 2f, h * 0.16f, paint);
            float cellW = w / 7f, cellH = h * 0.80f / 6f;
            paint.setTextSize(Math.min(cellW, cellH) * 0.52f);
            for (int day = 1; day <= days; day++) {
                int index = lead + day - 1;
                float cx = (index % 7 + 0.5f) * cellW;
                float cy = h * 0.20f + (index / 7 + 0.68f) * cellH;
                if (day == today) {
                    paint.setColor(0xff347ff4);
                    canvas.drawCircle(cx, cy - cellH * 0.18f,
                            Math.min(cellW, cellH) * 0.42f, paint);
                    paint.setColor(0xffffffff);
                } else {
                    paint.setColor(HyperOsStyle.textPrimary(getContext()));
                }
                canvas.drawText(String.valueOf(day), cx, cy, paint);
            }
        }
    }

    /** Default tap actions that need no Host state. */
    static boolean openWidgetApp(Context context, String type) {
        Intent intent = null;
        // Both styles open the same app: switch on the base type.
        switch (BarCustomPolicy.topBaseType(type)) {
            case "clock":
                intent = new Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS);
                break;
            case "calendar":
                intent = new Intent(Intent.ACTION_VIEW,
                        CalendarContract.CONTENT_URI.buildUpon()
                                .appendPath("time").build());
                break;
            case "news":
                intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.baidu.com"));
                break;
            default:
                return false;
        }
        if (intent == null) return false;
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (intent.resolveActivity(context.getPackageManager()) == null)
            return false;
        context.startActivity(intent);
        return true;
    }
}
