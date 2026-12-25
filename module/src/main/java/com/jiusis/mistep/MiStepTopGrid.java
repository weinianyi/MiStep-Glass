package com.jiusis.mistep;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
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
        // 1000451 tool grid: a filled slot runs its tool, an empty
        // slot opens the picker for that slot index (0..count-1);
        // label/app-icon resolve custom app:/shortcut: tools.
        void onToolTap(String toolId, View anchor);
        void onToolSlotTap(BarCustomPolicy.Widget widget,
                int slotIndex, View anchor);
        String toolLabel(String toolId);
        android.graphics.drawable.Drawable toolAppIcon(String toolId);
    }

    private final Callbacks callbacks;
    private final View controlCenter;
    private boolean controlCenterClaimed;
    // 1000476: one native player per grid, shared like the
    // control center; framed/bare only changes the container.
    private final MiStepNativeMedia musicView;
    private boolean musicClaimed;
    private List<BarCustomPolicy.Widget> widgets = new ArrayList<>();
    private final java.util.Map<BarCustomPolicy.Widget, FrameLayout> views =
            new java.util.IdentityHashMap<>();
    /** Cell size each widget's content was built at (font scale). */
    private final java.util.Map<BarCustomPolicy.Widget, int[]> builtSize =
            new java.util.IdentityHashMap<>();
    private boolean fontRebuildScheduled;
    private boolean editing;
    private boolean secondsClockShown;
    private int columns = BarCustomPolicy.GRID_DESIGN_COLS;
    // 1000647: effective grid rows for the current notch
    // (16 base, scaled by panel height) + base panel height
    // for width-invariant columns. Stored widget y/h stay in
    // 16-row units; layout spans scale by rows/16.
    private int gridRows = BarCustomPolicy.GRID_ROWS;
    private int baseGridHeightPx;
    private final Runnable refitAll = () -> refitAllText();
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
        musicView = new MiStepNativeMedia(context);
        musicView.setOwnFrame(false);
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
        for (BarCustomPolicy.Widget widget : widgets) {
            if ("clock".equals(BarCustomPolicy.topBaseType(widget.type)))
                setSharedGray(BarCustomPolicy.clockGray(widget.extra));
        }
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
    /** Stored-cell height (16-row units) for editor drag math. */
    float cellHeightPx() {
        return getHeight() / (float) BarCustomPolicy.GRID_ROWS;
    }

    /** 1000647: host reports notch rows + base panel height.
     *  Width/columns stay at the base aspect; widget heights
     *  stretch by rows/16; fonts refit once after layout. */
    void setGridGeometry(int rows, int baseHeightPx) {
        int nextRows = Math.max(8, Math.min(40, rows));
        if (nextRows == gridRows && baseHeightPx == baseGridHeightPx)
            return;
        gridRows = nextRows;
        baseGridHeightPx = baseHeightPx;
        requestLayout();
        scheduleRefitAll();
    }

    int gridRows() { return gridRows; }

    private void scheduleRefitAll() {
        main.removeCallbacks(refitAll);
        main.post(refitAll);
    }

    /** Single settle path: every FitTextView refits against
     *  its real laid-out box, so no stale size survives a
     *  notch change, detach, or visibility flip. */
    private void refitAllText() {
        refitTree(this);
    }

    private void refitTree(View view) {
        if (view instanceof FitTextView)
            ((FitTextView) view).refit();
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group =
                    (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
                refitTree(group.getChildAt(i));
        }
    }

    /** Player binds only while its page is shown (power +
     *  lyric lookup); off-page grids stay unbound. */
    // 1000481 C6: last pager page-visibility; rebuild /
    // visibility callbacks must not resurrect an off-page
    // player (home grid stays VISIBLE while translated away).
    private boolean musicPageVisible;
    void syncMusicActive() {
        syncMusicActive(musicPageVisible);
    }

    void syncMusicActive(boolean pageVisible) {
        musicPageVisible = pageVisible;
        boolean has = BarCustomPolicy.hasMusic(widgets);
        musicView.setActive(has && pageVisible && isShown());
    }

    boolean hasMusicWidget() {
        return BarCustomPolicy.hasMusic(widgets);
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
        scheduleRefitAll();
    }

    @Override protected void onDetachedFromWindow() {
        main.removeCallbacks(ticker);
        super.onDetachedFromWindow();
    }

    @Override protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);
        syncMusicActive();
        if (isShown()) {
            main.removeCallbacks(ticker);
            main.post(ticker);
            scheduleRefitAll();
        } else {
            main.removeCallbacks(ticker);
        }
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (w != ow || h != oh) scheduleRefitAll();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int height = MeasureSpec.getSize(heightSpec);
        // 1000647: columns from the BASE panel aspect so widget
        // widths never change per notch; only rows/height do.
        int aspectH = baseGridHeightPx > 0 ? baseGridHeightPx : height;
        columns = BarCustomPolicy.effectiveGridColumns(
                BarCustomPolicy.gridColumns(width, aspectH), widgets);
        super.onMeasure(widthSpec, heightSpec);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        float cellW = cellWidthPx();
        // 1000647: row height from effective rows; stored spans
        // scale by rows/16 so widget height stretches with the
        // notch while width stays put. No transform stretch.
        float rowH = getHeight() / (float) Math.max(1, gridRows);
        float span = gridRows / (float) BarCustomPolicy.GRID_ROWS;
        int gap = Math.max(1, MiStepBarCustom.dp(getContext(), 1));
        for (BarCustomPolicy.Widget widget : widgets) {
            FrameLayout view = views.get(widget);
            if (view == null) continue;
            int left = Math.round(widget.x * cellW) + gap;
            int top = Math.round(widget.y * span * rowH) + gap;
            int right = Math.round((widget.x + widget.w) * cellW) - gap;
            int bottom = Math.round((widget.y + widget.h) * span * rowH) - gap;
            view.measure(MeasureSpec.makeMeasureSpec(
                            Math.max(1, right - left), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(
                            Math.max(1, bottom - top), MeasureSpec.EXACTLY));
            view.layout(left, top, right, bottom);
            capContentHeight(widget, view, bottom - top);
            layoutBadges(view, right - left, bottom - top);
            // 1000440: fonts follow widget size. Content is built
            // with a font scale from the cell size, but resize only
            // relayouts, so a shrunk habit/quote kept its old font
            // and clipped/overlapped until the editor closed.
            // Debounced rebuild after the size settles (drag end /
            // pause), never mid-frame.
            int[] built = builtSize.get(widget);
            if (built == null || built[0] != widget.w || built[1] != widget.h)
                scheduleFontRebuild();
        }
    }

    /** 1000648 user: still felt stretched at the two-large
     *  notch. The widget box grows with the rows, but its
     *  content must not be spread/stretched with it: habit /
     *  quote / image / tool-grid / custom-text / countdown
     *  content keeps its base-notch height (box * 16/rows),
     *  centred in the taller box -- extra height is empty
     *  glass, text/icons/image keep natural size and aspect.
     *  Shorter notches (rows<16) keep the full box so fonts
     *  shrink-fit as before. Clock/music/news/controls use
     *  the real area (adaptive fonts / more content). */
    private void capContentHeight(BarCustomPolicy.Widget widget,
            FrameLayout container, int boxHeight) {
        String base = BarCustomPolicy.topBaseType(widget.type);
        boolean cap = "habit".equals(base)
                || "daily_quote".equals(base)
                || "custom_image".equals(base)
                || "tool_grid".equals(base)
                || "custom_text".equals(base)
                || "countdown".equals(base);
        if (!cap) return;
        for (int i = 0; i < container.getChildCount(); i++) {
            View child = container.getChildAt(i);
            // 1000649: content is the only non-badge child.
            // Never tag it: dynamic widgets (clock/news/
            // countdown/habit/quote) keep their refresh
            // Runnable in the content root tag, and the
            // 1000648 "widget-content" tag overwrote it, so
            // refreshDynamic never ran and body text stayed
            // empty (titles built statically still showed).
            Object tag = child.getTag();
            if ("edit-close".equals(tag)
                    || "edit-resize".equals(tag)) continue;
            int want = gridRows > BarCustomPolicy.GRID_ROWS
                    ? Math.max(1, Math.round(boxHeight
                            * BarCustomPolicy.GRID_ROWS
                            / (float) gridRows))
                    : -1;
            FrameLayout.LayoutParams lp =
                    (FrameLayout.LayoutParams) child.getLayoutParams();
            int gravity = want > 0
                    ? Gravity.CENTER_VERTICAL : Gravity.NO_GRAVITY;
            if (lp.height != want || lp.gravity != gravity) {
                lp.height = want;
                lp.gravity = gravity;
                child.setLayoutParams(lp);
            }
        }
    }

    /** Keep the edit badges from overlapping on a small widget:
     *  delete pinned top-right, resize bottom-right (same corners
     *  as the 48dp hot zones in MiStepTopBar), each capped at half
     *  the widget height so they can never meet vertically. */
    private void layoutBadges(FrameLayout container, int width, int height) {
        if (!editing) return;
        int full = MiStepBarCustom.dp(getContext(), 24); // 1000431 bigger edit badge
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

    // 1000647 user correction: NOT transform stretch (fonts
    // deformed, ugly). Grid rows scale with notch height
    // (16 base -> more/fewer rows by real panel params),
    // widget height stretches, width invariant, fonts refit
    // adaptively to the real box via the single settle path
    // (scheduleRefitAll). Edit-time cell-count rebuild stays.

    private void scheduleFontRebuild() {
        if (fontRebuildScheduled) return;
        fontRebuildScheduled = true;
        main.postDelayed(() -> {
            fontRebuildScheduled = false;
            rebuild();
        }, 150L);
    }

    private void rebuild() {
        // Detach the embedded control center before clearing children.
        if (controlCenter.getParent() instanceof android.view.ViewGroup)
            ((android.view.ViewGroup) controlCenter.getParent())
                    .removeView(controlCenter);
        if (musicView.getParent() instanceof android.view.ViewGroup)
            ((android.view.ViewGroup) musicView.getParent())
                    .removeView(musicView);
        removeAllViews();
        views.clear();
        builtSize.clear();
        secondsClockShown = false;
        controlCenterClaimed = false;
        musicClaimed = false;
        if (widgets.isEmpty()) {
            // 1000476: an emptied page (e.g. music widget
            // deleted) must not read as dead blank; long-press
            // still enters the editor to re-add.
            buildScale = 1f;
            TextView hint = text("长按添加控件", 14, false, subColor());
            hint.setGravity(Gravity.CENTER);
            addView(hint, new FrameLayout.LayoutParams(-1, -1));
        }
        for (BarCustomPolicy.Widget widget : widgets) {
            FrameLayout container = buildWidget(widget);
            views.put(widget, container);
            builtSize.put(widget, new int[]{widget.w, widget.h});
            addView(container, new FrameLayout.LayoutParams(1, 1));
        }
        requestLayout();
        refreshDynamic();
        syncMusicActive();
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
        if (content != null) {
            // 1000649: do not setTag here -- it would clobber
            // the dynamic-refresh Runnable clock/news/
            // countdown/habit/quote store in the root tag.
            container.addView(content, new FrameLayout.LayoutParams(-1, -1));
        }
        if (editing) {
            // Split corners, never stacked: delete top-right, resize
            // bottom-right (matches the hot zones in MiStepTopBar,
            // which split the right edge at the widget midline).
            TextView close = badge("✕");
            close.setTag("edit-close");
            close.setContentDescription("删除" + BarCustomPolicy.topLabel(widget.type));
            FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                    MiStepBarCustom.dp(context, 24), MiStepBarCustom.dp(context, 24),
                    Gravity.TOP | Gravity.RIGHT);
            container.addView(close, cp);
            TextView handle = badge("⤡");
            handle.setTag("edit-resize");
            handle.setContentDescription("拖动缩放");
            FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(
                    MiStepBarCustom.dp(context, 24), MiStepBarCustom.dp(context, 24),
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
        // Gentle edit hint only: the old +/-1.2deg 110/220ms loop on
        // every widget in phase read as high-speed shaking/ghosting
        // and made users dizzy (2026-12-18 feedback). Small amplitude,
        // slow sine-like cycle, per-widget phase offset, hardware
        // layer so text is composited once instead of redrawn.
        if (!editing) return;
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        long phase = Math.abs(view.hashCode()) % 240L;
        view.animate().rotation(-0.35f).setDuration(420)
                .setStartDelay(phase)
                .withEndAction(() -> {
                    if (editing) view.animate().rotation(0.35f)
                            .setDuration(840)
                            .withEndAction(() -> jiggle(view)).start();
                    else { view.setRotation(0f);
                        view.setLayerType(View.LAYER_TYPE_NONE, null); }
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
            case "habit": return habitView(widget);
            case "daily_quote": return quoteView(widget);
            case "tool_grid": return toolGridView(widget);
            case "music":
                if (musicClaimed)
                    return titledView("音乐播放器", "这一页已有一个");
                musicClaimed = true;
                return musicView;
            default:
                return titledView(BarCustomPolicy.topLabel(widget.type), "");
        }
    }

    private View habitView(BarCustomPolicy.Widget widget) {
        LinearLayout layout = new LinearLayout(getContext());
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        int pad = MiStepBarCustom.dp(getContext(), 8);
        layout.setPadding(pad, pad / 2, pad, pad / 2);
        TextView title = fitText("习惯提醒", 12, true,
                HyperOsStyle.textPrimary(getContext()));
        // 1000443 user: habits wrap into aligned rows (equal-weight
        // chips, same columns every row, framed and bare alike)
        // instead of one ragged centred line that wrapped wherever
        // the text happened to break.
        LinearLayout rowsBox = new LinearLayout(getContext());
        rowsBox.setOrientation(LinearLayout.VERTICAL);
        rowsBox.setGravity(Gravity.CENTER);
        layout.addView(title, new LinearLayout.LayoutParams(-1, 0, 1f));
        layout.addView(rowsBox, new LinearLayout.LayoutParams(-1, 0, 2f));
        final int widgetW = widget.w;
        final float scale = buildScale;
        layout.setTag((Runnable) () -> {
            java.util.List<String> habits =
                    MiStepTools.habits(getContext());
            int done = 0;
            for (String habit : habits)
                if (MiStepTools.habitDone(getContext(), habit)) done++;
            title.setText("习惯提醒 " + done + "/" + habits.size());
            rowsBox.removeAllViews();
            int cols = BarCustomPolicy.habitColumns(widgetW);
            int gap = MiStepBarCustom.dp(getContext(), 4);
            for (int start = 0; start < habits.size(); start += cols) {
                LinearLayout row = new LinearLayout(getContext());
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER);
                for (int col = 0; col < cols; col++) {
                    int index = start + col;
                    TextView chip;
                    if (index < habits.size()) {
                        String habit = habits.get(index);
                        boolean ok = MiStepTools.habitDone(
                                getContext(), habit);
                        chip = text((ok ? "✓ " : "○ ") + habit, 12, ok,
                                ok ? HyperOsStyle.textPrimary(getContext())
                                        : subColor());
                        chip.setSingleLine(true);
                        chip.setEllipsize(
                                android.text.TextUtils.TruncateAt.END);
                        chip.setAutoSizeTextTypeUniformWithConfiguration(
                                6, // 1000448: min must not grow with width or rows clip
                                Math.max(7, Math.round(12 * scale)), 1,
                                android.util.TypedValue.COMPLEX_UNIT_SP);
                    } else {
                        // Empty filler keeps the last row's columns
                        // aligned with the rows above.
                        chip = text("", 12, false, subColor());
                    }
                    LinearLayout.LayoutParams lp =
                            new LinearLayout.LayoutParams(0, -1, 1f);
                    if (col > 0) lp.leftMargin = gap;
                    row.addView(chip, lp);
                }
                LinearLayout.LayoutParams rowLp =
                        new LinearLayout.LayoutParams(-1, 0, 1f);
                if (start > 0) rowLp.topMargin = gap / 2;
                rowsBox.addView(row, rowLp);
            }
        });
        return layout;
    }

    private View quoteView(BarCustomPolicy.Widget widget) {
        LinearLayout layout = new LinearLayout(getContext());
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        int pad = MiStepBarCustom.dp(getContext(), 10);
        layout.setPadding(pad, pad / 2, pad, pad / 2);
        TextView title = fitText("每日毒鸡汤", 11, false, subColor());
        TextView body = text(MiStepTools.quoteShown(getContext()), 15, true,
                HyperOsStyle.textPrimary(getContext()));
        body.setGravity(Gravity.CENTER);
        body.setLineSpacing(MiStepBarCustom.dp(getContext(), 3), 1f);
        // 1000457: wrap to two lines instead of ellipsizing --
        // the side-page default quote read "别灰心，坏事还没完…"
        // on K50; autosize shrinks long quotes to fit.
        body.setMaxLines(2);
        body.setAutoSizeTextTypeUniformWithConfiguration(
                Math.max(6, Math.round(9 * buildScale)),
                Math.max(7, Math.round(15 * buildScale)), 1,
                android.util.TypedValue.COMPLEX_UNIT_SP);
        layout.addView(title, new LinearLayout.LayoutParams(-1, 0, 1f));
        layout.addView(body, new LinearLayout.LayoutParams(-1, 0, 3f));
        layout.setTag((Runnable) () -> body.setText(
                MiStepTools.quoteShown(getContext())));
        return layout;
    }

    /** 1000451 tool grid: count slots (first count of the nine
     *  stored), equal cells re-flowed live from the real pixel box
     *  on every layout, so dragging the widget wider/taller
     *  re-columns it mid-drag. Framed/bare is the container's job,
     *  exactly like every other widget. */
    private View toolGridView(BarCustomPolicy.Widget widget) {
        int count = BarCustomPolicy.toolGridCount(widget.extra);
        List<String> slots = BarCustomPolicy.toolGridSlots(widget.extra);
        ToolGridView grid = new ToolGridView(getContext(), count);
        for (int i = 0; i < count; i++)
            grid.addView(toolSlotView(widget, i, slots.get(i)));
        return grid;
    }

    private View toolSlotView(BarCustomPolicy.Widget widget, int index,
            String toolId) {
        Context context = getContext();
        boolean filled = toolId != null && !toolId.isEmpty();
        ToolSlotView slot = new ToolSlotView(context);
        slot.setBackground(slotBackground(context, !filled));
        if (filled) {
            String label = callbacks.toolLabel(toolId);
            if (label == null || label.isEmpty())
                label = BarCustomPolicy.bottomLabel(toolId);
            MiStepIconButton icon = new MiStepIconButton(context,
                    MiStepIconButton.iconForTool(toolId), label);
            android.graphics.drawable.Drawable appIcon =
                    callbacks.toolAppIcon(toolId);
            if (appIcon != null) icon.setAppIcon(appIcon);
            // The slot owns the tap; the glyph must not swallow it.
            icon.setClickable(false);
            icon.setFocusable(false);
            icon.setTag("tool-icon");
            slot.addView(icon);
            TextView name = new FitTextView(context, 11f);
            name.setText(label);
            name.setTextColor(HyperOsStyle.textPrimary(context));
            name.setGravity(Gravity.CENTER);
            name.setIncludeFontPadding(false);
            name.setTag("tool-name");
            slot.addView(name);
            slot.setContentDescription(label);
        } else {
            TextView plus = text("＋", 18, false, subColor());
            plus.setTag("tool-plus");
            slot.addView(plus);
            slot.setContentDescription("添加工具");
        }
        if (!editing) {
            slot.setClickable(true);
            slot.setLongClickable(true);
            slot.setOnClickListener(v -> {
                if (filled) callbacks.onToolTap(toolId, v);
                else callbacks.onToolSlotTap(widget, index, v);
            });
            slot.setOnLongClickListener(v -> {
                callbacks.onEnterEdit();
                return true;
            });
        }
        // Editing: slot and glyph stay non-clickable, so the
        // editor's drag/resize hit-testing sees the whole widget.
        return slot;
    }

    /** Empty slot: faint plate + hairline so it reads as a hole to
     *  fill; filled slot: transparent. Both ripple on tap. */
    private android.graphics.drawable.Drawable slotBackground(
            Context context, boolean empty) {
        boolean dark = HyperOsStyle.dark(context);
        android.graphics.drawable.GradientDrawable base =
                new android.graphics.drawable.GradientDrawable();
        base.setCornerRadius(MiStepBarCustom.dp(context, 10));
        base.setColor(empty ? dark ? 0x14ffffff : 0x0d000000 : 0x00000000);
        if (empty) base.setStroke(
                Math.max(1, MiStepBarCustom.dp(context, 1)),
                dark ? 0x1fffffff : 0x14000000);
        android.graphics.drawable.GradientDrawable mask =
                new android.graphics.drawable.GradientDrawable();
        mask.setCornerRadius(MiStepBarCustom.dp(context, 10));
        mask.setColor(0xffffffff);
        return new RippleDrawable(ColorStateList.valueOf(
                dark ? 0x24ffffff : 0x14000000), base, mask);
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
        private float minPx;
        private boolean adaptive;
        // 1000643 user: lunar/weather line came back TOO big
        // and clipped (icon+temp cut off); it should sit a
        // little below the date line. SUB_LINE_RATIO caps the
        // sub-line at 0.88x the date line's real size, and the
        // row budget fits lunar+icon+temp together inside the
        // row instead of each wrap line claiming full width.
        static final float SUB_LINE_RATIO = 0.88f;
        private float heightRatio = 0.74f;
        private FitTextView capSibling;
        private float capRatio = 1f;
        private FitTextView[] rowPeers;
        private View rowFixedView;
        private int rowFixedMargins;
        private int rowFixedBase;
        private final java.util.List<FitTextView> dependents =
                new java.util.ArrayList<>();
        void capBySibling(FitTextView sibling, float ratio) {
            capSibling = sibling;
            capRatio = ratio;
            if (sibling != null) sibling.dependents.add(this);
        }
        void setRowBudget(FitTextView[] peers, View fixedView,
                int fixedMargins) {
            rowPeers = peers;
            rowFixedView = fixedView;
            rowFixedMargins = fixedMargins;
        }
        FitTextView(Context context, float maxSp) {
            this(context, maxSp, 5f);
        }
        FitTextView(Context context, float maxSp, float minSp) {
            super(context);
            maxPx = maxSp * context.getResources()
                    .getDisplayMetrics().scaledDensity;
            minPx = minSp * context.getResources()
                    .getDisplayMetrics().scaledDensity;
            setSingleLine(true);
            setEllipsize(null);
        }
        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec, heightSpec);
            // Wrap-content rows (lunar/weather): never measure wider
            // than the real text. TextView wrap measure could return
            // the full row width, pushing the weather icon to the
            // right edge and clipping the temperature (2026-12-19).
            if (MeasureSpec.getMode(widthSpec) == MeasureSpec.AT_MOST
                    && getText() != null && getText().length() > 0) {
                Paint paint = new Paint(getPaint());
                // 1000645 user: six-window notch lunar/weather
                // row clipped (icon at right edge, temp gone).
                // Measuring wrap width at maxPx claimed width
                // the shrunk text does not use, pushing icon+
                // temp out of the narrow row. Measure at the
                // real current size; fit() owns the size.
                paint.setTextSize(getTextSize());
                int desired = (int) Math.ceil(paint.measureText(
                        getText().toString()))
                        + getPaddingLeft() + getPaddingRight();
                int w = Math.min(getMeasuredWidth(),
                        Math.min(desired, MeasureSpec.getSize(widthSpec)));
                setMeasuredDimension(w, getMeasuredHeight());
            }
        }
        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            fit();
        }
        @Override protected void onTextChanged(CharSequence text, int start,
                int before, int after) {
            super.onTextChanged(text, start, before, after);
            fit();
            if (rowPeers != null)
                for (FitTextView peer : rowPeers) peer.fit();
        }
        void refit() { fit(); }
        private void fit() {
            int width = getWidth() - getPaddingLeft() - getPaddingRight();
            // 1000642 user: clock lunar/weather line stayed tiny
            // after fullscreen push and back; edit-done rebuilt
            // it normal. Root: those two lines are wrap-content,
            // so own width derives from the current (shrunk)
            // text size -- capping the size by own width ratchets
            // down and can never grow back when the panel height
            // returns. Wrap lines cap by the parent row width
            // (externally imposed) instead; match-parent lines
            // (date/countdown/habit/quote) already had external
            // width and never showed this.
            android.view.ViewGroup.LayoutParams lp = getLayoutParams();
            if (lp != null && (lp.width
                    == android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                    || rowPeers != null)
                    && getParent() instanceof View) {
                View parent = (View) getParent();
                int parentWidth = parent.getWidth()
                        - parent.getPaddingLeft()
                        - parent.getPaddingRight();
                if (parentWidth > width) width = parentWidth;
            }
            int height = getHeight() - getPaddingTop() - getPaddingBottom();
            CharSequence value = getText();
            if (width <= 0 || value == null || value.length() == 0) return;
            Paint paint = new Paint(getPaint());
            paint.setTextSize(maxPx);
            float measured = paint.measureText(value.toString());
            float widthFit = maxPx * (width * 0.98f) / measured;
            if (rowPeers != null) {
                // 1000643: whole row (lunar + icon + temp) must
                // fit the inner width; shrink a notch rather
                // than clip. Peers measured at maxPx so both
                // lines land on the same size, no ratchet.
                float total = measured;
                for (FitTextView peer : rowPeers) {
                    if (peer.getVisibility() != VISIBLE) continue;
                    CharSequence pv = peer.getText();
                    if (pv == null || pv.length() == 0) continue;
                    Paint pp = new Paint(peer.getPaint());
                    pp.setTextSize(peer.maxPx);
                    total += pp.measureText(pv.toString());
                }
                int fixed = 0;
                if (rowFixedView != null
                        && rowFixedView.getVisibility() == VISIBLE) {
                    android.view.ViewGroup.LayoutParams flp =
                            rowFixedView.getLayoutParams();
                    fixed = (flp != null && flp.width > 0
                            ? flp.width : rowFixedView.getWidth())
                            + rowFixedMargins;
                }
                // 1000645: narrow six-window row also shrinks
                // the fixed icon instead of squeezing temp out;
                // icon never below 60% of its built size.
                if (rowFixedView != null) {
                    android.view.ViewGroup.LayoutParams flp =
                            rowFixedView.getLayoutParams();
                    if (flp != null && flp.width > 0) {
                        if (rowFixedBase <= 0)
                            rowFixedBase = flp.width;
                        // Restore full icon when row widens again
                        // (no ratchet across five notches).
                        int want = fixed > width * 0.20f
                                ? Math.max(Math.round(
                                        rowFixedBase * 0.6f),
                                        Math.round(width * 0.14f))
                                : rowFixedBase;
                        want = Math.min(want, rowFixedBase);
                        if (want != flp.width) {
                            flp.width = want;
                            flp.height = want;
                            rowFixedView.setLayoutParams(flp);
                        }
                        fixed = want + rowFixedMargins;
                    }
                }
                int budget = width - fixed;
                if (budget > 0 && total > 0)
                    widthFit = Math.min(widthFit,
                            maxPx * (budget * 0.94f) / total);
            }
            float size;
            if (adaptive && height > 0) {
                // 1000498 user correction: truly adaptive --
                // font follows the widget box at every push
                // notch (grows with a taller panel, shrinks
                // with a shorter one, proportion kept), not
                // a fixed max with a floor. Height drives,
                // width caps so the line never clips.
                size = Math.min(height * heightRatio, widthFit);
            } else {
                size = measured > width ? widthFit : maxPx;
                if (height > 0) size = Math.min(size, height * 0.92f);
            }
            // 1000498 user: clock date/weather row must not
            // shrink tiny during push/pull; floor holds and
            // settle size-change restores the exact fit.
            size = Math.max(minPx, size);
            // 1000643: caps win over the floor -- a notch
            // smaller beats clipped, and the sub-line never
            // exceeds SUB_LINE_RATIO of the date line.
            size = Math.min(size, widthFit);
            // 1000647: own weighted share cap -- each side of
            // the lunar/weather row fits its own share too.
            if (rowPeers != null && getWidth() > 0 && measured > 0)
                size = Math.min(size,
                        maxPx * (getWidth() * 0.98f) / measured);
            if (capSibling != null && capSibling.getTextSize() > 0)
                size = Math.min(size,
                        capSibling.getTextSize() * capRatio);
            // 1000649: text must never land on a zero/NaN
            // size (invisible body text); floor at minPx.
            if (!(size > 0) || Float.isInfinite(size))
                size = Math.max(minPx, 1f);
            if (Math.abs(getTextSize() - size) > 0.5f) {
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size);
                // 1000645: wrap row children must re-measure at
                // the new size or LinearLayout keeps stale
                // widths and temp stays squeezed out.
                requestLayout();
                if (rowPeers != null)
                    for (FitTextView peer : rowPeers) peer.fit();
                for (FitTextView dependent : dependents)
                    dependent.fit();
            }
        }
    }

    private TextView fitText(String value, float sp, boolean medium, int color) {
        return fitText(value, sp, medium, color, 5f);
    }
    private TextView fitText(String value, float sp, boolean medium,
            int color, float minSp) {
        TextView view = new FitTextView(getContext(), sp * buildScale,
                minSp * buildScale);
        view.setText(value);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER);
        view.setIncludeFontPadding(false);
        if (medium) view.setTypeface(Typeface.create("sans-serif-medium", 0));
        return view;
    }

    private TextView fitTextAdaptive(String value, float sp,
            boolean medium, int color) {
        FitTextView view = new FitTextView(getContext(),
                sp * buildScale, 6f * buildScale);
        view.adaptive = true;
        view.setText(value);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER);
        view.setIncludeFontPadding(false);
        if (medium) view.setTypeface(
                Typeface.create("sans-serif-medium", 0));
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
                    subColor()));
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
        setSharedGray(BarCustomPolicy.clockGray(widget.extra));
        int subColor = subColor();
        TextView date = null;
        if (flags[0] || flags[1]) {
            date = fitTextAdaptive("", 12, false, subColor);
            date.setSingleLine(true);
            layout.addView(date, new LinearLayout.LayoutParams(-1, 0, 1f));
        }
        LinearLayout weatherRow = null;
        TextView lunarLine = null;
        WeatherIconView weatherIcon = null;
        TextView tempLine = null;
        if (flags[2] || flags[3]) {
            // Lunar + self-drawn weather icon + temperature. The
            // icon is canvas-drawn, never an emoji glyph: the
            // device font rendered the cloud emoji as an opaque
            // white box the user could not read (2026-12-18).
            weatherRow = new LinearLayout(getContext());
            weatherRow.setOrientation(LinearLayout.HORIZONTAL);
            weatherRow.setGravity(Gravity.CENTER);
            int weatherPad = MiStepBarCustom.dp(getContext(), 4);
            weatherRow.setPadding(weatherPad, 0, weatherPad, 0);
            weatherRow.setClipChildren(true);
            weatherRow.setMinimumHeight(MiStepBarCustom.dp(getContext(),
                    Math.round(15 * buildScale)));
            // Last line centered as one group (2026-12-19 user):
            // wrap-content children + row gravity CENTER, no equal
            // weights (weights pushed the icon off-centre whenever
            // lunar/temp text lengths differed).
            lunarLine = fitTextAdaptive("", 12, false, subColor);
            // 1000647: weighted shares, never wrap-content --
            // sequential AT_MOST measure gave lunar the full
            // row and squeezed icon+temp out (clipped temp).
            lunarLine.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            weatherRow.addView(lunarLine,
                    new LinearLayout.LayoutParams(0, -1, 1.8f));
            weatherIcon = new WeatherIconView(getContext());
            int iconPx = MiStepBarCustom.dp(getContext(),
                    Math.round(16 * buildScale));
            LinearLayout.LayoutParams iconLp =
                    new LinearLayout.LayoutParams(iconPx, iconPx);
            iconLp.leftMargin = MiStepBarCustom.dp(getContext(), 5);
            iconLp.rightMargin = MiStepBarCustom.dp(getContext(), 2);
            iconLp.gravity = Gravity.CENTER_VERTICAL;
            weatherRow.addView(weatherIcon, iconLp);
            tempLine = fitTextAdaptive("", 12, false, subColor);
            tempLine.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            weatherRow.addView(tempLine,
                    new LinearLayout.LayoutParams(0, -1, 1f));
            // 1000643: sub-line a little below the date line
            // (0.88x), same baseline for lunar and temp; row
            // budget keeps lunar+icon+temp inside the row.
            FitTextView lunarFit = (FitTextView) lunarLine;
            FitTextView tempFit = (FitTextView) tempLine;
            lunarFit.heightRatio = 0.65f;
            tempFit.heightRatio = 0.65f;
            if (date != null) {
                lunarFit.capBySibling((FitTextView) date,
                        FitTextView.SUB_LINE_RATIO);
                tempFit.capBySibling((FitTextView) date,
                        FitTextView.SUB_LINE_RATIO);
            }
            int iconMargins = iconLp.leftMargin + iconLp.rightMargin;
            lunarFit.setRowBudget(new FitTextView[] { tempFit },
                    weatherIcon, iconMargins);
            tempFit.setRowBudget(new FitTextView[] { lunarFit },
                    weatherIcon, iconMargins);
            LinearLayout.LayoutParams weatherLp =
                    new LinearLayout.LayoutParams(-1, 0, 1f);
            weatherLp.gravity = Gravity.CENTER_HORIZONTAL;
            layout.addView(weatherRow, weatherLp);
        }
        final TextView dateLine = date;
        final TextView lunarText = lunarLine;
        final WeatherIconView weatherIconView = weatherIcon;
        final TextView tempText = tempLine;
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
            if (lunarText != null)
                refreshWeatherLine(lunarText, weatherIconView, tempText,
                        flags[2], flags[3]);
        });
        return layout;
    }

    private void refreshWeatherLine(TextView lunar, WeatherIconView icon,
            TextView temp, boolean showLunar, boolean showWeather) {
        // Lunar date first, then weather icon + temp only (user
        // call 2026-12-17: no condition word);
        // either half can be switched off in the clock settings.
        String lunarText = showLunar ? lunarToday() : "";
        if (!lunarText.equals(lunar.getText().toString()))
            lunar.setText(lunarText);
        lunar.setVisibility(lunarText.isEmpty() ? GONE : VISIBLE);
        String tempText = showWeather && weatherTemp != null
                ? weatherTemp : "";
        if (!tempText.equals(temp.getText().toString()))
            temp.setText(tempText);
        temp.setVisibility(tempText.isEmpty() ? GONE : VISIBLE);
        // No icon before the first read or on failure: "--℃"
        // alone is honest, a guessed cloud is not.
        icon.setKind(showWeather && !tempText.isEmpty()
                ? weatherKind : WEATHER_NONE);
        icon.setVisibility(icon.kind() == WEATHER_NONE ? GONE : VISIBLE);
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
                false, subColor());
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
            row.setTextColor(subColor());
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

    // Failure backoff per source: offline, the dynamic ticker used
    // to fire an HTTP request on every refresh because failure reset
    // the timestamp to 0. First failure retries after 60s, doubling
    // to a 5-minute cap; success clears the count.
    private static final java.util.Map<String, Long> newsRetryAt =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, Integer> newsFailures =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Set<String> newsInFlight =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    static long newsBackoffMs(int failures) {
        if (failures <= 0) return 0L;
        return Math.min(5 * 60_000L, 60_000L << Math.min(failures - 1, 3));
    }

    /** Headlines per source, cached 30min and shared by widgets
     *  using that source. All endpoints are keyless domestic hosts
     *  (verified 2026-12-17). Failure keeps the last titles and
     *  retries only after the backoff above. */
    private void ensureNews(String source, Runnable onLoaded) {
        long now = System.currentTimeMillis();
        if (now - newsAt.getOrDefault(source, 0L) < 30 * 60_000L) return;
        if (now < newsRetryAt.getOrDefault(source, 0L)) return;
        if (!newsInFlight.add(source)) return;
        new Thread(() -> {
            java.net.HttpURLConnection conn = null;
            try {
                conn = (java.net.HttpURLConnection) new java.net.URL(
                        newsUrl(source)).openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                conn.setRequestProperty("User-Agent",
                        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36"
                                + " Chrome/120 Mobile Safari/537.36");
                if ("weibo".equals(source))
                    conn.setRequestProperty("Referer", "https://weibo.com/");
                if (conn.getResponseCode() != 200)
                    throw new java.io.IOException(
                            "news HTTP " + conn.getResponseCode());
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
                if (titles.isEmpty())
                    throw new java.io.IOException("news empty");
                newsCache.put(source, titles);
                newsAt.put(source, System.currentTimeMillis());
                newsFailures.remove(source);
                newsRetryAt.remove(source);
                main.post(onLoaded);
            } catch (Throwable error) {
                int failures = newsFailures.merge(source, 1, Integer::sum);
                newsRetryAt.put(source,
                        System.currentTimeMillis() + newsBackoffMs(failures));
            } finally {
                if (conn != null) conn.disconnect();
                newsInFlight.remove(source);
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

    /** One shared grey for every widget's secondary line (clock
     *  date/weather, countdown title, news rows, titled body), so
     *  the widgets read as one family; the clock settings slider
     *  adjusts all of them together. Persisted in the clock extra. */
    private static volatile int sharedGray = 45;

    static void setSharedGray(int gray) {
        sharedGray = Math.max(0, Math.min(100, gray));
    }

    static int sharedGray() { return sharedGray; }

    private int subColor() {
        int level = Math.round(sharedGray * 255f / 100f);
        return 0xff000000 | level << 16 | level << 8 | level;
    }

    // Weather condition kinds for the self-drawn icon. The old
    // emoji glyphs rendered as an unreadable white box on device.
    static final int WEATHER_NONE = -1;
    static final int WEATHER_CLOUD = 0;
    static final int WEATHER_SUN = 1;
    static final int WEATHER_PARTLY = 2;
    static final int WEATHER_RAIN = 3;
    static final int WEATHER_SNOW = 4;
    static final int WEATHER_THUNDER = 5;
    static final int WEATHER_FOG = 6;

    private static volatile int weatherKind = WEATHER_NONE;
    private static volatile String weatherTemp;
    private static volatile long weatherAt;
    private static volatile boolean weatherInFlight;

    /** Weather from the Xiaomi Weather app provider
     *  (content://weather/actualWeatherData/1/1, official theme API:
     *  local data, refreshed when older than an hour). No network
     *  fallback and no stale cache: a failed/stale read shows "--"
     *  instead of hanging on an old value (the old wttr.in IP path
     *  read 0℃ forever on device). One in-flight query, 30min
     *  success cache, 5min failure backoff. */
    private void ensureWeather(Runnable onLoaded) {
        long now = System.currentTimeMillis();
        if (weatherInFlight || now - weatherAt < 30 * 60_000L) return;
        weatherInFlight = true;
        weatherAt = now;
        final Context ctx = getContext();
        new Thread(() -> {
            try {
                WeatherData value = fetchXiaomiWeather(ctx);
                if (value == null) throw new IllegalStateException("no weather");
                weatherKind = value.kind;
                weatherTemp = value.temp;
            } catch (Throwable error) {
                weatherKind = WEATHER_NONE;
                weatherTemp = "--℃";
                weatherAt = System.currentTimeMillis() - 25 * 60_000L;
            } finally {
                weatherInFlight = false;
                main.post(onLoaded);
            }
        }, "mistep-weather").start();
    }

    private static WeatherData fetchXiaomiWeather(Context ctx) {
        android.database.Cursor cursor = null;
        try {
            cursor = ctx.getContentResolver().query(
                    Uri.parse("content://weather/actualWeatherData/1/1"),
                    null, null, null, null);
            if (cursor == null || !cursor.moveToFirst()) return null;
            int tempAt = cursor.getColumnIndex("temperature");
            int descAt = cursor.getColumnIndex("description");
            int publishAt = cursor.getColumnIndex("publish_time");
            if (tempAt < 0) return null;
            String temp = cursor.getString(tempAt);
            if (temp == null) return null;
            temp = temp.trim().replace("℃", "").replace("°C", "").trim();
            double value = Double.parseDouble(temp);
            if (value < -60 || value > 60) return null;
            if (publishAt >= 0) {
                String publish = cursor.getString(publishAt);
                if (publish != null) {
                    long published = Long.parseLong(publish.trim());
                    // Stale provider data is a failure, not a cache.
                    if (published > 0 && System.currentTimeMillis() - published
                            > 3 * 60 * 60_000L) return null;
                }
            }
            String desc = descAt >= 0 ? cursor.getString(descAt) : null;
            return new WeatherData(descriptionKind(desc),
                    Math.round(value) + "℃");
        } catch (Throwable error) {
            return null;
        } finally {
            if (cursor != null) cursor.close();
        }
    }

    private static final class WeatherData {
        final int kind;
        final String temp;
        WeatherData(int kind, String temp) {
            this.kind = kind;
            this.temp = temp;
        }
    }

    /** Xiaomi description word -> drawn-icon kind (no condition
     *  word shown). Order matters: thunder/snow/rain win over a
     *  trailing cloud word, sun+cloud is partly cloudy. */
    static int descriptionKind(String desc) {
        if (desc == null) return WEATHER_CLOUD;
        if (desc.contains("雷")) return WEATHER_THUNDER;
        if (desc.contains("雪") || desc.contains("冰")
                || desc.contains("霜")) return WEATHER_SNOW;
        if (desc.contains("雨")) return WEATHER_RAIN;
        if (desc.contains("雾") || desc.contains("霾")
                || desc.contains("沙") || desc.contains("尘"))
            return WEATHER_FOG;
        if (desc.contains("晴"))
            return desc.contains("云") ? WEATHER_PARTLY : WEATHER_SUN;
        return WEATHER_CLOUD;
    }

    /** wttr.in weatherCode -> drawn-icon kind (kept for the
     *  policy tests; the live path reads Xiaomi Weather). */
    static int weatherKindForCode(int code) {
        switch (code) {
            case 113: return WEATHER_SUN;
            case 116: return WEATHER_PARTLY;
            case 119: case 122: return WEATHER_CLOUD;
            case 143: case 248: case 260: return WEATHER_FOG;
            case 176: case 263: case 266: case 293: case 296:
            case 299: case 302: case 305: case 308: case 353:
            case 356: case 359: return WEATHER_RAIN;
            case 182: case 185: case 281: case 284: case 311:
            case 314: case 317: case 320: case 362: case 365:
            case 179: case 323: case 326: case 368:
            case 227: case 329: case 332: case 371:
            case 230: case 335: case 338:
            case 350: case 374: case 377: return WEATHER_SNOW;
            case 200: case 386: case 389: case 392: case 395:
                return WEATHER_THUNDER;
            default: return WEATHER_CLOUD;
        }
    }

    /** Self-drawn weather icon in the glass widget family style:
     *  soft translucent fill, one rounded outline weight, muted
     *  accent only where it carries meaning (sun amber, rain
     *  blue, bolt amber). No emoji font, so it reads the same on
     *  every device and at widget size: sun disc+rays, cloud,
     *  sun behind cloud, rain drops, snow asterisks, bolt, fog
     *  lines. */
    private static final class WeatherIconView extends View {
        private int kind = WEATHER_NONE;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        WeatherIconView(Context context) {
            super(context);
            setImportantForAccessibility(
                    IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        int kind() { return kind; }

        void setKind(int value) {
            if (kind == value) return;
            kind = value;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (kind == WEATHER_NONE) return;
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            float u = Math.min(w, h) / 24f; // 24-unit design grid
            float ox = (w - 24f * u) / 2f;
            float oy = (h - 24f * u) / 2f;
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            switch (kind) {
                case WEATHER_SUN:
                    drawSun(canvas, ox, oy, u, 12f, 12f, 5f);
                    break;
                case WEATHER_PARTLY:
                    drawSun(canvas, ox, oy, u, 8.5f, 8.5f, 3.6f);
                    drawCloud(canvas, ox, oy, u, 13.5f, 15.5f, 1f);
                    break;
                case WEATHER_RAIN:
                    drawCloud(canvas, ox, oy, u, 12f, 10.5f, 1.05f);
                    drawRain(canvas, ox, oy, u);
                    break;
                case WEATHER_SNOW:
                    drawCloud(canvas, ox, oy, u, 12f, 10.5f, 1.05f);
                    drawSnow(canvas, ox, oy, u);
                    break;
                case WEATHER_THUNDER:
                    drawCloud(canvas, ox, oy, u, 12f, 10.5f, 1.05f);
                    drawBolt(canvas, ox, oy, u);
                    break;
                case WEATHER_FOG:
                    drawCloud(canvas, ox, oy, u, 12f, 9.5f, 1f);
                    drawFog(canvas, ox, oy, u);
                    break;
                default:
                    drawCloud(canvas, ox, oy, u, 12f, 12.5f, 1.15f);
                    break;
            }
        }

        private void drawSun(Canvas canvas, float ox, float oy, float u,
                float cx, float cy, float r) {
            // Rays first so the disc sits cleanly over them.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.9f * u);
            paint.setColor(0xffe8a13a);
            for (int i = 0; i < 8; i++) {
                double a = Math.PI * i / 4d;
                float x1 = ox + (cx + (float) Math.cos(a) * (r + 1.6f)) * u;
                float y1 = oy + (cy + (float) Math.sin(a) * (r + 1.6f)) * u;
                float x2 = ox + (cx + (float) Math.cos(a) * (r + 3.4f)) * u;
                float y2 = oy + (cy + (float) Math.sin(a) * (r + 3.4f)) * u;
                canvas.drawLine(x1, y1, x2, y2, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xfff6c453);
            canvas.drawCircle(ox + cx * u, oy + cy * u, r * u, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f * u);
            paint.setColor(0xffd98e2b);
            canvas.drawCircle(ox + cx * u, oy + cy * u, r * u, paint);
        }

        /** Rounded cloud: two bumps over a flat base, soft blue-
         *  gray glass fill with a single outline. */
        private void drawCloud(Canvas canvas, float ox, float oy, float u,
                float cx, float cy, float scale) {
            android.graphics.Path path = new android.graphics.Path();
            float left = cx - 7.5f * scale;
            float right = cx + 7.5f * scale;
            float base = cy + 4.2f * scale;
            path.moveTo(ox + left * u, oy + base * u);
            // Left bump, top bump, right shoulder, flat base.
            path.cubicTo(ox + (left - 0.6f * scale) * u,
                    oy + (cy + 0.6f * scale) * u,
                    ox + (cx - 6.4f * scale) * u,
                    oy + (cy - 2.2f * scale) * u,
                    ox + (cx - 3.6f * scale) * u,
                    oy + (cy - 2.6f * scale) * u);
            path.cubicTo(ox + (cx - 2.6f * scale) * u,
                    oy + (cy - 5.6f * scale) * u,
                    ox + (cx + 2.4f * scale) * u,
                    oy + (cy - 5.8f * scale) * u,
                    ox + (cx + 3.8f * scale) * u,
                    oy + (cy - 2.8f * scale) * u);
            path.cubicTo(ox + (cx + 6.6f * scale) * u,
                    oy + (cy - 2.4f * scale) * u,
                    ox + (right + 0.6f * scale) * u,
                    oy + (cy + 0.8f * scale) * u,
                    ox + right * u, oy + base * u);
            path.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xd9e8f1f8);
            canvas.drawPath(path, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.6f * u);
            paint.setColor(0xff7d99ad);
            canvas.drawPath(path, paint);
        }

        private void drawRain(Canvas canvas, float ox, float oy, float u) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.8f * u);
            paint.setColor(0xff4a90c4);
            for (float x : new float[]{7.5f, 12f, 16.5f})
                canvas.drawLine(ox + x * u, oy + 17f * u,
                        ox + (x - 1.4f) * u, oy + 20.6f * u, paint);
        }

        private void drawSnow(Canvas canvas, float ox, float oy, float u) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.35f * u);
            paint.setColor(0xff5b8db8);
            for (float x : new float[]{7.5f, 12f, 16.5f}) {
                float cx = ox + x * u;
                float cy = oy + 19f * u;
                float r = 1.9f * u;
                canvas.drawLine(cx - r, cy, cx + r, cy, paint);
                canvas.drawLine(cx - r * 0.5f, cy - r * 0.87f,
                        cx + r * 0.5f, cy + r * 0.87f, paint);
                canvas.drawLine(cx - r * 0.5f, cy + r * 0.87f,
                        cx + r * 0.5f, cy - r * 0.87f, paint);
            }
        }

        private void drawBolt(Canvas canvas, float ox, float oy, float u) {
            android.graphics.Path bolt = new android.graphics.Path();
            bolt.moveTo(ox + 13.2f * u, oy + 14.6f * u);
            bolt.lineTo(ox + 9.8f * u, oy + 19.4f * u);
            bolt.lineTo(ox + 12.2f * u, oy + 19.4f * u);
            bolt.lineTo(ox + 10.8f * u, oy + 22.6f * u);
            bolt.lineTo(ox + 15f * u, oy + 17.6f * u);
            bolt.lineTo(ox + 12.6f * u, oy + 17.6f * u);
            bolt.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xfff2b63c);
            canvas.drawPath(bolt, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.2f * u);
            paint.setColor(0xffc47f17);
            canvas.drawPath(bolt, paint);
        }

        private void drawFog(Canvas canvas, float ox, float oy, float u) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.9f * u);
            paint.setColor(0xff8aa3b5);
            canvas.drawLine(ox + 6f * u, oy + 17.4f * u,
                    ox + 18f * u, oy + 17.4f * u, paint);
            canvas.drawLine(ox + 8f * u, oy + 20.6f * u,
                    ox + 16f * u, oy + 20.6f * u, paint);
        }
    }

    /** Marketing model name ("Xiaomi 15"), same lookup as the
     *  original control center; Build.MODEL alone is the factory
     *  code (e.g. 24129PN74C), which read as "no model shown". */
    private static String deviceModelName() {
        try {
            Class<?> properties = Class.forName("android.os.SystemProperties");
            for (String property : new String[]{"ro.product.marketname",
                    "ro.product.vendor.marketname",
                    "ro.product.system.marketname"}) {
                Object name = properties.getMethod("get",
                        String.class, String.class)
                        .invoke(null, property, "");
                if (name != null && !name.toString().trim().isEmpty())
                    return name.toString().trim();
            }
        } catch (Throwable ignored) { }
        return android.os.Build.MODEL;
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
        if ("__MODEL__".equals(value)) value = deviceModelName();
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

    // Decoded widget images, keyed by content hash (the b64 extra
    // itself is far too large to retain as a key). Rebuilds used to
    // re-decode the full image every time; 8MB holds several
    // 512px widget pictures with room to spare.
    private static final android.util.LruCache<String, Bitmap> BITMAP_CACHE =
            new android.util.LruCache<String, Bitmap>(8 * 1024 * 1024) {
                @Override protected int sizeOf(String key, Bitmap value) {
                    return value.getByteCount();
                }
            };
    private static final int BITMAP_MAX_EDGE = 1024;

    private static String bitmapCacheKey(String data) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(data.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (Exception unavailable) {
            return null;
        }
    }

    private interface BitmapSource {
        java.io.InputStream open() throws Exception;
    }

    /** Bounds-first sampled decode: never materialize a
     *  full-resolution file/content image for a widget-sized view. */
    private static Bitmap decodeSampled(BitmapSource source) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (java.io.InputStream in = source.open()) {
            if (in == null) return null;
            BitmapFactory.decodeStream(in, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = PickImageActivity.sampleSize(
                bounds.outWidth, bounds.outHeight, BITMAP_MAX_EDGE);
        try (java.io.InputStream in = source.open()) {
            if (in == null) return null;
            return BitmapFactory.decodeStream(in, null, options);
        }
    }

    /** Decode a widget image extra (b64 / bundled asset / file /
     *  content uri) off the main thread; callback on main. Cache
     *  hits are delivered synchronously so a rebuild does not flash
     *  an empty widget while waiting for a decode that already ran. */
    static void loadWidgetBitmap(Context context, String uri,
            java.util.function.Consumer<Bitmap> done) {
        String data = BarCustomPolicy.imageData(uri);
        if (data.isEmpty()) return;
        String key = bitmapCacheKey(data);
        if (key != null) {
            Bitmap cached = BITMAP_CACHE.get(key);
            if (cached != null && !cached.isRecycled()) {
                done.accept(cached);
                return;
            }
        }
        android.os.Handler main = new android.os.Handler(
                android.os.Looper.getMainLooper());
        new Thread(() -> {
            Bitmap bitmap = null;
            try {
                if (data.startsWith("b64:")) {
                    byte[] bytes = android.util.Base64.decode(
                            data.substring(4), android.util.Base64.NO_WRAP);
                    BitmapFactory.Options bounds = new BitmapFactory.Options();
                    bounds.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
                    if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                        BitmapFactory.Options options = new BitmapFactory.Options();
                        options.inSampleSize = PickImageActivity.sampleSize(
                                bounds.outWidth, bounds.outHeight, BITMAP_MAX_EDGE);
                        bitmap = BitmapFactory.decodeByteArray(
                                bytes, 0, bytes.length, options);
                    }
                } else if (data.startsWith("asset:")) {
                    Context module = context.createPackageContext(
                            "com.jiusis.mistep", 0);
                    String asset = data.substring(6);
                    bitmap = decodeSampled(() -> module.getAssets().open(asset));
                } else if (data.startsWith("/")) {
                    bitmap = decodeSampled(
                            () -> new java.io.FileInputStream(data));
                } else {
                    Uri parsed = Uri.parse(data);
                    bitmap = decodeSampled(() -> context.getContentResolver()
                            .openInputStream(parsed));
                }
            } catch (Throwable ignored) { }
            if (bitmap != null) {
                if (key != null) BITMAP_CACHE.put(key, bitmap);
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

    /** Equal-cell tool grid: columns re-derived from the measured
     *  box on every layout (BarCustomPolicy.toolGridColumns), cells
     *  split the inner box exactly, last row left-aligned. */
    private static final class ToolGridView
            extends android.view.ViewGroup {
        private final int count;

        ToolGridView(Context context, int count) {
            super(context);
            this.count = count;
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            setMeasuredDimension(
                    getDefaultSize(getSuggestedMinimumWidth(), widthSpec),
                    getDefaultSize(getSuggestedMinimumHeight(), heightSpec));
        }

        @Override protected void onLayout(boolean changed, int l, int t,
                int r, int b) {
            int width = r - l, height = b - t;
            if (width <= 0 || height <= 0) return;
            int cols = BarCustomPolicy.toolGridColumns(count, width, height);
            int rows = (count + cols - 1) / cols;
            int pad = Math.min(MiStepBarCustom.dp(getContext(), 5),
                    Math.min(width, height) / 6);
            int gap = MiStepBarCustom.dp(getContext(), 3);
            float cellW = (width - 2f * pad) / cols;
            float cellH = (height - 2f * pad) / rows;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                int col = i % cols, row = i / cols;
                int left = Math.round(pad + col * cellW + gap / 2f);
                int top = Math.round(pad + row * cellH + gap / 2f);
                int right = Math.max(left + 1,
                        Math.round(pad + (col + 1) * cellW - gap / 2f));
                int bottom = Math.max(top + 1,
                        Math.round(pad + (row + 1) * cellH - gap / 2f));
                child.measure(MeasureSpec.makeMeasureSpec(
                                right - left, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(
                                bottom - top, MeasureSpec.EXACTLY));
                child.layout(left, top, right, bottom);
            }
        }
    }

    /** One tool slot: glyph centred over a small name; a short (or
     *  very narrow) cell drops the name and centres the glyph.
     *  Empty slots hold a single centred ＋. */
    private static final class ToolSlotView
            extends android.view.ViewGroup {
        ToolSlotView(Context context) {
            super(context);
            setClipChildren(true);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            setMeasuredDimension(
                    getDefaultSize(getSuggestedMinimumWidth(), widthSpec),
                    getDefaultSize(getSuggestedMinimumHeight(), heightSpec));
        }

        @Override protected void onLayout(boolean changed, int l, int t,
                int r, int b) {
            int width = r - l, height = b - t;
            if (width <= 0 || height <= 0) return;
            View icon = null, name = null, plus = null;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                Object tag = child.getTag();
                if ("tool-icon".equals(tag)) icon = child;
                else if ("tool-name".equals(tag)) name = child;
                else if ("tool-plus".equals(tag)) plus = child;
            }
            if (plus != null) {
                plus.measure(MeasureSpec.makeMeasureSpec(
                                width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(
                                height, MeasureSpec.EXACTLY));
                plus.layout(0, 0, width, height);
                return;
            }
            boolean showName = name != null
                    && height >= MiStepBarCustom.dp(getContext(), 42)
                    && width >= MiStepBarCustom.dp(getContext(), 24);
            if (name != null) {
                int visibility = showName ? VISIBLE : GONE;
                if (name.getVisibility() != visibility)
                    name.setVisibility(visibility);
            }
            int nameH = showName ? Math.min(
                    MiStepBarCustom.dp(getContext(), 16), height / 3) : 0;
            if (icon != null) {
                int size = Math.max(1, Math.min(width, height - nameH));
                icon.measure(MeasureSpec.makeMeasureSpec(
                                size, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(
                                size, MeasureSpec.EXACTLY));
                int left = (width - size) / 2;
                int top = (height - nameH - size) / 2;
                icon.layout(left, top, left + size, top + size);
            }
            if (showName) {
                name.measure(MeasureSpec.makeMeasureSpec(
                                width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(
                                nameH, MeasureSpec.EXACTLY));
                name.layout(0, height - nameH, width, height);
            }
        }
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
