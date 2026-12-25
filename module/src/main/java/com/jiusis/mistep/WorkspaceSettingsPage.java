package com.jiusis.mistep;

import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.RoundRectShape;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;


/** 1000457: settings rebuilt in MiStep-Glass style only -- glass
 *  cards with double stroke over a soft gradient, own spacing.
 *  The old (original) page/layout and the dead control-center /
 *  bottom-button pages are gone. */
final class WorkspaceSettingsPage extends FrameLayout {
    private static final int HOME = 0, CONTROL = 1, HEADER = 2, SWAP = 3, LOGS = 4, GESTURE = 5,
            ABOUT = 6, DONATE = 7, DONOR_THANKS = 8, QUICK = 9, ORIGINAL = 10, MAINTAINER_DONATE = 11, LYRICS = 12;
    private static final int BLUE = HyperOsStyle.CONTROL_ACCENT;
    // 本版维护者（大石头）主页。酷安地址留空时关于页显示「酷安（待补充）」且不跳转。
    private static final String MAINTAINER_GITHUB_URL = "https://github.com/weinianyi/MiStep-Glass";
    private static final String MAINTAINER_COOLAPK_URL = "https://www.coolapk.com/u/2762332";
    private final SettingsActivity activity;
    private final boolean dark;
    private final int primary, secondary, surface;
    private final int[] scrollPositions = new int[LYRICS + 1];
    private boolean started;
    private final RuntimeLogController runtimeLogs;
    private TextView logStatus, logPreview;
    private View refreshLogs, exportLogs, copyLockLogs, shareLockLogs;
    private TextView recordLogs;
    private final RadioButton[] choices = new RadioButton[2];
    private final boolean[] nativeChoices = new boolean[2];
    private final android.database.ContentObserver gestureObserver =
            new android.database.ContentObserver(new android.os.Handler(android.os.Looper.getMainLooper())) {
        @Override public void onChange(boolean selfChange) {
            if (screen == HOME || screen == GESTURE) show(screen, false);
        }
    };
    private int screen;
    private ScrollView scroll;
    private LinearLayout content;

    WorkspaceSettingsPage(SettingsActivity activity, Bundle state, RuntimeLogController runtimeLogs) {
        super(activity);
        this.activity = activity;
        this.runtimeLogs = runtimeLogs;
        QuickOpen.syncDesktopIcon(activity);
        dark = (getResources().getConfiguration().uiMode & 48) == 32;
        primary = dark ? 0xfff4f7fb : 0xff17202b;
        secondary = dark ? 0xffa7b0bf : 0xff66727f;
        // Translucent glass card fill over the activity gradient.
        surface = dark ? 0xcc232833 : 0xb8ffffff;
        if (state != null) {
            int[] saved = state.getIntArray("settings_scroll");
            if (saved != null)
                System.arraycopy(saved, 0, scrollPositions, 0, Math.min(saved.length, scrollPositions.length));
        }
        int restored = state == null ? HOME : state.getInt("settings_page", HOME);
        if (restored == CONTROL || restored == HEADER) restored = HOME;
        show(restored == DONATE || restored == DONOR_THANKS ? ABOUT
                : restored >= HOME && restored <= LYRICS ? restored : HOME, false);
    }

    void save(Bundle state) {
        scrollPositions[screen] = scroll.getScrollY();
        state.putInt("settings_page", screen);
        state.putIntArray("settings_scroll", scrollPositions);
    }

    void refreshLayout() {
        show(screen, false);
    }

    boolean goBack() {
        if (screen == HOME) return false;
        show(screen == MAINTAINER_DONATE || screen == ORIGINAL ? ABOUT : HOME, true);
        return true;
    }

