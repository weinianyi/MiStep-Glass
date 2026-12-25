package com.jiusis.mistep;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.graphics.Typeface;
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
    private final MiStepControlCenter musicCenter;
    private final MiStepControlCenter controlsCenter;
    private final FrameLayout musicPageView;
    private final FrameLayout controlsPageView;
    private final MiStepTopGrid topGrid;
    /** Left-swipe page: second editable widget grid (v1.0.50),
     *  defaulting to the three control groups. */
    private final MiStepTopGrid sideGrid;
    /** Grid the top editor currently acts on (main or side). */
    private MiStepTopGrid editGrid;
    private boolean mainOnRight;
    private int statusBarInset;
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
                    android.util.Log.w("MiStepProbe", "quick app picker unavailable", unavailable);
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
        });
        topGrid.setWidgets(BarCustomPolicy.parseTop(""));
        addView(topGrid, new FrameLayout.LayoutParams(-1, 1));
        musicCenter = new MiStepControlCenter(context);
        musicCenter.showMusicPage();
        controlsCenter = new MiStepControlCenter(context);
        controlsCenter.showControlPage();
        sideGrid = new MiStepTopGrid(context, controlsCenter,
                new MiStepTopGrid.Callbacks() {
            @Override public void onWidgetTap(
                    BarCustomPolicy.Widget widget, View anchor) {
                runWidget(widget, anchor);
            }
            @Override public void onEnterEdit() {
                enterTopEdit(sideGrid);
            }
        });
        sideGrid.setWidgets(BarCustomPolicy.parseTopSide(""));
        editGrid = topGrid;
        musicPageView = sidePage(context, musicCenter);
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

    void setMainOnRight(boolean right) {
        if (mainOnRight == right) return;
        mainOnRight = right;
        header.swap.setRight(right);
        if (tabletHeader != null) tabletHeader.swap.setRight(right);
    }

    void applyOptions(WorkspaceOptions next) {
        options = next;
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
            if (topChanged) topGrid.setWidgets(topGrid.widgets());
            if (sideChanged) sideGrid.setWidgets(sideGrid.widgets());
            if ((topChanged || sideChanged) && editMode == 2)
                editGrid.setEditing(true);
        }
        if (editMode == 0) {
            header.rebuildBottom();
            header.center.applyOptions(options);
            topGrid.setWidgets(BarCustomPolicy.parseTop(options.topWidgets));
            sideGrid.setWidgets(
                    BarCustomPolicy.parseTopSide(options.topWidgetsSide));
        }
        if (tabletHeader != null) applyHeaderOptions(tabletHeader);
        controlCenter.applyOptions(options);
        musicCenter.applyOptions(options);
        controlsCenter.applyOptions(options);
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
        topGrid.setTranslationX(-pagerShift);
        musicPageView.setTranslationX(-span - pagerShift);
        controlsPageView.setTranslationX(span - pagerShift);
        if (tabletHeader != null) {
            musicPageView.setVisibility(View.INVISIBLE);
            controlsPageView.setVisibility(View.INVISIBLE);
            return;
        }
        musicPageView.setVisibility(pagerPage == -1 || pagerTargetPage == -1
                || pagerShift < 0f ? View.VISIBLE : View.INVISIBLE);
        controlsPageView.setVisibility(pagerPage == 1 || pagerTargetPage == 1
                || pagerShift > 0f ? View.VISIBLE : View.INVISIBLE);
    }

    private void cancelPagerAnimation() {
        android.animation.ValueAnimator old = pagerAnimator;
        pagerAnimator = null;
        if (old != null) old.cancel();
    }

    private void resetPager() {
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

    private void settlePager(int target) {
        cancelPagerAnimation();
        pagerPage = Math.max(-1, Math.min(1, target));
        pagerTargetPage = pagerPage;
        float end = pagerPage * pagerSpan();
        if (!isAttachedToWindow()
                || !android.animation.ValueAnimator.areAnimatorsEnabled()
                || Math.abs(end - pagerShift) < 1f) {
            pagerShift = end;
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
                pagerShift = end;
                renderPager();
            }
        });
        renderPager();
        next.start();
    }

    /** The music seek bar owns horizontal drags starting on it. */
    private boolean pagerSeekBarHit(float rawX, float rawY) {
        if (pagerPage != -1) return false;
        android.widget.SeekBar seek = findSeekBar(musicPageView);
        if (seek == null || !seek.isShown()) return false;
        int[] loc = new int[2];
        seek.getLocationOnScreen(loc);
        int padY = MiStepBarCustom.dp(getContext(), 8);
        return rawX >= loc[0] && rawX < loc[0] + seek.getWidth()
                && rawY >= loc[1] - padY
                && rawY < loc[1] + seek.getHeight() + padY;
    }

    private android.widget.SeekBar findSeekBar(View view) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view instanceof android.widget.SeekBar)
            return (android.widget.SeekBar) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                android.widget.SeekBar found = findSeekBar(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (tabletHeader != null && (!tabletToolsExpanded || tabletToolsAnimator != null)) return true;
        if (editMode == 0 && tabletHeader == null) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                float x = event.getX(), y = event.getY();
                boolean inPage = x >= topGrid.getLeft()
                        && x < topGrid.getLeft() + topGrid.getWidth()
                        && y >= topGrid.getTop()
                        && y < topGrid.getTop() + topGrid.getHeight();
                pagerTracking = inPage && topGrid.getVisibility() == View.VISIBLE
                        && !pagerSeekBarHit(event.getRawX(), event.getRawY());
                pagerDragging = false;
                if (pagerTracking) {
                    cancelPagerAnimation();
                    pagerDownX = event.getRawX();
                    pagerDownY = event.getRawY();
                    pagerStartShift = pagerShift;
                    pagerStartPage = Math.max(-1, Math.min(1,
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
                    if (shift < -span) shift = -span + (shift + span) * 0.35f;
                    if (shift > span) shift = span + (shift - span) * 0.35f;
                    pagerShift = shift;
                    pagerTargetPage = Math.max(-1, Math.min(1,
                            Math.round(shift / span)));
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
            } else if (action == MotionEvent.ACTION_POINTER_DOWN
                    && pagerDragging) {
                pagerTracking = false;
                pagerDragging = false;
                settlePager(Math.round(pagerShift / pagerSpan()));
                return true;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    void stepApp(int direction) { quickRail.stepAndLaunch(direction); }

    /** Page dots live under the side column; centre keeps its style. */
    void setSidePageLabel(String label) {
        // v1.0.41: centre content is user-chosen; nothing to update.
    }

    /** Move the toolbar header to the bottom pill; app rail stays in the panel. */
    View detachHeader() {
        headerExternal = true;
        removeView(header);
        header.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        for (MiStepIconButton b : header.buttons) b.setWhiteIcon(true);
        requestLayout();
        return header;
    }

    private View pillViewAt(float rawX) {
        if (!headerExternal) return null;
        int[] loc = new int[2];
        for (MiStepIconButton button : header.buttons) {
            if (button.getVisibility() != View.VISIBLE || !button.isEnabled()) continue;
            button.getLocationOnScreen(loc);
            if (rawX >= loc[0] && rawX < loc[0] + button.getWidth()) return button;
        }
        if (header.center.getVisibility() == View.VISIBLE) {
            header.center.getLocationOnScreen(loc);
            if (rawX >= loc[0] && rawX < loc[0] + header.center.getWidth())
                return header.center;
        }
        MiStepIconButton nearest = null;
        float nearestDist = Float.MAX_VALUE;
        for (MiStepIconButton button : header.buttons) {
            if (button.getVisibility() != View.VISIBLE || !button.isEnabled()) continue;
            button.getLocationOnScreen(loc);
            float dist = Math.abs(rawX - (loc[0] + button.getWidth() / 2f));
            if (dist < nearestDist) { nearestDist = dist; nearest = button; }
        }
        return nearest != null && nearestDist <= nearest.getWidth() ? nearest : null;
    }

    void setPillPressedAt(float rawX, boolean pressed) {
        View view = pillViewAt(rawX);
        if (view != null) view.setPressed(pressed);
        if (!pressed) {
            for (MiStepIconButton button : header.buttons) button.setPressed(false);
            header.center.setPressed(false);
        }
    }

    String performPillTapAt(float rawX) {
        if (editMode != 0) return null;
        View view = pillViewAt(rawX);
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
        View view = pillViewAt(rawX);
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
            int[] panel = RenderGeometry.panelBounds(screenWidth, screenHeight);
            int edge = geometry != null ? geometry.edge
                    : RenderGeometry.x(8, screenWidth);
            int blankTop = geometry != null ? geometry.blankTop : 0;
            int blankBottom = geometry != null && geometry.blankBottom > geometry.blankTop
                    ? geometry.blankBottom : panel[3] - panel[1];
            int[] fixed = RenderGeometry.clipboardArea(screenWidth, screenHeight,
                    edge, blankTop, blankBottom);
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
        musicCenter.setCutouts(cutoutBounds, c.leftMargin, c.topMargin);
        controlsCenter.setCutouts(cutoutBounds, c.leftMargin, c.topMargin);
        return insets;
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = View.MeasureSpec.getSize(widthSpec);
        int height = View.MeasureSpec.getSize(heightSpec);
        geometry = new TopBarGeometry(width, height, Math.min(statusBarInset, height - 1),
                getResources().getDisplayMetrics().density, DeviceProfile.isTablet(getContext()),
                tabletHeaderHeight, railExternal && tabletHeaderHeight == 0,
                headerExternal && tabletHeaderHeight == 0);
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
        musicCenter.setCutouts(cutoutBounds, c.leftMargin, c.topMargin);
        controlsCenter.setCutouts(cutoutBounds, c.leftMargin, c.topMargin);
        if (!pagerDragging && pagerAnimator == null)
            pagerShift = pagerPage * pagerSpan();
        renderPager();
        super.onMeasure(widthSpec, heightSpec);
    }

    void setWallpaperBackdrop(Bitmap bitmap, int width, int height) {
        if (bitmap == null || bitmap.isRecycled()) return;
        glassWallpaper = bitmap; glassWidth = width; glassHeight = height;
        controlCenter.setWallpaper(bitmap, width, height);
        musicCenter.setWallpaper(bitmap, width, height);
        controlsCenter.setWallpaper(bitmap, width, height);
        if (tabletHeaderHeight > 0) { setBackground(null); return; }
        setBackground(HyperOsStyle.glassBlock(bitmap, width, height,
                glassOriginX, glassOriginY,
                HyperOsStyle.tintArgb(RenderGeometry.PANEL_TINT, RenderGeometry.PANEL_ALPHA),
                RenderGeometry.radius(RenderGeometry.PANEL_RADIUS, width),
                RenderGeometry.strokeWidth(width)));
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
        musicCenter.coverCodeButtons(covered, animate);
        controlsCenter.coverCodeButtons(covered, animate);
    }

    // ---- tool / widget actions ---------------------------------------

    private void runTool(String toolId) {
        if (editMode != 0) return;
        android.util.Log.i("MiStepProbe", "pill tool click id=" + toolId);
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
                            sideGrid.widgets())));
        }
    }

    private void finishEdit() {
        editMode = 0;
        publishTopEditor(false);
        editDisplayOrder = null;
        MiStepBarCustom.editorOpen = false;
        if (editorOverlay != null && overlayHost != null)
            overlayHost.removeView(editorOverlay);
        editorOverlay = null;
        if (topGrid.editing()) topGrid.setEditing(false);
        if (sideGrid.editing()) sideGrid.setEditing(false);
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
        overlay.setBackgroundColor(0x40000000);
        overlay.setClickable(true);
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
                    barLoc[1] + getHeight() - hostLoc[1]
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
        String resetLabel = bottomEditor ? "恢复底栏默认"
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
        for (BarCustomPolicy.Widget w : sideGrid.widgets())
            if (w == widget) return sideGrid;
        return topGrid;
    }

    private void saveBothGrids() {
        saveOptions(options
                .withTopWidgets(
                        BarCustomPolicy.serializeTop(topGrid.widgets()))
                .withTopWidgetsSide(
                        BarCustomPolicy.serializeTop(sideGrid.widgets())));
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

    private boolean handleEditorTouch(MotionEvent event) {
        float rawX = event.getRawX(), rawY = event.getRawY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downRawX = rawX; downRawY = rawY; dragMoved = false;
                if (editMode == 1) beginBottomDrag(rawX, rawY);
                else if (editMode == 2) beginTopDrag(rawX, rawY);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(rawX - downRawX) + Math.abs(rawY - downRawY)
                        > MiStepBarCustom.dp(getContext(), 8)) dragMoved = true;
                if (editMode == 1) moveBottomDrag(rawX, rawY);
                else if (editMode == 2) moveTopDrag(rawX, rawY);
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
                    if (editMode == 1 && header.buttons.length > 0) {
                        int[] loc = new int[2];
                        header.buttons[0].getLocationOnScreen(loc);
                        inPillBand = rawY >= loc[1]
                                - MiStepBarCustom.dp(getContext(), 64);
                    }
                    if (!inPillBand) closeEditors(true);
                }
                dragToolId = null;
                dragWidget = null;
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
    private float dragSlotTop;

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
        // Enlarged grab zone: nearest button within a generous band
        // around the pill, so long-press drag is easy to start.
        int padX = MiStepBarCustom.dp(getContext(), 18);
        int padTop = MiStepBarCustom.dp(getContext(), 56);
        int padBottom = MiStepBarCustom.dp(getContext(), 28);
        int[] loc = new int[2];
        int best = -1;
        float bestDist = Float.MAX_VALUE;
        int bestLeft = 0, bestTop = 0;
        dragSlotLeft = new float[header.buttons.length];
        dragSlotCenter = new float[header.buttons.length];
        dragButtonLeft = new float[header.buttons.length];
        for (int i = 0; i < header.buttons.length; i++) {
            MiStepIconButton button = header.buttons[i];
            button.getLocationOnScreen(loc);
            float layoutLeft = loc[0] - button.getTranslationX();
            dragSlotLeft[i] = layoutLeft;
            dragButtonLeft[i] = layoutLeft;
            dragSlotCenter[i] = layoutLeft + button.getWidth() / 2f;
            dragSlotTop = loc[1] - button.getTranslationY();
            if (rawX < loc[0] - padX
                    || rawX >= loc[0] + button.getWidth() + padX
                    || rawY < loc[1] - padTop
                    || rawY >= loc[1] + button.getHeight() + padBottom)
                continue;
            float dist = Math.abs(rawX - dragSlotCenter[i]);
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
        int index = editDisplayOrder.indexOf(dragToolId);
        if (index < 0 || index >= header.buttons.length) return;
        // Button instances never rebuild mid-drag; the dragged one
        // is whichever instance carries the tool id.
        int instance = header.buttonToolIds.indexOf(dragToolId);
        if (instance < 0) return;
        MiStepIconButton button = header.buttons[instance];
        button.setTranslationX(rawX - dragGrabDx - dragButtonLeft[instance]);
        button.setTranslationY(rawY - dragGrabDy - dragSlotTop);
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
        float centreX = rawX - dragGrabDx + button.getWidth() / 2f;
        float hysteresis = MiStepBarCustom.dp(getContext(), 5);
        int target = index;
        while (target + 1 < dragSlotCenter.length
                && centreX > dragSlotCenter[target + 1] + hysteresis)
            target++;
        while (target - 1 >= 0
                && centreX < dragSlotCenter[target - 1] - hysteresis)
            target--;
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
            float want = dragSlotLeft[position] - dragButtonLeft[i];
            MiStepIconButton other = header.buttons[i];
            other.animate().cancel();
            other.setRotation(0f);
            other.animate().translationX(want).setDuration(150).start();
        }
    }

    private void endBottomDrag(float rawX, float rawY, boolean cancelled) {
        if (dragToolId == null || editDisplayOrder == null) return;
        String toolId = dragToolId;
        dragToolId = null;
        dragSlotLeft = dragSlotCenter = dragButtonLeft = null;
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
        dragStartRawX = rawX;
        dragStartRawY = rawY;
        // Corner zones reach 24dp outside the widget (grabbable
        // when shrunk) but only the badge's own 13dp inside, so
        // the rest of the body stays a move handle.
        int half = MiStepBarCustom.dp(getContext(), 24);
        int halfIn = MiStepBarCustom.dp(getContext(), 13);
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
            while (true) {
                int[] size = BarCustomPolicy.resizeTop(
                        dragWidget.type, wantW, wantH, editGrid.columns());
                BarCustomPolicy.Widget probe = dragWidget.copy();
                probe.w = size[0];
                probe.h = size[1];
                if (BarCustomPolicy.canPlace(others, probe, editGrid.columns())) {
                    dragWidget.w = size[0];
                    dragWidget.h = size[1];
                    editGrid.requestLayout();
                    return;
                }
                // Blocked while growing: settle for the largest size
                // that fits instead of refusing the whole drag.
                if (wantW <= dragWidget.w && wantH <= dragWidget.h) return;
                if (wantW > dragWidget.w) wantW--;
                if (wantH > dragWidget.h) wantH--;
            }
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
        List<BarCustomPolicy.Widget> others = new ArrayList<>(editGrid.widgets());
        others.remove(dragWidget);
        // Full move first, then slide along one axis so a diagonal
        // block still lets the widget reach the edge.
        int[][] tries = {{cellX, cellY}, {cellX, dragWidget.y},
                {dragWidget.x, cellY}};
        for (int[] want : tries) {
            BarCustomPolicy.Widget probe = dragWidget.copy();
            probe.x = Math.max(0,
                    Math.min(editGrid.columns() - probe.w, want[0]));
            probe.y = Math.max(0, Math.min(
                    BarCustomPolicy.GRID_ROWS - probe.h, want[1]));
            if (BarCustomPolicy.canPlace(others, probe,
                    editGrid.columns())) {
                if (dragWidget.x != probe.x || dragWidget.y != probe.y) {
                    dragWidget.x = probe.x;
                    dragWidget.y = probe.y;
                    editGrid.requestLayout();
                }
                return;
            }
        }
    }

    private void endTopDrag(boolean cancelled) {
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
        }
    }

    // ---- library / config dialogs ------------------------------------

    private void showBottomLibrary() {
        MiStepBarCustom.showDialogAnchored(getContext(), header.center, (context, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(context);
            column.addView(dialogHeader(context, "添加工具", dialog::dismiss));
            LinearLayout list = MiStepBarCustom.column(context);
            for (String id : BarCustomPolicy.BOTTOM_LIBRARY) {
                boolean present = editDisplayOrder != null
                        && editDisplayOrder.contains(id);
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
                                + (present && !repeatable ? "  ·  已在底栏" : ""),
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
                        showAppPicker(false);
                    } else if ("custom_shortcut".equals(id)) {
                        showAppPicker(true);
                    } else {
                        addBottomTool(id);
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

    private void showAppPicker(boolean shortcut) {
        MiStepBarCustom.showDialog(getContext(), (context, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(context);
            column.addView(dialogHeader(context,
                    shortcut ? "选择应用的快捷方式" : "选择应用", () -> {
                        dialog.dismiss();
                        showBottomLibrary();
                    }));
            LinearLayout list = MiStepBarCustom.column(context);
            for (QuickApp app : availableApps) {
                TextView row = MiStepBarCustom.rowButton(context, app.label,
                        app.component.getPackageName(), () -> {
                            dialog.dismiss();
                            if (shortcut) showShortcutPicker(app);
                            else addBottomTool("app:" + app.component.getPackageName());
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

    private void showShortcutPicker(QuickApp app) {
        String pkg = app.component.getPackageName();
        List<android.content.pm.ShortcutInfo> shortcuts =
                MiStepBarActions.shortcutsOf(getContext(), pkg);
        if (shortcuts.isEmpty()) {
            Toast.makeText(getContext(),
                    "这个应用没有可读的快捷方式，已改为添加应用本身",
                    Toast.LENGTH_LONG).show();
            addBottomTool("app:" + pkg);
            return;
        }
        MiStepBarCustom.showDialog(getContext(), (context, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(context);
            column.addView(dialogHeader(context,
                    app.label + "的快捷方式", () -> {
                        dialog.dismiss();
                        showAppPicker(true);
                    }));
            LinearLayout list = MiStepBarCustom.column(context);
            for (android.content.pm.ShortcutInfo info : shortcuts) {
                CharSequence label = info.getShortLabel();
                TextView row = MiStepBarCustom.rowButton(context,
                        label == null ? info.getId() : label.toString(), "", () -> {
                            dialog.dismiss();
                            addBottomTool("shortcut:" + pkg + "/" + info.getId());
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
            case "clock": case "clock_bare": return "10:55 ☀6°";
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
                    (editGrid == sideGrid ? "副页" : "顶栏")
                            + "没空位了，先删一个控件",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        String baseType = BarCustomPolicy.topBaseType(type);
        String extra = "countdown".equals(baseType) ? "距元旦|2027-01-01"
                : "custom_text".equals(baseType) ? "自定义文字|0,0,1,1"
                : "news".equals(baseType) ? "chinanews,0"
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
                || "clock".equals(baseType))
            showWidgetConfig(added);
    }

    private void showWidgetConfig(BarCustomPolicy.Widget widget) {
        switch (BarCustomPolicy.topBaseType(widget.type)) {
            case "countdown": showCountdownConfig(widget); return;
            case "custom_text": showTextConfig(widget); return;
            case "custom_image": showImageConfig(widget); return;
            case "news": showNewsConfig(widget); return;
            case "clock": showClockConfig(widget); return;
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
            TextView save = MiStepBarCustom.rowButton(context, "保存", "", () -> {
                widget.extra = BarCustomPolicy.clockExtra(flags);
                dialog.dismiss();
                refreshGridAfterConfig(widget);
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
        android.util.Log.i("MiStepProbe", "custom text config open editMode="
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
                android.util.Log.i("MiStepProbe", "custom text config save");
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
        pick.putExtra(PickImageActivity.EXTRA_INDEX,
                grid.widgets().indexOf(widget));
        pick.putExtra(PickImageActivity.EXTRA_X, widget.x);
        pick.putExtra(PickImageActivity.EXTRA_Y, widget.y);
        pick.putExtra(PickImageActivity.EXTRA_W, widget.w);
        pick.putExtra(PickImageActivity.EXTRA_H, widget.h);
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
                android.util.Log.i("MiStepProbe", "pill button click label=Mi Step title");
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
                android.util.Log.i("MiStepProbe", "pill button click label=" + label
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
            if (id.startsWith("app:")) {
                String pkg = id.substring(4);
                for (QuickApp app : availableApps)
                    if (app.component.getPackageName().equals(pkg))
                        return app.label;
                return pkg;
            }
            if (id.startsWith("shortcut:")) return "快捷方式";
            return BarCustomPolicy.bottomLabel(id);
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
            }
        }

        void stopJiggle() {
            jiggling = false;
            for (MiStepIconButton button : buttons) {
                button.animate().cancel();
                button.setRotation(0f);
                button.setScaleX(1f);
                button.setScaleY(1f);
                button.setTranslationX(0f);
                button.setTranslationY(0f);
            }
        }

        private void jiggle(MiStepIconButton button) {
            if (!jiggling) return;
            button.animate().cancel();
            button.setRotation(-2f);
            button.animate().rotation(2f).setDuration(110)
                    .withEndAction(() -> {
                        if (jiggling) button.animate().rotation(-2f)
                                .setDuration(220)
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
            } else {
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
