package com.jiusis.mistep;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.hardware.display.DisplayManager;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import java.util.ArrayList;
import de.robv.android.xposed.XposedHelpers;

/**
 * One third of the original control center as a standalone top-grid
 * widget: the four connectivity switches, the three code tiles, or
 * the volume/brightness slider pair. Behaviour is lifted from
 * MiStepControlCenter (same tiles, same OEM sliders, same state
 * observation), so a group works exactly like that slice of the
 * whole. Every instance owns its listeners and releases them on
 * detach, so duplicates and repeated add/remove cannot leak or
 * cross-talk; re-attach after a detach re-registers cleanly.
 *
 * Framed style sits on the grid container's glass panel; bare style
 * is subject only (glyph tiles without their glass circles, slider
 * tracks as-is since the track is the level readout). The grid
 * container supplies the edit-mode outline for bare widgets.
 */
final class MiStepControlGroup extends FrameLayout {
    static final int CONNECTIVITY = 0, CODES = 1, SLIDERS = 2;

    private final int mode;
    private final boolean bare;
    /** False while the top editor is up: touches are consumed here
     *  so a drag starting on a switch or slider can never fire it.
     *  (The editor overlay already covers the grid; this keeps the
     *  guarantee local to the widget.) */
    private final boolean interactive;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayList<Runnable> releases = new ArrayList<>();
    private final View[] tiles;
    private final AudioManager audio;
    private MiStepOs4Controls.Slider volume, brightness;
    private TextView sliderFallback;
    private ConnectivityManager networks;
    private boolean listening, updating, volumeTracking, brightnessTracking;
    private boolean sliderListenersInstalled;

