package com.jiusis.mistep;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/**
 * Top panel (widget grid + app rail) and bottom pill header.
 * v1.0.41: bottom tools are user-ordered around a fixed centre info
 * slot; the control area is a 6-row widget grid. Tablet landscape
 * keeps the v1.0.40 compact header unchanged.
 */
final class MiStepTopBar extends FrameLayout {
    private final Listener listener;
    private final ControlsHeader header;
    private ControlsHeader tabletHeader;
    private WorkspaceOptions options = WorkspaceOptions.DEFAULT;
    private final QuickAppRail quickRail;
    private final QuickAppPicker appPicker = new QuickAppPicker();
    private List<QuickApp> availableApps = new ArrayList<>();
    private final MiStepControlCenter controlCenter;
    // v1.0.47 three-page top area: music | main grid | controls.
    // Each side page is its own control-center instance preset to the
    // music / control page, so pages slide side by side and never
    // stack or reparent mid-gesture.
    private final MiStepControlCenter controlsCenter;
    // 1000481 C4: music page gets its own control-center
    // instance; sharing controlsCenter with the side page
    // stole the view and blanked one page.
    private final MiStepControlCenter musicControlCenter;
    private String lastTopWidgets = "\u0000unset";
    private String lastTopWidgetsSide = "\u0000unset";
    private String lastTopWidgetsMusic = "\u0000unset";
    /** 1000476: left page is a widget grid seeding the music
     *  widget (framed/bare, addable/deletable), not a fixed
     *  native card -- the card swallowed page swipes. */
    private final MiStepTopGrid musicGrid;
    private final FrameLayout musicPageView;
    private final FrameLayout controlsPageView;
    private final MiStepTopGrid topGrid;
    /** Left-swipe page: second editable widget grid (v1.0.50),
     *  defaulting to habit/soup/image/tools. */
    private final MiStepTopGrid sideGrid;
    /** Grid the top editor currently acts on (main or side). */
    private MiStepTopGrid editGrid;
    private boolean mainOnRight;
    private int statusBarInset;
    // 1000648: base-notch panel height; app-icon rail height
    // is fixed from it at every notch (rail must not change).
    private int basePanelHeightPx;
    private TopBarGeometry geometry;
    private List<Rect> cutoutBounds = java.util.Collections.emptyList();
    private Bitmap glassWallpaper;
    private int glassWidth, glassHeight;
    private int tabletHeaderHeight;
    private android.animation.ValueAnimator tabletToolsAnimator;
    private float tabletToolsProgress = 1f;
    private boolean tabletToolsExpanded;
    private boolean taskCellsCovered;
    private boolean railExternal;
    private boolean headerExternal;
    private int glassOriginX, glassOriginY;
    private ViewGroup overlayHost;
    /** Type-2017 ball overlay (same window as ball+capsule).
     *  The ball editor menu bar lives here so the top window
     *  task cannot cover it (1000471); the dim mask stays in
     *  root for outside-tap close. Null = fall back to root. */
    private ViewGroup ballOverlayHost;
    private View editorMenuView;
    private FrameLayout editorOverlay;
    private int editMode; // 0 none, 1 bottom, 2 top
    private List<String> editDisplayOrder;

    interface Listener {
        void onOpenSettings();
        void onOpenClipboard();
        void onToggleTorch();
        void onScreenshot();
        void onScreenRecord();
        void onDragEnd(MotionEvent event);
        void onDragMove(MotionEvent event);
        void onDragStart(MotionEvent event);
        void onExit();
        void onLaunch(QuickApp app);
        boolean canCustomizeApps();
        void onOpenLandscape();
        default void onTaskCellsCovered(boolean covered) {}
        // v1.0.41
        default void onSwapSide() {}
        default void onNavHome() {}
        default void onNavRecents() {}
        default void onLaunchPackage(String pkg) {}
        default void onSaveOptions(WorkspaceOptions options) {}
        default void onEditorStateChanged() {}
    }

    MiStepTopBar(Context context, MiStepLayout layout, List<QuickApp> apps, Listener listener) {
        super(context);
        this.listener = listener;
        mainOnRight = layout.mainOnRight;
        setBackground(HyperOsStyle.topBackground(context));
        setClipChildren(false);
        setClipToPadding(false);
        header = new ControlsHeader(context);
        addView(header, new FrameLayout.LayoutParams(-1, 1));
        availableApps = new ArrayList<>(apps);
        quickRail = new QuickAppRail(context, QuickAppPins.arrange(context, availableApps), new QuickAppRail.Listener() {
            public void onLaunch(QuickApp app) { listener.onLaunch(app); }
            public void onCustomize() {
                if (!listener.canCustomizeApps()) return;
                MiStepClipboard.get(getContext()).close();
                MiStepScanner.closeImmediately();
                try {
                    appPicker.show(getContext(), availableApps, glassWallpaper, glassWidth, glassHeight,
                            () -> quickRail.setApps(QuickAppPins.arrange(getContext(), availableApps)));
                } catch (Throwable unavailable) {
                    appPicker.close();
                    Toast.makeText(getContext(), "暂时无法打开应用选择框",
                            Toast.LENGTH_SHORT).show();
                    MiStepLog.w( "quick app picker unavailable", unavailable);
                }
            }
        });
        addView(quickRail, new FrameLayout.LayoutParams(-1, 1));
        controlCenter = new MiStepControlCenter(context);
        topGrid = new MiStepTopGrid(context, controlCenter, new MiStepTopGrid.Callbacks() {
            @Override public void onWidgetTap(BarCustomPolicy.Widget widget, View anchor) {
                runWidget(widget, anchor);
            }
            @Override public void onEnterEdit() {
                enterTopEdit(topGrid);
            }
            // 1000451 tool-grid cells: run / fill a slot, and the
            // label + app icon the grid draws for each tool id.
            @Override public void onToolTap(String toolId, View anchor) {
                runTool(toolId, anchor);
            }
            @Override public void onToolSlotTap(
                    BarCustomPolicy.Widget widget, int slot, View anchor) {
                handleToolSlotTap(widget, slot, anchor);
            }
            @Override public String toolLabel(String toolId) {
                return toolLabelFor(toolId);
            }
            @Override public Drawable toolAppIcon(String toolId) {
                return toolAppIconFor(toolId);
            }
        });
        topGrid.setWidgets(BarCustomPolicy.parseTop(""));
        addView(topGrid, new FrameLayout.LayoutParams(-1, 1));
        controlsCenter = new MiStepControlCenter(context);
        controlsCenter.pinToPage(0);
        sideGrid = new MiStepTopGrid(context, controlsCenter,
                new MiStepTopGrid.Callbacks() {
            @Override public void onWidgetTap(
                    BarCustomPolicy.Widget widget, View anchor) {
                runWidget(widget, anchor);
            }
            @Override public void onEnterEdit() {
                enterTopEdit(sideGrid);
            }
            @Override public void onToolTap(String toolId, View anchor) {
                runTool(toolId, anchor);
            }
            @Override public void onToolSlotTap(
                    BarCustomPolicy.Widget widget, int slot, View anchor) {
                handleToolSlotTap(widget, slot, anchor);
            }
            @Override public String toolLabel(String toolId) {
                return toolLabelFor(toolId);
            }
            @Override public Drawable toolAppIcon(String toolId) {
                return toolAppIconFor(toolId);
            }
        });
        sideGrid.setWidgets(BarCustomPolicy.parseTopSide(""));
        musicControlCenter = new MiStepControlCenter(context);
        musicControlCenter.pinToPage(0);
        musicGrid = new MiStepTopGrid(context, musicControlCenter,
                new MiStepTopGrid.Callbacks() {
            @Override public void onWidgetTap(
                    BarCustomPolicy.Widget widget, View anchor) {
                runWidget(widget, anchor);
            }
            @Override public void onEnterEdit() {
                enterTopEdit(musicGrid);
            }
            @Override public void onToolTap(String toolId, View anchor) {
                runTool(toolId, anchor);
            }
            @Override public void onToolSlotTap(
                    BarCustomPolicy.Widget widget, int slot, View anchor) {
                handleToolSlotTap(widget, slot, anchor);
            }
            @Override public String toolLabel(String toolId) {
                return toolLabelFor(toolId);
            }
            @Override public Drawable toolAppIcon(String toolId) {
                return toolAppIconFor(toolId);
            }
        });
        musicGrid.setWidgets(BarCustomPolicy.parseTopMusic(""));
        editGrid = topGrid;
        musicPageView = sidePage(context, musicGrid);
        controlsPageView = sidePage(context, sideGrid);
        addView(musicPageView, new FrameLayout.LayoutParams(-1, 1));
        addView(controlsPageView, new FrameLayout.LayoutParams(-1, 1));
        renderPager();
    }

    private FrameLayout sidePage(Context context, View content) {
        FrameLayout page = new FrameLayout(context);
        // No page backing: the side/music pages sit on the same
        // wallpaper glass as the home grid; an 85%-white popup sheet
        // here read as an ugly white block. Widgets / the music
        // card carry their own bubble glass.
        page.setBackground(null);
        page.setClipChildren(true);
        page.setVisibility(View.INVISIBLE);
        page.addView(content, new FrameLayout.LayoutParams(-1, -1));
        return page;
    }

    void setOverlayHost(ViewGroup host) {
        overlayHost = host;
    }

    void setBallOverlayHost(ViewGroup host) {
        ballOverlayHost = host;
    }

    /** Editor menu bar screen rect while ball editor is open,
     *  for the ball overlay touchable region; null otherwise. */
    int[] editorMenuRect() {
        if (editMode != 1
                || editorMenuView == null
                || editorMenuView.getParent() == null
                || editorMenuView.getWidth() <= 0) return null;
        int[] loc = new int[2];
        editorMenuView.getLocationOnScreen(loc);
        return new int[]{loc[0], loc[1],
                loc[0] + editorMenuView.getWidth(),
                loc[1] + editorMenuView.getHeight()};
    }

    void setMainOnRight(boolean right) {
        if (mainOnRight == right) return;
        mainOnRight = right;
        header.swap.setRight(right);
        if (tabletHeader != null) tabletHeader.swap.setRight(right);
    }

    void applyOptions(WorkspaceOptions next) {
        // 1000452: top panel glass is the one border path that
        // never read hideBorders; repaint it when the toggle
        // flips (host refresh runs before applyOptions, so the
        // repaint must happen here with the new options).
        boolean bordersChanged = options.hideBorders != next.hideBorders;
        boolean radiiChanged = options.topRadius != next.topRadius
                || options.antiClip != next.antiClip;
        options = next;
        if ((bordersChanged || radiiChanged) && glassWallpaper != null)
            setWallpaperBackdrop(glassWallpaper, glassWidth, glassHeight);
        if (editMode != 0) {
            // Editor holds live widget objects; an external write
            // (photo picker) must merge into them or Done's
            // whole-table save overwrites the picked image.
            boolean topChanged = BarCustomPolicy.mergeWidgetExtras(
                    topGrid.widgets(),
                    BarCustomPolicy.parseTop(next.topWidgets)) > 0;
            boolean sideChanged = BarCustomPolicy.mergeWidgetExtras(
                    sideGrid.widgets(),
                    BarCustomPolicy.parseTopSide(next.topWidgetsSide)) > 0;
            boolean musicChanged = BarCustomPolicy.mergeWidgetExtras(
                    musicGrid.widgets(),
                    BarCustomPolicy.parseTopMusic(next.topWidgetsMusic)) > 0;
            if (topChanged) topGrid.setWidgets(topGrid.widgets());
            if (sideChanged) sideGrid.setWidgets(sideGrid.widgets());
            if (musicChanged) musicGrid.setWidgets(musicGrid.widgets());
            if ((topChanged || sideChanged || musicChanged) && editMode == 2)
                editGrid.setEditing(true);
        }
        if (editMode == 0) {
            header.rebuildBottom();
            header.center.applyOptions(options);
            // 1000481 C5: unchanged widget strings must not
            // rebuild all three pages (rebuild detaches the
            // music view and releases the player binding).
            if (!java.util.Objects.equals(options.topWidgets, lastTopWidgets)) {
                lastTopWidgets = options.topWidgets;
                topGrid.setWidgets(BarCustomPolicy.parseTop(options.topWidgets));
            }
            if (!java.util.Objects.equals(options.topWidgetsSide, lastTopWidgetsSide)) {
                lastTopWidgetsSide = options.topWidgetsSide;
                sideGrid.setWidgets(
                        BarCustomPolicy.parseTopSide(options.topWidgetsSide));
            }
            if (!java.util.Objects.equals(options.topWidgetsMusic, lastTopWidgetsMusic)) {
                lastTopWidgetsMusic = options.topWidgetsMusic;
                musicGrid.setWidgets(
                        BarCustomPolicy.parseTopMusic(options.topWidgetsMusic));
            }
        }
        if (tabletHeader != null) applyHeaderOptions(tabletHeader);
        controlCenter.applyOptions(options);
        controlsCenter.applyOptions(options);
        musicControlCenter.applyOptions(options);
    }

    private void applyHeaderOptions(ControlsHeader target) {
        target.swap.settle(mainOnRight);
        if (target.compact) {
            for (int i = 0; i < target.buttons.length; i++)
                target.buttons[i].setVisibility(
                        options.visible(WorkspaceOptions.HEADER_IDS[i])
                                ? View.VISIBLE : View.GONE);
        }
        target.requestLayout();
    }

    private void saveOptions(WorkspaceOptions next) {
        options = next;
        listener.onSaveOptions(next);
    }

    FrameLayout createTabletHeader(int height, Runnable tools) {
        resetPager();
        clearTabletHeader();
        setScaleY(1f);
        setTranslationY(0f);
        tabletHeaderHeight = Math.max(0, height);
        setBackground(null);
        header.setVisibility(View.GONE);
        tabletHeader = new ControlsHeader(getContext(), tools);
        applyHeaderOptions(tabletHeader);
        requestLayout();
        return tabletHeader;
    }

    void clearTabletHeader() {
        cancelTabletToolsAnimation();
        if (tabletHeader != null) tabletHeader.swap.settle(mainOnRight);
        tabletHeader = null;
        tabletHeaderHeight = 0;
        tabletToolsProgress = 1f;
        if (glassWallpaper != null) setWallpaperBackdrop(glassWallpaper, glassWidth, glassHeight);
        else setBackground(HyperOsStyle.topBackground(getContext()));
        renderTabletTools();
        header.setVisibility(View.VISIBLE);
        requestLayout();
    }

    private void cancelTabletToolsAnimation() {
        android.animation.ValueAnimator old = tabletToolsAnimator;
        tabletToolsAnimator = null;
        if (old != null) old.cancel();
    }