    private void show(int next, boolean animate) {
        if (scroll != null) scrollPositions[screen] = scroll.getScrollY();
        screen = next;
        removeAllViews();
        scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        FrameLayout centered = new FrameLayout(activity);
        content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), dp(6), dp(14), dp(36));
        int width = getResources().getDisplayMetrics().widthPixels;
        centered.addView(content, new FrameLayout.LayoutParams(width > dp(680) ? dp(680) : -1,
                -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        scroll.addView(centered, new ScrollView.LayoutParams(-1, -1));
        addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        String title = next == SWAP ? "主副交换逻辑" : next == LOGS ? "运行日志"
                : next == GESTURE ? "唤出手势" : next == ABOUT ? "关于 MiStep-Glass"
                : next == DONATE ? "支持 MiStep" : next == DONOR_THANKS ? "捐赠致谢"
                : next == QUICK ? "快捷开关" : next == ORIGINAL ? "原项目与致谢"
                : next == MAINTAINER_DONATE ? "捐赠支持" : next == LYRICS ? "在线歌词" : "MiStep-Glass";
        activity.setPageTitle(title);
        if (next == HOME) home();
        else if (next == LOGS) logs();
        else if (next == SWAP) swap();
        else if (next == GESTURE) gesture();
        else if (next == QUICK) quickOpen();
        else if (next == ABOUT) about();
        else if (next == MAINTAINER_DONATE) maintainerDonate();
        else if (next == ORIGINAL) originalAuthorSection();
        else if (next == LYRICS) lyrics();
        else home();
        int restoreY = scrollPositions[next];
        scroll.post(() -> scroll.scrollTo(0, restoreY));
        if (animate && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            content.setAlpha(0f);
            content.animate().alpha(1f).setDuration(160).start();
        }
    }

    private void home() {
        WorkspaceOptions options = WorkspaceSettingsStore.read(activity);
        // Top/bottom bars are customized in place by long-press;
        // no settings controls here, they only interfered.
        section("交互");
        LinearLayout interaction = card();
        menu(interaction, "主副交换逻辑", WorkspaceOptions.modeLabel(options.swapMode), () -> show(SWAP, true));
        divider(interaction);
        menu(interaction, "唤出手势", gestureLabel(EntryGesturePolicy.effectiveMode(
                        options.entryGesture, EntryGestureSettings.lineHidden(activity))),
                () -> show(GESTURE, true));
        divider(interaction);
        menu(interaction, "快捷开关", quickOpenSummary(), () -> show(QUICK, true));
        divider(interaction);
        LinearLayout lockRow = row();
        TextView lockLabel = text("锁屏时保留 MiStep-Glass", 17, primary);
        lockLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        lockRow.addView(lockLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Switch keepOnLock = settingsSwitch("锁屏时保留 MiStep-Glass", options.keepOnLock);
        lockRow.addView(keepOnLock, new LinearLayout.LayoutParams(-2, -2));
        keepOnLock.setOnCheckedChangeListener((button, checked) -> {
            WorkspaceOptions current = WorkspaceSettingsStore.read(activity);
            if (current.keepOnLock == checked) return;
            if (!persist(current.withKeepOnLock(checked))) button.setChecked(!checked);
        });
        lockRow.setOnClickListener(v -> keepOnLock.toggle());
        interaction.addView(lockRow);
        divider(interaction);
        LinearLayout refreshRow = row();
        TextView refreshLabel = text("工作区锁定高刷新率", 17, primary);
        refreshLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        refreshRow.addView(refreshLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Switch lockRefresh = settingsSwitch("工作区锁定高刷新率", options.lockHighRefresh);
        refreshRow.addView(lockRefresh, new LinearLayout.LayoutParams(-2, -2));
        lockRefresh.setOnCheckedChangeListener((button, checked) -> {
            WorkspaceOptions current = WorkspaceSettingsStore.read(activity);
            if (current.lockHighRefresh == checked) return;
            if (!persist(current.withLockHighRefresh(checked))) button.setChecked(!checked);
        });
        refreshRow.setOnClickListener(v -> lockRefresh.toggle());
        interaction.addView(refreshRow);
        divider(interaction);
        LinearLayout imeRow = row();
        TextView imeLabel = text("输入法不跟随缩放", 17, primary);
        imeLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        imeRow.addView(imeLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Switch imeNoScale = settingsSwitch("输入法不跟随缩放", options.imeNoScale);
        imeRow.addView(imeNoScale, new LinearLayout.LayoutParams(-2, -2));
        imeNoScale.setOnCheckedChangeListener((button, checked) -> {
            WorkspaceOptions current = WorkspaceSettingsStore.read(activity);
            if (current.imeNoScale == checked) return;
            if (!persist(current.withImeNoScale(checked))) button.setChecked(!checked);
        });
        imeRow.setOnClickListener(v -> imeNoScale.toggle());
        interaction.addView(imeRow);
        divider(interaction);
        LinearLayout sideDockRow = row();
        TextView sideDockLabel = text("悬浮球功能", 17, primary);
        sideDockLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        sideDockRow.addView(sideDockLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Switch sideDock = settingsSwitch("悬浮球功能", options.sideDock);
        sideDockRow.addView(sideDock, new LinearLayout.LayoutParams(-2, -2));
        sideDock.setOnCheckedChangeListener((button, checked) -> {
            WorkspaceOptions current = WorkspaceSettingsStore.read(activity);
            if (current.sideDock == checked) return;
            if (!persist(current.withSideDock(checked))) button.setChecked(!checked);
        });
        sideDockRow.setOnClickListener(v -> sideDock.toggle());
        interaction.addView(sideDockRow);
        divider(interaction);
        // 1000431: hidden ball is recalled from settings (user).
        menu(interaction, "显示悬浮球", "隐藏后点此调出", () -> {
            WorkspaceOptions current = WorkspaceSettingsStore.read(activity);
            FloatingBallPolicy.State state =
                    FloatingBallPolicy.parse(current.ballState);
            state.showGen++;
            if (persist(current.withSideDock(true).withBallState(
                    FloatingBallPolicy.serialize(state)))) {
                sideDock.setChecked(true);
                Toast.makeText(activity, "悬浮球已调出",
                        Toast.LENGTH_SHORT).show();
            }
        });
        // 1000441: ball size slider (same state as long-press menu).
        divider(interaction);
        LinearLayout ballSizeRow = row();
        FloatingBallPolicy.State ballSizeState =
                FloatingBallPolicy.parse(options.ballState);
        TextView ballSizeLabel = text(
                "悬浮球大小 " + ballSizeState.sizeDp + "dp", 17, primary);
        ballSizeRow.addView(ballSizeLabel,
                new LinearLayout.LayoutParams(0, -2, 1));
        interaction.addView(ballSizeRow);
        SeekBar ballSizeSeek = new SeekBar(activity);
        ballSizeSeek.setMax(FloatingBallPolicy.SIZE_SLIDER_MAX);
        ballSizeSeek.setProgress(
                FloatingBallPolicy.sliderForSize(ballSizeState.sizeDp));
        ballSizeSeek.setContentDescription("悬浮球大小");
        ballSizeSeek.setPadding(dp(16), dp(4), dp(16), dp(12));
        ballSizeSeek.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar,
                    int progress, boolean fromUser) {
                if (!fromUser) return;
                ballSizeLabel.setText("悬浮球大小 "
                        + FloatingBallPolicy.sizeForSlider(progress) + "dp");
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {
                WorkspaceOptions current =
                        WorkspaceSettingsStore.read(activity);
                FloatingBallPolicy.State state =
                        FloatingBallPolicy.parse(current.ballState);
                int previousSize = state.sizeDp;
                state.sizeDp = FloatingBallPolicy.sizeForSlider(
                        bar.getProgress());
                if (!persist(current.withBallState(
                        FloatingBallPolicy.serialize(state)))) {
                    // 1000481 C12: failed save rolls the
                    // slider/label back to the stored value.
                    bar.setProgress(FloatingBallPolicy
                            .sliderForSize(previousSize));
                    ballSizeLabel.setText("悬浮球大小 "
                            + previousSize + "dp");
                }
            }
        });
        interaction.addView(ballSizeSeek);
        TextView sideDockNote = text(
                "推拉窗：在主窗与侧窗之间的缝上横向拖动。默认一主四小；往主窗推一档侧窗变三个大窗，再推一档侧窗变两个大窗（与主窗等高）；反向往小窗推一档侧窗变六个小窗（全部保持运行，不自动静止），再推一档主窗最大、贴底只留侧边窄缝放推拉键，其他应用保持运行不自动静止，推拉键拖回恢复。\n悬浮球功能：打开显示悬浮球，点开暂时是工具（顶栏已有工具栏，后期可能改作其他功能）；关闭是真关闭，重启工作台也不自动启用。关掉不回旧底栏，顶栏工具照常可用，布局不变。球可拖到左右边吸附、拖到下方×临时隐藏（点「显示悬浮球」调出），长按打开菜单。切换即时生效。",
                13, secondary);
        sideDockNote.setPadding(dp(16), dp(4), dp(16), dp(12));
        interaction.addView(sideDockNote);
        add(interaction, 0, 12);
        // 1000437: per-window corner radii, separate sliders with
        // live preview; dragging persists (throttled) so the
        // workspace behind settings updates in real time.
        section("窗口圆角");
        LinearLayout corners = card();
        LinearLayout preview = new LinearLayout(activity);
        preview.setOrientation(LinearLayout.HORIZONTAL);
        preview.setPadding(dp(16), dp(14), dp(16), dp(4));
        View[] previewBoxes = new View[3];
        String[] previewNames = {"顶栏/顶窗", "主窗", "侧窗"};
        for (int i = 0; i < 3; i++) {
            LinearLayout cell = new LinearLayout(activity);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            View box = new View(activity);
            box.setImportantForAccessibility(
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            previewBoxes[i] = box;
            cell.addView(box, new LinearLayout.LayoutParams(
                    i == 2 ? dp(44) : dp(84), dp(52)));
            TextView name = text(previewNames[i], 12, secondary);
            name.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams nameLp =
                    new LinearLayout.LayoutParams(-1, -2);
            nameLp.topMargin = dp(5);
            cell.addView(name, nameLp);
            preview.addView(cell, new LinearLayout.LayoutParams(
                    0, -2, i == 2 ? 0.7f : 1.3f));
        }
        corners.addView(preview);
        int[] cornerValues = {
                options.topRadius < 0 ? RenderGeometry.DEFAULT_TOP_RADIUS
                        : options.topRadius,
                options.mainRadius < 0 ? RenderGeometry.DEFAULT_MAIN_RADIUS
                        : options.mainRadius,
                options.cellRadius < 0 ? RenderGeometry.DEFAULT_CELL_RADIUS
                        : options.cellRadius};
        boolean[] cornerAuto = {options.topRadius < 0,
                options.mainRadius < 0, options.cellRadius < 0};
        int[] cornerMax = {RenderGeometry.TOP_RADIUS_MAX,
                RenderGeometry.MAIN_RADIUS_MAX,
                RenderGeometry.CELL_RADIUS_MAX};
        // 1000451: preview boxes lose their stroke with the
        // hide-borders switch, same as the real windows.
        boolean[] hideBordersState = {options.hideBorders};
        Runnable[] paintPreview = new Runnable[1];
        paintPreview[0] = () -> {
            for (int i = 0; i < 3; i++) {
                GradientDrawable shape = new GradientDrawable();
                shape.setColor(dark ? 0x33ffffff : 0x14000000);
                // Design units (920 wide) -> preview dp (~360dp wide).
                shape.setCornerRadius(dp(cornerValues[i] * 0.39f));
                if (!hideBordersState[0]) shape.setStroke(dp(1.2f), BLUE);
                previewBoxes[i].setBackground(shape);
            }
        };
        paintPreview[0].run();
        Runnable[] pendingSave = new Runnable[1];
        Runnable saveCorners = () -> {
            WorkspaceOptions current = WorkspaceSettingsStore.read(activity);
            if (!persist(current.withCornerRadii(
                    cornerAuto[0] ? -1 : cornerValues[0],
                    cornerAuto[1] ? -1 : cornerValues[1],
                    cornerAuto[2] ? -1 : cornerValues[2])))
                // 1000481 C12: repaint from stored values so
                // the preview never claims an unsaved radius.
                show(HOME, false);
        };
        for (int i = 0; i < 3; i++) {
            final int index = i;
            divider(corners);
            LinearLayout sliderRow = new LinearLayout(activity);
            sliderRow.setOrientation(LinearLayout.VERTICAL);
            sliderRow.setPadding(dp(16), dp(10), dp(16), dp(8));
            LinearLayout labelRow = new LinearLayout(activity);
            labelRow.setGravity(Gravity.CENTER_VERTICAL);
            labelRow.addView(text(previewNames[i] + "圆角", 17, primary),
                    new LinearLayout.LayoutParams(0, -2, 1));
            TextView value = text(cornerAuto[i]
                    ? "默认 " + cornerValues[i] : "" + cornerValues[i],
                    14, secondary);
            labelRow.addView(value, new LinearLayout.LayoutParams(-2, -2));
            sliderRow.addView(labelRow);
            SeekBar seek = new SeekBar(activity);
            seek.setMax(cornerMax[i]);
            seek.setProgress(cornerValues[i]);
            seek.setContentDescription(previewNames[i] + "圆角");
            seek.setMinimumHeight(dp(44));
            seek.setOnSeekBarChangeListener(
                    new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(
                        SeekBar bar, int progress, boolean fromUser) {
                    if (!fromUser) return;
                    cornerValues[index] = progress;
                    cornerAuto[index] = false;
                    value.setText("" + progress);
                    paintPreview[0].run();
                    // 1000498 user: settings path is real-time.
                    // 1000499: coalesce to one save per 32ms
                    // trailing -- every step used to commit()
                    // disk + notify + full corner rebuild +
                    // android broadcast, storming SystemUI and
                    // system_server into a hang. 32ms still
                    // follows the finger in real time.
                    if (pendingSave[0] != null)
                        bar.removeCallbacks(pendingSave[0]);
                    pendingSave[0] = saveCorners;
                    bar.postDelayed(pendingSave[0], 32L);
                }
                @Override public void onStartTrackingTouch(SeekBar bar) {}
                @Override public void onStopTrackingTouch(SeekBar bar) {
                    if (pendingSave[0] != null)
                        bar.removeCallbacks(pendingSave[0]);
                    saveCorners.run();
                }
            });
            sliderRow.addView(seek, new LinearLayout.LayoutParams(-1, -2));
            corners.addView(sliderRow);
        }
        divider(corners);
        LinearLayout antiClipRow = row();
        TextView antiClipLabel = text("屏幕四角防裁剪", 17, primary);
        antiClipLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        antiClipRow.addView(antiClipLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Switch antiClip = settingsSwitch("屏幕四角防裁剪", options.antiClip);
        antiClipRow.addView(antiClip, new LinearLayout.LayoutParams(-2, -2));
        antiClip.setOnCheckedChangeListener((button, checked) -> {
            WorkspaceOptions current = WorkspaceSettingsStore.read(activity);
            if (current.antiClip == checked) return;
            if (!persist(current.withAntiClip(checked))) button.setChecked(!checked);
        });
        antiClipRow.setOnClickListener(v -> antiClip.toggle());
        corners.addView(antiClipRow);
        divider(corners);
        // 1000451: cancel every window border; same row pattern as
        // anti-clip (persist notifies the workspace, live preview),
        // plus the preview boxes above drop their stroke at once.
        LinearLayout hideBordersRow = row();
        TextView hideBordersLabel = text("取消所有窗口描边", 17, primary);
        hideBordersLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hideBordersRow.addView(hideBordersLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Switch hideBorders = settingsSwitch("取消所有窗口描边", options.hideBorders);
        hideBordersRow.addView(hideBorders, new LinearLayout.LayoutParams(-2, -2));
        hideBorders.setOnCheckedChangeListener((button, checked) -> {
            WorkspaceOptions current = WorkspaceSettingsStore.read(activity);
            if (current.hideBorders == checked) return;
            if (persist(current.withHideBorders(checked))) {
                hideBordersState[0] = checked;
                paintPreview[0].run();
            } else button.setChecked(!checked);
        });
        hideBordersRow.setOnClickListener(v -> hideBorders.toggle());
        corners.addView(hideBordersRow);
        divider(corners);
        menu(corners, "恢复默认圆角", "顶栏/顶窗、主窗、侧窗全部恢复", () -> {
            WorkspaceOptions current = WorkspaceSettingsStore.read(activity);
            if (persist(current.withCornerRadii(-1, -1, -1)))
                show(HOME, false);
        });
        TextView cornerNote = text(
                "默认顶栏/顶窗 70、主窗 70、侧窗 58，三个滑杆上限都是 90。拖动滑杆后按设定值实时预览并保存，三个窗口互不影响；恢复默认圆角回到 70/70/58。屏幕四角防裁剪打开时，只调整屏幕四角：顶窗上两角、主窗下外角、最下侧窗下外角抬到不被屏幕圆角切掉的最小值，其它角按滑杆设定值；关闭则完全按设定值。「取消所有窗口描边」打开后，顶栏/顶窗、主窗、侧窗都不再画描边，圆角和防裁剪不受影响，切换即时生效。",
                13, secondary);
        cornerNote.setPadding(dp(16), dp(4), dp(16), dp(12));
        corners.addView(cornerNote);
        add(corners, 0, 12);
        // 1000484: anti-burn is its own major section above
        // 诊断 (user 2026-12-23), not a row inside the
        // diagnostics card. Switch/default/live-apply unchanged.
        section("防烧屏");
        LinearLayout antiBurnCard = card();
        LinearLayout antiBurnRow = row();
        TextView antiBurnLabel = text("防烧屏", 17, primary);
        antiBurnLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        antiBurnRow.addView(antiBurnLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Switch antiBurn = settingsSwitch("防烧屏", options.antiBurn);
        antiBurnRow.addView(antiBurn, new LinearLayout.LayoutParams(-2, -2));
        antiBurn.setOnCheckedChangeListener((button, checked) -> {
            WorkspaceOptions current = WorkspaceSettingsStore.read(activity);
            if (current.antiBurn == checked) return;
            if (!persist(current.withAntiBurn(checked))) button.setChecked(!checked);
        });
        antiBurnRow.setOnClickListener(v -> antiBurn.toggle());
        antiBurnCard.addView(antiBurnRow);
        TextView antiBurnNote = text(
                "顶栏内容每隔几分钟悄悄挪 1–2 个像素，肉眼看不出，避免同一批像素一直亮着。默认开。",
                13, secondary);
        antiBurnNote.setPadding(dp(16), dp(4), dp(16), dp(12));
        antiBurnCard.addView(antiBurnNote);
        add(antiBurnCard, 0, 0);
        // 1000651: lyric sources get their own page (master
        // switch fixed -- old Settings.Global write failed
        // silently; per-source choice/order/custom/offset).
        section("在线歌词");
        LinearLayout lyricCard = card();
        menu(lyricCard, "在线歌词",
                LyricSourceConfig.parse(
                        WorkspaceSettingsStore.readLyricConfig(activity)).summary(),
                () -> show(LYRICS, true));
        add(lyricCard, 0, 0);
        section("诊断");
        LinearLayout diagnostics = card();
        menu(diagnostics, "运行日志", "诊断信息与问题反馈", () -> show(LOGS, true));
        add(diagnostics, 0, 0);
        LinearLayout about = card();
        menu(about, "关于 MiStep-Glass", "维护者与捐赠", () -> show(ABOUT, true));
        add(about, 12, 0);
    }


    /** 1000651 lyric source page: master switch, per-source
     *  enable + priority (up/down), timing offset, custom
     *  HTTPS source with test. Glass style as settings. */
    private LyricSourceConfig lyricConfig() {
        return LyricSourceConfig.parse(
                WorkspaceSettingsStore.readLyricConfig(activity));
    }
    private boolean saveLyric(LyricSourceConfig config) {
        boolean ok = WorkspaceSettingsStore.writeLyricConfig(
                activity, config.serialize());
        if (!ok) toast("未能保存，请重试");
        return ok;
    }
    private void lyrics() {
        LyricSourceConfig config = lyricConfig();
        section("总开关");
        LinearLayout master = card();
        quickSwitchRow(master, "在线歌词",
                "播放器没给歌词时按歌名歌手查，只发歌名歌手、不发账号，关掉立即不查",
                config.enabled, checked -> {
                    LyricSourceConfig c = lyricConfig();
                    c.enabled = checked;
                    if (saveLyric(c)) show(LYRICS, false);
                });
        add(master, 0, 12);
        section("歌词源（越靠上越优先）");
        LinearLayout sources = card();
        for (int i = 0; i < config.order.size(); i++) {
            final int index = i;
            String id = config.order.get(i);
            if (i > 0) divider(sources);
            LinearLayout row = row();
            LinearLayout labels = new LinearLayout(activity);
            labels.setOrientation(LinearLayout.VERTICAL);
            String name = "custom".equals(id) && !config.customName.isEmpty()
                    ? config.customName : LyricSourceConfig.label(id);
            labels.addView(text((i + 1) + ". " + name, 17, primary));
            TextView detail = text("custom".equals(id)
                    ? (config.customUrl.isEmpty() ? "未填写接口，点下方添加"
                            : config.customUrl)
                    : "qq".equals(id) ? "小米音乐等发布 songmid 时直达"
                    : "按歌名歌手时长匹配", 13, secondary);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(3); labels.addView(detail, lp);
            row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
            TextView up = text("↑", 18, i == 0 ? secondary : BLUE);
            up.setPadding(dp(8), dp(6), dp(8), dp(6));
            up.setOnClickListener(v -> moveLyricSource(index, -1));
            row.addView(up);
            TextView down = text("↓", 18,
                    i == config.order.size() - 1 ? secondary : BLUE);
            down.setPadding(dp(8), dp(6), dp(8), dp(6));
            down.setOnClickListener(v -> moveLyricSource(index, 1));
            row.addView(down);
            Switch toggle = settingsSwitch(name, config.on.get(i));
            toggle.setOnCheckedChangeListener((button, checked) -> {
                LyricSourceConfig c = lyricConfig();
                c.on.set(index, checked);
                if (!saveLyric(c)) button.setChecked(!checked);
            });
            row.addView(toggle, new LinearLayout.LayoutParams(-2, -2));
            sources.addView(row);
        }
        add(sources, 0, 12);
        section("自定义源");
        LinearLayout custom = card();
        menu(custom, config.customUrl.isEmpty() ? "添加自定义源" : "编辑自定义源",
                "填名称和接口地址，可先测试再保存", this::customLyricDialog);
        if (!config.customUrl.isEmpty()) {
            divider(custom);
            menu(custom, "删除自定义源", config.customName, () -> {
                LyricSourceConfig c = lyricConfig();
                c.customName = ""; c.customUrl = "";
                if (saveLyric(c)) show(LYRICS, false);
            });
        }
        add(custom, 0, 12);
        section("歌词偏移");
        LinearLayout offsetCard = card();
        LinearLayout offsetRow = row();
        TextView offsetLabel = text("当前偏移 " + formatOffset(config.offsetMs)
                + "（歌词慢了调正、快了调负）", 15, primary);
        offsetRow.addView(offsetLabel, new LinearLayout.LayoutParams(0, -2, 1));
        TextView minus = text("−0.5秒", 15, BLUE);
        minus.setPadding(dp(8), dp(6), dp(8), dp(6));
        minus.setOnClickListener(v -> adjustLyricOffset(-500));
        offsetRow.addView(minus);
        TextView plus = text("+0.5秒", 15, BLUE);
        plus.setPadding(dp(8), dp(6), dp(8), dp(6));
        plus.setOnClickListener(v -> adjustLyricOffset(500));
        offsetRow.addView(plus);
        TextView reset = text("归零", 15, BLUE);
        reset.setPadding(dp(8), dp(6), dp(8), dp(6));
        reset.setOnClickListener(v -> {
            LyricSourceConfig c = lyricConfig(); c.offsetMs = 0;
            if (saveLyric(c)) show(LYRICS, false);
        });
        offsetRow.addView(reset);
        offsetCard.addView(offsetRow);
        add(offsetCard, 0, 0);
        TextView note = text("全部源关掉时只显示播放器自带歌词；查不到会提示已查的源。",
                13, secondary);
        note.setPadding(dp(16), dp(10), dp(16), 0);
        add(note, 0, 0);
    }
    private String formatOffset(int ms) {
        return (ms > 0 ? "+" : "") + (ms / 1000.0) + " 秒";
    }
    private void moveLyricSource(int index, int delta) {
        LyricSourceConfig c = lyricConfig();
        int target = index + delta;
        if (target < 0 || target >= c.order.size()) return;
        java.util.Collections.swap(c.order, index, target);
        java.util.Collections.swap(c.on, index, target);
        if (saveLyric(c)) show(LYRICS, false);
    }
    private void adjustLyricOffset(int deltaMs) {
        LyricSourceConfig c = lyricConfig();
        c.offsetMs = LyricSourceConfig.clampOffset(c.offsetMs + deltaMs);
        if (saveLyric(c)) show(LYRICS, false);
    }
    private void customLyricDialog() {
        LyricSourceConfig config = lyricConfig();
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), dp(4));
        android.widget.EditText nameInput = new android.widget.EditText(activity);
        nameInput.setHint("源名称，如 我的歌词站");
        nameInput.setText(config.customName);
        form.addView(nameInput);
        android.widget.EditText urlInput = new android.widget.EditText(activity);
        urlInput.setHint("https://example.com/lrc?title={title}&artist={artist}");
        urlInput.setText(config.customUrl);
        form.addView(urlInput);
        TextView help = text("地址里用 {title} 代表歌名、{artist} 代表歌手、"
                + "{album} 专辑、{duration} 时长秒数。只发这些，不发账号。"
                + "接口返回歌词文本或带 lyric 字段的 JSON 都行，必须 https。",
                13, secondary);
        help.setPadding(0, dp(8), 0, 0);
        form.addView(help);
        new android.app.AlertDialog.Builder(activity)
                .setTitle("自定义歌词源")
                .setView(form)
                .setNegativeButton("取消", null)
                .setNeutralButton("测试", (dialog, which) -> {
                    String url = urlInput.getText().toString().trim();
                    if (!LyricSourceConfig.validCustomUrl(url)) {
                        toast("地址要 https 开头，并带 {title} 或 {artist}");
                        return;
                    }
                    toast("正在测试…");
                    new Thread(() -> {
                        String result = MediaLyricLookup.testCustom(url);
                        activity.runOnUiThread(() -> toast(result.isEmpty()
                                ? "测试没拿到歌词，检查地址" : "测试成功：" + result));
                    }, "mistep-lyric-test").start();
                })
                .setPositiveButton("保存", (dialog, which) -> {
                    String url = urlInput.getText().toString().trim();
                    if (!LyricSourceConfig.validCustomUrl(url)) {
                        toast("地址要 https 开头，并带 {title} 或 {artist}，没保存");
                        return;
                    }
                    LyricSourceConfig c = lyricConfig();
                    c.customName = nameInput.getText().toString().trim();
                    if (c.customName.isEmpty()) c.customName = "自定义源";
                    c.customUrl = url;
                    int idx = c.order.indexOf("custom");
                    if (idx >= 0) c.on.set(idx, true);
                    if (saveLyric(c)) { toast("已保存"); show(LYRICS, false); }
                })
                .show();
    }

    private void about() {
        ImageView icon = new ImageView(activity);
        icon.setImageResource(getResources().getIdentifier(
                "ic_about_icon", "drawable", activity.getPackageName()));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams iconSize = new LinearLayout.LayoutParams(dp(76), dp(76));
        iconSize.gravity = Gravity.CENTER_HORIZONTAL;
        iconSize.topMargin = dp(16); iconSize.bottomMargin = dp(14);
        content.addView(icon, iconSize);
        TextView name = text("MiStep-Glass", 28, primary);
        name.setTypeface(Typeface.create("sans-serif-medium", 0));
        name.setGravity(Gravity.CENTER);
        name.setAccessibilityHeading(true);
        add(name, 0, 6);
        String version = "";
        try { version = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName; }
        catch (android.content.pm.PackageManager.NameNotFoundException ignored) {}
        TextView versionLabel = text(version, 13, secondary);
        versionLabel.setGravity(Gravity.CENTER);
        add(versionLabel, 0, 22);
        TextView intro = text("让多任务，自在一步。", 19, primary);
        intro.setGravity(Gravity.CENTER);
        add(intro, 0, 10);
        TextView description = text("灵感来自锤子「一步」，为小米带来主区域与多个真实副任务协同的工作区，让应用之间的切换更从容。", 14, secondary);
        description.setGravity(Gravity.CENTER);
        description.setPadding(dp(12), 0, dp(12), 0);
        description.setLineSpacing(dp(5), 1f);
        add(description, 0, 10);
        TextView forkNote = text("本版是基于原项目 MiStep 的非官方二次开发，由大石头维护，"
                + "已获得原作者 JIUSIS 的认可。", 13, secondary);
        forkNote.setGravity(Gravity.CENTER);
        forkNote.setPadding(dp(12), 0, dp(12), 0);
        forkNote.setLineSpacing(dp(5), 1f);
        add(forkNote, 0, 22);
        section("维护者 · 大石头");
        LinearLayout maintainer = card();
        menu(maintainer, "GitHub", "weinianyi / MiStep-Glass", () -> openLink(MAINTAINER_GITHUB_URL));
        divider(maintainer);
        if (MAINTAINER_COOLAPK_URL.isEmpty()) {
            LinearLayout coolapk = row();
            LinearLayout labels = new LinearLayout(activity);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.addView(text("酷安（待补充）", 17, secondary));
            TextView detail = text("维护者主页链接待补充", 14, secondary);
            LinearLayout.LayoutParams detailLp = new LinearLayout.LayoutParams(-1, -2);
            detailLp.topMargin = dp(3);
            labels.addView(detail, detailLp);
            coolapk.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
            coolapk.setContentDescription("酷安（待补充），维护者主页链接待补充");
            coolapk.setOnClickListener(v ->
                    Toast.makeText(activity, "维护者酷安主页待补充", Toast.LENGTH_SHORT).show());
            maintainer.addView(coolapk);
        } else {
            menu(maintainer, "酷安", "维护者主页", () -> openLink(MAINTAINER_COOLAPK_URL));
        }
        divider(maintainer);
        menu(maintainer, "捐赠支持", "请大石头吃根冰棍", () -> show(MAINTAINER_DONATE, true));
        add(maintainer, 0, 12);
        // v1.0.43: original-author info back in a secondary menu
        // (bottom small entry); author donate QR and donor-thanks
        // stay removed, attribution kept inside.
        TextView originalEntry = text("原项目与致谢", 13, secondary);
        originalEntry.setGravity(Gravity.CENTER);
        originalEntry.setPadding(0, dp(10), 0, dp(10));
        originalEntry.setClickable(true);
        originalEntry.setOnClickListener(v -> show(ORIGINAL, true));
        add(originalEntry, 6, 0);
    }

    /** Original author JIUSIS info, secondary page from about. */
    private void originalAuthorSection() {
        section("原作者 · 君九思 JIUSIS");
        LinearLayout originalBody = card();
        menu(originalBody, "项目仓库", "GitHub · JIUSIS / MiStep",
                () -> openLink("https://github.com/JIUSIS/MiStep"));
        divider(originalBody);
        menu(originalBody, "酷安", "原作者主页", () -> openLink("https://www.coolapk.com/u/652464"));
        divider(originalBody);
        menu(originalBody, "哔哩哔哩", "君九思JIUSI", () -> openLink("https://b23.tv/0jlB8Vb"));
        divider(originalBody);
        menu(originalBody, "抖音", "原作者动态",
                () -> openLink("https://www.iesdouyin.com/share/user/MS4wLjABAAAAwO_VlPNVbWRMdL5IKWyZmlYsgQWp1F7242NaGaChouEgyhgSH3A1vufR90CNWshx?u_code=4af0205jm7b6&did=MS4wLjABAAAAcPUqe1yfW2XQDXt_6aKgTqt-iCG5oBjpQ1-IXRV42TiF3OQp2aRnEMkkL9D98zEJ&iid=MS4wLjABAAAABcarNUFlFQX1acVALzLVSpihiFYInZAz1hvCeN41hTtxk8oCmzazMurlvhbTkIfi&with_sec_did=1&sec_uid=MS4wLjABAAAAwO_VlPNVbWRMdL5IKWyZmlYsgQWp1F7242NaGaChouEgyhgSH3A1vufR90CNWshx&from_ssr=1&from_aid=1128&timestamp=1794330190"));
        add(originalBody, 0, 12);
    }

    /**
     * Maintainer (大石头) donation page: same WeChat/Alipay tab switch
     * as the original author's page; only the selected QR shows. The
     * QR images are cropped to the code itself (no name/nickname).
     */
    private int maintainerDonationMethod;

    private void maintainerDonate() {
        TextView note = text("白天上班，晚上折腾。觉得值，就请我吃根冰棍，让这一步走得更远。",
                15, primary);
        note.setGravity(Gravity.CENTER);
        note.setLineSpacing(dp(6), 1f);
        note.setPadding(dp(12), 0, dp(12), 0);
        add(note, 18, 8);
        TextView hint = text("点按看大图 · 长按保存到相册", 12, secondary);
        hint.setGravity(Gravity.CENTER);
        add(hint, 0, 20);

        LinearLayout methods = new LinearLayout(activity);
        methods.setPadding(dp(4), dp(4), dp(4), dp(4));
        methods.setBackground(shape(dark ? 0xff292c32 : 0xffe7e9ed, 8));
        TextView[] tabs = new TextView[2];
        FrameLayout qrFrame = new FrameLayout(activity);
        qrFrame.setBackground(shape(0xffffffff, 8));
        qrFrame.setPadding(dp(4), dp(4), dp(4), dp(4));
        ImageView qr = new ImageView(activity) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int width = MeasureSpec.getSize(widthSpec);
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY));
            }
        };
        qr.setScaleType(ImageView.ScaleType.FIT_CENTER);
        qrFrame.addView(qr, new FrameLayout.LayoutParams(-1, -2));
        Runnable select = () -> {
            int selected = maintainerDonationMethod == 1 ? 1 : 0;
            String label = selected == 0 ? "微信" : "支付宝";
            String resource = selected == 0
                    ? "donate_maintainer_wechat" : "donate_maintainer_alipay";
            int id = getResources().getIdentifier(resource, "drawable",
                    activity.getPackageName());
            for (int i = 0; i < tabs.length; i++) {
                tabs[i].setSelected(i == selected);
                tabs[i].setTextColor(i == selected
                        ? (i == 0 ? 0xff078047 : 0xff1677ff) : secondary);
                tabs[i].setBackground(i == selected ? shape(0xffffffff, 6) : null);
            }
            qr.setImageResource(id);
            qr.setContentDescription(label + "收款二维码，点按看大图，长按保存");
            qr.setOnClickListener(v -> showQrLarge(id, label));
            qr.setOnLongClickListener(v -> { saveQr(id, label); return true; });
        };
        for (int i = 0; i < tabs.length; i++) {
            final int method = i;
            TextView tab = text(i == 0 ? "微信" : "支付宝", 16, primary);
            tab.setGravity(Gravity.CENTER);
            tab.setTypeface(Typeface.create("sans-serif-medium", 0));
            tab.setMinHeight(dp(44));
            tab.setPadding(dp(8), dp(10), dp(8), dp(10));
            tab.setOnClickListener(v -> { maintainerDonationMethod = method; select.run(); });
            tabs[i] = tab;
            methods.addView(tab, new LinearLayout.LayoutParams(0, -2, 1));
        }
        add(methods, 0, 16);
        add(qrFrame, 0, 18);
        TextView thanks = text("谢谢你的喜欢与支持", 13, secondary);
        thanks.setGravity(Gravity.CENTER);
        add(thanks, 6, 0);
        select.run();
    }

    private void showQrLarge(int resourceId, String label) {
        Dialog dialog = new Dialog(activity);
        ImageView image = new ImageView(activity);
        image.setImageResource(resourceId);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription(label + "收款二维码大图");
        image.setOnClickListener(v -> dialog.dismiss());
        image.setOnLongClickListener(v -> { saveQr(resourceId, label); return true; });
        dialog.setContentView(image);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(0xff000000));
            window.setLayout(-1, -1);
        }
        dialog.show();
    }

    private void saveQr(int resourceId, String label) {
        try {
            android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeResource(
                    getResources(), resourceId);
            if (bitmap == null) throw new IllegalStateException("decode");
            android.content.ContentValues values = new android.content.ContentValues();
            values.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME,
                    "MiStep-Glass-" + label + "收款码.png");
            values.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png");
            values.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH,
                    android.os.Environment.DIRECTORY_PICTURES + "/MiStep-Glass");
            Uri uri = activity.getContentResolver().insert(
                    android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IllegalStateException("insert");
            try (java.io.OutputStream out = activity.getContentResolver().openOutputStream(uri)) {
                if (out == null || !bitmap.compress(
                        android.graphics.Bitmap.CompressFormat.PNG, 100, out))
                    throw new IllegalStateException("write");
            }
            Toast.makeText(activity, "已保存到相册 Pictures/MiStep-Glass", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(activity, "保存失败，请截图保存", Toast.LENGTH_SHORT).show();
        }
    }

    void setStarted(boolean started) { this.started = started; }

    void closeDialogs() {}

    void close() { setStarted(false); }

    private void openLink(String url) {
        try { activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addCategory(Intent.CATEGORY_BROWSABLE)); }
        catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(activity, "未找到可打开链接的应用", Toast.LENGTH_SHORT).show();
        }
    }

    private void logs() {
        TextView note = text("诊断只三项：录制、导出、异常崩溃记录（随诊断包导出，含最近约7天锁屏/崩溃记录，卡死重启后不用录制直接导出）。其它问题先开始录制，再复现，返回后点结束并导出；最长60秒。需要 Root 权限：请先在 KernelSU 管理器里给 Mi Step 授权超级用户。诊断包含系统日志及窗口信息，分享前请检查。", 13, secondary);
        note.setPadding(dp(16), 0, dp(16), 0);
        add(note, 0, 18);
        LinearLayout description = card();
        android.widget.EditText input = new android.widget.EditText(activity);
        input.setTextSize(14); input.setTextColor(primary); input.setHintTextColor(secondary);
        input.setHint("问题现象、发生时间与复现步骤（选填）");
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(2); input.setMaxLines(5);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(4000)});
        input.setBackgroundColor(0x00000000); input.setPadding(dp(16), dp(12), dp(16), dp(12));
        input.setText(runtimeLogs.description());
        input.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { runtimeLogs.description(s.toString()); }
            public void afterTextChanged(android.text.Editable text) {}
        });
        description.addView(input, new LinearLayout.LayoutParams(-1, -2)); add(description, 0, 18);
        LinearLayout actions = new LinearLayout(activity);
        exportLogs = action("导出诊断包", true, () ->
                new android.app.AlertDialog.Builder(activity)
                        .setTitle("确认导出诊断包")
                        .setMessage(runtimeLogs.exportManifest())
                        .setNegativeButton("取消", null)
                        .setPositiveButton("导出", (dialog, which) -> runtimeLogs.export())
                        .show());
        actions.addView(exportLogs, new LinearLayout.LayoutParams(-1, dp(50)));
        add(actions, 0, 18);
        recordLogs = action("开始录制问题（最长60秒）", false, runtimeLogs::record);
        recordLogs.setMinimumHeight(dp(50));
        add(recordLogs, 0, 14);
        LinearLayout lockActions = new LinearLayout(activity);
        copyLockLogs = action("异常崩溃记录（随诊断包导出）", false, () ->
                new android.app.AlertDialog.Builder(activity)
                        .setTitle("异常崩溃记录")
                        .setMessage(runtimeLogs.exportManifest())
                        .setNegativeButton("取消", null)
                        .setPositiveButton("导出", (dialog, which) -> runtimeLogs.export())
                        .show());
        lockActions.addView(copyLockLogs, new LinearLayout.LayoutParams(-1, dp(50)));
        add(lockActions, 0, 14);
        logStatus = text("", 13, secondary);
        logStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        logStatus.setPadding(dp(16), 0, dp(16), 0);
        add(logStatus, 0, 12);
        LinearLayout preview = card();
        logPreview = text("", 11, primary);
        logPreview.setTypeface(Typeface.MONOSPACE);
        logPreview.setTextIsSelectable(true);
        logPreview.setPadding(dp(16), dp(16), dp(16), dp(16));
        preview.addView(logPreview, new LinearLayout.LayoutParams(-1, -2));
        add(preview, 0, 0);
        runtimeLogs.open(); updateLogs();
    }

    private TextView action(String label, boolean selected, Runnable run) {
        TextView button = text(label, 16, selected ? 0xffffffff : primary);
        button.setGravity(Gravity.CENTER);
        button.setTypeface(Typeface.create("sans-serif-medium", 0));
        button.setBackground(HyperOsStyle.controlButton(activity, selected, 18));
        button.setFocusable(true);
        button.setOnClickListener(v -> run.run());
        return button;
    }

    void updateLogs() {
        if (screen != LOGS || logStatus == null) return;
        logStatus.setText(runtimeLogs.status());
        logPreview.setText(runtimeLogs.preview());
        exportLogs.setEnabled(runtimeLogs.canExport());
        exportLogs.setAlpha(runtimeLogs.canExport() ? 1f : .45f);
        recordLogs.setText(runtimeLogs.recording()?"结束录制并采集诊断":"开始录制问题（最长60秒）");
        recordLogs.setEnabled(runtimeLogs.recording()||!runtimeLogs.busy()); recordLogs.setAlpha(runtimeLogs.recording()||!runtimeLogs.busy()?1f:.45f);
        copyLockLogs.setEnabled(!runtimeLogs.busy()); copyLockLogs.setAlpha(runtimeLogs.busy()?.45f:1f);
    }

    private Switch settingsSwitch(String label, boolean checked) {
        Switch toggle = new Switch(activity);
        toggle.setShowText(false);
        toggle.setText("");
        toggle.setContentDescription(label);
        toggle.setSwitchMinWidth(dp(52));
        toggle.setSplitTrack(false);
        int thumbSize = dp(22);
        int frameHeight = dp(30);
        toggle.setThumbDrawable(new Drawable() {
            private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
            { knob.setColor(0xffffffff); }
            @Override public void draw(Canvas canvas) {
                Rect bounds = getBounds();
                canvas.drawCircle(bounds.exactCenterX(), bounds.exactCenterY(),
                        Math.min(bounds.width(), bounds.height()) / 2f, knob);
            }
            @Override public int getIntrinsicWidth() { return thumbSize; }
            @Override public int getIntrinsicHeight() { return frameHeight; }
            @Override public void setAlpha(int alpha) { knob.setAlpha(alpha); invalidateSelf(); }
            @Override public void setColorFilter(ColorFilter filter) { knob.setColorFilter(filter); invalidateSelf(); }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        });
        StateListDrawable track = new StateListDrawable();
        Drawable on = switchTrack(BLUE);
        Drawable off = switchTrack(dark ? 0xff3d4452 : 0xffcfd6df);
        track.addState(new int[]{android.R.attr.state_checked}, on);
        track.addState(new int[]{}, off);
        toggle.setTrackDrawable(track);
        toggle.setThumbTintList(null); toggle.setTrackTintList(null);
        toggle.setChecked(checked);
        return toggle;
    }

    private Drawable switchTrack(int color) {
        int inset = dp(4);
        float radius = dp(15);
        ShapeDrawable track = new ShapeDrawable(new RoundRectShape(new float[] {
                radius, radius, radius, radius, radius, radius, radius, radius}, null, null));
        track.getPaint().setColor(color);
        track.setPadding(inset, 0, inset, 0);
        track.setIntrinsicWidth(dp(52));
        track.setIntrinsicHeight(dp(30));
        return track;
    }

    private void swap() {
        int selected = WorkspaceSettingsStore.read(activity).swapMode;
        for (int mode = 0; mode < choices.length; mode++) {
            final int choice = mode;
            LinearLayout group = card();
            LinearLayout row = row();
            LinearLayout labels = new LinearLayout(activity);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.addView(text(WorkspaceOptions.modeLabel(mode), 18, primary));
            TextView description = text(mode == WorkspaceOptions.FIXED_MAIN
                    ? "主区域保持在当前一侧，只交换应用" : "副任务在原侧放大，主区域随之换边", 13, secondary);
            LinearLayout.LayoutParams detail = new LinearLayout.LayoutParams(-1, -2);
            detail.topMargin = dp(6); labels.addView(description, detail);
            row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
            RadioButton radio = new RadioButton(activity);
            nativeChoices[mode] = false;
            radio.setButtonTintList(ColorStateList.valueOf(mode == selected ? BLUE : secondary));
            radio.setChecked(mode == selected);
            radio.setContentDescription(WorkspaceOptions.modeLabel(mode));
            choices[mode] = radio;
            row.addView(radio, new LinearLayout.LayoutParams(-2, -2));
            group.addView(row);
            ModeDiagram diagram = new ModeDiagram(mode);
            LinearLayout.LayoutParams preview = new LinearLayout.LayoutParams(-1, dp(104));
            preview.setMargins(dp(18), 0, dp(18), dp(16));
            group.addView(diagram, preview);
            Runnable select = () -> {
                if (!persist(WorkspaceSettingsStore.read(activity).withSwapMode(choice))) return;
                for (int i = 0; i < choices.length; i++) {
                    choices[i].setChecked(i == choice);
                    if (!nativeChoices[i])
                        choices[i].setButtonTintList(ColorStateList.valueOf(i == choice ? BLUE : secondary));
                }
            };
            group.setOnClickListener(v -> select.run());
            row.setOnClickListener(v -> select.run());
            radio.setOnClickListener(v -> select.run());
            add(group, 0, 14);
        }
        TextView note = text("从下一次主副交换开始生效", 13, secondary);
        note.setPadding(dp(16), dp(2), dp(16), 0);
        add(note, 0, 0);
    }

    private String gestureLabel(int mode) {
        return mode == WorkspaceOptions.BOTTOM_CENTER_OUTWARD ? "底部向外滑" : "状态栏向内滑";
    }


    private String quickOpenSummary() {
        boolean tile = QuickOpen.tileEnabled(activity);
        boolean shortcut = QuickOpen.shortcutEnabled(activity);
        if (tile && shortcut) return "磁贴已开启 · 桌面图标显示中";
        if (tile) return "磁贴已开启 · 桌面图标已隐藏";
        if (shortcut) return "桌面图标显示中";
        return "磁贴 / 桌面图标";
    }

    /** 快捷开关子页：开关即全部操作，开自动创建、关自动删除/禁用。 */
    private void quickOpen() {
        section("状态栏磁贴");
        LinearLayout tileCard = card();
        quickSwitchRow(tileCard, "磁贴按钮", "开：自动添加磁贴，点按进工作台；关：自动移除磁贴",
                QuickOpen.tileEnabled(activity), checked -> {
                    QuickOpen.setTileEnabled(activity, checked);
                    QuickOpen.requestSilentTile(activity, checked, result -> {
                        if (result == 1) {
                            toast(checked ? "磁贴已添加，下拉控制中心点按进入工作台"
                                    : "磁贴已关闭并移除");
                        } else {
                            toast(checked
                                    ? "磁贴未能自动添加，请下拉控制中心 → 编辑，手动把「MiStep-Glass」拖入"
                                    : "磁贴已关闭；若控制中心里还在，编辑里拖除即可");
                        }
                    });
                });
        add(tileCard, 0, 12);

        section("桌面图标");
        LinearLayout shortcutCard = card();
        quickSwitchRow(shortcutCard, "桌面图标",
                "开：桌面显示 MiStep-Glass 图标，点按进工作台；关：直接隐藏图标（不是删除/卸载）",
                QuickOpen.shortcutEnabled(activity), checked -> {
                    QuickOpen.setShortcutEnabled(activity, checked);
                    toast(checked ? "桌面图标已显示"
                            : "桌面图标已隐藏，可从系统设置 MiStep-Glass 入口回来开启");
                });
        add(shortcutCard, 0, 0);
        TextView note = text("桌面图标点按直接进工作台，长按图标可进「MiStep 设置」。"
                + "隐藏后仍可从系统设置里的 MiStep-Glass 入口、磁贴或唤出手势进入，不会锁死。",
                13, secondary);
        note.setPadding(dp(16), dp(10), dp(16), 0);
        note.setLineSpacing(dp(4), 1f);
        add(note, 0, 0);
    }

    private void quickSwitchRow(LinearLayout group, String title, String summary,
            boolean checked, java.util.function.Consumer<Boolean> onChange) {
        LinearLayout row = row();
        LinearLayout labels = new LinearLayout(activity);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text(title, 17, primary));
        TextView detail = text(summary, 14, secondary);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(3);
        labels.addView(detail, lp);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        Switch toggle = settingsSwitch(title, checked);
        row.addView(toggle, new LinearLayout.LayoutParams(-2, -2));
        toggle.setOnCheckedChangeListener((button, value) -> onChange.accept(value));
        row.setOnClickListener(v -> toggle.toggle());
        group.addView(row);
    }

    private void toast(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }

    private void gesture() {
        WorkspaceOptions options = WorkspaceSettingsStore.read(activity);
        boolean lineHidden = EntryGestureSettings.lineHidden(activity);
        int selected = EntryGesturePolicy.effectiveMode(options.entryGesture, lineHidden);
        section("唤出手势");
        LinearLayout group = card();
        entryGestureOption(group, WorkspaceOptions.STATUS_BAR_INWARD,
                "状态栏向内滑", "从状态栏左侧或右侧向屏幕中间滑动", selected, true);
        divider(group);
        String detail = lineHidden ? "从屏幕底部任意位置向左或向右滑动"
                : "需先关闭澎湃小白条（手势提示线）";
        entryGestureOption(group, WorkspaceOptions.BOTTOM_CENTER_OUTWARD,
                "底部向外滑", detail, selected, lineHidden);
        add(group, 0, 0);
    }

    private void entryGestureOption(LinearLayout group, int mode, String label, String detail,
            int selectedMode, boolean enabled) {
        LinearLayout row = row();
        LinearLayout labels = new LinearLayout(activity);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(label, 17, primary);
        TextView description = text(detail, 13, secondary);
        LinearLayout.LayoutParams descriptionParams = new LinearLayout.LayoutParams(-1, -2);
        descriptionParams.topMargin = dp(5);
        labels.addView(title);
        labels.addView(description, descriptionParams);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        RadioButton radio = new RadioButton(activity);
        radio.setChecked(selectedMode == mode);
        radio.setEnabled(enabled);
        radio.setContentDescription(label + "，" + detail);
        radio.setButtonTintList(ColorStateList.valueOf(selectedMode == mode ? BLUE : secondary));
        row.addView(radio, new LinearLayout.LayoutParams(-2, -2));
        row.setEnabled(enabled);
        row.setAlpha(enabled ? 1f : .45f);
        Runnable select = () -> {
            if (!EntryGesturePolicy.canSelect(mode, EntryGestureSettings.lineHidden(activity))) {
                Toast.makeText(activity, "请先关闭澎湃的手势提示线", Toast.LENGTH_SHORT).show();
                show(GESTURE, false);
                return;
            }
            WorkspaceOptions current = WorkspaceSettingsStore.read(activity);
            if (!persist(current.withEntryGesture(mode))) {
                show(GESTURE, false);
                return;
            }
            show(GESTURE, false);
        };
        row.setOnClickListener(v -> select.run());
        if (enabled) radio.setOnClickListener(v -> select.run());
        group.addView(row);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        try {
            activity.getContentResolver().registerContentObserver(
                    android.provider.Settings.Global.getUriFor(EntryGestureSettings.HIDE_GESTURE_LINE),
                    false, gestureObserver);
        } catch (RuntimeException unavailable) { /* Selection and runtime still check live state. */ }
    }

    @Override protected void onDetachedFromWindow() {
        activity.getContentResolver().unregisterContentObserver(gestureObserver);
        super.onDetachedFromWindow();
    }

    private boolean persist(WorkspaceOptions options) {
        if (WorkspaceSettingsStore.write(activity, options)) return true;
        Toast.makeText(activity, "未能保存，请重试", Toast.LENGTH_SHORT).show();
        return false;
    }

    private LinearLayout card() {
        LinearLayout group = new LinearLayout(activity);
        group.setOrientation(LinearLayout.VERTICAL);
        // Glass card: translucent fill, outer light stroke; the
        // activity gradient shows through (frosted read without a
        // real blur pass).
        GradientDrawable material = new GradientDrawable();
        material.setColor(surface);
        material.setCornerRadius(dp(24));
        material.setStroke(Math.max(1, dp(1)),
                dark ? 0x59ffffff : 0x8cffffff);
        group.setBackground(material);
        group.setClipToOutline(true);
        group.setElevation(dp(2));
        return group;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(54));
        row.setPadding(dp(18), dp(11), dp(18), dp(11));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(dark ? 0x18ffffff : 0x0b000000),
                null, shape(0xffffffff, 0)));
        return row;
    }

    private LinearLayout menu(LinearLayout group, String title, String summary, Runnable action) {
        LinearLayout row = row();
        LinearLayout labels = new LinearLayout(activity);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text(title, 17, primary));
        TextView detail = text(summary, 14, secondary);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(3); labels.addView(detail, lp);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        View arrow = new View(activity);
        arrow.setBackground(new Chevron());
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(arrow, new LinearLayout.LayoutParams(dp(22), dp(22)));
        row.setOnClickListener(v -> action.run());
        group.addView(row);
        return row;
    }

    private void divider(LinearLayout group) {
        View divider = new View(activity);
        divider.setBackgroundColor(dark ? 0x1affffff : 0x14000000);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(.5f)));
        lp.leftMargin = lp.rightMargin = dp(18);
        group.addView(divider, lp);
    }

    private void section(String title) {
        TextView section = text(title, 13, BLUE);
        section.setTypeface(Typeface.create("sans-serif-medium", 0));
        section.setLetterSpacing(0.08f);
        section.setPadding(dp(10), dp(14), dp(10), 0);
        section.setAccessibilityHeading(true);
        add(section, 0, 8);
    }

    private TextView text(String value, int size, int color) {
        TextView text = new TextView(activity);
        text.setText(value); text.setTextSize(size); text.setTextColor(color);
        text.setIncludeFontPadding(false);
        text.setLineSpacing(dp(2), 1f);
        return text;
    }

    private void add(View view, int top, int bottom) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(top); lp.bottomMargin = dp(bottom);
        content.addView(view, lp);
    }

    private GradientDrawable shape(int color, float radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color); shape.setCornerRadius(dp(radius));
        return shape;
    }

    private int dp(float value) { return Math.max(value > 0 ? 1 : 0, Math.round(value * getResources().getDisplayMetrics().density)); }

    private final class Chevron extends Drawable {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        @Override public void draw(Canvas canvas) {
            paint.setColor(secondary); paint.setStrokeWidth(dp(1.6f)); paint.setStrokeCap(Paint.Cap.ROUND);
            float x = getBounds().exactCenterX(), y = getBounds().exactCenterY();
            canvas.drawLine(x - dp(2), y - dp(4), x + dp(2), y, paint);
            canvas.drawLine(x + dp(2), y, x - dp(2), y + dp(4), paint);
        }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private final class ModeDiagram extends View {
        private static final Typeface MEDIUM = Typeface.create("sans-serif-medium", 0);
        final int mode;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF rect = new RectF();
        ModeDiagram(int mode) {
            super(activity); this.mode = mode; setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            paint.setTypeface(MEDIUM); paint.setTextSize(12); paint.setTextAlign(Paint.Align.CENTER);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float scale = Math.min(getWidth() / 280f, getHeight() / 104f);
            canvas.save(); canvas.translate((getWidth() - 280 * scale) / 2, (getHeight() - 104 * scale) / 2);
            canvas.scale(scale, scale);
            scene(canvas, 0, false, false);
            paint.setColor(secondary); paint.setStrokeWidth(1.7f); paint.setStrokeCap(Paint.Cap.ROUND);
            canvas.drawLine(128, 52, 150, 52, paint);
            canvas.drawLine(145, 47, 150, 52, paint); canvas.drawLine(145, 57, 150, 52, paint);
            scene(canvas, 170, mode == WorkspaceOptions.GROW_IN_PLACE, true);
            canvas.restore();
        }
        void scene(Canvas canvas, float x, boolean right, boolean after) {
            fill(canvas, x, 5, 110, 94, dark ? 0xff272a33 : 0xffeef1f8, 12);
            fill(canvas, x + 8, 13, 94, 10, dark ? 0xff333742 : 0xffe0e5ef, 4);
            float mainX = x + (right ? 38 : 8), sideX = x + (right ? 8 : 80);
            fill(canvas, mainX, 30, 64, 61, dark ? 0xff244b80 : 0xffdceaff, 7);
            label(canvas, after ? "B" : "A", mainX + 32, 64, BLUE);
            for (int i = 0; i < 3; i++) {
                fill(canvas, sideX, 30 + i * 22, 22, 17, i == 0
                        ? dark ? 0xff49405e : 0xffe8e0f6 : dark ? 0xff373b46 : 0xffdfe3ec, 4);
                if (i == 0) label(canvas, after ? "A" : "B", sideX + 11, 43, dark ? 0xffb9a5df : 0xff8b71bb);
            }
        }
        void fill(Canvas canvas, float x, float y, float w, float h, int color, float radius) {
            paint.setColor(color); rect.set(x, y, x + w, y + h);
            canvas.drawRoundRect(rect, radius, radius, paint);
        }
        void label(Canvas canvas, String text, float x, float y, int color) {
            paint.setColor(color); canvas.drawText(text, x, y, paint);
        }
    }
}