    private final BroadcastReceiver volumeReceiver = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) { refreshValues(); }
    };
    private final ContentObserver brightnessObserver = new ContentObserver(main) {
        public void onChange(boolean selfChange) { refreshValues(); }
    };
    private final DisplayManager.DisplayListener brightnessDisplayListener =
            new DisplayManager.DisplayListener() {
        public void onDisplayAdded(int id) {}
        public void onDisplayRemoved(int id) {}
        public void onDisplayChanged(int id) {
            if (listening && id == Display.DEFAULT_DISPLAY) refreshValues();
        }
    };
    private final ConnectivityManager.NetworkCallback vpnCallback =
            new ConnectivityManager.NetworkCallback() {
        public void onAvailable(Network n) { main.post(MiStepControlGroup.this::refreshVpn); }
        public void onLost(Network n) { main.post(MiStepControlGroup.this::refreshVpn); }
        public void onCapabilitiesChanged(Network n, NetworkCapabilities c) {
            main.post(MiStepControlGroup.this::refreshVpn);
        }
    };

    MiStepControlGroup(Context context, int mode, boolean bare,
            boolean interactive) {
        this(context, mode, bare, interactive, 1f);
    }

    MiStepControlGroup(Context context, int mode, boolean bare,
            boolean interactive, float fontScale) {
        super(context);
        this.mode = mode;
        this.bare = bare;
        this.interactive = interactive;
        audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        setClipChildren(true);
        setContentDescription(mode == CONNECTIVITY ? "连接开关组"
                : mode == CODES ? "收付款码组" : "音量亮度组");
        if (mode == CONNECTIVITY) {
            String[] names = {"Wi-Fi", "数据", "蓝牙", "VPN"};
            String[] specs = {"wifi", "cell", "bt"};
            int[] kinds = {MiStepGlassTile.WIFI, MiStepGlassTile.CELL,
                    MiStepGlassTile.BT, MiStepGlassTile.VPN};
            tiles = new View[4];
            for (int i = 0; i < tiles.length; i++) {
                final int index = i;
                tiles[i] = new MiStepGlassTile(context, kinds[i], names[i],
                        true, () -> {
                            if (index == 3)
                                MiStepSystemActions.openVpn(context);
                            else
                                MiStepSystemActions.toggleQuickSetting(
                                        context, specs[index]);
                        }, false);
                ((MiStepGlassTile) tiles[i]).setFontScale(fontScale);
                addView(tiles[i]);
            }
        } else if (mode == CODES) {
            // v1.0.61: code tiles always draw the original glass
            // circle + white glyph, even in the bare widget style
            // (bare only drops the widget's panel). The bare glyph-
            // only rendering read as "icons changed" vs the
            // original control center / side-page screenshot.
            tiles = new View[3];
            tiles[0] = new MiStepGlassTile(context, MiStepGlassTile.PAY,
                    "付款码", false,
                    () -> MiStepSystemActions.openCode(context, tiles[0],
                            MiStepCodes.PAYMENT), false);
            tiles[1] = new MiStepGlassTile(context, MiStepGlassTile.SCAN,
                    "扫一扫", false,
                    () -> MiStepSystemActions.openScanner(context, tiles[1]),
                    false);
            tiles[2] = new MiStepGlassTile(context, MiStepGlassTile.TRANSIT,
                    "乘车码", false,
                    () -> MiStepSystemActions.openCode(context, tiles[2],
                            MiStepCodes.TRANSIT), false);
            for (View tile : tiles) {
                // v1.0.50: codes icons capped so labels show.
                ((MiStepGlassTile) tile).setMaxCircleDp(48f);
                ((MiStepGlassTile) tile).setFontScale(fontScale);
                addView(tile);
            }
        } else {
            tiles = new View[0];
            // Each slider independently: one OEM failure must not
            // take the other (or the widget) down with it.
            try {
                volume = new MiStepOs4Controls.Slider(context, "音量");
                volume.slider.setMax(audio == null ? 15
                        : audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                addView(volume.root);
            } catch (Throwable e) {
                volume = null;
                MiStepOs4Controls.failed("group volume slider", e);
            }
            try {
                brightness = new MiStepOs4Controls.Slider(context, "亮度");
                brightness.slider.setMax(XposedHelpers.getStaticIntField(
                        brightnessUtils(), "GAMMA_SPACE_MAX"));
                addView(brightness.root);
            } catch (Throwable e) {
                brightness = null;
                MiStepOs4Controls.failed("group brightness slider", e);
            }
            if (volume == null && brightness == null) {
                sliderFallback = new TextView(context);
                sliderFallback.setText("音量亮度暂不可用");
                sliderFallback.setTextSize(12 * fontScale);
                sliderFallback.setTextColor(
                        HyperOsStyle.textSecondary(context));
                sliderFallback.setGravity(Gravity.CENTER);
                addView(sliderFallback);
            }
            installSliderListeners();
            refreshValues();
        }
        // TopGrid's 30s ticker walks Runnable tags: a backstop
        // refresh behind the pushed state callbacks.
        setTag((Runnable) () -> {
            if (mode == CONNECTIVITY) refreshVpn();
            else if (mode == SLIDERS) refreshValues();
        });
    }

    private void installSliderListeners() {
        if (sliderListenersInstalled) return;
        sliderListenersInstalled = true;
        if (volume != null)
            volume.slider.setOnSeekBarChangeListener(
                    new SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(SeekBar bar, int value,
                        boolean fromUser) {
                    volume.updateProgressShape();
                    volume.text.setText("音量 " + Math.round(
                            value * 100f / Math.max(1, bar.getMax())) + "%");
                    if (fromUser && !updating && audio != null) try {
                        audio.setStreamVolume(
                                AudioManager.STREAM_MUSIC, value, 0);
                    } catch (Throwable e) {
                        MiStepOs4Controls.failed("volume", e);
                    }
                }
                public void onStartTrackingTouch(SeekBar bar) {
                    volumeTracking = true;
                }
                public void onStopTrackingTouch(SeekBar bar) {
                    volumeTracking = false;
                    refreshValues();
                }
            });
        if (brightness != null)
            brightness.slider.setOnSeekBarChangeListener(
                    new SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(SeekBar bar, int value,
                        boolean fromUser) {
                    brightness.updateProgressShape();
                    brightness.text.setText("亮度 " + Math.round(
                            value * 100f / Math.max(1, bar.getMax())) + "%");
                    if (fromUser && !updating) setBrightness(value);
                }
                public void onStartTrackingTouch(SeekBar bar) {
                    brightnessTracking = true;
                }
                public void onStopTrackingTouch(SeekBar bar) {
                    brightnessTracking = false;
                    refreshValues();
                }
            });
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        return !interactive || super.onInterceptTouchEvent(event);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        // Edit mode: swallow everything, fire nothing.
        return !interactive || super.onTouchEvent(event);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(
                resolveSize(MiStepBarCustom.dp(getContext(), 120), widthSpec),
                resolveSize(MiStepBarCustom.dp(getContext(), 120), heightSpec));
    }

    @Override protected void onLayout(boolean changed, int l, int t,
            int r, int b) {
        int width = r - l, height = b - t;
        int pad = MiStepBarCustom.dp(getContext(), bare ? 2 : 8);
        int gap = MiStepBarCustom.dp(getContext(), bare ? 4 : 6);
        int innerW = Math.max(1, width - 2 * pad);
        int innerH = Math.max(1, height - 2 * pad);
        if (mode == CONNECTIVITY) {
            int cellW = Math.max(1, (innerW - gap) / 2);
            int cellH = Math.max(1, (innerH - gap) / 2);
            for (int i = 0; i < tiles.length; i++)
                place(tiles[i], pad + (i % 2) * (cellW + gap),
                        pad + (i / 2) * (cellH + gap), cellW, cellH);
        } else if (mode == CODES) {
            int cellW = Math.max(1, (innerW - 2 * gap) / 3);
            for (int i = 0; i < tiles.length; i++)
                place(tiles[i], pad + i * (cellW + gap), pad, cellW, innerH);
        } else if (sliderFallback != null) {
            place(sliderFallback, pad, pad, innerW, innerH);
        } else {
            int cellW = Math.max(1, (innerW - gap) / 2);
            if (volume != null)
                place(volume.root, pad, pad, cellW, innerH);
            if (brightness != null)
                place(brightness.root, pad + cellW + gap, pad, cellW, innerH);
        }
    }

    private void place(View view, int x, int y, int width, int height) {
        view.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
        view.layout(x, y, x + width, y + height);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (listening) return;
        listening = true;
        Context context = getContext();
        if (mode == CONNECTIVITY) {
            String[] specs = {"wifi", "cell", "bt"};
            for (int i = 0; i < specs.length; i++) {
                View cell = tiles[i];
                releases.add(MiStepSystemActions.observeQuickSetting(
                        specs[i], state -> {
                            if (listening && cell instanceof MiStepGlassTile)
                                ((MiStepGlassTile) cell)
                                        .setActive(state.state == 2);
                        }));
            }
            try {
                networks = (ConnectivityManager) context
                        .getSystemService(Context.CONNECTIVITY_SERVICE);
                networks.registerNetworkCallback(new NetworkRequest.Builder()
                        .removeCapability(
                                NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                        .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                        .build(), vpnCallback, main);
                releases.add(() -> networks
                        .unregisterNetworkCallback(vpnCallback));
            } catch (Throwable e) {
                MiStepOs4Controls.failed("group vpn observer", e);
            }
            refreshVpn();
        } else if (mode == SLIDERS) {
            installSliderListeners();
            try {
                context.registerReceiver(volumeReceiver, new IntentFilter(
                        "android.media.VOLUME_CHANGED_ACTION"),
                        Context.RECEIVER_EXPORTED);
                releases.add(() -> context.unregisterReceiver(volumeReceiver));
            } catch (Throwable e) {
                MiStepOs4Controls.failed("group volume observer", e);
            }
            try {
                context.getContentResolver().registerContentObserver(
                        Settings.System.getUriFor(
                                Settings.System.SCREEN_BRIGHTNESS),
                        false, brightnessObserver);
                context.getContentResolver().registerContentObserver(
                        Settings.System.getUriFor("screen_brightness_float"),
                        false, brightnessObserver);
                releases.add(() -> context.getContentResolver()
                        .unregisterContentObserver(brightnessObserver));
            } catch (Throwable e) {
                MiStepOs4Controls.failed("group brightness observer", e);
            }
            try {
                DisplayManager displays = (DisplayManager) context
                        .getSystemService(Context.DISPLAY_SERVICE);
                // API36 separates public display events from private
                // brightness events (same as MiStepControlCenter).
                java.lang.reflect.Field privateBrightness =
                        XposedHelpers.findFieldIfExists(DisplayManager.class,
                                "PRIVATE_EVENT_TYPE_DISPLAY_BRIGHTNESS");
                if (privateBrightness != null)
                    XposedHelpers.callMethod(displays,
                            "registerDisplayListener",
                            brightnessDisplayListener, main, 0L,
                            privateBrightness.getLong(null));
                else
                    XposedHelpers.callMethod(displays,
                            "registerDisplayListener",
                            brightnessDisplayListener, main, 32L);
                releases.add(() -> displays.unregisterDisplayListener(
                        brightnessDisplayListener));
            } catch (Throwable e) {
                MiStepOs4Controls.failed(
                        "group brightness display observer", e);
            }
            refreshValues();
        }
    }

    @Override protected void onDetachedFromWindow() {
        listening = false;
        for (Runnable release : releases)
            try { release.run(); }
            catch (Throwable e) { MiStepOs4Controls.failed("group release", e); }
        releases.clear();
        volumeTracking = brightnessTracking = false;
        if (mode == SLIDERS && sliderListenersInstalled) {
            // Stop any OEM drag animation holding this view; the
            // listeners are reinstalled if the group re-attaches.
            sliderListenersInstalled = false;
            if (volume != null) volume.release();
            if (brightness != null) brightness.release();
        }
        super.onDetachedFromWindow();
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus || !isShown()) return;
        if (mode == CONNECTIVITY) refreshVpn();
        else if (mode == SLIDERS) refreshValues();
    }

    @Override protected void onVisibilityChanged(View changed,
            int visibility) {
        super.onVisibilityChanged(changed, visibility);
        // v1.0.50 power: off-page groups skip observer refreshes;
        // catch up once when they become visible again.
        if (!isShown()) return;
        if (mode == CONNECTIVITY) refreshVpn();
        else if (mode == SLIDERS) refreshValues();
    }

    private void refreshVpn() {
        if (mode != CONNECTIVITY || !isShown()
                || !(tiles[3] instanceof MiStepGlassTile))
            return;
        boolean active = false;
        try {
            if (networks == null)
                networks = (ConnectivityManager) getContext()
                        .getSystemService(Context.CONNECTIVITY_SERVICE);
            if (networks != null)
                for (Network network : networks.getAllNetworks()) {
                    NetworkCapabilities capabilities =
                            networks.getNetworkCapabilities(network);
                    if (capabilities != null && capabilities.hasTransport(
                            NetworkCapabilities.TRANSPORT_VPN)) {
                        active = true;
                        break;
                    }
                }
            ((MiStepGlassTile) tiles[3]).setActive(active);
        } catch (Throwable e) {
            MiStepOs4Controls.failed("group vpn state", e);
        }
    }

    private void refreshValues() {
        if (mode != SLIDERS || !isShown()) return;
        updating = true;
        try {
            if (volume != null && audio != null && !volumeTracking) {
                int value = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
                volume.value(value, "音量 " + Math.round(
                        value * 100f / Math.max(1, volume.slider.getMax()))
                        + "%");
            }
            if (brightness != null && !brightnessTracking) {
                DisplayManager displays = (DisplayManager) getContext()
                        .getSystemService(Context.DISPLAY_SERVICE);
                int gamma = MiStepBrightness.read(displays)
                        .progress(brightnessUtils());
                brightness.value(gamma, "亮度 " + Math.round(
                        gamma * 100f / Math.max(1, brightness.slider.getMax()))
                        + "%");
            }
        } catch (Throwable e) {
            MiStepOs4Controls.failed("group refresh", e);
        } finally {
            updating = false;
        }
    }

    private Class<?> brightnessUtils() {
        return XposedHelpers.findClass(
                "com.android.systemui.controlcenter.policy.BrightnessUtils",
                getContext().getClassLoader());
    }

    private void setBrightness(int value) {
        try {
            DisplayManager displays = (DisplayManager) getContext()
                    .getSystemService(Context.DISPLAY_SERVICE);
            MiStepBrightness.read(displays)
                    .write(displays, brightnessUtils(), value);
        } catch (Throwable e) {
            MiStepOs4Controls.failed("group brightness", e);
        }
    }
}