    void setTabletToolsExpanded(boolean expanded, boolean animate) {
        cancelTabletToolsAnimation();
        tabletToolsExpanded = expanded;
        float target = expanded ? 1f : 0f;
        if (!animate || !isAttachedToWindow() || !isLaidOut()
                || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            tabletToolsProgress = target;
            renderTabletTools();
            setVisibility(expanded ? View.VISIBLE : View.INVISIBLE);
            return;
        }
        setVisibility(View.VISIBLE);
        android.animation.ValueAnimator next = android.animation.ValueAnimator.ofFloat(tabletToolsProgress, target);
        tabletToolsAnimator = next;
        next.setDuration(220);
        next.setInterpolator(new android.view.animation.DecelerateInterpolator());
        next.addUpdateListener(value -> {
            if (tabletToolsAnimator != value) return;
            tabletToolsProgress = (float) value.getAnimatedValue();
            renderTabletTools();
        });
        next.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (tabletToolsAnimator != animation) return;
                tabletToolsAnimator = null;
                tabletToolsProgress = target;
                renderTabletTools();
                setVisibility(expanded ? View.VISIBLE : View.INVISIBLE);
            }
        });
        next.start();
    }

    private void renderTabletTools() {
        boolean covered = tabletHeaderHeight > 0 && (tabletToolsExpanded || tabletToolsProgress > 0f);
        if (taskCellsCovered != covered) {
            taskCellsCovered = covered;
            listener.onTaskCellsCovered(covered);
        }
        if (tabletHeaderHeight == 0) {
            setClipBounds(null);
            topGrid.setAlpha(1f);
            quickRail.setAlpha(1f);
            renderPager();
            return;
        }
        musicPageView.setVisibility(View.INVISIBLE);
        controlsPageView.setVisibility(View.INVISIBLE);
        int top = Math.min(tabletHeaderHeight, getHeight());
        int bottom = top + Math.round(Math.max(0, getHeight() - top) * tabletToolsProgress);
        setClipBounds(new Rect(0, top, getWidth(), bottom));
        topGrid.setAlpha(tabletToolsProgress);
        quickRail.setAlpha(tabletToolsProgress);
    }

    // ---- top-area pager: music (-1) | main grid (0) | controls (+1) --
    // Main right-swipe opens music, left-swipe opens the controls page.
    // All three layers translate together with the finger, side by
    // side with a gap; nothing is ever stacked on top of another page.
    private int pagerPage;
    private int pagerTargetPage;
    private float pagerShift;
    private android.animation.ValueAnimator pagerAnimator;
    private boolean pagerTracking;
    private boolean pagerDragging;
    private float pagerDownX, pagerDownY, pagerStartShift;
    private int pagerStartPage;
    private android.view.VelocityTracker pagerVelocity;

    private float pagerSpan() {
        int width = topGrid.getWidth();
        if (width <= 0) {
            FrameLayout.LayoutParams lp =
                    (FrameLayout.LayoutParams) topGrid.getLayoutParams();
            width = lp.width;
        }
        return Math.max(1, width) + MiStepBarCustom.dp(getContext(), 12);
    }

    private void renderPager() {
        float span = pagerSpan();
        // 1000476 loop: translations wrap modulo 3 pages, so
        // swiping past music enters controls from the left and
        // past controls enters music from the right, following
        // the finger with no teleport at settle.
        float homeTx = BarCustomPolicy.wrapTopTranslation(
                0, pagerShift, span);
        float musicTx = BarCustomPolicy.wrapTopTranslation(
                -1, pagerShift, span);
        float controlsTx = BarCustomPolicy.wrapTopTranslation(
                1, pagerShift, span);
        topGrid.setTranslationX(homeTx);
        musicPageView.setTranslationX(musicTx);
        controlsPageView.setTranslationX(controlsTx);
        if (tabletHeader != null) {
            musicPageView.setVisibility(View.INVISIBLE);
            controlsPageView.setVisibility(View.INVISIBLE);
            return;
        }
        musicPageView.setVisibility(Math.abs(musicTx) < span
                ? View.VISIBLE : View.INVISIBLE);
        controlsPageView.setVisibility(Math.abs(controlsTx) < span
                ? View.VISIBLE : View.INVISIBLE);
        // Home grid stays VISIBLE off-page (pager tracking
        // keys off it), so bind its player by translation.
        topGrid.syncMusicActive(Math.abs(homeTx) < span);
        sideGrid.syncMusicActive(Math.abs(controlsTx) < span);
        musicGrid.syncMusicActive(Math.abs(musicTx) < span);
    }

    private void cancelPagerAnimation() {
        android.animation.ValueAnimator old = pagerAnimator;
        pagerAnimator = null;
        if (old != null) old.cancel();
    }

    private void resetPager() {
        controlsCenter.assertPinnedPage();
        cancelPagerAnimation();
        pagerPage = 0;
        pagerTargetPage = 0;
        pagerShift = 0f;
        pagerTracking = false;
        pagerDragging = false;
        if (pagerVelocity != null) {
            pagerVelocity.recycle();
            pagerVelocity = null;
        }
        renderPager();
    }

    /** Raw target -2..2: -2 wraps to controls, +2 to music. */
    private void settlePager(int rawTarget) {
        if (rawTarget > 0) controlsCenter.assertPinnedPage();
        cancelPagerAnimation();
        int raw = Math.max(-2, Math.min(2, rawTarget));
        pagerPage = BarCustomPolicy.wrapTopPage(raw);
        MiStepLog.i("top pager settle page=" + pagerPage
                + " raw=" + raw + " (music=-1 home=0 side=1 loop)");
        pagerTargetPage = pagerPage;
        float end = raw * pagerSpan();
        if (!isAttachedToWindow()
                || !android.animation.ValueAnimator.areAnimatorsEnabled()
                || Math.abs(end - pagerShift) < 1f) {
            pagerShift = pagerPage * pagerSpan();
            renderPager();
            return;
        }
        android.animation.ValueAnimator next =
                android.animation.ValueAnimator.ofFloat(pagerShift, end);
        pagerAnimator = next;
        float fraction = Math.min(1f,
                Math.abs(end - pagerShift) / pagerSpan());
        next.setDuration(180 + Math.round(140f * fraction));
        next.setInterpolator(new android.view.animation.DecelerateInterpolator());
        next.addUpdateListener(value -> {
            if (pagerAnimator != value) return;
            pagerShift = (float) value.getAnimatedValue();
            renderPager();
        });
        next.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) {
                if (pagerAnimator != a) return;
                pagerAnimator = null;
                // Normalize wrap shift (-2/+2 span) to the real
                // page; wrapped translations render identically.
                pagerShift = pagerPage * pagerSpan();
                renderPager();
            }
        });
        renderPager();
        next.start();
    }

    /** The music seek bar owns horizontal drags starting on it,
     *  but only while bound/enabled: the placeholder seek bar is
     *  disabled, and blocking the pager for it trapped the top
     *  bar on the music page (1000472: three areas are music |
     *  home grid | side widget grid, all must stay reachable).
     *  1000474 user: home swiped to music, but the music page's
     *  upper half would not swipe back; only the blank strip
     *  below worked, where before anywhere worked. The hit rect
     *  was locationOnScreen + UNSCALED width/height, but the
     *  native player card is scaled down (fit ~0.4), so the
     *  blocked band was ~2.5x the visible seek strip in both
     *  axes and swallowed the upper page. getGlobalVisibleRect
     *  does NOT apply scale either (audit 1000474), so compute
     *  the visible rect properly: locationOnScreen for the
     *  transformed origin plus cumulative parent scale for the
     *  size. Only the seek strip itself owns the drag. */
    private boolean pagerSeekBarHit(float rawX, float rawY) {
        // 1000476: music widget may sit on any page now; check
        // every page's player, shown+enabled only.
        // 1000481 C3: test EVERY horizontal SeekBar on the
        // current pages by hit, not just the first found
        // (a second music widget / control slider was stolen).
        java.util.List<android.widget.SeekBar> seeks =
                new java.util.ArrayList<>();
        for (View page : new View[]{musicPageView, topGrid,
                controlsPageView})
            collectSeekBars(page, seeks);
        for (android.widget.SeekBar seek : seeks)
            if (seek.isShown() && seek.isEnabled()
                    && seekBarHit(seek, rawX, rawY))
                return true;
        return false;
    }

    private void collectSeekBars(View view,
            java.util.List<android.widget.SeekBar> out) {
        if (view.getVisibility() != View.VISIBLE) return;
        if (view instanceof android.widget.SeekBar) {
            android.widget.SeekBar seek =
                    (android.widget.SeekBar) view;
            if (seek.getWidth() > seek.getHeight()) out.add(seek);
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
                collectSeekBars(group.getChildAt(i), out);
        }
    }

    private boolean seekBarHit(android.widget.SeekBar seek,
            float rawX, float rawY) {
        int[] loc = new int[2];
        seek.getLocationOnScreen(loc);
        float scaleX = 1f, scaleY = 1f;
        for (View v = seek; v != null;
                v = v.getParent() instanceof View
                        ? (View) v.getParent() : null) {
            scaleX *= v.getScaleX();
            scaleY *= v.getScaleY();
        }
        android.graphics.Rect rect = new android.graphics.Rect(
                loc[0], loc[1],
                loc[0] + Math.round(seek.getWidth() * scaleX),
                loc[1] + Math.round(seek.getHeight() * scaleY));
        if (rect.isEmpty()) return false;
        // 1000476 root-cause cap: 1000474 scaled the rect but
        // the native seek view's own touch height still covered
        // most of the card, so only corner blank swiped. Own
        // only a <=24dp band centred on the visible strip;
        // anywhere else on the player starts a page swipe.
        int maxBand = MiStepBarCustom.dp(getContext(), 24);
        if (rect.height() > maxBand) {
            int centre = rect.centerY();
            rect.top = centre - maxBand / 2;
            rect.bottom = rect.top + maxBand;
        }
        int padY = MiStepBarCustom.dp(getContext(), 2);
        boolean hit = rawX >= rect.left && rawX < rect.right
                && rawY >= rect.top - padY
                && rawY < rect.bottom + padY;
        MiStepLog.i("top pager seek rect=" + rect
                + " hit=" + hit);
        return hit;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (tabletHeader != null && (!tabletToolsExpanded || tabletToolsAnimator != null)) return true;
        // 1000473 editMode watchdog: a stuck edit session (menu
        // untouchable in the overlay) killed the pager forever.
        // No overlay attached = no live editor; self-heal.
        if (editMode != 0 && event.getActionMasked()
                == MotionEvent.ACTION_DOWN
                && (editorOverlay == null
                        || editorOverlay.getParent() == null)) {
            MiStepLog.i("top pager editMode watchdog heal mode="
                    + editMode);
            finishEdit();
        }
        if (editMode == 0 && tabletHeader == null) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                float x = event.getX(), y = event.getY();
                // Three top areas share the grid band: music (-1),
                // home grid (0), side widget grid (+1). The band
                // is the full panel width so a swipe starting on
                // any page (incl. translated side pages) tracks.
                // 1000473: full panel height. The grid band
                // ended ~76% down; swipes starting on the app
                // rail below it never tracked (user: three
                // areas cannot slide). Taps are unaffected:
                // the pager only cancels children after a
                // horizontal slop crossing.
                boolean inPage = x >= 0 && x < getWidth()
                        && y >= 0 && y < getHeight();
                // 1000481 C3: the quick-app rail owns its own
                // horizontal scroll; its requestDisallowIntercept
                // cannot stop this dispatch-level pager, so
                // exempt its rect explicitly.
                boolean onRail = quickRail.getVisibility() == View.VISIBLE
                        && x >= quickRail.getLeft()
                                + quickRail.getTranslationX()
                        && x < quickRail.getRight()
                                + quickRail.getTranslationX()
                        && y >= quickRail.getTop()
                                + quickRail.getTranslationY()
                        && y < quickRail.getBottom()
                                + quickRail.getTranslationY();
                pagerTracking = inPage && !onRail
                        && topGrid.getVisibility() == View.VISIBLE
                        && !pagerSeekBarHit(event.getRawX(), event.getRawY());
                MiStepLog.i("top pager down x=" + Math.round(x)
                        + " y=" + Math.round(y)
                        + " tracking=" + pagerTracking
                        + " page=" + pagerPage);
                pagerDragging = false;
                if (pagerTracking) {
                    cancelPagerAnimation();
                    pagerDownX = event.getRawX();
                    pagerDownY = event.getRawY();
                    pagerStartShift = pagerShift;
                    pagerStartPage = Math.max(-2, Math.min(2,
                            Math.round(pagerShift / pagerSpan())));
                    if (pagerVelocity != null) pagerVelocity.recycle();
                    pagerVelocity = android.view.VelocityTracker.obtain();
                    pagerVelocity.addMovement(event);
                }
            } else if (action == MotionEvent.ACTION_MOVE && pagerTracking) {
                if (pagerVelocity != null) pagerVelocity.addMovement(event);
                float dx = event.getRawX() - pagerDownX;
                float dy = event.getRawY() - pagerDownY;
                int slop = MiStepBarCustom.dp(getContext(), 10);
                if (!pagerDragging) {
                    if (Math.abs(dy) > slop && Math.abs(dy) >= Math.abs(dx)) {
                        // Vertical: sliders / rail keep the gesture.
                        pagerTracking = false;
                    } else if (Math.abs(dx) > slop
                            && Math.abs(dx) > Math.abs(dy) * 1.25f) {
                        pagerDragging = true;
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);
                        cancel.recycle();
                    }
                }
                if (pagerDragging) {
                    float span = pagerSpan();
                    float shift = pagerStartShift - dx;
                    // 1000476 loop: travel a full extra page past
                    // either end (wrap page follows the finger);
                    // rubber-band only beyond that.
                    if (shift < -2f * span)
                        shift = -2f * span + (shift + 2f * span) * 0.35f;
                    if (shift > 2f * span)
                        shift = 2f * span + (shift - 2f * span) * 0.35f;
                    pagerShift = shift;
                    pagerTargetPage = BarCustomPolicy.wrapTopPage(
                            Math.round(shift / span));
                    renderPager();
                    return true;
                }
            } else if ((action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL) && pagerTracking) {
                boolean wasDragging = pagerDragging;
                pagerTracking = false;
                pagerDragging = false;
                float velocityX = 0f;
                if (pagerVelocity != null) {
                    pagerVelocity.addMovement(event);
                    pagerVelocity.computeCurrentVelocity(1000);
                    velocityX = pagerVelocity.getXVelocity();
                    pagerVelocity.recycle();
                    pagerVelocity = null;
                }
                if (wasDragging) {
                    int target = pagerStartPage;
                    if (action != MotionEvent.ACTION_CANCEL) {
                        float dx = event.getRawX() - pagerDownX;
                        boolean fling = Math.abs(velocityX)
                                > MiStepBarCustom.dp(getContext(), 600)
                                && Math.abs(dx)
                                        > MiStepBarCustom.dp(getContext(), 16);
                        if (fling) {
                            target = pagerStartPage + (velocityX < 0 ? 1 : -1);
                        } else if (Math.abs(dx) > pagerSpan() * 0.18f) {
                            target = pagerStartPage + (dx < 0 ? 1 : -1);
                        }
                    }
                    settlePager(target);
                    return true;
                }
                // Tap that froze a settle animation mid-page: let the
                // tap through, then finish settling to the nearest page.
                if (Math.abs(pagerShift - pagerStartPage * pagerSpan()) > 1f)
                    settlePager(pagerStartPage);
            } else if ((action == MotionEvent.ACTION_POINTER_DOWN
                    || action == MotionEvent.ACTION_POINTER_UP)
                    && pagerTracking) {
                // 1000481 C8: second finger landing/lifting
                // mid-track ends tracking and settles to the
                // nearest page instead of jumping with the
                // changed pointer set.
                boolean wasDragging = pagerDragging;
                pagerTracking = false;
                pagerDragging = false;
                if (pagerVelocity != null) {
                    pagerVelocity.recycle();
                    pagerVelocity = null;
                }
                settlePager(Math.round(pagerShift / pagerSpan()));
                if (wasDragging) return true;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    void stepApp(int direction) { quickRail.stepAndLaunch(direction); }

    /** Move the toolbar header to the bottom pill; app rail stays in the panel. */
    View detachHeader() {
        headerExternal = true;
        removeView(header);
        header.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        for (MiStepIconButton b : header.buttons) b.setWhiteIcon(true);
        requestLayout();
        return header;
    }

    /** Tool count for the host's side-dock height (1000427). */
    int bottomToolCount() { return header.buttons.length; }

    /** 1000430 ball mode: capsule shows only custom tools (centre
     *  styles gone), tools scroll horizontally. Centre tap/long
     *  actions move to the ball long-press menu, nothing is lost. */
    void setBallMode(boolean ball) {
        if (header.ballMode == ball) return;
        header.ballMode = ball;
        if (ball) applyCapsuleIconTheme();
        header.center.setVisibility(ball ? View.GONE : View.VISIBLE);
        header.hScroll = 0;
        header.requestLayout();
    }

    boolean ballMode() { return header.ballMode; }

    // 1000431 capsule theme (dark glass default = readable on white).
    private boolean capsuleDarkGlass = true;
    private int capsuleAlphaPercent = 100;

    void setCapsuleTheme(boolean darkGlass, int alphaPercent) {
        capsuleDarkGlass = darkGlass;
        capsuleAlphaPercent = alphaPercent;
        applyCapsuleIconTheme();
    }

    boolean capsuleDarkGlass() { return capsuleDarkGlass; }
    int capsuleAlphaPercent() { return capsuleAlphaPercent; }

    private void applyCapsuleIconTheme() {
        if (!header.ballMode) return;
        int color = capsuleDarkGlass ? 0xffffffff : 0xff232833;
        for (MiStepIconButton b : header.buttons) b.setIconColor(color);
    }

    /** Ball menu: edit tools (same editor as long-press a tool). */
    void enterToolEditor() {
        enterBottomEdit();
        if (editMode == 1 && (editDisplayOrder == null
                || editDisplayOrder.isEmpty()))
            showBottomLibrary();
    }

    /** Ball menu: the old centre tap (toggle top window). */
    void toggleTopWindowFromBall() { listener.onOpenLandscape(); }

    /** 1000438 user: capsule tools wrap into rows, never scroll. */
    boolean scrollCapsuleBy(float dx) { return false; }

    boolean capsuleScrollable() { return false; }

    /** Scroll the vertical dock's non-fixed tools; true if moved. */
    boolean scrollDockBy(float dy) {
        if (!headerVertical() || header.vMaxScroll <= 0) return false;
        int next = Math.max(0, Math.min(header.vMaxScroll,
                header.vScroll - Math.round(dy)));
        if (next == header.vScroll) return false;
        header.vScroll = next;
        header.requestLayout();
        return true;
    }

    boolean dockScrollable() {
        return headerVertical() && header.vMaxScroll > 0;
    }

    /** Header is laid out vertically when the side dock expands. */
    boolean headerVertical() {
        return header.getHeight() > header.getWidth() * 3 / 2
                && header.getWidth() > 0;
    }

    private View pillViewAt(float rawX) {
        return pillViewAt(rawX, -1f, 1f);
    }

    private View pillViewAt(float rawX, float rawY) {
        return pillViewAt(rawX, rawY, 1f);
    }

    /** toleranceFactor widens only the nearest-button fallback
     *  (long-press grab); exact button/centre hits always win, and
     *  taps keep factor 1 so click targets never shift. Vertical
     *  side-dock layout selects by Y, bottom pill by X. */
    private View pillViewAt(float rawX, float rawY, float toleranceFactor) {
        if (!headerExternal) return null;
        boolean vertical = headerVertical() && rawY >= 0f;
        int[] loc = new int[2];
        // 1000443 ROOT CAUSE (two-row capsule: lower row tapped the
        // upper tool / lower tools unreachable): the horizontal hit
        // test compared only X, so a lower-row tap matched the
        // same-column upper-row button first. Whenever a real Y is
        // supplied the hit is the full 2D button rect (ball capsule
        // rows, bottom pill, side dock alike); X-only remains only
        // for the legacy spy path that never carried a Y.
        for (MiStepIconButton button : header.buttons) {
            if (button.getVisibility() != View.VISIBLE || !button.isEnabled()) continue;
            button.getLocationOnScreen(loc);
            boolean hit;
            if (rawY >= 0f) {
                hit = rawX >= loc[0] && rawX < loc[0] + button.getWidth()
                        && rawY >= loc[1]
                        && rawY < loc[1] + button.getHeight();
            } else if (vertical) {
                hit = rawY >= loc[1] && rawY < loc[1] + button.getHeight();
            } else {
                hit = rawX >= loc[0] && rawX < loc[0] + button.getWidth();
            }
            if (hit) return button;
        }
        if (header.center.getVisibility() == View.VISIBLE) {
            header.center.getLocationOnScreen(loc);
            boolean hit = rawY >= 0f
                    ? rawX >= loc[0]
                            && rawX < loc[0] + header.center.getWidth()
                            && rawY >= loc[1]
                            && rawY < loc[1] + header.center.getHeight()
                    : rawX >= loc[0]
                            && rawX < loc[0] + header.center.getWidth();
            if (hit) return header.center;
        }
        MiStepIconButton nearest = null;
        float nearestDist = Float.MAX_VALUE;
        for (MiStepIconButton button : header.buttons) {
            if (button.getVisibility() != View.VISIBLE || !button.isEnabled()) continue;
            button.getLocationOnScreen(loc);
            float cx = loc[0] + button.getWidth() / 2f;
            float cy = loc[1] + button.getHeight() / 2f;
            // 2D nearest as well: X-only distance picked the upper
            // row for a lower-row long-press grab.
            float dist = rawY >= 0f
                    ? (float) Math.hypot(rawX - cx, rawY - cy)
                    : Math.abs(rawX - cx);
            if (dist < nearestDist) { nearestDist = dist; nearest = button; }
        }
        int span = nearest == null ? 0
                : Math.max(nearest.getWidth(), nearest.getHeight());
        return nearest != null && nearestDist <= span * toleranceFactor
                ? nearest : null;
    }

    void setPillPressedAt(float rawX, boolean pressed) {
        setPillPressedAt(rawX, -1f, pressed);
    }

    void setPillPressedAt(float rawX, float rawY, boolean pressed) {
        View view = pillViewAt(rawX, rawY);
        if (view != null) view.setPressed(pressed);
        if (!pressed) {
            for (MiStepIconButton button : header.buttons) button.setPressed(false);
            header.center.setPressed(false);
        }
    }

    String performPillTapAt(float rawX) {
        return performPillTapAt(rawX, -1f);
    }

    String performPillTapAt(float rawX, float rawY) {
        if (editMode != 0) return null;
        View view = pillViewAt(rawX, rawY);
        if (view == null) return null;
        view.performClick();
        return view == header.center ? "Mi Step title"
                : String.valueOf(view.getContentDescription());
    }

    /** Long-press forwarded by host/spy: centre opens its style menu,
     *  any tool enters the bottom editor AND immediately grabs that
     *  tool, so the same finger stream keeps dragging (host/spy
     *  forward MOVE/UP via bottomDragMotion). */
    String performPillLongAt(float rawX, float rawY) {
        if (editMode != 0) return null;
        // v1.0.61: long-press grab zone doubled, like the top grid:
        // a finger landing in a gap or past the pill edge still
        // grabs the nearest tool and drags in the same stream.
        View view = pillViewAt(rawX, rawY, 2f);
        if (view == header.center) {
            showCenterMenu();
            return "Mi Step centre long";
        }
        // v1.0.50: long press anywhere in the pill band enters the
        // bottom editor, even with every tool deleted (no icon to
        // hit); an empty bar goes straight to the add-tool library
        // so tools can always be added back.
        enterBottomEdit();
        if (editMode == 1) {
            if (view != null) {
                beginBottomDrag(rawX, rawY);
                if (dragToolId != null)
                    performHapticFeedback(
                            android.view.HapticFeedbackConstants.LONG_PRESS);
            }
            if (editDisplayOrder == null || editDisplayOrder.isEmpty()) {
                showBottomLibrary();
                return "bottom editor add";
            }
        }
        return "bottom editor";
    }

    boolean bottomDragActive() {
        return editMode == 1 && dragToolId != null;
    }

    /** MOVE/UP forwarded by host/spy for the long-press stream. */
    void bottomDragMotion(int action, float rawX, float rawY) {
        if (!bottomDragActive()) return;
        if (action == MotionEvent.ACTION_MOVE) {
            moveBottomDrag(rawX, rawY);
        } else if (action == MotionEvent.ACTION_UP
                || action == MotionEvent.ACTION_CANCEL) {
            endBottomDrag(rawX, rawY,
                    action == MotionEvent.ACTION_CANCEL);
        }
    }

    boolean editorOpen() { return editMode != 0; }
    boolean bottomEditorOpen() { return editMode == 1; }
    boolean topEditorOpen() { return editMode == 2; }

    boolean editorDragActive() {
        return dragToolId != null || dragWidget != null;
    }

    void setGlassOrigin(int x, int y) { glassOriginX = x; glassOriginY = y; }

    View detachQuickRail() {
        railExternal = true;
        removeView(quickRail);
        requestLayout();
        return quickRail;
    }

    void setQuickApps(List<QuickApp> apps) {
        availableApps = new ArrayList<>(apps);
        quickRail.setApps(QuickAppPins.arrange(getContext(), availableApps));
    }

    void closeQuickAppPicker() { appPicker.close(); }

    void toggleClipboard(Bitmap backdrop, int screenWidth, int screenHeight) {
        toggleClipboard(backdrop, screenWidth, screenHeight, null);
    }

    void toggleClipboard(Bitmap backdrop, int screenWidth, int screenHeight,
                         ViewGroup overlayHostArg) {
        MiStepScanner.close();
        ViewGroup host = overlayHostArg != null ? overlayHostArg : this;
        Rect area;
        if (host != this) {
            int[] panel = RenderGeometry.panelBounds(screenWidth, screenHeight,
                    true);
            int edge = geometry != null ? geometry.edge
                    : RenderGeometry.x(8, screenWidth);
            int blankTop = geometry != null ? geometry.blankTop : 0;
            int blankBottom = geometry != null && geometry.blankBottom > geometry.blankTop
                    ? geometry.blankBottom : panel[3] - panel[1];
            int[] fixed = RenderGeometry.clipboardArea(screenWidth, screenHeight,
                    edge, blankTop, blankBottom, true);
            area = new Rect(fixed[0], fixed[1], fixed[2], fixed[3]);
            int[] theirs = new int[2];
            host.getLocationOnScreen(theirs);
            area.offset(-theirs[0], -theirs[1]);
        } else if (geometry != null && geometry.blankBottom > geometry.blankTop) {
            area = new Rect(geometry.edge, geometry.blankTop,
                    Math.max(geometry.edge, getWidth() - geometry.edge),
                    geometry.blankBottom);
        } else {
            int edge = Math.max(8, getWidth() / 40);
            area = new Rect(edge, edge, Math.max(edge, getWidth() - edge),
                    Math.max(edge, getHeight() - edge));
        }
        MiStepClipboard.get(getContext()).toggle(host, area, backdrop,
                screenWidth, screenHeight);
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        renderTabletTools();
        if (oldw > 0 && (w != oldw || h != oldh)) {
            appPicker.close();
            MiStepClipboard.get(getContext()).close();
            MiStepScanner.closeImmediately();
        }
    }

    @Override protected void onDetachedFromWindow() {
        resetPager();
        appPicker.close();
        closeEditors(false);
        cancelTabletToolsAnimation();
        if (tabletHeader != null) tabletHeader.swap.settle(mainOnRight);
        header.swap.settle(mainOnRight);
        MiStepScanner.closeImmediately();
        MiStepClipboard.get(getContext()).close();
        super.onDetachedFromWindow();
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (appPicker != null && !isShown()) appPicker.close();
    }

    /** 1000647: notch grid rows + base height to all pages. */
    void setTopGridGeometry(int rows, int baseHeightPx) {
        if (baseHeightPx > 0 && baseHeightPx != basePanelHeightPx) {
            basePanelHeightPx = baseHeightPx;
            requestLayout();
        }
        topGrid.setGridGeometry(rows, baseHeightPx);
        sideGrid.setGridGeometry(rows, baseHeightPx);
        musicGrid.setGridGeometry(rows, baseHeightPx);
    }

    void setStatusBarInset(int value) {
        int next = Math.max(0, value);
        if (next == statusBarInset) return;
        statusBarInset = next;
        MiStepClipboard.get(getContext()).close();
        requestLayout();
    }

    @Override public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        cutoutBounds = android.os.Build.VERSION.SDK_INT >= 28 && insets.getDisplayCutout() != null
                ? insets.getDisplayCutout().getBoundingRects() : java.util.Collections.emptyList();
        FrameLayout.LayoutParams c = (FrameLayout.LayoutParams) topGrid.getLayoutParams();
        controlCenter.setCutouts(cutoutBounds, c.leftMargin, c.topMargin);
        controlsCenter.setCutouts(cutoutBounds, c.leftMargin, c.topMargin);
        musicControlCenter.setCutouts(cutoutBounds, c.leftMargin, c.topMargin);
        return insets;
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = View.MeasureSpec.getSize(widthSpec);
        int height = View.MeasureSpec.getSize(heightSpec);
        geometry = new TopBarGeometry(width, height, Math.min(statusBarInset, height - 1),
                getResources().getDisplayMetrics().density, DeviceProfile.isTablet(getContext()),
                tabletHeaderHeight, railExternal && tabletHeaderHeight == 0,
                headerExternal && tabletHeaderHeight == 0,
                basePanelHeightPx);
        if (!headerExternal) {
            FrameLayout.LayoutParams h = (FrameLayout.LayoutParams) header.getLayoutParams();
            h.height = geometry.headerHeight;
            h.topMargin = geometry.headerTop;
        }
        if (!railExternal) {
            FrameLayout.LayoutParams r = (FrameLayout.LayoutParams) quickRail.getLayoutParams();
            r.height = geometry.railHeight;
            r.topMargin = geometry.railTop;
            r.leftMargin = r.rightMargin = geometry.edge;
        }
        FrameLayout.LayoutParams c = (FrameLayout.LayoutParams) topGrid.getLayoutParams();
        c.width = geometry.controlWidth;
        c.height = Math.max(1, geometry.blankBottom - geometry.blankTop);
        c.leftMargin = (width - c.width) / 2;
        c.topMargin = geometry.blankTop;
        for (FrameLayout page : new FrameLayout[]{musicPageView, controlsPageView}) {
            FrameLayout.LayoutParams lp =
                    (FrameLayout.LayoutParams) page.getLayoutParams();
            lp.width = c.width;
            lp.height = c.height;
            lp.leftMargin = c.leftMargin;
            lp.topMargin = c.topMargin;
        }
        controlCenter.setCutouts(cutoutBounds, c.leftMargin, c.topMargin);
        controlsCenter.setCutouts(cutoutBounds, c.leftMargin, c.topMargin);
        musicControlCenter.setCutouts(cutoutBounds, c.leftMargin, c.topMargin);
        if (!pagerDragging && pagerAnimator == null)
            pagerShift = pagerPage * pagerSpan();
        renderPager();
        super.onMeasure(widthSpec, heightSpec);
    }

    void setWallpaperBackdrop(Bitmap bitmap, int width, int height) {
        if (bitmap == null || bitmap.isRecycled()) return;
        glassWallpaper = bitmap; glassWidth = width; glassHeight = height;
        if (tabletHeaderHeight > 0) { setBackground(null); return; }
        setBackground(HyperOsStyle.glassBlock(bitmap, width, height,
                glassOriginX, glassOriginY,
                HyperOsStyle.tintArgb(RenderGeometry.PANEL_TINT, RenderGeometry.PANEL_ALPHA),
                RenderGeometry.cornerRadiiPx(RenderGeometry.PANEL_RADIUS, width,
                        RenderGeometry.CORNER_TL | RenderGeometry.CORNER_TR),
                // 1000452: hideBorders covers the top panel too.
                options.hideBorders ? 0 : RenderGeometry.strokeWidth(width)));
    }

    void scannerBubble(View anchor, String title, java.util.function.IntConsumer selected) {
        if (geometry == null) return;
        MiStepClipboard.get(getContext()).close();
        // Compact centred panel: 300x76dp (v1.0.53) still read as
        // enormous discs; v1.0.58 halves the icons (24dp cap in
        // MiStepScanner) and shrinks the panel to match.
        int panelW = Math.min(topGrid.getWidth(),
                MiStepBarCustom.dp(getContext(), 240));
        int panelH = Math.min(topGrid.getHeight(),
                MiStepBarCustom.dp(getContext(), 52));
        int panelL = topGrid.getLeft() + (topGrid.getWidth() - panelW) / 2;
        int panelT = topGrid.getTop() + (topGrid.getHeight() - panelH) / 2;
        Rect area = new Rect(panelL, panelT, panelL + panelW,
                panelT + panelH);
        MiStepScanner.bubble(this, anchor, area, glassWallpaper,
                glassWidth, glassHeight, title, selected);
    }

    void coverCodeButtons(boolean covered, boolean animate) {
        controlCenter.coverCodeButtons(covered, animate);
        controlsCenter.coverCodeButtons(covered, animate);
        musicControlCenter.coverCodeButtons(covered, animate);
    }

    // ---- tool / widget actions ---------------------------------------

    private void runTool(String toolId) {
        runTool(toolId, header.center);
    }

    /** Anchor-carrying overload (1000451): tool-grid cells pass
     *  themselves so tool popups open next to the tapped cell
     *  instead of the bottom pill centre. */
    private void runTool(String toolId, View anchor) {
        if (toolId == null || toolId.isEmpty()) return;
        if (editMode != 0) return;
        MiStepLog.i( "pill tool click id=" + toolId);
        switch (toolId) {
            case "exit": listener.onExit(); return;
            case "settings": listener.onOpenSettings(); return;
            case "clipboard": listener.onOpenClipboard(); return;
            case "prev": stepApp(-1); return;
            case "next": stepApp(1); return;
            case "torch": listener.onToggleTorch(); return;
            case "shot": listener.onScreenshot(); return;
            case "record": listener.onScreenRecord(); return;
            default:
                if (MiStepTools.isTool(toolId)) {
                    MiStepTools.open(getContext(),
                            anchor != null ? anchor : header.center, toolId,
                            listener::onScreenshot);
                    return;
                }
                MiStepBarActions.run(getContext(), toolId, new MiStepBarActions.Host() {
                    @Override public void onSwapSide() { listener.onSwapSide(); }
                    @Override public void onNavHome() { listener.onNavHome(); }
                    @Override public void onNavRecents() { listener.onNavRecents(); }
                    @Override public void onLaunchPackage(String pkg) {
                        listener.onLaunchPackage(pkg);
                    }
                });
        }
    }

    /** Display label for a bottom/tool-grid tool id; app: ids
     *  resolve through the loaded app list. Shared by the pill
     *  header and the tool grid (Callbacks.toolLabel). */
    private String toolLabelFor(String toolId) {
        if (toolId == null) return "";
        if (toolId.startsWith("app:")) {
            String pkg = toolId.substring(4);
            for (QuickApp app : availableApps)
                if (app.component.getPackageName().equals(pkg))
                    return app.label;
            return pkg;
        }
        if (toolId.startsWith("shortcut:")) return "快捷方式";
        return BarCustomPolicy.bottomLabel(toolId);
    }

    /** Real app icon for app: tool ids; null for built-in tools,
     *  whose glyph the grid draws itself (iconForTool). */
    private Drawable toolAppIconFor(String toolId) {
        if (toolId == null || !toolId.startsWith("app:")) return null;
        String pkg = toolId.substring(4);
        for (QuickApp app : availableApps)
            if (app.component.getPackageName().equals(pkg))
                return app.icon;
        return null;
    }

    /** Tool-grid slots normalised to the stored 9 cells (visible
     *  count is separate; slots past the count keep their tool so
     *  raising the count again restores them). */
    private static List<String> toolSlots9(BarCustomPolicy.Widget widget) {
        List<String> slots = new ArrayList<>();
        List<String> stored = BarCustomPolicy.toolGridSlots(widget.extra);
        if (stored != null) slots.addAll(stored);
        while (slots.size() < 9) slots.add("");
        while (slots.size() > 9) slots.remove(slots.size() - 1);
        for (int i = 0; i < slots.size(); i++)
            if (slots.get(i) == null) slots.set(i, "");
        return slots;
    }

    /** Write one tool-grid slot ("" clears it) and refresh/save
     *  through the common config path. */
    private void writeToolSlot(BarCustomPolicy.Widget widget, int slot,
            String toolId) {
        if (slot < 0 || slot >= 9) return;
        List<String> slots = toolSlots9(widget);
        slots.set(slot, toolId == null ? "" : toolId);
        widget.extra = BarCustomPolicy.toolGridExtra(
                BarCustomPolicy.toolGridCount(widget.extra), slots);
        refreshGridAfterConfig(widget);
    }

    /** Tool-grid cell tap: an occupied cell runs its tool, an
     *  empty cell opens the tool library and writes the pick
     *  into that slot. */
    private void handleToolSlotTap(BarCustomPolicy.Widget widget,
            int slot, View anchor) {
        if (widget == null || slot < 0 || slot >= 9) return;
        List<String> slots = toolSlots9(widget);
        String current = slots.get(slot);
        if (!current.isEmpty()) {
            runTool(current, anchor);
            return;
        }
        if (editMode != 0) return;
        showToolLibrary(slots, toolId -> writeToolSlot(widget, slot, toolId),
                null);
    }

    private void runWidget(BarCustomPolicy.Widget widget, View anchor) {
        if (editMode != 0) return;
        switch (BarCustomPolicy.topBaseType(widget.type)) {
            case "payment":
                MiStepSystemActions.openCode(getContext(), anchor, MiStepCodes.PAYMENT);
                return;
            case "transit":
                MiStepSystemActions.openCode(getContext(), anchor, MiStepCodes.TRANSIT);
                return;
            case "scanner":
                MiStepSystemActions.openScanner(getContext(), anchor);
                return;
            case "custom_image":
                // Tap opens the picker when empty, the viewer otherwise.
                if (widget.extra == null || widget.extra.trim().isEmpty())
                    showImageConfig(widget);
                else
                    showImageViewer(widget);
                return;
            case "countdown":
            case "custom_text":
            case "news":
            case "clock":
                showWidgetConfig(widget);
                return;
            case "habit":
                MiStepTools.habitConfig(getContext(), anchor,
                        () -> { topGrid.refreshDynamic(); sideGrid.refreshDynamic();
                        musicGrid.refreshDynamic(); });
                return;
            case "daily_quote":
                MiStepTools.quoteConfig(getContext(), anchor,
                        () -> { topGrid.refreshDynamic();
                                sideGrid.refreshDynamic();
                                musicGrid.refreshDynamic(); });
                return;
            case "tool_grid":
                // Cells handle their own taps (run / fill slot);
                // a gap tap on the container is a no-op.
                return;
            case "music":
                // Self-contained player: buttons/seek handle taps.
                return;
            case "control_center":
            case "connectivity_group":
            case "codes_group":
            case "sliders_group":
                // Self-contained controls: their own tiles/sliders
                // handle taps; a gap tap on the container is a no-op,
                // never an "app won't open" toast.
                return;
            default:
                if (!MiStepTopGrid.openWidgetApp(getContext(), widget.type))
                    Toast.makeText(getContext(),
                            BarCustomPolicy.topLabel(widget.type) + "应用打不开",
                            Toast.LENGTH_SHORT).show();
        }
    }

    // ---- editors ------------------------------------------------------

    void closeEditors(boolean save) {
        if (editMode == 0) return;
        if (save) persistEdit();
        finishEdit();
    }

    private void persistEdit() {
        if (editMode == 1 && editDisplayOrder != null) {
            // v1.0.47: bottom icons never mirror with the main side;
            // display order is stored as-is, so switching sides and
            // back cannot scramble the order.
            // Hidden legacy tools are invisible to the editor; merge
            // them back at their stored slots instead of deleting
            // their order entry on every editor save (v1.0.57).
            java.util.List<String> stored =
                    BarCustomPolicy.parseBottom(options.bottomOrder);
            java.util.Set<String> hidden = new java.util.HashSet<>();
            for (String id : stored) {
                int legacy = BarCustomPolicy.legacyButton(id);
                if (legacy >= 0 && !options.visible(legacy)) hidden.add(id);
            }
            saveOptions(options.withBottomOrder(
                    BarCustomPolicy.serializeBottom(
                            BarCustomPolicy.mergeBottomOrder(
                                    editDisplayOrder, stored, hidden))));
        } else if (editMode == 2) {
            saveOptions(options
                    .withTopWidgets(
                            BarCustomPolicy.serializeTop(topGrid.widgets()))
                    .withTopWidgetsSide(BarCustomPolicy.serializeTop(
                            sideGrid.widgets()))
                    .withTopWidgetsMusic(BarCustomPolicy.serializeTop(
                            musicGrid.widgets())));
        }
    }

    private void finishEdit() {
        clearSwapHighlight();
        swapTarget = null;
        editMode = 0;
        publishTopEditor(false);
        editDisplayOrder = null;
        MiStepBarCustom.editorOpen = false;
        if (editorMenuView != null
                && editorMenuView.getParent() instanceof ViewGroup)
            ((ViewGroup) editorMenuView.getParent())
                    .removeView(editorMenuView);
        editorMenuView = null;
        if (editorOverlay != null && overlayHost != null)
            overlayHost.removeView(editorOverlay);
        editorOverlay = null;
        if (topGrid.editing()) topGrid.setEditing(false);
        if (sideGrid.editing()) sideGrid.setEditing(false);
        if (musicGrid.editing()) musicGrid.setEditing(false);
        header.stopJiggle();
        header.rebuildBottom();
        header.center.applyOptions(options);
        listener.onEditorStateChanged();
    }

    private FrameLayout buildEditorOverlay(String hint, boolean withTrash,
            Runnable onPlus) {
        return buildEditorOverlay(hint, withTrash, onPlus, false);
    }

    private FrameLayout buildEditorOverlay(String hint, boolean withTrash,
            Runnable onPlus, boolean bottomEditor) {
        Context context = getContext();
        FrameLayout overlay = new FrameLayout(context) {
            @Override public boolean onTouchEvent(MotionEvent event) {
                return handleEditorTouch(event);
            }
        };
        boolean ballEditor = bottomEditor && header.ballMode;
        overlay.setBackgroundColor(ballEditor ? 0x1a000000 : 0x40000000);
        overlay.setClickable(true);
        if (ballEditor) return buildBallEditorOverlay(overlay, onPlus);
        TextView hintView = new TextView(context);
        if (hint == null || hint.isEmpty()) hintView.setVisibility(View.GONE);
        hintView.setText(hint);
        hintView.setTextSize(13);
        hintView.setTextColor(0xffffffff);
        hintView.setGravity(Gravity.CENTER);
        hintView.setBackground(HyperOsStyle.popupGlass(context, 20f));
        int pad = MiStepBarCustom.dp(context, 14);
        hintView.setPadding(pad, MiStepBarCustom.dp(context, 9), pad,
                MiStepBarCustom.dp(context, 9));
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(-2, -2,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        hp.topMargin = MiStepBarCustom.dp(context, 64);
        overlay.addView(hintView, hp);
        // Bottom editor: controls sit just above the bottom pill at normal
        // size. Top editor: the bubble row drops to the bottom edge of
        // the top window (flush, 6dp inset) so it covers the app rail
        // band instead of the widgets being edited.
        int btnGravity = bottomEditor ? Gravity.BOTTOM : Gravity.TOP;
        int topBubbleMargin = MiStepBarCustom.dp(context, 110);
        if (!bottomEditor && overlayHost != null && getHeight() > 0) {
            int[] barLoc = new int[2];
            int[] hostLoc = new int[2];
            getLocationOnScreen(barLoc);
            overlayHost.getLocationOnScreen(hostLoc);
            // Dropped below the top window's bottom edge (v1.0.53,
            // user: move the three bubbles further down) so they
            // clear the app rail instead of covering it.
            topBubbleMargin = Math.max(MiStepBarCustom.dp(context, 16),
                    barLoc[1] + Math.round(getHeight() * getScaleY())
                            - hostLoc[1]
                            - MiStepBarCustom.dp(context, 44)
                            + MiStepBarCustom.dp(context, 20));
        }
        TextView plus = editorRoundButton("＋", "添加");
        plus.setTextSize(18);
        plus.setOnClickListener(v -> onPlus.run());
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(
                MiStepBarCustom.dp(context, 44), MiStepBarCustom.dp(context, 44),
                btnGravity | Gravity.END);
        if (bottomEditor) pp.bottomMargin = MiStepBarCustom.dp(context, 68);
        else pp.topMargin = topBubbleMargin;
        pp.rightMargin = MiStepBarCustom.dp(context, 16);
        overlay.addView(plus, pp);
        TextView done = editorRoundButton("完成", "完成并保存");
        done.setTextSize(13);
        done.setOnClickListener(v -> closeEditors(true));
        FrameLayout.LayoutParams dp2 = new FrameLayout.LayoutParams(
                MiStepBarCustom.dp(context, 56), MiStepBarCustom.dp(context, 44),
                btnGravity | Gravity.START);
        if (bottomEditor) dp2.bottomMargin = MiStepBarCustom.dp(context, 68);
        else dp2.topMargin = topBubbleMargin;
        dp2.leftMargin = MiStepBarCustom.dp(context, 16);
        overlay.addView(done, dp2);
        // Restore-defaults entry lives in the editor itself, split
        // per bar (v1.0.50): bottom editor resets only the bottom
        // bar + centre, top editor only the grid being edited.
        // Two taps confirm.
        boolean sideEditor = !bottomEditor && editGrid == sideGrid;
        boolean musicEditor = !bottomEditor && editGrid == musicGrid;
        String resetLabel = bottomEditor ? "恢复底栏默认"
                : musicEditor ? "恢复音乐页默认"
                : sideEditor ? "恢复副页默认" : "恢复顶栏默认";
        TextView reset = editorRoundButton(resetLabel, resetLabel + "布局");
        reset.setTextSize(13);
        boolean[] resetArmed = {false};
        reset.setOnClickListener(v -> {
            if (!resetArmed[0]) {
                resetArmed[0] = true;
                reset.setText("再点确认恢复");
                return;
            }
            if (bottomEditor) {
                saveOptions(options.withBottomReset());
                editDisplayOrder = null;
            } else if (musicEditor) {
                saveOptions(options.withMusicReset());
                musicGrid.setWidgets(BarCustomPolicy.parseTopMusic(
                        options.topWidgetsMusic));
            } else if (sideEditor) {
                saveOptions(options.withSideReset());
                sideGrid.setWidgets(BarCustomPolicy.parseTopSide(
                        options.topWidgetsSide));
            } else {
                saveOptions(options.withTopReset());
                topGrid.setWidgets(BarCustomPolicy.parseTop(
                        options.topWidgets));
            }
            finishEdit();
            Toast.makeText(getContext(), resetLabel.replace("恢复", "")
                            + "已恢复默认",
                    Toast.LENGTH_SHORT).show();
        });
        FrameLayout.LayoutParams rp = new FrameLayout.LayoutParams(
                MiStepBarCustom.dp(context, 120), MiStepBarCustom.dp(context, 44),
                btnGravity | Gravity.CENTER_HORIZONTAL);
        if (bottomEditor) rp.bottomMargin = MiStepBarCustom.dp(context, 120);
        else rp.topMargin = topBubbleMargin;
        overlay.addView(reset, rp);
        if (withTrash) {
            TextView trash = editorRoundButton("🗑 删除", "拖到这里删除");
            trash.setTextSize(15);
            trash.setTag("trash");
            FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(
                    MiStepBarCustom.dp(context, 104), MiStepBarCustom.dp(context, 44),
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            tp.bottomMargin = MiStepBarCustom.dp(context, 68);
            overlay.addView(trash, tp);
        }
        return overlay;
    }

    /** 1000431 editor menu follows the capsule: one bar above it
     *  (below when above lacks room), theme/alpha follow capsule. */
    private FrameLayout buildBallEditorOverlay(FrameLayout overlay,
            Runnable onPlus) {
        Context context = getContext();
        float density = context.getResources().getDisplayMetrics().density;
        int textColor = capsuleDarkGlass ? 0xffffffff : 0xff232833;
        android.widget.LinearLayout menu =
                new android.widget.LinearLayout(context);
        menu.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        menu.setGravity(Gravity.CENTER_VERTICAL);
        int menuH = MiStepBarCustom.dp(context, 52);
        menu.setBackground(HyperOsStyle.capsuleGlass(menuH / 2f,
                Math.max(1, MiStepBarCustom.dp(context, 1)),
                capsuleDarkGlass, capsuleAlphaPercent));
        menu.setPadding(MiStepBarCustom.dp(context, 6), 0,
                MiStepBarCustom.dp(context, 6), 0);
        TextView done = ballEditorButton("完成", "完成并保存", 13, textColor);
        done.setOnClickListener(v -> closeEditors(true));
        menu.addView(done, new android.widget.LinearLayout.LayoutParams(
                MiStepBarCustom.dp(context, 56), -1));
        TextView reset = ballEditorButton("恢复底栏默认", "恢复底栏默认布局",
                13, textColor);
        boolean[] resetArmed = {false};
        reset.setOnClickListener(v -> {
            if (!resetArmed[0]) {
                resetArmed[0] = true;
                reset.setText("再点确认恢复");
                return;
            }
            saveOptions(options.withBottomReset());
            editDisplayOrder = null;
            finishEdit();
            Toast.makeText(getContext(), "底栏已恢复默认",
                    Toast.LENGTH_SHORT).show();
        });
        menu.addView(reset, new android.widget.LinearLayout.LayoutParams(
                MiStepBarCustom.dp(context, 124), -1));
        TextView trash = ballEditorButton("🗑 删除", "拖到这里删除", 15,
                textColor);
        trash.setTag("trash");
        menu.addView(trash, new android.widget.LinearLayout.LayoutParams(
                MiStepBarCustom.dp(context, 104), -1));
        TextView plus = ballEditorButton("＋", "添加", 18, textColor);
        plus.setOnClickListener(v -> onPlus.run());
        menu.addView(plus, new android.widget.LinearLayout.LayoutParams(
                MiStepBarCustom.dp(context, 48), -1));
        int menuW = MiStepBarCustom.dp(context, 344);
        int screenW = context.getResources().getDisplayMetrics().widthPixels;
        int screenH = context.getResources().getDisplayMetrics().heightPixels;
        menuW = Math.min(menuW, screenW - MiStepBarCustom.dp(context, 32));
        final int menuWFinal = menuW;
        int[] headerLoc = new int[2];
        int[] hostLoc = new int[2];
        header.getLocationOnScreen(headerLoc);
        if (overlayHost != null) overlayHost.getLocationOnScreen(hostLoc);
        int hostH = overlayHost != null && overlayHost.getHeight() > 0
                ? overlayHost.getHeight() : screenH;
        int capsuleTop = headerLoc[1] - hostLoc[1];
        int capsuleBottom = capsuleTop + Math.max(1, header.getHeight());
        int top = FloatingBallPolicy.editorMenuTop(capsuleTop,
                capsuleBottom, menuH, hostH, density);
        // 1000437: editor menu centred on screen, same centre as
        // the capsule popup while editing.
        int hostW = overlayHost != null && overlayHost.getWidth() > 0
                ? overlayHost.getWidth() : screenW;
        int left = FloatingBallPolicy.centeredLeft(hostW, menuW);
        FrameLayout.LayoutParams mp =
                new FrameLayout.LayoutParams(menuW, menuH);
        mp.leftMargin = left;
        mp.topMargin = top;
        // Same layer as the capsule popup, above ball (12dp)
        // and capsule (0) inside the 2017 window; no shadow.
        menu.setElevation(24f * density);
        menu.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view,
                    android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(),
                        view.getHeight(), view.getHeight() / 2f);
                outline.setAlpha(0f);
            }
        });
        editorMenuView = menu;
        overlay.addView(menu, mp);
        // Re-anchor once laid out (first frame header may be stale).
        overlay.post(() -> {
            int[] hLoc = new int[2];
            int[] oLoc = new int[2];
            header.getLocationOnScreen(hLoc);
            if (overlayHost != null) overlayHost.getLocationOnScreen(oLoc);
            if (header.getHeight() <= 0) return;
            int cTop = hLoc[1] - oLoc[1];
            int hH = overlayHost != null && overlayHost.getHeight() > 0
                    ? overlayHost.getHeight() : screenH;
            mp.topMargin = FloatingBallPolicy.editorMenuTop(cTop,
                    cTop + header.getHeight(), menuH, hH, density);
            int hW = overlayHost != null && overlayHost.getWidth() > 0
                    ? overlayHost.getWidth() : screenW;
            mp.leftMargin = FloatingBallPolicy.centeredLeft(
                    hW, menuWFinal);
            menu.setLayoutParams(mp);
            listener.onEditorStateChanged();
        });
        return overlay;
    }

    private TextView ballEditorButton(String text, String description,
            int sp, int textColor) {
        TextView view = new TextView(getContext());
        view.setText(text);
        view.setTextSize(sp);
        view.setTextColor(textColor);
        view.setGravity(Gravity.CENTER);
        view.setContentDescription(description);
        view.setClickable(true);
        return view;
    }

    private TextView editorRoundButton(String text, String description) {
        TextView view = new TextView(getContext());
        view.setText(text);
        view.setTextSize(22);
        view.setTextColor(HyperOsStyle.textPrimary(getContext()));
        view.setGravity(Gravity.CENTER);
        view.setBackground(HyperOsStyle.popupGlass(getContext(), 26f));
        view.setContentDescription(description);
        view.setClickable(true);
        return view;
    }

    private void showEditorOverlay(FrameLayout overlay) {
        if (overlayHost == null) {
            Toast.makeText(getContext(), "编辑器暂时打不开", Toast.LENGTH_SHORT).show();
            editMode = 0;
            return;
        }
        editorOverlay = overlay;
        MiStepBarCustom.editorOpen = true;
        overlayHost.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        overlay.bringToFront();
        // Ball editor menu bar moves into the 2017 ball overlay
        // (same level as the capsule popup); both windows are
        // fullscreen at 0,0 so margins carry over unchanged.
        if (editMode == 1 && header.ballMode
                && ballOverlayHost != null && editorMenuView != null
                && editorMenuView.getParent() == overlay) {
            android.view.ViewGroup.LayoutParams mp =
                    editorMenuView.getLayoutParams();
            overlay.removeView(editorMenuView);
            ballOverlayHost.addView(editorMenuView, mp);
            editorMenuView.bringToFront();
        }
        listener.onEditorStateChanged();
    }

    /** Tell system_server (HostEntry) the top editor bubbles are
     *  up, so it may raise the host above the main status bar ONLY
     *  then. Raising it for the whole workspace session (v1.0.58)
     *  garbled the main window and cropped the keyboard. The
     *  timestamp lets the server ignore a flag stranded by a
     *  SystemUI death. */
    private void publishTopEditor(boolean open) {
        try {
            android.provider.Settings.Global.putString(
                    getContext().getContentResolver(), "mistep_top_editor",
                    open ? "1:" + System.currentTimeMillis() : "0");
        } catch (Throwable ignored) { }
    }

    private void enterBottomEdit() {
        if (editMode != 0 || tabletHeader != null) return;
        editMode = 1;
        editDisplayOrder = header.visibleDisplayOrder();
        header.rebuildBottom();
        header.startJiggle();
        // No hint line: drag/delete/add are conventional, same as top editor.
        showEditorOverlay(buildEditorOverlay("", true,
                this::showBottomLibrary, true));
        if (editMode == 0) header.stopJiggle();
    }

    private void enterTopEdit(MiStepTopGrid grid) {
        if (editMode != 0 || tabletHeader != null) return;
        // Main grid edit returns to the main page; side page edit
        // stays on the side page (no resetPager).
        if (grid == topGrid) resetPager();
        editGrid = grid;
        editMode = 2;
        publishTopEditor(true);
        grid.setEditing(true);
        // No hint line on the top editor: only ＋添加 and 完成.
        showEditorOverlay(buildEditorOverlay("", false,
                this::showTopLibrary));
        if (editMode == 0) grid.setEditing(false);
    }

    /** Grid owning a widget instance (main or side). */
    private MiStepTopGrid gridOf(BarCustomPolicy.Widget widget) {
        for (BarCustomPolicy.Widget w : musicGrid.widgets())
            if (w == widget) return musicGrid;
        for (BarCustomPolicy.Widget w : sideGrid.widgets())
            if (w == widget) return sideGrid;
        return topGrid;
    }

    private void saveBothGrids() {
        saveOptions(options
                .withTopWidgets(
                        BarCustomPolicy.serializeTop(topGrid.widgets()))
                .withTopWidgetsSide(
                        BarCustomPolicy.serializeTop(sideGrid.widgets()))
                .withTopWidgetsMusic(
                        BarCustomPolicy.serializeTop(musicGrid.widgets())));
    }

    // Editor drag state.
    private String dragToolId;
    private float dragGrabDx, dragGrabDy, downRawX, downRawY;
    private boolean dragMoved;
    private BarCustomPolicy.Widget dragWidget;
    private int dragWidgetStartX, dragWidgetStartY, dragStartCellX, dragStartCellY;
    private int dragWidgetStartW, dragWidgetStartH;
    private float dragStartRawX, dragStartRawY;
    private int dragMode; // 0 move, 1 resize, 2 delete-tap, 3 tap-config
    // 1000451 drag-onto-widget swap: candidate target under the
    // dragged widget's centre, plus its highlight frame on the
    // editor overlay (grid views are not reachable from here).
    private BarCustomPolicy.Widget swapTarget;
    private View swapHighlight;
    private float editorLastRawX, editorLastRawY;
    private boolean editorScrollCandidate;

    boolean handleEditorTouch(MotionEvent event) {
        float rawX = event.getRawX(), rawY = event.getRawY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downRawX = rawX; downRawY = rawY; dragMoved = false;
                editorLastRawX = rawX; editorLastRawY = rawY;
                editorScrollCandidate = false;
                if (editMode == 1) {
                    beginBottomDrag(rawX, rawY);
                    // 1000436: a swipe starting on capsule glass
                    // (not on an icon) scrolls the tool row so rear
                    // icons can be reached while editing.
                    if (dragToolId == null && header.ballMode
                            && header.getWidth() > 0) {
                        int[] loc = new int[2];
                        header.getLocationOnScreen(loc);
                        editorScrollCandidate = rawX >= loc[0]
                                && rawX < loc[0] + header.getWidth()
                                && rawY >= loc[1]
                                && rawY < loc[1] + header.getHeight();
                    }
                }
                else if (editMode == 2) beginTopDrag(rawX, rawY);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(rawX - downRawX) + Math.abs(rawY - downRawY)
                        > MiStepBarCustom.dp(getContext(), 8)) dragMoved = true;
                if (editMode == 1 && editorScrollCandidate
                        && dragToolId == null) {
                    float dx = rawX - editorLastRawX;
                    float dy = rawY - editorLastRawY;
                    if (Math.abs(dx) > Math.abs(dy)
                            && scrollCapsuleBy(dx)) dragMoved = true;
                } else if (editMode == 1) moveBottomDrag(rawX, rawY);
                else if (editMode == 2) moveTopDrag(rawX, rawY);
                editorLastRawX = rawX; editorLastRawY = rawY;
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                boolean cancelled =
                        event.getActionMasked() == MotionEvent.ACTION_CANCEL;
                boolean hadDrag = dragToolId != null || dragWidget != null;
                if (editMode == 1) endBottomDrag(rawX, rawY, cancelled);
                else if (editMode == 2) endTopDrag(cancelled);
                if (!cancelled && !dragMoved && !hadDrag) {
                    // Blank tap saves and exits, except in the pill
                    // band where a missed grab must not close the editor.
                    boolean inPillBand = false;
                    if (editMode == 1 && header.getWidth() > 0) {
                        int[] loc = new int[2];
                        header.getLocationOnScreen(loc);
                        int pad = MiStepBarCustom.dp(getContext(),
                                headerVertical() ? 36 : 112);
                        inPillBand = rawX >= loc[0] - pad
                                && rawX <= loc[0] + header.getWidth() + pad
                                && rawY >= loc[1] - pad
                                && rawY <= loc[1] + header.getHeight() + pad;
                    }
                    if (!inPillBand) closeEditors(true);
                }
                dragToolId = null;
                dragWidget = null;
                editorScrollCandidate = false;
                return true;
            default:
                return true;
        }
    }

    // Cached slot geometry for the active bottom drag: slot screen
    // lefts/centres by position, layout screen left per button
    // instance. Reorder during drag only translates buttons (FLIP);
    // the single rebuild happens at drag end.
    private float[] dragSlotLeft, dragSlotCenter, dragButtonLeft;
    private float[] dragSlotTopArr, dragSlotCenterY;
    private float dragSlotTop;
    // 1000427: vertical side-dock editor drags along Y instead.
    private boolean dragVertical;
    private float[] dragButtonTop;

    private void beginBottomDrag(float rawX, float rawY) {
        dragToolId = null;
        // Long-press grab runs right after enterBottomEdit rebuilt
        // the buttons; force one layout pass so slot geometry is
        // real instead of zero-sized new instances.
        if (header.getWidth() > 0 && header.buttons.length > 0
                && header.buttons[0].getWidth() == 0) {
            header.measure(
                    View.MeasureSpec.makeMeasureSpec(header.getWidth(),
                            View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(header.getHeight(),
                            View.MeasureSpec.EXACTLY));
            header.layout(header.getLeft(), header.getTop(),
                    header.getRight(), header.getBottom());
        }
        // Enlarged grab zone (v1.0.61, doubled): nearest button
        // within a generous band around the pill -- well past the
        // pill border on every side, like top-grid widgets -- so
        // long-press drag is easy to start and re-grab in edit mode.
        dragVertical = headerVertical();
        // 1000436 ball capsule: grab only near an actual icon, so
        // a swipe on capsule glass scrolls instead of grabbing the
        // nearest tool from far away. Old pill keeps its wide zone.
        int padX = MiStepBarCustom.dp(getContext(),
                header.ballMode ? 6 : dragVertical ? 96 : 36);
        int padTop = MiStepBarCustom.dp(getContext(),
                header.ballMode ? 12 : dragVertical ? 36 : 96);
        int padBottom = MiStepBarCustom.dp(getContext(),
                header.ballMode ? 12 : dragVertical ? 36 : 48);
        int[] loc = new int[2];
        int best = -1;
        float bestDist = Float.MAX_VALUE;
        int bestLeft = 0, bestTop = 0;
        dragSlotLeft = new float[header.buttons.length];
        dragSlotCenter = new float[header.buttons.length];
        dragSlotTopArr = new float[header.buttons.length];
        dragSlotCenterY = new float[header.buttons.length];
        dragButtonLeft = new float[header.buttons.length];
        dragButtonTop = new float[header.buttons.length];
        for (int i = 0; i < header.buttons.length; i++) {
            MiStepIconButton button = header.buttons[i];
            button.getLocationOnScreen(loc);
            float layoutLeft = loc[0] - button.getTranslationX();
            float layoutTop = loc[1] - button.getTranslationY();
            dragButtonLeft[i] = layoutLeft;
            dragButtonTop[i] = layoutTop;
            // Slot axis: X for the bottom pill, Y for the side dock.
            dragSlotLeft[i] = dragVertical ? layoutTop : layoutLeft;
            dragSlotCenter[i] = dragVertical
                    ? layoutTop + button.getHeight() / 2f
                    : layoutLeft + button.getWidth() / 2f;
            dragSlotTopArr[i] = layoutTop;
            dragSlotCenterY[i] = layoutTop + button.getHeight() / 2f;
            dragSlotTop = layoutTop;
            if (button.getVisibility() != View.VISIBLE) continue;
            if (rawX < loc[0] - padX
                    || rawX >= loc[0] + button.getWidth() + padX
                    || rawY < loc[1] - padTop
                    || rawY >= loc[1] + button.getHeight() + padBottom)
                continue;
            float dist = header.ballMode
                    ? (float) Math.hypot(rawX - (layoutLeft
                            + button.getWidth() / 2f),
                            rawY - dragSlotCenterY[i])
                    : Math.abs((dragVertical ? rawY : rawX)
                            - dragSlotCenter[i]);
            if (dist < bestDist) {
                bestDist = dist;
                best = i;
                bestLeft = loc[0];
                bestTop = loc[1];
            }
        }
        if (best < 0) return;
        MiStepIconButton button = header.buttons[best];
        dragToolId = header.buttonToolIds.get(best);
        // Keep the real grab offset: the icon must not jump to
        // centre itself under the finger.
        dragGrabDx = Math.max(0f, Math.min(button.getWidth(),
                rawX - bestLeft));
        dragGrabDy = Math.max(0f, Math.min(button.getHeight(),
                rawY - bestTop));
        header.stopJiggleKeepTransforms();
        button.setVisibility(View.VISIBLE);
        button.animate().cancel();
        button.setRotation(0f);
        button.setScaleX(1.35f);
        button.setScaleY(1.35f);
        button.bringToFront();
        header.center.bringToFront();
    }

    private boolean overTrash(float rawX, float rawY, boolean expand) {
        if (editorOverlay == null) return false;
        View trash = editorOverlay.findViewWithTag("trash");
        if (trash == null) return false;
        int[] loc = new int[2];
        trash.getLocationOnScreen(loc);
        int padX = expand ? MiStepBarCustom.dp(getContext(), 24) : 0;
        int padY = expand ? MiStepBarCustom.dp(getContext(), 16) : 0;
        return rawX >= loc[0] - padX
                && rawX < loc[0] + trash.getWidth() + padX
                && rawY >= loc[1] - padY
                && rawY < loc[1] + trash.getHeight() + padY;
    }

    private void moveBottomDrag(float rawX, float rawY) {
        if (dragToolId == null || editDisplayOrder == null
                || dragSlotCenter == null) return;
        // 1000436: dragging a tool to the capsule edge auto-scrolls
        // the row, so rear positions are reachable in one drag.
        if (header.ballMode && !dragVertical && header.getWidth() > 0) {
            int[] loc = new int[2];
            header.getLocationOnScreen(loc);
            int zone = MiStepBarCustom.dp(getContext(), 48);
            int step = MiStepBarCustom.dp(getContext(), 14);
            int before = header.hScroll;
            if (rawX < loc[0] + zone) scrollCapsuleBy(step);
            else if (rawX > loc[0] + header.getWidth() - zone)
                scrollCapsuleBy(-step);
            int delta = header.hScroll - before;
            if (delta != 0) {
                for (int i = 0; i < dragSlotLeft.length; i++) {
                    dragSlotLeft[i] -= delta;
                    dragSlotCenter[i] -= delta;
                    dragButtonLeft[i] -= delta;
                }
                header.requestLayout();
            }
        }
        int index = editDisplayOrder.indexOf(dragToolId);
        if (index < 0 || index >= header.buttons.length) return;
        // Button instances never rebuild mid-drag; the dragged one
        // is whichever instance carries the tool id.
        int instance = header.buttonToolIds.indexOf(dragToolId);
        if (instance < 0) return;
        MiStepIconButton button = header.buttons[instance];
        button.setVisibility(View.VISIBLE);
        button.setTranslationX(rawX - dragGrabDx - dragButtonLeft[instance]);
        button.setTranslationY(rawY - dragGrabDy
                - (dragButtonTop != null
                        ? dragButtonTop[instance] : dragSlotTop));
        if (editorOverlay != null) {
            View trash = editorOverlay.findViewWithTag("trash");
            if (trash != null) {
                boolean over = overTrash(rawX, rawY, true);
                float scale = over ? 1.18f : 1f;
                if (trash.getScaleX() != scale) {
                    trash.setScaleX(scale);
                    trash.setScaleY(scale);
                }
            }
        }
        // Live reorder with hysteresis against cached slot centres,
        // so the order cannot flip-flop on a boundary.
        float centre = dragVertical
                ? rawY - dragGrabDy + button.getHeight() / 2f
                : rawX - dragGrabDx + button.getWidth() / 2f;
        float hysteresis = MiStepBarCustom.dp(getContext(), 5);
        int target = index;
        if (header.ballMode && dragSlotCenterY != null) {
            // 1000438 multi-row capsule: nearest slot centre (2D).
            float centreY = rawY - dragGrabDy + button.getHeight() / 2f;
            float bestDist = Float.MAX_VALUE;
            for (int i = 0; i < dragSlotCenter.length; i++) {
                float d = (centre - (dragSlotLeft[i]
                                + button.getWidth() / 2f))
                        * (centre - (dragSlotLeft[i]
                                + button.getWidth() / 2f))
                        + (centreY - dragSlotCenterY[i])
                        * (centreY - dragSlotCenterY[i]);
                if (d < bestDist) { bestDist = d; target = i; }
            }
        } else {
            while (target + 1 < dragSlotCenter.length
                    && centre > dragSlotCenter[target + 1] + hysteresis)
                target++;
            while (target - 1 >= 0
                    && centre < dragSlotCenter[target - 1] - hysteresis)
                target--;
        }
        if (target == index) return;
        editDisplayOrder = BarCustomPolicy.moveBottom(
                editDisplayOrder, index, target);
        // FLIP: displaced buttons slide to their new slot; layout
        // itself is untouched until drag end.
        for (int i = 0; i < header.buttons.length; i++) {
            if (i == instance) continue;
            int position = editDisplayOrder.indexOf(
                    header.buttonToolIds.get(i));
            if (position < 0 || position >= dragSlotLeft.length) continue;
            MiStepIconButton other = header.buttons[i];
            other.animate().cancel();
            other.setRotation(0f);
            if (dragVertical) {
                float want = dragSlotLeft[position]
                        - (dragButtonTop != null ? dragButtonTop[i] : dragSlotTop);
                other.animate().translationY(want).setDuration(150).start();
            } else if (header.ballMode && dragSlotTopArr != null) {
                other.animate()
                        .translationX(dragSlotLeft[position]
                                - dragButtonLeft[i])
                        .translationY(dragSlotTopArr[position]
                                - dragButtonTop[i])
                        .setDuration(150).start();
            } else {
                float want = dragSlotLeft[position] - dragButtonLeft[i];
                other.animate().translationX(want).setDuration(150).start();
            }
        }
    }

    private void endBottomDrag(float rawX, float rawY, boolean cancelled) {
        if (dragToolId == null || editDisplayOrder == null) return;
        String toolId = dragToolId;
        dragToolId = null;
        dragSlotLeft = dragSlotCenter = dragButtonLeft = null;
        dragSlotTopArr = dragSlotCenterY = null;
        dragButtonTop = null;
        if (editorOverlay != null) {
            View trash = editorOverlay.findViewWithTag("trash");
            if (trash != null) {
                trash.setScaleX(1f);
                trash.setScaleY(1f);
            }
        }
        if (!cancelled && overTrash(rawX, rawY, true)) {
            editDisplayOrder.remove(toolId);
            Toast.makeText(getContext(),
                    "已删除" + BarCustomPolicy.bottomLabel(toolId),
                    Toast.LENGTH_SHORT).show();
        }
        header.rebuildBottom();
        header.startJiggle();
    }

    /**
     * Hot zones (v1.0.47): delete badge top-right, resize handle
     * bottom-right, split by the widget midline so the two zones can
     * never overlap, however small the widget is shrunk. Each corner
     * zone is 48dp square centred on its corner, extending outside
     * the widget, so a shrunken widget's handle stays grabbable and
     * can be dragged back out. Corner zones win over widget bodies
     * (including a neighbour's body); bodies get an 8dp grab margin.
     */
    private void beginTopDrag(float rawX, float rawY) {
        dragWidget = null;
        dragMode = 0;
        clearSwapHighlight();
        swapTarget = null;
        dragStartRawX = rawX;
        dragStartRawY = rawY;
        // Corner zones reach 24dp outside the widget (grabbable
        // when shrunk) but only the badge's own 13dp inside, so
        // the rest of the body stays a move handle.
        int half = MiStepBarCustom.dp(getContext(), 24);
        int halfIn = MiStepBarCustom.dp(getContext(), 18); // 1000431 bigger hot zone
        int bodyPad = MiStepBarCustom.dp(getContext(), 8);
        BarCustomPolicy.Widget cornerWidget = null;
        int cornerMode = 0;
        float cornerDist = Float.MAX_VALUE;
        BarCustomPolicy.Widget bodyWidget = null;
        boolean bodyInside = false;
        long bodyArea = Long.MAX_VALUE;
        for (BarCustomPolicy.Widget widget : editGrid.widgets()) {
            int[] rect = editGrid.widgetScreenRect(widget);
            if (rect == null) continue;
            float midY = (rect[1] + rect[3]) / 2f;
            boolean cornerX = rawX >= rect[2] - halfIn
                    && rawX < rect[2] + half;
            if (cornerX && rawY >= rect[1] - half && rawY < midY
                    && rawY < rect[1] + halfIn) {
                float dist = dist2(rawX, rawY, rect[2], rect[1]);
                if (dist < cornerDist) {
                    cornerDist = dist;
                    cornerWidget = widget;
                    cornerMode = 2;
                }
            }
            if (cornerX && rawY >= midY && rawY >= rect[3] - halfIn
                    && rawY < rect[3] + half) {
                float dist = dist2(rawX, rawY, rect[2], rect[3]);
                if (dist < cornerDist) {
                    cornerDist = dist;
                    cornerWidget = widget;
                    cornerMode = 1;
                }
            }
            boolean inside = rawX >= rect[0] && rawX < rect[2]
                    && rawY >= rect[1] && rawY < rect[3];
            boolean near = rawX >= rect[0] - bodyPad
                    && rawX < rect[2] + bodyPad
                    && rawY >= rect[1] - bodyPad
                    && rawY < rect[3] + bodyPad;
            if (near) {
                long area = (long) (rect[2] - rect[0]) * (rect[3] - rect[1]);
                if (bodyWidget == null || (inside && !bodyInside)
                        || (inside == bodyInside && area < bodyArea)) {
                    bodyWidget = widget;
                    bodyInside = inside;
                    bodyArea = area;
                }
            }
        }
        BarCustomPolicy.Widget chosen =
                cornerWidget != null ? cornerWidget : bodyWidget;
        if (chosen == null) return;
        dragWidget = chosen;
        dragWidgetStartX = chosen.x;
        dragWidgetStartY = chosen.y;
        dragWidgetStartW = chosen.w;
        dragWidgetStartH = chosen.h;
        int[] rect = editGrid.widgetScreenRect(chosen);
        dragStartCellX = Math.round((rawX - rect[0]) / editGrid.cellWidthPx());
        dragStartCellY = Math.round((rawY - rect[1]) / editGrid.cellHeightPx());
        if (cornerWidget != null) dragMode = cornerMode;
        else dragMode = bodyInside ? 3 : 0;
    }

    private static float dist2(float x, float y, float cx, float cy) {
        float dx = x - cx, dy = y - cy;
        return dx * dx + dy * dy;
    }

    private void moveTopDrag(float rawX, float rawY) {
        if (dragWidget == null || !dragMoved) return;
        if (dragMode == 3) dragMode = 0;
        if (dragMode == 2) return;
        float cellW = editGrid.cellWidthPx(), cellH = editGrid.cellHeightPx();
        if (dragMode == 1) {
            // Delta-based from the grab point: grabbing the enlarged
            // handle outside a shrunken widget does not jump its size.
            int wantW = dragWidgetStartW
                    + Math.round((rawX - dragStartRawX) / cellW);
            int wantH = dragWidgetStartH
                    + Math.round((rawY - dragStartRawY) / cellH);
            List<BarCustomPolicy.Widget> others =
                    new ArrayList<>(editGrid.widgets());
            others.remove(dragWidget);
            int[] size = BarCustomPolicy.resizeToward(
                    others, dragWidget, editGrid.columns(), wantW, wantH);
            if (dragWidget.w != size[0] || dragWidget.h != size[1]) {
                dragWidget.w = size[0];
                dragWidget.h = size[1];
                editGrid.requestLayout();
            }
            return;
        }
        // Delta-based from the grab point, like resize: absolute
        // positioning made the grab offset unreachable, so a widget
        // grabbed away from its left edge could never reach x=0
        // (the finger would have to leave the grid). The badges
        // float outside and occupy no cells; the body alone counts.
        int cellX = dragWidgetStartX
                + Math.round((rawX - dragStartRawX) / cellW);
        int cellY = dragWidgetStartY
                + Math.round((rawY - dragStartRawY) / cellH);
        // Snap flush: within one cell of an edge counts as the edge,
        // so the last cells are reachable without dragging the finger
        // past the grid (right-edge widgets read as stuck short).
        int maxX = editGrid.columns() - dragWidget.w;
        int maxY = BarCustomPolicy.GRID_ROWS - dragWidget.h;
        cellX = BarCustomPolicy.snapCell(cellX, maxX);
        cellY = BarCustomPolicy.snapCell(cellY, maxY);
        // 1000451: centre over another swappable widget arms a
        // swap on release; the normal slide below still runs, so
        // dragging the centre back out cancels into a plain move.
        updateSwapTarget(cellX, cellY);
        List<BarCustomPolicy.Widget> others = new ArrayList<>(editGrid.widgets());
        others.remove(dragWidget);
        // 1000446: cell-by-cell toward target, vertical axis
        // not eaten by horizontal slide (left/right-only bug).
        int[] at = BarCustomPolicy.dragStepToward(
                others, dragWidget, editGrid.columns(), cellX, cellY);
        if (dragWidget.x != at[0] || dragWidget.y != at[1]) {
            dragWidget.x = at[0];
            dragWidget.y = at[1];
            editGrid.requestLayout();
        }
    }

    private void endTopDrag(boolean cancelled) {
        BarCustomPolicy.Widget target = swapTarget;
        clearSwapHighlight();
        swapTarget = null;
        if (dragWidget == null) return;
        if (cancelled) {
            dragWidget.x = dragWidgetStartX;
            dragWidget.y = dragWidgetStartY;
            dragWidget.w = dragWidgetStartW;
            dragWidget.h = dragWidgetStartH;
            editGrid.requestLayout();
            return;
        }
        if (!dragMoved && dragMode == 2) {
            editGrid.widgets().remove(dragWidget);
            editGrid.setWidgets(editGrid.widgets());
            editGrid.setEditing(true);
            Toast.makeText(getContext(),
                    "已删除" + BarCustomPolicy.topLabel(dragWidget.type),
                    Toast.LENGTH_SHORT).show();
        } else if (!dragMoved && dragMode == 3) {
            showWidgetConfig(dragWidget);
        } else if (dragMoved && dragMode == 0 && target != null
                && target != dragWidget
                && editGrid.widgets().contains(target)) {
            performSwap(target);
        }
    }

    /** 1000451 swap arming: the dragged widget's centre (at its
     *  wanted cell) inside another widget that can trade places.
     *  Smallest such widget wins if rects ever overlap. */
    private void updateSwapTarget(int cellX, int cellY) {
        float centreX = cellX + dragWidgetStartW / 2f;
        float centreY = cellY + dragWidgetStartH / 2f;
        BarCustomPolicy.Widget found = null;
        long bestArea = Long.MAX_VALUE;
        for (BarCustomPolicy.Widget widget : editGrid.widgets()) {
            if (widget == dragWidget) continue;
            if (centreX < widget.x || centreX >= widget.x + widget.w
                    || centreY < widget.y
                    || centreY >= widget.y + widget.h) continue;
            long area = (long) widget.w * widget.h;
            if (area < bestArea) {
                bestArea = area;
                found = widget;
            }
        }
        if (found != null && !swappableWith(found)) found = null;
        if (found == swapTarget) return;
        swapTarget = found;
        showSwapHighlight();
    }

    /** Trade places keeping each widget's own size: valid when
     *  both swapped rects stay in bounds and clear every other
     *  widget (and each other). Judged from the drag-start rect,
     *  not wherever the slide has carried the widget meanwhile. */
    private boolean swapKeepsSizes(BarCustomPolicy.Widget target) {
        BarCustomPolicy.Widget dragAt = dragWidget.copy();
        dragAt.x = target.x;
        dragAt.y = target.y;
        dragAt.w = dragWidgetStartW;
        dragAt.h = dragWidgetStartH;
        BarCustomPolicy.Widget targetAt = target.copy();
        targetAt.x = dragWidgetStartX;
        targetAt.y = dragWidgetStartY;
        int cols = editGrid.columns();
        if (!dragAt.inside(cols) || !targetAt.inside(cols)
                || dragAt.overlaps(targetAt)) return false;
        for (BarCustomPolicy.Widget other : editGrid.widgets()) {
            if (other == dragWidget || other == target) continue;
            if (dragAt.overlaps(other) || targetAt.overlaps(other))
                return false;
        }
        return true;
    }

    /** Fallback trade: exchange the full rects (x/y/w/h). The two
     *  rects were both valid, so geometry always works; only the
     *  per-type size floors can veto it. */
    private boolean swapFullRectOk(BarCustomPolicy.Widget target) {
        return target.w >= BarCustomPolicy.topMinWidth(dragWidget.type)
                && target.h >= BarCustomPolicy.topMinHeight(dragWidget.type)
                && dragWidgetStartW
                        >= BarCustomPolicy.topMinWidth(target.type)
                && dragWidgetStartH
                        >= BarCustomPolicy.topMinHeight(target.type);
    }

    private boolean swappableWith(BarCustomPolicy.Widget target) {
        return swapKeepsSizes(target) || swapFullRectOk(target);
    }

    private void performSwap(BarCustomPolicy.Widget target) {
        if (swapKeepsSizes(target)) {
            dragWidget.x = target.x;
            dragWidget.y = target.y;
            dragWidget.w = dragWidgetStartW;
            dragWidget.h = dragWidgetStartH;
            target.x = dragWidgetStartX;
            target.y = dragWidgetStartY;
        } else {
            int tx = target.x, ty = target.y;
            int tw = target.w, th = target.h;
            target.x = dragWidgetStartX;
            target.y = dragWidgetStartY;
            target.w = dragWidgetStartW;
            target.h = dragWidgetStartH;
            dragWidget.x = tx;
            dragWidget.y = ty;
            dragWidget.w = tw;
            dragWidget.h = th;
        }
        // Rebuild (not just relayout): a full-rect trade changes
        // sizes, so content/font scale must be rebuilt too.
        editGrid.setWidgets(editGrid.widgets());
        editGrid.setEditing(true);
        Toast.makeText(getContext(),
                "已与" + BarCustomPolicy.topLabel(target.type) + "互换位置",
                Toast.LENGTH_SHORT).show();
    }

    /** Highlight frame over the armed swap target, drawn on the
     *  editor overlay so the grid needs no new hook. */
    private void showSwapHighlight() {
        clearSwapHighlight();
        if (swapTarget == null || editorOverlay == null) return;
        int[] rect = editGrid.widgetScreenRect(swapTarget);
        if (rect == null) return;
        int[] overlayLoc = new int[2];
        editorOverlay.getLocationOnScreen(overlayLoc);
        View frame = new View(getContext());
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(MiStepBarCustom.dp(getContext(), 18));
        bg.setColor(0x33347ff4);
        bg.setStroke(MiStepBarCustom.dp(getContext(), 2), 0xff347ff4);
        frame.setBackground(bg);
        frame.setClickable(false);
        frame.setFocusable(false);
        frame.setContentDescription("松手与"
                + BarCustomPolicy.topLabel(swapTarget.type) + "互换位置");
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Math.max(1, rect[2] - rect[0]),
                Math.max(1, rect[3] - rect[1]));
        lp.leftMargin = rect[0] - overlayLoc[0];
        lp.topMargin = rect[1] - overlayLoc[1];
        editorOverlay.addView(frame, lp);
        frame.bringToFront();
        swapHighlight = frame;
    }

    private void clearSwapHighlight() {
        if (swapHighlight != null && swapHighlight.getParent() != null)
            ((ViewGroup) swapHighlight.getParent())
                    .removeView(swapHighlight);
        swapHighlight = null;
    }

    // ---- library / config dialogs ------------------------------------

    private void showBottomLibrary() {
        showToolLibrary(editDisplayOrder, this::addBottomTool, null);
    }

    /** Tool library shared by the bottom pill and tool-grid
     *  slots (1000451): presentIds are dimmed as already added
     *  (custom app/shortcut stay repeatable), onPick receives the
     *  final tool id (app:/shortcut: resolved through the pickers),
     *  back returns to the caller's layer (null = just dismiss). */
    private void showToolLibrary(java.util.Collection<String> presentIds,
            java.util.function.Consumer<String> onPick, Runnable back) {
        MiStepBarCustom.showDialogAnchored(getContext(), header.center, (context, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(context);
            column.addView(dialogHeader(context, "添加工具", () -> {
                dialog.dismiss();
                if (back != null) back.run();
            }));
            LinearLayout list = MiStepBarCustom.column(context);
            for (String id : BarCustomPolicy.BOTTOM_LIBRARY) {
                boolean present = presentIds != null
                        && presentIds.contains(id);
                boolean repeatable = "custom_app".equals(id)
                        || "custom_shortcut".equals(id);
                // Row with the tool's own bottom-bar glyph at the
                // right, reusing MiStepIconButton drawing.
                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(MiStepBarCustom.dp(context, 14),
                        MiStepBarCustom.dp(context, 6),
                        MiStepBarCustom.dp(context, 8),
                        MiStepBarCustom.dp(context, 6));
                android.graphics.drawable.GradientDrawable rowBg =
                        new android.graphics.drawable.GradientDrawable();
                rowBg.setCornerRadius(MiStepBarCustom.dp(context, 16));
                rowBg.setColor(HyperOsStyle.dark(context)
                        ? 0x26ffffff : 0x14000000);
                row.setBackground(rowBg);
                row.setClickable(true);
                row.setContentDescription(BarCustomPolicy.bottomLabel(id));
                TextView label = MiStepBarCustom.label(context,
                        BarCustomPolicy.bottomLabel(id)
                                + (present && !repeatable ? "  ·  已添加" : ""),
                        15, false);
                row.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
                MiStepIconButton icon = new MiStepIconButton(context,
                        MiStepIconButton.iconForTool(id),
                        BarCustomPolicy.bottomLabel(id));
                icon.setClickable(false);
                icon.setFocusable(false);
                if ("exit".equals(id)) icon.setExitLeft(mainOnRight);
                row.addView(icon, new LinearLayout.LayoutParams(
                        MiStepBarCustom.dp(context, 40),
                        MiStepBarCustom.dp(context, 40)));
                row.setOnClickListener(v -> {
                    if (present && !repeatable) return;
                    dialog.dismiss();
                    if ("custom_app".equals(id)) {
                        showAppPicker(false, onPick,
                                () -> showToolLibrary(presentIds, onPick, back));
                    } else if ("custom_shortcut".equals(id)) {
                        showAppPicker(true, onPick,
                                () -> showToolLibrary(presentIds, onPick, back));
                    } else {
                        onPick.accept(id);
                    }
                });
                if (present && !repeatable) row.setAlpha(0.45f);
                MiStepBarCustom.addSpaced(list, row, 8);
            }
            MiStepBarCustom.addSpaced(column,
                    MiStepBarCustom.scroll(context, list, 420), 10);
            return column;
        });
    }

    private void addBottomTool(String toolId) {
        if (editDisplayOrder == null) return;
        if (editDisplayOrder.size() >= BarCustomPolicy.MAX_BOTTOM_TOOLS) {
            Toast.makeText(getContext(), "底栏最多放 "
                    + BarCustomPolicy.MAX_BOTTOM_TOOLS + " 个工具，先删一个",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        // Re-adding a hidden legacy tool must unhide it, or the
        // visible-order filter drops it again on save (v1.0.57).
        int legacy = BarCustomPolicy.legacyButton(toolId);
        if (legacy >= 0 && !options.visible(legacy))
            saveOptions(options.withVisible(legacy, true));
        if (!editDisplayOrder.contains(toolId)) editDisplayOrder.add(toolId);
        header.rebuildBottom();
        header.startJiggle();
    }

    /** Dialog header with a back button at the top-right; back returns
     *  to the previous layer and never exits the editor. */
    private LinearLayout dialogHeader(Context context, String title,
            Runnable back) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = MiStepBarCustom.label(context, title, 17, true);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView backButton = MiStepBarCustom.chip(context, "‹ 返回", false, back);
        backButton.setContentDescription("返回上一层");
        row.addView(backButton, new LinearLayout.LayoutParams(-2, -2));
        return row;
    }

    private void showAppPicker(boolean shortcut,
            java.util.function.Consumer<String> onPick, Runnable back) {
        MiStepBarCustom.showDialog(getContext(), (context, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(context);
            column.addView(dialogHeader(context,
                    shortcut ? "选择应用的快捷方式" : "选择应用", () -> {
                        dialog.dismiss();
                        if (back != null) back.run();
                    }));
            LinearLayout list = MiStepBarCustom.column(context);
            for (QuickApp app : availableApps) {
                TextView row = MiStepBarCustom.rowButton(context, app.label,
                        app.component.getPackageName(), () -> {
                            dialog.dismiss();
                            if (shortcut) showShortcutPicker(app, onPick,
                                    () -> showAppPicker(true, onPick, back));
                            else onPick.accept(
                                    "app:" + app.component.getPackageName());
                        });
                MiStepBarCustom.addSpaced(list, row, 8);
            }
            if (availableApps.isEmpty())
                MiStepBarCustom.addSpaced(list, MiStepBarCustom.label(context,
                        "暂时读不到应用列表", 14, false), 10);
            MiStepBarCustom.addSpaced(column,
                    MiStepBarCustom.scroll(context, list, 440), 10);
            return column;
        });
    }

    private void showShortcutPicker(QuickApp app,
            java.util.function.Consumer<String> onPick, Runnable back) {
        String pkg = app.component.getPackageName();
        List<android.content.pm.ShortcutInfo> shortcuts =
                MiStepBarActions.shortcutsOf(getContext(), pkg);
        if (shortcuts.isEmpty()) {
            Toast.makeText(getContext(),
                    "这个应用没有可读的快捷方式，已改为添加应用本身",
                    Toast.LENGTH_LONG).show();
            onPick.accept("app:" + pkg);
            return;
        }
        MiStepBarCustom.showDialog(getContext(), (context, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(context);
            column.addView(dialogHeader(context,
                    app.label + "的快捷方式", () -> {
                        dialog.dismiss();
                        if (back != null) back.run();
                    }));
            LinearLayout list = MiStepBarCustom.column(context);
            for (android.content.pm.ShortcutInfo info : shortcuts) {
                CharSequence label = info.getShortLabel();
                TextView row = MiStepBarCustom.rowButton(context,
                        label == null ? info.getId() : label.toString(), "", () -> {
                            dialog.dismiss();
                            onPick.accept("shortcut:" + pkg + "/" + info.getId());
                        });
                MiStepBarCustom.addSpaced(list, row, 8);
            }
            MiStepBarCustom.addSpaced(column,
                    MiStepBarCustom.scroll(context, list, 400), 10);
            return column;
        });
    }

    private void showTopLibrary() {
        MiStepBarCustom.showDialog(getContext(), (context, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(context);
            column.addView(dialogHeader(context, "添加控件", dialog::dismiss));
            LinearLayout grid = MiStepBarCustom.column(context);
            LinearLayout row = null;
            int index = 0;
            for (String type : BarCustomPolicy.TOP_LIBRARY) {
                if (index % 2 == 0) {
                    row = new LinearLayout(context);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    MiStepBarCustom.addSpaced(grid, row, index == 0 ? 0 : 10);
                }
                int[] size = BarCustomPolicy.topDefaultSize(type);
                LinearLayout card = MiStepBarCustom.column(context);
                card.setBackground(HyperOsStyle.glassPanel(context, 18f));
                card.setPadding(MiStepBarCustom.dp(context, 10),
                        MiStepBarCustom.dp(context, 10),
                        MiStepBarCustom.dp(context, 10),
                        MiStepBarCustom.dp(context, 8));
                card.setClickable(true);
                card.setOnClickListener(v -> {
                    dialog.dismiss();
                    addTopWidget(type);
                });
                TextView preview = MiStepBarCustom.label(
                        context, widgetPreviewText(type), 20, true);
                preview.setGravity(Gravity.CENTER);
                preview.setSingleLine(true);
                card.addView(preview, new LinearLayout.LayoutParams(
                        -1, MiStepBarCustom.dp(context, 56)));
                TextView name = MiStepBarCustom.label(context,
                        BarCustomPolicy.topLabel(type) + "  "
                                + size[0] + "×" + size[1], 13, false);
                name.setGravity(Gravity.CENTER);
                card.addView(name, new LinearLayout.LayoutParams(-1, -2));
                LinearLayout.LayoutParams lp =
                        new LinearLayout.LayoutParams(0, -2, 1f);
                if (index % 2 == 0)
                    lp.rightMargin = MiStepBarCustom.dp(context, 10);
                row.addView(card, lp);
                index++;
            }
            if (index % 2 == 1 && row != null)
                row.addView(new View(context),
                        new LinearLayout.LayoutParams(0, -2, 1f));
            MiStepBarCustom.addSpaced(column,
                    MiStepBarCustom.scroll(context, grid, 460), 12);
            return column;
        });
    }

    private static String widgetPreviewText(String type) {
        switch (BarCustomPolicy.topBaseType(type)) {
            case "clock": case "clock_bare": return "10:55 晴 6°";
            case "clock_minimal": return "10:55";
            case "calendar": return "16";
            case "news": return "新闻";
            case "countdown": return "还有 16 天";
            case "payment": return "付款码";
            case "scanner": return "扫一扫";
            case "transit": return "乘车码";
            case "custom_text": return "文字";
            case "custom_image": return "图片";
            case "connectivity_group": return "Wi-Fi·蓝牙";
            case "codes_group": return "付款·扫一扫";
            case "sliders_group": return "音量·亮度";
            case "control_center": return "控制中心";
            case "habit": return "习惯提醒";
            case "daily_quote": return "每日毒鸡汤";
            case "tool_grid": return "工具格";
            case "music": return "音乐播放器";
            default: return BarCustomPolicy.topLabel(type);
        }
    }

    private void addTopWidget(String type) {
        if ("control_center".equals(BarCustomPolicy.topBaseType(type))
                && BarCustomPolicy.hasControlCenter(editGrid.widgets())) {
            Toast.makeText(getContext(), "这一页已经有原控制中心了",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if ("music".equals(BarCustomPolicy.topBaseType(type))
                && BarCustomPolicy.hasMusic(editGrid.widgets())) {
            Toast.makeText(getContext(), "这一页已经有音乐播放器了",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        int[] size = BarCustomPolicy.topDefaultSize(type);
        int cols = editGrid.columns();
        int[] spot = null;
        int w = size[0], h = size[1];
        while (spot == null) {
            spot = BarCustomPolicy.findFree(editGrid.widgets(), cols, w, h);
            if (spot != null) break;
            // Free resize: shrink width to its floor, then height.
            int[] shrunk = w > BarCustomPolicy.topMinWidth(type)
                    ? BarCustomPolicy.resizeTop(type, w - 1, h, cols)
                    : BarCustomPolicy.resizeTop(type, w, h - 1, cols);
            if (shrunk[0] == w && shrunk[1] == h) break;
            w = shrunk[0];
            h = shrunk[1];
        }
        if (spot == null) {
            Toast.makeText(getContext(),
                    (editGrid == musicGrid ? "音乐页"
                            : editGrid == sideGrid ? "副页" : "顶栏")
                            + "没空位了，先删一个控件",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        String baseType = BarCustomPolicy.topBaseType(type);
        String extra = "countdown".equals(baseType) ? "距元旦|2027-01-01"
                : "custom_text".equals(baseType) ? "自定义文字|0,0,1,1"
                : "news".equals(baseType) ? "chinanews,0"
                : "tool_grid".equals(baseType)
                ? BarCustomPolicy.toolGridExtra(6,
                        java.util.Collections.nCopies(9, ""))
                : "clock".equals(baseType)
                ? BarCustomPolicy.clockExtra(BarCustomPolicy.clockFlags(
                        "", "clock_minimal".equals(type))) : "";
        BarCustomPolicy.Widget added = new BarCustomPolicy.Widget(
                type, spot[0], spot[1], w, h, extra);
        editGrid.widgets().add(added);
        editGrid.setWidgets(editGrid.widgets());
        editGrid.setEditing(true);
        // Custom text/image/countdown: type/pick right inside the new
        // widget; width/height stay free via the resize handle.
        if ("custom_text".equals(baseType) || "custom_image".equals(baseType)
                || "countdown".equals(baseType) || "news".equals(baseType)
                || "clock".equals(baseType) || "tool_grid".equals(baseType))
            showWidgetConfig(added);
    }

    private void showWidgetConfig(BarCustomPolicy.Widget widget) {
        switch (BarCustomPolicy.topBaseType(widget.type)) {
            case "countdown": showCountdownConfig(widget); return;
            case "custom_text": showTextConfig(widget); return;
            case "custom_image": showImageConfig(widget); return;
            case "news": showNewsConfig(widget); return;
            case "clock": showClockConfig(widget); return;
            case "tool_grid": showToolGridConfig(widget); return;
            default:
                Toast.makeText(getContext(),
                        BarCustomPolicy.topLabel(widget.type) + "没有可设置项",
                        Toast.LENGTH_SHORT).show();
        }
    }

    private void refreshGridAfterConfig(BarCustomPolicy.Widget widget) {
        MiStepTopGrid grid = gridOf(widget);
        grid.setWidgets(grid.widgets());
        if (editMode == 2) grid.setEditing(true);
        else saveBothGrids();
    }

    /** Tool-grid settings (1000451): cell count chips (4/6/8/9)
     *  over a replica of the grid itself (3 columns, 2 for 4
     *  cells). Empty cell adds a tool, occupied cell offers
     *  replace/delete; every change writes widget.extra through
     *  refreshGridAfterConfig and reopens this dialog fresh. */
    private void showToolGridConfig(BarCustomPolicy.Widget widget) {
        MiStepBarCustom.showDialog(getContext(), (context, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(context);
            column.addView(dialogHeader(context, "工具格设置",
                    dialog::dismiss));
            int count = BarCustomPolicy.toolGridCount(widget.extra);
            List<String> slots = toolSlots9(widget);
            MiStepBarCustom.addSpaced(column, MiStepBarCustom.label(context,
                    "格子数量", 13, true), 12);
            LinearLayout counts = new LinearLayout(context);
            counts.setOrientation(LinearLayout.HORIZONTAL);
            for (int value : new int[]{4, 6, 8, 9}) {
                TextView chip = MiStepBarCustom.chip(context,
                        value + "格", count == value, () -> { });
                chip.setOnClickListener(v -> {
                    if (count == value) return;
                    widget.extra = BarCustomPolicy.toolGridExtra(
                            value, toolSlots9(widget));
                    dialog.dismiss();
                    refreshGridAfterConfig(widget);
                    showToolGridConfig(widget);
                });
                LinearLayout.LayoutParams lp =
                        new LinearLayout.LayoutParams(-2, -2);
                lp.rightMargin = MiStepBarCustom.dp(context, 8);
                counts.addView(chip, lp);
            }
            MiStepBarCustom.addSpaced(column, counts, 6);
            MiStepBarCustom.addSpaced(column, MiStepBarCustom.label(context,
                    "点空格添加工具，点已有工具可替换或删除", 13, true), 14);
            int columns = count == 4 ? 2 : 3;
            LinearLayout grid = MiStepBarCustom.column(context);
            LinearLayout row = null;
            for (int slot = 0; slot < count; slot++) {
                if (slot % columns == 0) {
                    row = new LinearLayout(context);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    MiStepBarCustom.addSpaced(grid, row,
                            slot == 0 ? 0 : 8);
                }
                final int index = slot;
                View cell = toolGridCell(context, slots.get(slot), () -> {
                    dialog.dismiss();
                    if (slots.get(index).isEmpty()) {
                        showToolLibrary(toolSlots9(widget),
                                toolId -> {
                                    writeToolSlot(widget, index, toolId);
                                    showToolGridConfig(widget);
                                },
                                () -> showToolGridConfig(widget));
                    } else {
                        showToolSlotMenu(widget, index);
                    }
                });
                LinearLayout.LayoutParams lp =
                        new LinearLayout.LayoutParams(0,
                                MiStepBarCustom.dp(context, 72), 1f);
                if (slot % columns != columns - 1)
                    lp.rightMargin = MiStepBarCustom.dp(context, 8);
                row.addView(cell, lp);
            }
            // Pad a short last row (8 cells) so cells keep width.
            if (row != null && count % columns != 0)
                for (int pad = count % columns; pad < columns; pad++) {
                    LinearLayout.LayoutParams lp =
                            new LinearLayout.LayoutParams(0,
                                    MiStepBarCustom.dp(context, 72), 1f);
                    if (pad != columns - 1)
                        lp.rightMargin = MiStepBarCustom.dp(context, 8);
                    row.addView(new View(context), lp);
                }
            MiStepBarCustom.addSpaced(column, grid, 8);
            return column;
        });
    }

    /** One replica cell in the tool-grid settings dialog. */
    private View toolGridCell(Context context, String toolId,
            Runnable onTap) {
        LinearLayout cell = MiStepBarCustom.column(context);
        cell.setBackground(HyperOsStyle.glassPanel(context, 16f));
        cell.setGravity(Gravity.CENTER);
        cell.setClickable(true);
        cell.setContentDescription(toolId.isEmpty()
                ? "空格，点按添加工具" : toolLabelFor(toolId));
        cell.setOnClickListener(v -> onTap.run());
        if (toolId.isEmpty()) {
            TextView plus = MiStepBarCustom.label(context, "＋", 22, true);
            plus.setGravity(Gravity.CENTER);
            cell.addView(plus, new LinearLayout.LayoutParams(-1, -2));
            TextView add = MiStepBarCustom.label(context, "添加", 12, false);
            add.setGravity(Gravity.CENTER);
            cell.addView(add, new LinearLayout.LayoutParams(-1, -2));
        } else {
            MiStepIconButton icon = new MiStepIconButton(context,
                    MiStepIconButton.iconForTool(toolId),
                    toolLabelFor(toolId));
            icon.setClickable(false);
            icon.setFocusable(false);
            if ("exit".equals(toolId)) icon.setExitLeft(mainOnRight);
            Drawable appIcon = toolAppIconFor(toolId);
            if (appIcon != null) icon.setAppIcon(appIcon);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                    MiStepBarCustom.dp(context, 40),
                    MiStepBarCustom.dp(context, 40));
            ip.gravity = Gravity.CENTER_HORIZONTAL;
            cell.addView(icon, ip);
            TextView name = MiStepBarCustom.label(context,
                    toolLabelFor(toolId), 12, false);
            name.setGravity(Gravity.CENTER);
            name.setSingleLine(true);
            cell.addView(name, new LinearLayout.LayoutParams(-1, -2));
        }
        return cell;
    }

    /** Replace/delete menu for an occupied tool-grid cell. */
    private void showToolSlotMenu(BarCustomPolicy.Widget widget, int slot) {
        String current = toolSlots9(widget).get(slot);
        MiStepBarCustom.showDialog(getContext(), (context, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(context);
            column.addView(dialogHeader(context, toolLabelFor(current),
                    () -> {
                        dialog.dismiss();
                        showToolGridConfig(widget);
                    }));
            TextView replace = MiStepBarCustom.rowButton(context,
                    "替换工具", "", () -> {
                        dialog.dismiss();
                        showToolLibrary(toolSlots9(widget),
                                toolId -> {
                                    writeToolSlot(widget, slot, toolId);
                                    showToolGridConfig(widget);
                                },
                                () -> showToolGridConfig(widget));
                    });
            MiStepBarCustom.addSpaced(column, replace, 12);
            TextView delete = MiStepBarCustom.rowButton(context,
                    "删除", "从这一格移除", () -> {
                        dialog.dismiss();
                        writeToolSlot(widget, slot, "");
                        showToolGridConfig(widget);
                    });
            MiStepBarCustom.addSpaced(column, delete, 10);
            return column;
        });
    }

    /** News settings (v1.0.59): source chips + count chips
     *  (自动 = by widget size/font, or fixed 1-5). */
    private void showNewsConfig(BarCustomPolicy.Widget widget) {
        MiStepBarCustom.showDialog(getContext(), (context, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(context);
            column.addView(MiStepBarCustom.label(context, "新闻设置", 17, true));
            String[] source = {BarCustomPolicy.newsSource(widget.extra)};
            int[] count = {BarCustomPolicy.newsCountSetting(widget.extra)};
            MiStepBarCustom.addSpaced(column, MiStepBarCustom.label(context,
                    "新闻源", 13, true), 12);
            LinearLayout sources = new LinearLayout(context);
            sources.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < BarCustomPolicy.NEWS_SOURCES.length; i++) {
                final String value = BarCustomPolicy.NEWS_SOURCES[i];
                TextView chip = MiStepBarCustom.chip(context,
                        BarCustomPolicy.NEWS_SOURCE_LABELS[i],
                        value.equals(source[0]), () -> { });
                chip.setOnClickListener(v -> {
                    source[0] = value;
                    for (int c = 0; c < sources.getChildCount(); c++)
                        MiStepBarCustom.setChipSelected(
                                (TextView) sources.getChildAt(c),
                                BarCustomPolicy.NEWS_SOURCES[c].equals(value));
                });
                LinearLayout.LayoutParams lp =
                        new LinearLayout.LayoutParams(-2, -2);
                lp.rightMargin = MiStepBarCustom.dp(context, 8);
                sources.addView(chip, lp);
            }
            MiStepBarCustom.addSpaced(column, sources, 6);
            MiStepBarCustom.addSpaced(column, MiStepBarCustom.label(context,
                    "显示条数（自动按控件大小和字体判断）", 13, true), 14);
            LinearLayout counts = new LinearLayout(context);
            counts.setOrientation(LinearLayout.HORIZONTAL);
            String[] countLabels = {"自动", "1条", "2条", "3条", "4条", "5条"};
            for (int i = 0; i < countLabels.length; i++) {
                final int value = i;
                TextView chip = MiStepBarCustom.chip(context, countLabels[i],
                        count[0] == value, () -> { });
                chip.setOnClickListener(v -> {
                    count[0] = value;
                    for (int c = 0; c < counts.getChildCount(); c++)
                        MiStepBarCustom.setChipSelected(
                                (TextView) counts.getChildAt(c), c == value);
                });
                LinearLayout.LayoutParams lp =
                        new LinearLayout.LayoutParams(-2, -2);
                lp.rightMargin = MiStepBarCustom.dp(context, 8);
                counts.addView(chip, lp);
            }
            MiStepBarCustom.addSpaced(column, counts, 6);
            TextView save = MiStepBarCustom.rowButton(context, "保存", "", () -> {
                widget.extra = source[0] + "," + count[0];
                dialog.dismiss();
                refreshGridAfterConfig(widget);
            });
            MiStepBarCustom.addSpaced(column, save, 16);
            TextView open = MiStepBarCustom.rowButton(context,
                    "打开新闻源页面", "", () -> {
                dialog.dismiss();
                String url = "baidu".equals(source[0])
                        ? "https://top.baidu.com/board?tab=realtime"
                        : "weibo".equals(source[0])
                        ? "https://s.weibo.com/top/summary"
                        : "bilibili".equals(source[0])
                        ? "https://www.bilibili.com/v/popular/all"
                        : "https://www.chinanews.com.cn/scroll-news/news1.html";
                try {
                    Intent intent = new Intent(Intent.ACTION_VIEW,
                            android.net.Uri.parse(url));
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(intent);
                } catch (Throwable error) {
                    Toast.makeText(context, "打不开", Toast.LENGTH_SHORT).show();
                }
            });
            MiStepBarCustom.addSpaced(column, open, 10);
            return column;
        });
    }

    /** Clock settings (v1.0.59): which lines show. */
    private void showClockConfig(BarCustomPolicy.Widget widget) {
        MiStepBarCustom.showDialog(getContext(), (context, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(context);
            column.addView(MiStepBarCustom.label(context, "时钟设置", 17, true));
            boolean[] flags = BarCustomPolicy.clockFlags(widget.extra,
                    "clock_minimal".equals(widget.type));
            String[] labels = {"日期", "星期", "农历", "天气", "显示秒"};
            MiStepBarCustom.addSpaced(column, MiStepBarCustom.label(context,
                    "显示项（字体随控件大小自适应）", 13, true), 12);
            LinearLayout chips = new LinearLayout(context);
            chips.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < labels.length; i++) {
                final int index = i;
                TextView chip = MiStepBarCustom.chip(context, labels[i],
                        flags[i], () -> { });
                chip.setOnClickListener(v -> {
                    flags[index] = !flags[index];
                    MiStepBarCustom.setChipSelected(chip, flags[index]);
                });
                LinearLayout.LayoutParams lp =
                        new LinearLayout.LayoutParams(-2, -2);
                lp.rightMargin = MiStepBarCustom.dp(context, 8);
                chips.addView(chip, lp);
            }
            MiStepBarCustom.addSpaced(column, chips, 6);
            int[] gray = {BarCustomPolicy.clockGray(widget.extra)};
            TextView grayLabel = MiStepBarCustom.label(context,
                    "控件下方字体灰度（统一） " + gray[0], 13, true);
            MiStepBarCustom.addSpaced(column, grayLabel, 14);
            TextView grayPreview = MiStepBarCustom.label(context,
                    "12月18日 星期五 十一月初十 晴 6℃", 13, false);
            int startLevel = Math.round(gray[0] * 255f / 100f);
            grayPreview.setTextColor(0xff000000 | startLevel << 16
                    | startLevel << 8 | startLevel);
            MiStepBarCustom.addSpaced(column, grayPreview, 6);
            android.widget.SeekBar grayBar =
                    new android.widget.SeekBar(context);
            grayBar.setMax(100);
            grayBar.setProgress(gray[0]);
            grayBar.setOnSeekBarChangeListener(
                    new android.widget.SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(
                        android.widget.SeekBar bar, int progress,
                        boolean fromUser) {
                    if (!fromUser) return;
                    gray[0] = progress;
                    grayLabel.setText("控件下方字体灰度（统一） " + progress);
                    int level = Math.round(progress * 255f / 100f);
                    grayPreview.setTextColor(0xff000000 | level << 16
                            | level << 8 | level);
                }
                @Override public void onStartTrackingTouch(
                        android.widget.SeekBar bar) { }
                @Override public void onStopTrackingTouch(
                        android.widget.SeekBar bar) { }
            });
            MiStepBarCustom.addSpaced(column, grayBar, 6);
            TextView save = MiStepBarCustom.rowButton(context, "保存", "", () -> {
                widget.extra = BarCustomPolicy.clockExtra(flags, gray[0]);
                MiStepTopGrid.setSharedGray(gray[0]);
                dialog.dismiss();
                refreshGridAfterConfig(widget);
                for (MiStepTopGrid other : new MiStepTopGrid[]{
                        topGrid, sideGrid, musicGrid})
                    if (other != gridOf(widget))
                        other.setWidgets(other.widgets());
                if (editMode == 2) editGrid.setEditing(true);
            });
            MiStepBarCustom.addSpaced(column, save, 16);
            TextView alarms = MiStepBarCustom.rowButton(context,
                    "打开闹钟", "", () -> {
                dialog.dismiss();
                if (!MiStepTopGrid.openWidgetApp(context, widget.type))
                    Toast.makeText(context, "闹钟打不开",
                            Toast.LENGTH_SHORT).show();
            });
            MiStepBarCustom.addSpaced(column, alarms, 10);
            return column;
        });
    }

    private void showCountdownConfig(BarCustomPolicy.Widget widget) {
        MiStepBarCustom.showDialog(getContext(), (context, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(context);
            column.addView(MiStepBarCustom.label(context, "倒计时", 17, true));
            String extra = widget.extra == null ? "" : widget.extra;
            int bar = extra.lastIndexOf('|');
            android.widget.EditText title = MiStepBarCustom.input(context,
                    bar >= 0 ? extra.substring(0, bar) : "距元旦", "名称，如 距生日");
            android.widget.EditText date = MiStepBarCustom.input(context,
                    bar >= 0 ? extra.substring(bar + 1) : "2027-01-01",
                    "日期 yyyy-MM-dd");
            MiStepBarCustom.addSpaced(column, title, 12);
            MiStepBarCustom.addSpaced(column, date, 10);
            TextView save = MiStepBarCustom.rowButton(context, "保存", "", () -> {
                String value = title.getText().toString().trim()
                        + "|" + date.getText().toString().trim();
                if (BarCustomPolicy.countdownDays(value, 0) == Long.MIN_VALUE) {
                    Toast.makeText(context, "日期格式不对，要 yyyy-MM-dd",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                widget.extra = value;
                dialog.dismiss();
                refreshGridAfterConfig(widget);
            });
            MiStepBarCustom.addSpaced(column, save, 14);
            return column;
        });
    }

    private void showTextConfig(BarCustomPolicy.Widget widget) {
        // Diagnostic only (font-entry kick-out unconfirmed): trace
        // open/save so a later log shows which path was taken.
        MiStepLog.i( "custom text config open editMode="
                + editMode + " grid=" + (gridOf(widget) == sideGrid
                ? "side" : "main"));
        MiStepBarCustom.showDialog(getContext(), (context, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(context);
            column.addView(MiStepBarCustom.label(context, "自定义文字", 17, true));
            String extra = widget.extra == null ? "" : widget.extra;
            int bar = extra.lastIndexOf('|');
            String value = bar >= 0 ? extra.substring(0, bar) : extra;
            String[] parts = (bar >= 0 ? extra.substring(bar + 1) : "0,0,1,1")
                    .split(",");
            int[] defaults = {0, 0, 1, 1};
            int[] limits = {2, 5, 3, 4};
            int[] state = defaults.clone();
            for (int i = 0; i < 4; i++) {
                try { state[i] = i < parts.length
                        ? Integer.parseInt(parts[i].trim()) : defaults[i]; }
                catch (Exception bad) { state[i] = defaults[i]; }
                if (state[i] < 0 || state[i] >= limits[i])
                    state[i] = defaults[i];
            }
            // v1.0.58: colour/size sliders append hue + sizeSp to the
            // stored style; -1/0 keep the preset colour/size.
            int[] hue = {-1};
            int[] sizeSp = {0};
            try {
                if (parts.length > 4) hue[0] = Integer.parseInt(parts[4].trim());
                if (parts.length > 5) sizeSp[0] = Integer.parseInt(parts[5].trim());
            } catch (Exception bad) { hue[0] = -1; sizeSp[0] = 0; }
            if (hue[0] < -1 || hue[0] > 360) hue[0] = -1;
            if (sizeSp[0] != 0 && (sizeSp[0] < 10 || sizeSp[0] > 40))
                sizeSp[0] = 0;
            float[] presetSizes = {13f, 17f, 22f, 28f};
            int[] presetColors = {HyperOsStyle.textPrimary(context),
                    0xff347ff4, 0xffff9500, 0xff34c759, 0xffff3b30};
            android.widget.EditText input = MiStepBarCustom.input(context, value,
                    "要显示的文字");
            MiStepBarCustom.addSpaced(column, input, 12);
            // Live preview: every control below refreshes it.
            TextView preview = new TextView(context);
            preview.setGravity(Gravity.CENTER);
            preview.setBackground(HyperOsStyle.popupGlass(context, 16f));
            preview.setPadding(MiStepBarCustom.dp(context, 12),
                    MiStepBarCustom.dp(context, 10),
                    MiStepBarCustom.dp(context, 12),
                    MiStepBarCustom.dp(context, 10));
            MiStepBarCustom.addSpaced(column, preview, 10);
            Runnable refreshPreview = () -> {
                String text = input.getText().toString().trim();
                preview.setText(text.isEmpty() ? "自定义文字" : text);
                preview.setTypeface(state[0] == 1
                        ? android.graphics.Typeface.DEFAULT_BOLD
                        : android.graphics.Typeface.DEFAULT);
                preview.setTextColor(hue[0] >= 0
                        ? android.graphics.Color.HSVToColor(
                                new float[]{hue[0], 0.75f, 0.92f})
                        : presetColors[state[1]]);
                preview.setTextSize(sizeSp[0] > 0 ? sizeSp[0]
                        : presetSizes[state[3]]);
                preview.setGravity(state[2] == 0
                        ? Gravity.CENTER_VERTICAL | Gravity.START
                        : state[2] == 2
                        ? Gravity.CENTER_VERTICAL | Gravity.END
                        : Gravity.CENTER);
            };
            input.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s,
                        int a, int b, int c) { }
                @Override public void onTextChanged(CharSequence s,
                        int a, int b, int c) { refreshPreview.run(); }
                @Override public void afterTextChanged(
                        android.text.Editable s) { }
            });
            String[][] groups = {
                    {"粗细", "常规", "加粗"},
                    null,
                    {"对齐", "左", "中", "右"},
                    null};
            for (int g = 0; g < groups.length; g++) {
                if (groups[g] == null) continue;
                final int group = g;
                MiStepBarCustom.addSpaced(column, MiStepBarCustom.label(context,
                        groups[g][0], 13, true), 12);
                LinearLayout chips = new LinearLayout(context);
                chips.setOrientation(LinearLayout.HORIZONTAL);
                for (int i = 1; i < groups[g].length; i++) {
                    final int choice = i - 1;
                    TextView chip = MiStepBarCustom.chip(context, groups[g][i],
                            state[g] == choice, () -> { });
                    chip.setOnClickListener(v -> {
                        state[group] = choice;
                        for (int c = 0; c < chips.getChildCount(); c++)
                            MiStepBarCustom.setChipSelected(
                                    (TextView) chips.getChildAt(c),
                                    c == choice);
                        refreshPreview.run();
                    });
                    LinearLayout.LayoutParams lp =
                            new LinearLayout.LayoutParams(-2, -2);
                    lp.rightMargin = MiStepBarCustom.dp(context, 8);
                    chips.addView(chip, lp);
                }
                MiStepBarCustom.addSpaced(column, chips, 6);
            }
            // Colour slider: hue 0-360 over a rainbow track; the
            // 默认 chip returns to the preset/theme colour.
            LinearLayout colorHead = new LinearLayout(context);
            colorHead.setOrientation(LinearLayout.HORIZONTAL);
            colorHead.setGravity(Gravity.CENTER_VERTICAL);
            colorHead.addView(MiStepBarCustom.label(context, "颜色", 13, true));
            TextView defaultColor = MiStepBarCustom.chip(context, "默认",
                    hue[0] < 0, () -> { });
            LinearLayout.LayoutParams dclp =
                    new LinearLayout.LayoutParams(-2, -2);
            dclp.leftMargin = MiStepBarCustom.dp(context, 10);
            colorHead.addView(defaultColor, dclp);
            MiStepBarCustom.addSpaced(column, colorHead, 12);
            android.widget.SeekBar colorBar = new android.widget.SeekBar(context);
            colorBar.setMax(360);
            colorBar.setProgress(hue[0] >= 0 ? hue[0] : 210);
            android.graphics.drawable.GradientDrawable rainbow =
                    new android.graphics.drawable.GradientDrawable(
                            android.graphics.drawable.GradientDrawable
                                    .Orientation.LEFT_RIGHT,
                            new int[]{0xffff3b30, 0xffff9500, 0xffffcc00,
                                    0xff34c759, 0xff347ff4, 0xffaf52de,
                                    0xffff3b30});
            rainbow.setCornerRadius(MiStepBarCustom.dp(context, 4));
            colorBar.setProgressDrawable(rainbow);
            colorBar.setOnSeekBarChangeListener(
                    new android.widget.SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(
                        android.widget.SeekBar bar, int progress,
                        boolean fromUser) {
                    if (!fromUser) return;
                    hue[0] = progress;
                    MiStepBarCustom.setChipSelected(defaultColor, false);
                    refreshPreview.run();
                }
                @Override public void onStartTrackingTouch(
                        android.widget.SeekBar bar) { }
                @Override public void onStopTrackingTouch(
                        android.widget.SeekBar bar) { }
            });
            defaultColor.setOnClickListener(v -> {
                hue[0] = -1;
                state[1] = 0;
                MiStepBarCustom.setChipSelected(defaultColor, true);
                refreshPreview.run();
            });
            MiStepBarCustom.addSpaced(column, colorBar, 6);
            // Size slider: 10-40sp, value shown beside the label.
            TextView sizeLabel = MiStepBarCustom.label(context, "字号", 13, true);
            MiStepBarCustom.addSpaced(column, sizeLabel, 12);
            android.widget.SeekBar sizeBar = new android.widget.SeekBar(context);
            sizeBar.setMax(30);
            int startSize = sizeSp[0] > 0 ? sizeSp[0]
                    : Math.round(presetSizes[state[3]]);
            sizeBar.setProgress(startSize - 10);
            sizeLabel.setText("字号 " + startSize);
            sizeBar.setOnSeekBarChangeListener(
                    new android.widget.SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(
                        android.widget.SeekBar bar, int progress,
                        boolean fromUser) {
                    if (!fromUser) return;
                    sizeSp[0] = progress + 10;
                    sizeLabel.setText("字号 " + sizeSp[0]);
                    refreshPreview.run();
                }
                @Override public void onStartTrackingTouch(
                        android.widget.SeekBar bar) { }
                @Override public void onStopTrackingTouch(
                        android.widget.SeekBar bar) { }
            });
            MiStepBarCustom.addSpaced(column, sizeBar, 6);
            refreshPreview.run();
            TextView save = MiStepBarCustom.rowButton(context, "保存", "", () -> {
                MiStepLog.i( "custom text config save");
                widget.extra = input.getText().toString().trim() + "|"
                        + state[0] + "," + state[1] + "," + state[2] + ","
                        + state[3] + "," + hue[0] + "," + sizeSp[0];
                dialog.dismiss();
                refreshGridAfterConfig(widget);
            });
            MiStepBarCustom.addSpaced(column, save, 16);
            return column;
        });
    }

    /** Launch the module-app photo picker; it writes the chosen image
     *  back into this widget and the options observer refreshes us. */
    private void showImageConfig(BarCustomPolicy.Widget widget) {
        // Framed image already chosen: pick which region shows
        // (drag/pinch, v1.0.60) instead of forcing a re-pick.
        if (!BarCustomPolicy.topIsBare(widget.type)
                && !BarCustomPolicy.imageData(widget.extra).isEmpty()) {
            showImageCrop(widget);
            return;
        }
        launchImagePicker(widget);
    }

    /** Crop-region dialog for a framed image widget: the preview
     *  keeps the widget's own aspect, drag moves the picture,
     *  pinch zooms; save stores centre+zoom in the extra. */
    private void showImageCrop(BarCustomPolicy.Widget widget) {
        MiStepBarCustom.showDialog(getContext(), (context, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(context);
            column.addView(MiStepBarCustom.label(context,
                    "显示区域（拖动图片，双指缩放）", 17, true));
            MiStepTopGrid.CropImageView preview =
                    new MiStepTopGrid.CropImageView(context);
            float[] crop = BarCustomPolicy.imageCrop(widget.extra);
            preview.setCrop(crop[0], crop[1], crop[2]);
            preview.setEditable(widget.w / (float) widget.h);
            preview.setBackground(HyperOsStyle.popupGlass(context, 16f));
            MiStepTopGrid.loadWidgetBitmap(context, widget.extra,
                    preview::setImageBitmap);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    -1, -2);
            lp.topMargin = MiStepBarCustom.dp(context, 12);
            column.addView(preview, lp);
            TextView save = MiStepBarCustom.rowButton(context, "保存", "",
                    () -> {
                        float[] chosen = preview.crop();
                        widget.extra = BarCustomPolicy.imageExtraWithCrop(
                                widget.extra, chosen[0], chosen[1],
                                chosen[2]);
                        dialog.dismiss();
                        refreshGridAfterConfig(widget);
                    });
            MiStepBarCustom.addSpaced(column, save, 14);
            TextView center = MiStepBarCustom.rowButton(context,
                    "居中重置", "", () -> preview.setCrop(0.5f, 0.5f, 1f));
            MiStepBarCustom.addSpaced(column, center, 10);
            TextView change = MiStepBarCustom.rowButton(context, "换一张",
                    "", () -> {
                        dialog.dismiss();
                        launchImagePicker(widget);
                    });
            MiStepBarCustom.addSpaced(column, change, 10);
            return column;
        });
    }

    private void launchImagePicker(BarCustomPolicy.Widget widget) {
        // Persist first so the picker activity finds this widget even
        // when it was just added in the editor.
        MiStepTopGrid grid = gridOf(widget);
        saveBothGrids();
        Intent pick = new Intent();
        pick.setClassName("com.jiusis.mistep",
                "com.jiusis.mistep.PickImageActivity");
        pick.putExtra(PickImageActivity.EXTRA_SIDE, grid == sideGrid);
        pick.putExtra(PickImageActivity.EXTRA_PAGE,
                grid == musicGrid ? -1 : grid == sideGrid ? 1 : 0);
        pick.putExtra(PickImageActivity.EXTRA_INDEX,
                grid.widgets().indexOf(widget));
        pick.putExtra(PickImageActivity.EXTRA_X, widget.x);
        pick.putExtra(PickImageActivity.EXTRA_Y, widget.y);
        pick.putExtra(PickImageActivity.EXTRA_W, widget.w);
        pick.putExtra(PickImageActivity.EXTRA_H, widget.h);
        // Launch token from the caller-restricted settings provider;
        // PickImageActivity is exported and rejects launches without
        // it, so a forged intent cannot overwrite a widget image.
        try {
            android.os.Bundle reply = getContext().getContentResolver().call(
                    WorkspaceSettingsStore.URI,
                    WorkspaceSettingsStore.PICK_TOKEN, null, null);
            String token = reply == null ? null : reply.getString("token");
            if (token == null || token.isEmpty())
                throw new IllegalStateException("no pick token");
            pick.putExtra(PickImageActivity.EXTRA_TOKEN, token);
        } catch (Throwable error) {
            Toast.makeText(getContext(), "选图打不开", Toast.LENGTH_SHORT).show();
            return;
        }
        pick.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            getContext().startActivity(pick);
        } catch (Throwable error) {
            Toast.makeText(getContext(), "选图打不开", Toast.LENGTH_SHORT).show();
        }
    }

    private void showImageViewer(BarCustomPolicy.Widget widget) {
        MiStepBarCustom.showDialog(getContext(), (context, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(context);
            column.addView(MiStepBarCustom.label(context, "自定义图片", 17, true));
            boolean bare = BarCustomPolicy.topIsBare(widget.type);
            MiStepTopGrid.CropImageView image =
                    new MiStepTopGrid.CropImageView(context);
            if (bare) {
                image.setScaleType(
                        android.widget.ImageView.ScaleType.FIT_CENTER);
            } else {
                float[] crop = BarCustomPolicy.imageCrop(widget.extra);
                image.setCrop(crop[0], crop[1], crop[2]);
            }
            MiStepTopGrid.loadWidgetBitmap(context, widget.extra,
                    image::setImageBitmap);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    -1, MiStepBarCustom.dp(context, 300));
            lp.topMargin = MiStepBarCustom.dp(context, 12);
            column.addView(image, lp);
            if (!bare) {
                TextView adjust = MiStepBarCustom.rowButton(context,
                        "调整显示区域", "", () -> {
                            dialog.dismiss();
                            showImageCrop(widget);
                        });
                MiStepBarCustom.addSpaced(column, adjust, 14);
            }
            TextView change = MiStepBarCustom.rowButton(context, "换一张", "",
                    () -> {
                        dialog.dismiss();
                        launchImagePicker(widget);
                    });
            MiStepBarCustom.addSpaced(column, change, 10);
            return column;
        });
    }

    private void showCenterMenu() { showCenterMenu(options.centerStyle); }

    /** Paged centre menu: title/desc/style row stay fixed, tapping a
     *  style jumps to that style's preview page. Brand page edits the
     *  text, dual page picks each row's metrics, icon/curve/battery
     *  pages are preview-only. Bottom: save + restore default. */
    private void showCenterMenu(int page) {
        if (editMode != 0) return;
        final int style = BarCustomPolicy.clampCenterStyle(page);
        MiStepBarCustom.showDialogAnchored(getContext(), header.center,
                (context, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(context);
            column.addView(MiStepBarCustom.label(context, "中央样式", 17, true));
            MiStepBarCustom.addSpaced(column, MiStepBarCustom.label(context,
                    "点按开关顶窗不变，长按改样式", 12, false), 4);
            LinearLayout styles = new LinearLayout(context);
            styles.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < BarCustomPolicy.CENTER_LABELS.length; i++) {
                final int target = i;
                TextView chip = MiStepBarCustom.chip(context,
                        BarCustomPolicy.CENTER_LABELS[i], style == i, () -> {
                            dialog.dismiss();
                            showCenterMenu(target);
                        });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.rightMargin = MiStepBarCustom.dp(context, 8);
                styles.addView(chip, lp);
            }
            android.widget.HorizontalScrollView styleScroll =
                    new android.widget.HorizontalScrollView(context);
            styleScroll.setHorizontalScrollBarEnabled(false);
            styleScroll.addView(styles);
            MiStepBarCustom.addSpaced(column, styleScroll, 12);
            // Preview at the real centre-slot size on a dark pill strip.
            FrameLayout strip = new FrameLayout(context);
            android.graphics.drawable.GradientDrawable stripBg =
                    new android.graphics.drawable.GradientDrawable();
            stripBg.setCornerRadius(MiStepBarCustom.dp(context, 24));
            stripBg.setColor(0xcc2b3038);
            strip.setBackground(stripBg);
            MiStepBarCustom.CenterView preview =
                    new MiStepBarCustom.CenterView(context);
            preview.applyOptions(options.withCenterStyle(style));
            FrameLayout.LayoutParams previewLp = new FrameLayout.LayoutParams(
                    MiStepBarCustom.dp(context, 150),
                    MiStepBarCustom.dp(context, 48), Gravity.CENTER);
            strip.addView(preview, previewLp);
            LinearLayout.LayoutParams stripLp =
                    new LinearLayout.LayoutParams(-1, MiStepBarCustom.dp(context, 64));
            stripLp.topMargin = MiStepBarCustom.dp(context, 14);
            column.addView(strip, stripLp);
            final android.widget.EditText[] brandHolder =
                    new android.widget.EditText[1];
            if (style == BarCustomPolicy.CENTER_BRAND) {
                brandHolder[0] = MiStepBarCustom.input(context,
                        options.centerText, "品牌字，如 大石头");
                MiStepBarCustom.addSpaced(column, brandHolder[0], 14);
            } else if (style == BarCustomPolicy.CENTER_DUAL) {
                List<String> chosen =
                        BarCustomPolicy.parseMetrics(options.centerMetrics);
                for (int row = 0; row < 2; row++) {
                    final int rowIndex = row;
                    MiStepBarCustom.addSpaced(column, MiStepBarCustom.label(
                            context, row == 0 ? "第一行" : "第二行", 13, true), 12);
                    LinearLayout chips = new LinearLayout(context);
                    chips.setOrientation(LinearLayout.HORIZONTAL);
                    for (int i = 0; i < BarCustomPolicy.METRIC_IDS.length; i++) {
                        String id = BarCustomPolicy.METRIC_IDS[i];
                        int slot = chosen.indexOf(id);
                        boolean inRow = slot >= 0
                                && (chosen.size() <= 2 ? rowIndex == 0
                                        : (slot < 2) == (rowIndex == 0));
                        TextView chip = MiStepBarCustom.chip(context,
                                BarCustomPolicy.METRIC_LABELS[i], inRow, () -> { });
                        chip.setAlpha(inRow ? 1f : 0.55f);
                        chip.setOnClickListener(v -> {
                            List<String> next = BarCustomPolicy.parseMetrics(
                                    options.centerMetrics);
                            if (next.contains(id)) {
                                if (next.size() <= 1) {
                                    Toast.makeText(context, "至少留一个指标",
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                next.remove(id);
                            } else if (next.size() >= 4) {
                                Toast.makeText(context, "最多显示四个指标",
                                        Toast.LENGTH_SHORT).show();
                                return;
                            } else if (rowIndex == 0) {
                                next.add(Math.min(2, next.size()), id);
                            } else {
                                next.add(id);
                            }
                            saveOptions(options.withCenterMetrics(
                                    String.join(",", next)));
                            header.center.applyOptions(options);
                            dialog.dismiss();
                            showCenterMenu(style);
                        });
                        LinearLayout.LayoutParams lp =
                                new LinearLayout.LayoutParams(-2, -2);
                        lp.rightMargin = MiStepBarCustom.dp(context, 8);
                        chips.addView(chip, lp);
                    }
                    android.widget.HorizontalScrollView scroll =
                            new android.widget.HorizontalScrollView(context);
                    scroll.setHorizontalScrollBarEnabled(false);
                    scroll.addView(chips);
                    MiStepBarCustom.addSpaced(column, scroll, 6);
                }
            } else {
                MiStepBarCustom.addSpaced(column, MiStepBarCustom.label(context,
                        "此样式不可自定义，指标沿用双行信息里的选择",
                        12, false), 12);
            }
            LinearLayout bottom = new LinearLayout(context);
            bottom.setOrientation(LinearLayout.HORIZONTAL);
            TextView save = MiStepBarCustom.rowButton(context, "保存", "", () -> {
                WorkspaceOptions next = options.withCenterStyle(style);
                if (brandHolder[0] != null)
                    next = next.withCenterText(
                            brandHolder[0].getText().toString());
                saveOptions(next);
                header.center.applyOptions(options);
                dialog.dismiss();
            });
            TextView restore = MiStepBarCustom.rowButton(
                    context, "恢复默认", "", () -> {
                        saveOptions(options.withCenterStyle(
                                        BarCustomPolicy.CENTER_BRAND)
                                .withCenterText("Mi Step")
                                .withCenterMetrics(
                                        BarCustomPolicy.DEFAULT_METRICS));
                        header.center.applyOptions(options);
                        dialog.dismiss();
                    });
            LinearLayout.LayoutParams saveLp =
                    new LinearLayout.LayoutParams(0, -2, 1f);
            saveLp.rightMargin = MiStepBarCustom.dp(context, 10);
            bottom.addView(save, saveLp);
            bottom.addView(restore, new LinearLayout.LayoutParams(0, -2, 1f));
            MiStepBarCustom.addSpaced(column, bottom, 16);
            return column;
        });
    }

    // ---- header (bottom pill / tablet compact) ------------------------

    private final class ControlsHeader extends FrameLayout {
        final MiStepBarCustom.CenterView center;
        final TextView title; // compact tablet only
        MiStepIconButton[] buttons = new MiStepIconButton[0];
        final List<String> buttonToolIds = new ArrayList<>();
        private final MiStepIconButton[] compactButtons;
        final MiStepIconButton tools;
        final TopBarSwapAnimation swap;
        final boolean compact;
        private int edge, buttonWidth, centerLeft, centerWidth;
        private int leftSlotWidth, rightSlotWidth, leftGroupLeft, rightGroupLeft;
        // 1000427 vertical side-dock layout: centre in the middle,
        // tools split above/below in display order.
        private boolean vertical;
        private int vCenterTop, vCenterHeight, vSlotHeight;
        private int vTopGroupTop, vBottomGroupTop;
        // Spec: exit/clipboard/centre fixed, other tools scroll.
        private int vScroll, vMaxScroll, vFixedTop, vFixedBottom;
        // 1000430 floating-ball capsule: tools only.
        // 1000438: multi-row wrap, no scrolling.
        private boolean ballMode;
        private int hScroll, hMaxScroll, hSlotWidth, hPad;
        private int hCols = 1, hRowHeight;
        private boolean layoutMainOnRight = mainOnRight;
        private Runnable afterSwapLayout;
        private boolean jiggling;

        ControlsHeader(Context context) {
            this(context, null);
        }

        ControlsHeader(Context context, Runnable toggleTools) {
            super(context);
            compact = toggleTools != null;
            setClipChildren(false);
            setClipToPadding(false);
            center = new MiStepBarCustom.CenterView(context);
            center.setOnClickListener(view -> {
                MiStepLog.i( "pill button click label=Mi Step title");
                listener.onOpenLandscape();
            });
            center.setOnLongClickListener(view -> {
                showCenterMenu();
                return true;
            });
            title = new TextView(context);
            title.setText("Mi Step");
            title.setTextColor(HyperOsStyle.textPrimary(context));
            title.setGravity(Gravity.CENTER);
            title.setSingleLine(true);
            title.setIncludeFontPadding(false);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setContentDescription("Mi Step，点按选择竖向窗口应用");
            title.setOnClickListener(view -> listener.onOpenLandscape());
            if (compact) {
                addView(title);
                MiStepIconButton exit = compactButton(MiStepIconButton.EXIT,
                        "退出 Mi Step", listener::onExit);
                MiStepIconButton settings = compactButton(MiStepIconButton.SETTINGS,
                        "打开系统设置", listener::onOpenSettings);
                MiStepIconButton clipboard = compactButton(MiStepIconButton.CLIPBOARD,
                        "剪贴板历史", listener::onOpenClipboard);
                MiStepIconButton previous = compactButton(MiStepIconButton.PREVIOUS,
                        "上一个快捷应用", () -> stepApp(-1));
                MiStepIconButton next = compactButton(MiStepIconButton.NEXT,
                        "下一个快捷应用", () -> stepApp(1));
                MiStepIconButton torch = compactButton(MiStepIconButton.TORCH,
                        "手电筒", listener::onToggleTorch);
                MiStepIconButton shot = compactButton(MiStepIconButton.SCREENSHOT,
                        "截图", listener::onScreenshot);
                MiStepIconButton record = compactButton(MiStepIconButton.RECORD,
                        "录屏", listener::onScreenRecord);
                compactButtons = new MiStepIconButton[]{exit, settings, clipboard,
                        previous, next, torch, shot, record};
                buttons = compactButtons;
                tools = compactButton(MiStepIconButton.TOOLS, "展开或收起工具",
                        toggleTools);
                exit.setExitLeft(mainOnRight);
            } else {
                addView(center);
                compactButtons = new MiStepIconButton[0];
                tools = null;
                rebuildBottom();
            }
            swap = new TopBarSwapAnimation(new TopBarSwapAnimation.Target() {
                public boolean ready() { return isAttachedToWindow() && isLaidOut(); }
                public void cancel() {
                    afterSwapLayout = null;
                    for (MiStepIconButton button : swapTargets()) {
                        button.animate().cancel();
                        button.setEnabled(true);
                    }
                }
                public void fade(float alpha, long duration, Runnable finished) {
                    ArrayList<MiStepIconButton> visible = new ArrayList<>();
                    for (MiStepIconButton button : swapTargets())
                        if (button.getVisibility() == View.VISIBLE) visible.add(button);
                    if (visible.isEmpty()) { finished.run(); return; }
                    for (int i = 0; i < visible.size(); i++) {
                        MiStepIconButton button = visible.get(i);
                        button.setEnabled(false);
                        button.animate().alpha(alpha).setStartDelay(0)
                                .setDuration(duration)
                                .withEndAction(i == visible.size() - 1 ? finished : null)
                                .start();
                    }
                }
                public void move(boolean right, Runnable laidOut) {
                    layoutMainOnRight = right;
                    if (!compact) {
                        // Icon order/places stay put; rebuild only
                        // refreshes the exit glyph direction.
                        rebuildBottom();
                    } else {
                        compactButtons[0].setExitLeft(right);
                    }
                    afterSwapLayout = laidOut;
                    requestLayout();
                }
                public void finish() {
                    for (MiStepIconButton button : swapTargets()) {
                        button.setAlpha(1f);
                        button.setScaleX(1f);
                        button.setScaleY(1f);
                        button.setEnabled(true);
                    }
                }
            }, mainOnRight);
        }

        private MiStepIconButton[] swapTargets() {
            if (!compact) return buttons;
            MiStepIconButton[] all = new MiStepIconButton[buttons.length + 1];
            System.arraycopy(buttons, 0, all, 0, buttons.length);
            all[buttons.length] = tools;
            return all;
        }

        private MiStepIconButton compactButton(int icon, String label,
                Runnable action) {
            MiStepIconButton view = new MiStepIconButton(getContext(), icon, label);
            view.setTooltipText(label);
            view.setOnClickListener(v -> {
                MiStepLog.i( "pill button click label=" + label
                        + " enabled=" + v.isEnabled());
                action.run();
            });
            addView(view);
            return view;
        }

        /** Visible tools in display order (edit state wins while editing).
         *  Bottom icons keep their places across left/right layout
         *  switches: no mirroring here (the rest of the layout, and
         *  the tablet compact header, still mirror as before). */
        List<String> visibleDisplayOrder() {
            List<String> display =
                    BarCustomPolicy.parseBottom(options.bottomOrder);
            List<String> visible = new ArrayList<>();
            for (String id : display) {
                int legacy = BarCustomPolicy.legacyButton(id);
                if (legacy >= 0 && !options.visible(legacy)) continue;
                visible.add(id);
            }
            return visible;
        }

        void rebuildBottom() {
            if (compact) return;
            for (MiStepIconButton button : buttons) removeView(button);
            List<String> display = editMode == 1 && editDisplayOrder != null
                    ? new ArrayList<>(editDisplayOrder)
                    : visibleDisplayOrder();
            buttonToolIds.clear();
            buttonToolIds.addAll(display);
            buttons = new MiStepIconButton[display.size()];
            for (int i = 0; i < display.size(); i++) {
                String id = display.get(i);
                String label = toolLabel(id);
                MiStepIconButton button = new MiStepIconButton(getContext(),
                        MiStepIconButton.iconForTool(id), label);
                button.setTooltipText(label);
                button.setWhiteIcon(headerExternal);
                if (ballMode) button.setIconColor(
                        capsuleDarkGlass ? 0xffffffff : 0xff232833);
                if ("exit".equals(id)) button.setExitLeft(layoutMainOnRight);
                if (id.startsWith("app:")) {
                    String pkg = id.substring(4);
                    for (QuickApp app : availableApps)
                        if (app.component.getPackageName().equals(pkg)
                                && app.icon != null) {
                            button.setAppIcon(app.icon);
                            break;
                        }
                }
                button.setOnClickListener(v -> runTool(id));
                button.setLongClickable(true);
                button.setOnLongClickListener(v -> {
                    enterBottomEdit();
                    return true;
                });
                buttons[i] = button;
                addView(button);
            }
            center.bringToFront();
            requestLayout();
        }

        private String toolLabel(String id) {
            return toolLabelFor(id);
        }

        void startJiggle() {
            jiggling = true;
            for (MiStepIconButton button : buttons) jiggle(button);
        }

        /** Stop jiggle rotation without resetting translations:
         *  used when a bottom drag grabs a button mid-jiggle. */
        void stopJiggleKeepTransforms() {
            jiggling = false;
            for (MiStepIconButton button : buttons) {
                button.animate().cancel();
                button.setRotation(0f);
                button.setLayerType(View.LAYER_TYPE_NONE, null);
            }
        }

        void stopJiggle() {
            jiggling = false;
            for (MiStepIconButton button : buttons) {
                button.animate().cancel();
                button.setRotation(0f);
                button.setLayerType(View.LAYER_TYPE_NONE, null);
                button.setScaleX(1f);
                button.setScaleY(1f);
                button.setTranslationX(0f);
                button.setTranslationY(0f);
            }
        }

        private void jiggle(MiStepIconButton button) {
            // Same gentle cycle as the top editor (was +/-2deg at
            // 110/220ms in phase: shaking/ghosting feedback).
            if (!jiggling) return;
            button.animate().cancel();
            button.setLayerType(View.LAYER_TYPE_HARDWARE, null);
            button.setRotation(-0.5f);
            button.animate().rotation(0.5f).setDuration(840)
                    .setStartDelay(Math.abs(button.hashCode()) % 240L)
                    .withEndAction(() -> {
                        if (jiggling) button.animate().rotation(-0.5f)
                                .setDuration(840)
                                .withEndAction(() -> jiggle(button)).start();
                    }).start();
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = View.MeasureSpec.getSize(widthSpec);
            int height = View.MeasureSpec.getSize(heightSpec);
            float density = getResources().getDisplayMetrics().density;
            if (compact) {
                edge = Math.max(2, Math.round(8f * density));
                buttonWidth = Math.max(1, Math.min(Math.round(44f * density),
                        (width - 2 * edge - Math.round(100f * density)) / 10));
                centerWidth = Math.max(1, width - 2 * (edge + 5 * buttonWidth));
                centerLeft = edge + 5 * buttonWidth;
                float preferred = 16.5f
                        * getResources().getDisplayMetrics().scaledDensity;
                title.getPaint().setTextSize(preferred);
                float textWidth = title.getPaint().measureText("Mi Step");
                android.graphics.Paint.FontMetrics metrics =
                        title.getPaint().getFontMetrics();
                float fit = Math.min(centerWidth / Math.max(1f, textWidth),
                        height / Math.max(1f, metrics.descent - metrics.ascent));
                title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                        preferred * Math.min(1f, fit));
                title.measure(View.MeasureSpec.makeMeasureSpec(
                        centerWidth, View.MeasureSpec.EXACTLY), heightSpec);
                for (MiStepIconButton button : buttons)
                    if (button.getVisibility() != View.GONE)
                        button.measure(View.MeasureSpec.makeMeasureSpec(
                                buttonWidth, View.MeasureSpec.EXACTLY), heightSpec);
                tools.measure(View.MeasureSpec.makeMeasureSpec(
                        buttonWidth, View.MeasureSpec.EXACTLY), heightSpec);
            } else if (ballMode) {
                vertical = false;
                edge = Math.max(2, Math.round(
                        FloatingBallPolicy.CAPSULE_PAD_DP * density));
                hPad = edge;
                hSlotWidth = Math.round(
                        FloatingBallPolicy.CAPSULE_SLOT_DP * density);
                hCols = FloatingBallPolicy.capsuleColumns(width, density);
                hRowHeight = Math.round(
                        FloatingBallPolicy.CAPSULE_ROW_DP * density);
                hMaxScroll = 0;
                hScroll = 0;
                center.measure(View.MeasureSpec.makeMeasureSpec(
                        0, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(
                                0, View.MeasureSpec.EXACTLY));
                for (MiStepIconButton button : buttons)
                    button.measure(View.MeasureSpec.makeMeasureSpec(
                            hSlotWidth, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(
                                    hRowHeight, View.MeasureSpec.EXACTLY));
            } else if (height > width * 3 / 2 && width > 0) {
                // Vertical side dock (1000427): same centre-fixed
                // semantics rotated. Centre height fixed, tools split
                // into upper/lower groups centred in their zones;
                // slots shrink only when many tools are present.
                vertical = true;
                edge = Math.max(2, Math.round(6f * density));
                int available = Math.max(1, height - 2 * edge);
                vCenterHeight = Math.min(
                        Math.round(SideDockPolicy.CENTER_DP * density),
                        Math.max(1, available / 4));
                vCenterTop = (height - vCenterHeight) / 2;
                int cap = Math.round(SideDockPolicy.SLOT_DP * density);
                int fixed = 0, scrollable = 0;
                for (String id : buttonToolIds)
                    if ("exit".equals(id) || "clipboard".equals(id)) fixed++;
                    else scrollable++;
                int zones = Math.max(1, available - vCenterHeight);
                // Slots keep finger size; overflow scrolls instead of
                // shrinking below a usable target.
                vSlotHeight = Math.max(Math.round(40f * density),
                        Math.min(cap, zones / Math.max(1, buttons.length)));
                int content = (fixed + scrollable) * vSlotHeight;
                vMaxScroll = Math.max(0, content - zones);
                vScroll = Math.max(0, Math.min(vMaxScroll, vScroll));
                vFixedTop = edge;
                vFixedBottom = height - edge - vSlotHeight;
                vTopGroupTop = edge + fixed * vSlotHeight;
                vBottomGroupTop = vCenterTop + vCenterHeight;
                center.measure(View.MeasureSpec.makeMeasureSpec(
                        width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(
                                vCenterHeight, View.MeasureSpec.EXACTLY));
                for (MiStepIconButton button : buttons)
                    button.measure(View.MeasureSpec.makeMeasureSpec(
                            width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(
                                    vSlotHeight, View.MeasureSpec.EXACTLY));
            } else {
                vertical = false;
                // Centre slot: fixed width, exactly centred, and never
                // stretched by deleting/adding tools. It only yields
                // when so many tools are present that slots would drop
                // below a usable size. Tools split into the two side
                // zones; each group is centred in its zone.
                int tier = FoldableGeometryPolicy.tier(width,
                        getResources().getDisplayMetrics().heightPixels);
                edge = Math.max(2, Math.round(8f * density));
                int count = Math.max(1, buttons.length);
                int leftCount = (buttons.length + 1) / 2;
                int rightCount = buttons.length - leftCount;
                int wantCenter = Math.round(width
                        * FoldableGeometryPolicy.centerFraction(tier));
                wantCenter = Math.max(Math.round(96f * density),
                        Math.min(Math.round(210f * density), wantCenter));
                int available = Math.max(1, width - 2 * edge);
                int minSlot = Math.round(26f * density);
                centerWidth = wantCenter;
                if (available - centerWidth < count * minSlot)
                    centerWidth = Math.max(Math.round(84f * density),
                            available - count * minSlot);
                centerWidth = Math.max(1, Math.min(centerWidth,
                        available - count * Math.round(18f * density)));
                centerLeft = (width - centerWidth) / 2;
                int leftZone = Math.max(0, centerLeft - edge);
                int rightZone = Math.max(0,
                        width - edge - (centerLeft + centerWidth));
                int cap = Math.round(
                        FoldableGeometryPolicy.bottomButtonCapDp(tier) * density);
                leftSlotWidth = leftCount > 0 ? Math.max(1,
                        Math.min(cap, leftZone / leftCount)) : 0;
                rightSlotWidth = rightCount > 0 ? Math.max(1,
                        Math.min(cap, rightZone / rightCount)) : 0;
                buttonWidth = Math.max(leftSlotWidth, rightSlotWidth);
                leftGroupLeft = edge
                        + Math.max(0, (leftZone - leftSlotWidth * leftCount) / 2);
                rightGroupLeft = centerLeft + centerWidth
                        + Math.max(0, (rightZone - rightSlotWidth * rightCount) / 2);
                center.measure(View.MeasureSpec.makeMeasureSpec(
                        centerWidth, View.MeasureSpec.EXACTLY), heightSpec);
                for (int i = 0; i < buttons.length; i++)
                    buttons[i].measure(View.MeasureSpec.makeMeasureSpec(
                            i < leftCount ? leftSlotWidth : rightSlotWidth,
                            View.MeasureSpec.EXACTLY), heightSpec);
            }
            setMeasuredDimension(width, height);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int width = r - l, height = b - t;
            if (compact) {
                title.layout(centerLeft, 0, centerLeft + centerWidth, height);
                MiStepIconButton[] left = layoutMainOnRight
                        ? new MiStepIconButton[]{compactButtons[0], compactButtons[1],
                                compactButtons[2], compactButtons[6]}
                        : new MiStepIconButton[]{tools, compactButtons[3],
                                compactButtons[4], compactButtons[5], compactButtons[7]};
                MiStepIconButton[] right = layoutMainOnRight
                        ? new MiStepIconButton[]{compactButtons[7], compactButtons[5],
                                compactButtons[3], compactButtons[4], tools}
                        : new MiStepIconButton[]{compactButtons[6], compactButtons[2],
                                compactButtons[1], compactButtons[0]};
                int x = edge;
                for (MiStepIconButton button : left)
                    if (button.getVisibility() != View.GONE) {
                        button.layout(x, 0, x + buttonWidth, height);
                        x += buttonWidth;
                    }
                int visibleRight = 0;
                for (MiStepIconButton button : right)
                    if (button.getVisibility() != View.GONE) visibleRight++;
                x = width - edge - visibleRight * buttonWidth;
                for (MiStepIconButton button : right)
                    if (button.getVisibility() != View.GONE) {
                        button.layout(x, 0, x + buttonWidth, height);
                        x += buttonWidth;
                    }
            } else if (ballMode) {
                center.layout(0, 0, 0, 0);
                // 1000438: row-major wrap, every tool visible.
                for (int i = 0; i < buttons.length; i++) {
                    int x = hPad + (i % hCols) * hSlotWidth;
                    int y = hPad + (i / hCols) * hRowHeight;
                    buttons[i].setVisibility(View.VISIBLE);
                    buttons[i].layout(x, y, x + hSlotWidth,
                            y + hRowHeight);
                }
            } else if (vertical) {
                center.layout(0, vCenterTop, width, vCenterTop + vCenterHeight);
                int scrollIndex = 0;
                int scrollTotal = 0;
                for (String id : buttonToolIds)
                    if (!"exit".equals(id) && !"clipboard".equals(id))
                        scrollTotal++;
                int topScrollCount = (scrollTotal + 1) / 2;
                for (int i = 0; i < buttons.length; i++) {
                    String id = i < buttonToolIds.size()
                            ? buttonToolIds.get(i) : "";
                    int slot = buttons[i].getMeasuredHeight();
                    if ("exit".equals(id)) {
                        buttons[i].setVisibility(View.VISIBLE);
                        buttons[i].layout(0, vFixedTop, width,
                                vFixedTop + slot);
                    } else if ("clipboard".equals(id)) {
                        buttons[i].setVisibility(View.VISIBLE);
                        buttons[i].layout(0, vFixedBottom, width,
                                vFixedBottom + slot);
                    } else {
                        boolean upper = scrollIndex < topScrollCount;
                        int zoneTop = upper ? vTopGroupTop : vBottomGroupTop;
                        int zoneBottom = upper ? vCenterTop
                                : vFixedBottom;
                        int within = upper ? scrollIndex
                                : scrollIndex - topScrollCount;
                        int y = zoneTop + within * slot - vScroll;
                        boolean inZone = y + slot > zoneTop
                                && y < zoneBottom;
                        buttons[i].setVisibility(inZone
                                ? View.VISIBLE : View.INVISIBLE);
                        buttons[i].layout(0, y, width, y + slot);
                        scrollIndex++;
                    }
                }
            } else {
                center.layout(centerLeft, 0, centerLeft + centerWidth, height);
                int leftCount = (buttons.length + 1) / 2;
                int x = leftGroupLeft;
                for (int i = 0; i < buttons.length; i++) {
                    if (i == leftCount) x = rightGroupLeft;
                    int slot = i < leftCount ? leftSlotWidth : rightSlotWidth;
                    buttons[i].layout(x, 0, x + slot, height);
                    x += slot;
                }
            }
            Runnable laidOut = afterSwapLayout;
            afterSwapLayout = null;
            if (laidOut != null) laidOut.run();
        }
    }
}
