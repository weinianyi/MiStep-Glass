package com.jiusis.mistep;

import android.content.Context;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.Rect;
import android.graphics.Color;
import android.content.res.ColorStateList;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.CancellationException;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/** An independent instance of OS4's notification player, fed by its native top-media selection. */
final class MiStepNativeMedia extends FrameLayout {
    private static final String BASE = "com.android.systemui.statusbar.notification.mediacontrol.";
    private static final String CONTROLLER = BASE + "MiuiMediaViewControllerImpl";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ArrayList<WeakReference<MiStepNativeMedia>> listeners = new ArrayList<>();
    private static final ThreadLocal<Boolean> creating = new ThreadLocal<>();
    private static final ThreadLocal<Object> createdScope = new ThreadLocal<>();
    private static final ThreadLocal<WeakReference<Object>> freshlyConstructed = new ThreadLocal<>();
    private static Object factory;
    private static String factoryMethod;
    private static final Object NO_SCOPE = new Object();
    private static WeakReference<Object> source = new WeakReference<>(null);
    private static boolean installed;
    private static boolean legacy;
    private final TextView empty, lyrics;
    private MediaController lyricController;
    private MediaController.Callback lyricCallback;
    private PlaybackState lyricPlayback;
    private MediaLyrics timeline = MediaLyrics.EMPTY;
    private String metadataLyrics = "", extraLyrics = "", currentLyrics = "";
    private String notificationLyrics = "", cacheLyrics = "", onlineLyrics = "";
    private String cacheSongKey = "", onlineSongKey = "";
    private LyricSourceConfig lyricConfig = new LyricSourceConfig();
    private long lyricConfigReadAt = 0;
    private String onlineMissNote = "";
    private long lastNotificationPollMs;
    private final Runnable lyricTick = this::renderLyric;
    private Object controller, scope;
    private View player, seekBar;
    private boolean active, bound;
    private int nativeWidth, nativeHeight;
    private int lyricRows = 5;
    private float fit = 1f;
    private final Runnable lyricsLayoutRefresh = this::renderLyric;
    // A10 caches: header title view (was requireViewById+getIdentifier on
    // every lyric tick), last rendered lyric signature, and update merging.
    private TextView headerTitle;
    private String renderedText;
    private int renderedLine = -2, renderedLines, renderedBase;
    private boolean renderedStyled;
    private boolean updatePending;
    private final Runnable scheduledUpdate = () -> { updatePending = false; update(); };

    /** Coalesce bursts of top-media changes into one main-thread update;
     *  update() reads the latest source data, so the final state is the
     *  same as running every queued update in turn. */
    private void scheduleUpdate() {
        if (updatePending) return;
        updatePending = true;
        MAIN.post(scheduledUpdate);
    }

    private TextView headerTitle() {
        if (headerTitle == null && player != null)
            headerTitle = (TextView) child("header_title");
        return headerTitle;
    }

    static void install(ClassLoader loader) {
        if (installed) return;
        installed = true;
        try {
            if (XposedHelpers.findClassIfExists(CONTROLLER, loader) == null) {
                MiStepLegacyMedia.install(loader, () -> MAIN.post(MiStepNativeMedia::notifyPages));
                legacy = true;
                return;
            }
            Class<?> provider = XposedHelpers.findClass(
                    "com.android.systemui.dagger.DaggerReferenceGlobalRootComponent$ReferenceSysUIComponentImpl$SwitchingProvider", loader);
            XC_MethodHook factoryHook = new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Object result = p.getResult();
                    WeakReference<Object> fresh = freshlyConstructed.get();
                    if (!Boolean.TRUE.equals(creating.get()) && result != null
                            && fresh != null && fresh.get() == result) {
                        // Only the inner provider that actually constructed a fresh controller.
                        // Outer providers returning the cached notification singleton must not win.
                        factoryMethod = p.method.getName();
                        factory = p.thisObject;
                        freshlyConstructed.remove();
                    }
                }
            };
            for (java.lang.reflect.Method method : provider.getDeclaredMethods())
                if (method.getParameterCount() == 0 && method.getReturnType() == Object.class
                        && method.getName().matches("get[0-9]+")) XposedBridge.hookMethod(method, factoryHook);
            Class<?> type = XposedHelpers.findClass(CONTROLLER, loader);
            XposedBridge.hookAllConstructors(type, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (!Boolean.TRUE.equals(creating.get())) return;
                    // Give this player its own cancellable scope and button jobs. Shared native
                    // seek progress supports multiple consumers and remains owned by SystemUI.
                    try {
                        if (p.args.length == 13 && p.args[2] != null
                                && p.args[2].getClass().getName().equals("com.android.systemui.media.controls.ui.viewmodel.SeekBarViewModel")) {
                            // OS3 detach destroys the seek model. Give this controller its own
                            // model so leaving MiStep cannot stop notification-player progress.
                            Object shared = p.args[2];
                            p.args[2] = XposedHelpers.newInstance(shared.getClass(),
                                    XposedHelpers.getObjectField(shared, "bgExecutor"),
                                    XposedHelpers.getObjectField(shared, "falsingManager"));
                            createdScope.set(NO_SCOPE);
                            return;
                        }
                        if (p.args.length != 18) throw new IllegalStateException("Unsupported native media constructor");
                        Object context = XposedHelpers.callMethod(p.args[14], "getCoroutineContext");
                        Object key = XposedHelpers.getStaticObjectField(XposedHelpers.findClass("kotlinx.coroutines.Job$Key", loader), "$$INSTANCE");
                        context = XposedHelpers.callMethod(context, "minusKey", key);
                        Object own = XposedHelpers.callStaticMethod(XposedHelpers.findClass("kotlinx.coroutines.CoroutineScopeKt", loader),
                                "CoroutineScope", context);
                        createdScope.set(own);
                        p.args[14] = own;
                        XposedHelpers.setObjectField(p.args[11], "uiScope", own);
                    } catch (Throwable e) {
                        // Xposed otherwise logs a callback exception and still invokes the
                        // original ctor, which would leak a job into the application scope.
                        p.setThrowable(e);
                    }
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!p.hasThrowable() && !Boolean.TRUE.equals(creating.get()))
                        freshlyConstructed.set(new WeakReference<>(p.thisObject));
                }
            });
            Class<?> notifications = XposedHelpers.findClass(BASE + "MiuiMediaNotificationControllerImpl", loader);
            XposedBridge.hookAllConstructors(notifications, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!p.hasThrowable()) source = new WeakReference<>(p.thisObject);
                }
            });
            XposedBridge.hookAllMethods(notifications, "access$setTopMediaData", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable() || p.args.length != 2) return;
                    source = new WeakReference<>(p.args[0]);
                    MAIN.post(() -> {
                        for (WeakReference<MiStepNativeMedia> ref : new ArrayList<>(listeners)) {
                            MiStepNativeMedia page = ref.get();
                            if (page != null && page.active) page.scheduleUpdate();
                        }
                    });
                }
            });
        } catch (Throwable e) { MiStepOs4Controls.failed("native music hooks", e); }
    }

    private static void notifyPages() {
        for (WeakReference<MiStepNativeMedia> ref : new ArrayList<>(listeners)) {
            MiStepNativeMedia page = ref.get();
            if (page != null && page.active) page.scheduleUpdate();
        }
    }

    MiStepNativeMedia(Context context) {
        super(context);
        setClipChildren(true);
        setClipToPadding(true);
        // v1.0.64: same glass language as the top toolbar page (connectivity
        // card / sliders): translucent wallpaper-tinted panel instead of the
        // old opaque dark-grey card, plus the shared double-stroke frame
        // (outer white highlight + inner dark hairline) as foreground so the
        // native player's own background cannot cover the border. The top
        // panel behind already draws the blurred wallpaper, so the frosted
        // look comes from that showing through this translucent layer.
        float radiusPx = MiStepOs4Controls.cornerRadius(context);
        setBackground(HyperOsStyle.glassPanel(context, 28f));
        setForeground(HyperOsStyle.frameStroke(radiusPx,
                Math.max(1, HyperOsStyle.dp(context, 0.75f))));
        setClipToOutline(true);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), MiStepOs4Controls.cornerRadius(context));
            }
        });
        empty = new TextView(context);
        empty.setText("暂无播放内容");
        empty.setTextSize(14);
        empty.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        empty.setGravity(Gravity.CENTER);
        empty.setTextColor(HyperOsStyle.textPrimary(context));
        addView(empty, new LayoutParams(-1, -1));
        lyrics = new TextView(context);
        lyrics.setText("暂无歌词");
        lyrics.setTextColor(HyperOsStyle.textPrimary(context));
        lyrics.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        lyrics.setGravity(Gravity.CENTER);
        lyrics.setMaxLines(5);
        lyrics.setEllipsize(TextUtils.TruncateAt.END);
        lyrics.setIncludeFontPadding(false);
        lyrics.setClickable(false);
        lyrics.setFocusable(false);
        lyrics.setVisibility(View.GONE);
        addView(lyrics, new LayoutParams(0, 0));
        setContentDescription("原生音乐控件，左右滑动切换控制页");
    }

    /** 1000476 widget form: the grid container draws the bubble
     *  frame (framed) or nothing (bare), so the player's own
     *  glass/frame/clip must switch off inside a widget or the
     *  framed style double-frames and bare is not bare. The
     *  control-center page keeps the default own-glass look. */
    void setOwnFrame(boolean own) {
        if (own) {
            float radiusPx = MiStepOs4Controls.cornerRadius(getContext());
            setBackground(HyperOsStyle.glassPanel(getContext(), 28f));
            setForeground(HyperOsStyle.frameStroke(radiusPx,
                    Math.max(1, HyperOsStyle.dp(getContext(), 0.75f))));
            setClipToOutline(true);
        } else {
            setBackground(null);
            setForeground(null);
            setClipToOutline(false);
        }
    }

    void setActive(boolean value) {
        if (active == value) return;
        active = value;
        if (value && isAttachedToWindow()) update();
        else unbind();
    }

    private void update() {
        if (!active || !isAttachedToWindow()) return;
        try {
            Object original = source.get();
            Object[] selected = legacy ? MiStepLegacyMedia.selected() : null;
            Object data = legacy ? (selected == null ? null : selected[0])
                    : original == null ? null : XposedHelpers.getObjectField(original, "topMediaData");
            if (data == null) {
                unbind();
                if (player == null) createPlayer();
                showPlaceholder();
                return;
            }
            if (player == null) createPlayer();
            if (controller == null) createController();
            if (!bound) {
                enablePlayer();
                bound = true;
                XposedHelpers.callMethod(controller, legacy ? "attachPlayer" : "attach",
                        XposedHelpers.getAdditionalInstanceField(player, "mistep.media.holder"));
            }
            if (legacy) {
                MiStepLegacyMedia.measure(controller, Math.max(nativeWidth,
                        Math.round(300 * getResources().getDisplayMetrics().density)));
                XposedHelpers.callMethod(controller, "bindPlayer", data, selected[1]);
                MiStepLegacyMedia.measure(controller, Math.max(nativeWidth,
                        Math.round(300 * getResources().getDisplayMetrics().density)));
            } else XposedHelpers.callMethod(controller, "bindMediaData", data);
            try { syncLyricController(); }
            catch (Throwable e) {
                clearLyricController();
                MiStepOs4Controls.failed("native music lyric binding", e);
            }
            applyGlassStyle();
            renderLyric();
            player.setVisibility(View.VISIBLE);
            empty.setVisibility(View.GONE);
            requestLayout();
        } catch (Throwable e) {
            releasePlayer();
            empty.setText("原生音乐控件未就绪");
            MiStepOs4Controls.failed("native music", e);
        }
    }

    private void createController() throws Exception {
        if (legacy) {
            controller = MiStepLegacyMedia.create();
            return;
        }
        Object provider = factory;
        if (provider == null) throw new IllegalStateException("OS4 media factory not ready");
        ClassLoader loader = getContext().getClassLoader();
        creating.set(true);
        try {
            controller = XposedHelpers.callMethod(provider, factoryMethod);
        } finally {
            scope = createdScope.get();
            creating.remove();
            createdScope.remove();
        }
        if (controller == null || scope == null || !CONTROLLER.equals(controller.getClass().getName()))
            throw new IllegalStateException("OS4 independent media controller unavailable");
    }

    private void createPlayer() throws Exception {
        headerTitle = null;
        ClassLoader loader = getContext().getClassLoader();
        if (legacy) {
            View root = LayoutInflater.from(getContext()).inflate(resource("layout", "media_session_view"), this, false);
            Object holder = XposedHelpers.newInstance(XposedHelpers.findClass(
                    "com.android.systemui.media.controls.ui.view.MediaViewHolder", loader), root);
            XposedHelpers.setAdditionalInstanceField(root, "mistep.media.holder", holder);
            root.setBackground(null);
            player = root;
            seekBar = root.requireViewById(resource("id", "media_progress_bar"));
            addView(root, 0, new LayoutParams(-1, -2));
            return;
        }
        View root = LayoutInflater.from(getContext()).inflate(resource("layout", "miui_media_session"), this, false);
        Object holder = allocate(XposedHelpers.findClass(BASE + "MiuiMediaViewHolder", loader));
        XposedHelpers.setObjectField(holder, "player", root);
        String[][] fields = {
                {"mediaBg", "media_bg"}, {"elapsedTimeView", "media_elapsed_time"}, {"totalTimeView", "media_total_time"},
                {"albumView", "album_art"}, {"albumImageView", "album_art_image"}, {"appIcon", "icon"},
                {"titleText", "header_title"}, {"artistText", "header_artist"}, {"seamless", "media_seamless"},
                {"seamlessIcon", "media_seamless_image"}, {"seamlessButton", "media_seamless_button"},
                {"seekBar", "media_progress_bar"}, {"action0", "action0"}, {"action1", "action1"},
                {"action2", "action2"}, {"action3", "action3"}, {"action4", "action4"}};
        for (String[] entry : fields)
            XposedHelpers.setObjectField(holder, entry[0], root.requireViewById(resource("id", entry[1])));
        round(root.requireViewById(resource("id", "album_art")), "album_art_bg_radius");
        round(root.requireViewById(resource("id", "icon")), "media_app_icon_bg_radius");
        round(root.requireViewById(resource("id", "media_bg")), "notification_item_bg_radius");
        applyConstraints(root, "miui_media_session_normal");
        anchorHeader(root);
        applyConstraints(root.requireViewById(resource("id", "album_art")), "miui_media_session_album_normal");
        seekBar = root.requireViewById(resource("id", "media_progress_bar"));
        seekBar.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        root.setBackground(null);
        XposedHelpers.setAdditionalInstanceField(root, "mistep.media.holder", holder);
        player = root;
        addView(root, 0, new LayoutParams(-1, -2));
    }

    private int lyricSyncRetries;
    private void syncLyricController() {
        // Follow exactly the player selected by SystemUI, without a package allowlist.
        Object value = null;
        try { value = XposedHelpers.getObjectField(controller,
                legacy ? "mController" : "mediaController"); }
        catch (Throwable ignored) {}
        if (!(value instanceof MediaController)) {
            // 1000624: field name drift / async bind left lyrics
            // dead. Scan controller fields by type instead.
            for (Class<?> c = controller.getClass(); c != null
                    && value == null; c = c.getSuperclass())
                for (java.lang.reflect.Field f : c.getDeclaredFields())
                    if (MediaController.class.isAssignableFrom(f.getType()))
                        try { f.setAccessible(true);
                              value = f.get(controller); break; }
                        catch (Throwable ignored) {}
        }
        MediaController next = value instanceof MediaController ? (MediaController) value : null;
        if (next == null && active && bound && lyricSyncRetries < 6) {
            lyricSyncRetries++;
            MAIN.postDelayed(() -> { if (active && bound)
                try { syncLyricController(); } catch (Throwable ignored) {} }, 500);
        } else if (next != null) lyricSyncRetries = 0;
        // Native bindMediaData may create another controller for the same session.
        // Keep our callback and in-flight lookup until the actual session changes.
        if (next == lyricController || (next != null && lyricController != null
                && next.getSessionToken().equals(lyricController.getSessionToken()))) {
            // 1000624: same session, song may have changed without
            // a metadata callback reaching us; re-read player lyrics.
            if (next != null) {
                String m = readLyrics(next.getMetadata(), null);
                String e = readSessionExtras(next);
                if (!m.equals(metadataLyrics) || !e.equals(extraLyrics)) {
                    metadataLyrics = m; extraLyrics = e; refreshLyrics();
                }
                lyricPlayback = next.getPlaybackState();
            }
            return;
        }
        clearLyricController();
        if (next == null) { renderLyric(); return; }
        lyricController = next;
        lyricCallback = new MediaController.Callback() {
            private boolean current() { return active && bound && lyricController == next; }
            @Override public void onMetadataChanged(MediaMetadata metadata) {
                if (!current()) return;
                metadataLyrics = readLyrics(metadata, null);
                // Session extras may belong to the previous song until refreshed.
                extraLyrics = "";
                notificationLyrics = "";
                cacheLyrics = "";
                cacheSongKey = "";
                onlineLyrics = "";
                onlineSongKey = "";
                lastNotificationPollMs = 0;
                refreshLyrics();
                pollNotificationLyrics();
                pollCacheLyrics();
            }
            @Override public void onPlaybackStateChanged(PlaybackState state) {
                if (!current()) return;
                lyricPlayback = state;
                renderLyric();
            }
            @Override public void onExtrasChanged(Bundle extras) {
                if (!current()) return;
                extraLyrics = readLyrics(null, extras);
                refreshLyrics();
            }
            @Override public void onSessionDestroyed() {
                if (!current()) return;
                clearLyricController();
                renderLyric();
            }
        };
        next.registerCallback(lyricCallback, MAIN);
        metadataLyrics = readLyrics(next.getMetadata(), null);
        extraLyrics = readSessionExtras(next);
        lyricPlayback = next.getPlaybackState();
        refreshLyrics();
    }

    private static long lastLyricKeyLogMs;
    private static String readLyrics(MediaMetadata metadata, Bundle extras) {
        try {
            ArrayList<String> keys = new ArrayList<>();
            java.util.Set<String> allKeys = metadata != null ? metadata.keySet()
                    : extras != null ? extras.keySet()
                    : Collections.<String>emptySet();
            for (String key : allKeys)
                if (key != null && MediaLyrics.isLyricKey(key)) keys.add(key);
            Collections.sort(keys);
            // Prefer conventional full-song metadata, then discover other publishers' fields.
            String[] preferred = {"android.media.metadata.LYRIC", "android.media.metadata.LYRICS", "ucar.media.metadata.LYRICS_WHOLE"};
            for (int i=preferred.length-1; i>=0; i--) if (keys.remove(preferred[i])) keys.add(0, preferred[i]);
            for (String key : keys) {
                try {
                    Object raw = metadata != null ? metadata.getText(key) : extras.get(key);
                    if (!(raw instanceof CharSequence)) continue;
                    String text = raw.toString().trim();
                    if (text.length() > 262144) text = text.substring(0,262144);
                    if (MediaLyrics.isLyricText(text) && MediaLyrics.parse(text).hasLyrics()) return text;
                } catch (RuntimeException ignored) { /* A non-text custom field must not mask another publisher's lyrics. */ }
            }
            // 1000649 Kuwo deep check: lyricInfo is a ColorOS
            // protocol; on HyperOS Kuwo may publish under an
            // unknown key or not at all. Scan every remaining
            // text value for a timed timeline (any key name),
            // including nested bundles / text arrays in extras.
            for (String key : allKeys) {
                if (key == null || keys.contains(key)) continue;
                try {
                    Object raw = metadata != null ? metadata.getText(key)
                            : extras.get(key);
                    String found = timelineIn(raw, 0);
                    if (!found.isEmpty()) return found;
                } catch (RuntimeException ignored) {}
            }
        } catch (Throwable e) { MiStepOs4Controls.failed("native music lyric data", e); }
        // 1000648 diagnostic: key names only (never lyric
        // text) so a device log shows whether Kuwo exposed
        // any lyric field at all on HyperOS.
        long nowMs = SystemClock.elapsedRealtime();
        if (nowMs - lastLyricKeyLogMs > 30000L) {
            lastLyricKeyLogMs = nowMs;
            try { MiStepLog.i("lyric keys none usable meta="
                    + (metadata != null) + " extras=" + (extras != null)
                    + " keys=" + (metadata != null ? metadata.keySet()
                            : extras != null ? extras.keySet() : "[]")); }
            catch (Throwable ignored) {}
        }
        return "";
    }

    private static String timelineIn(Object raw, int depth) {
        if (raw instanceof CharSequence) {
            String text = raw.toString().trim();
            if (text.length() > 262144) text = text.substring(0, 262144);
            return MediaLyrics.looksLikeTimeline(text) ? text : "";
        }
        if (depth >= 2) return "";
        if (raw instanceof Bundle) {
            Bundle bundle = (Bundle) raw;
            for (String key : bundle.keySet()) {
                String found = timelineIn(bundle.get(key), depth + 1);
                if (!found.isEmpty()) return found;
            }
        } else if (raw instanceof Object[]) {
            for (Object item : (Object[]) raw) {
                String found = timelineIn(item, depth + 1);
                if (!found.isEmpty()) return found;
            }
        }
        return "";
    }

    /** 1000649: extras from every session surface -- session
     *  extras, playback-state extras, current queue item. */
    private String readSessionExtras(MediaController controller) {
        String found = readLyrics(null, controller.getExtras());
        if (!found.isEmpty()) return found;
        PlaybackState state = controller.getPlaybackState();
        if (state != null) {
            found = readLyrics(null, state.getExtras());
            if (!found.isEmpty()) return found;
        }
        try {
            java.util.List<android.media.session.MediaSession.QueueItem>
                    queue = controller.getQueue();
            if (queue != null) for (android.media.session
                    .MediaSession.QueueItem item : queue) {
                if (item == null || item.getDescription() == null)
                    continue;
                found = readLyrics(null,
                        item.getDescription().getExtras());
                if (!found.isEmpty()) return found;
            }
        } catch (Throwable ignored) {}
        return "";
    }

    /** 1000649: notification extras of the playing app --
     *  full timeline under a lyric key if present, else the
     *  current line some players put in android.text.
     *  Matching package only; text never logged. */
    private void pollNotificationLyrics() {
        if (!bound || lyricController == null) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastNotificationPollMs < 900L) return;
        lastNotificationPollMs = now;
        String found = "";
        try {
            android.app.NotificationManager nm = (android.app
                    .NotificationManager) getContext().getSystemService(
                    Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            String pkg = lyricController.getPackageName();
            MediaMetadata meta = lyricController.getMetadata();
            String title = meta == null ? null
                    : meta.getString(MediaMetadata.METADATA_KEY_TITLE);
            String artist = meta == null ? null
                    : meta.getString(MediaMetadata.METADATA_KEY_ARTIST);
            for (android.service.notification.StatusBarNotification sbn
                    : nm.getActiveNotifications()) {
                if (sbn == null || !pkg.equals(sbn.getPackageName())
                        || sbn.getNotification() == null) continue;
                Bundle ex = sbn.getNotification().extras;
                if (ex == null) continue;
                found = readLyrics(null, ex);
                if (!found.isEmpty()) break;
                for (String key : new String[]{
                        android.app.Notification.EXTRA_TEXT,
                        android.app.Notification.EXTRA_BIG_TEXT,
                        android.app.Notification.EXTRA_SUB_TEXT}) {
                    CharSequence value = ex.getCharSequence(key);
                    if (value == null) continue;
                    String line = value.toString().trim();
                    if (line.isEmpty() || line.equals(title)
                            || line.equals(artist)
                            || line.contains("\n")) continue;
                    found = line;
                    break;
                }
                if (!found.isEmpty()) break;
            }
        } catch (Throwable ignored) {}
        if (!found.equals(notificationLyrics)) {
            notificationLyrics = found;
            refreshLyrics();
        }
    }

    /** 1000649: player local lyric cache -- Kuwo writes
     *  .lrc under Android/data/cn.kuwo.player/files/Lyric(s).
     *  Generic per playing package, filename must contain
     *  the title; bounded read, timeline parse required.
     *  Scoped storage may deny SystemUI -- fail silent. */
    private void pollCacheLyrics() {
        if (lyricController == null || !metadataLyrics.isEmpty()
                || !extraLyrics.isEmpty()) return;
        MediaMetadata meta = lyricController.getMetadata();
        if (meta == null) return;
        String title = meta.getString(MediaMetadata.METADATA_KEY_TITLE);
        if (title == null || title.isEmpty()) return;
        String artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST);
        String songKey = title + "|" + artist;
        if (songKey.equals(cacheSongKey)) return;
        cacheSongKey = songKey;
        String found = "";
        try {
            String pkg = lyricController.getPackageName();
            String[] dirs = {
                "/sdcard/Android/data/" + pkg + "/files/Lyric",
                "/sdcard/Android/data/" + pkg + "/files/Lyrics",
                "/sdcard/Android/data/" + pkg + "/files/lyric",
                "/sdcard/KuwoMusic/Lyric", "/sdcard/kuwomusic/lyric"};
            for (String dir : dirs) {
                java.io.File[] files = new java.io.File(dir).listFiles();
                if (files == null) continue;
                for (java.io.File file : files) {
                    String name = file.getName();
                    String lower = name.toLowerCase(java.util.Locale.ROOT);
                    if (!(lower.endsWith(".lrc") || lower.endsWith(".txt"))
                            || !name.contains(title)
                            || file.length() <= 0
                            || file.length() > 262144) continue;
                    byte[] bytes = java.nio.file.Files.readAllBytes(
                            file.toPath());
                    for (String charset : new String[]{"UTF-8", "GBK"}) {
                        String text = new String(bytes, charset);
                        if (MediaLyrics.looksLikeTimeline(text)) {
                            found = text;
                            break;
                        }
                    }
                    if (!found.isEmpty()) break;
                }
                if (!found.isEmpty()) break;
            }
        } catch (Throwable ignored) {}
        if (!found.equals(cacheLyrics)) {
            cacheLyrics = found;
            refreshLyrics();
        }
    }

    /** 1000651 lyric config from the module settings store
     *  via provider (old Settings.Global write silently
     *  failed: switch could never turn off). Cached 2s;
     *  disabling clears online lyrics immediately. */
    private LyricSourceConfig lyricConfig() {
        long now = SystemClock.elapsedRealtime();
        if (now - lyricConfigReadAt < 2000) return lyricConfig;
        lyricConfigReadAt = now;
        try {
            Bundle reply = getContext().getContentResolver().call(
                    WorkspaceSettingsStore.URI, WorkspaceSettingsStore.READ, null, null);
            lyricConfig = LyricSourceConfig.parse(
                    WorkspaceSettingsStore.lyricConfigFromBundle(reply));
        } catch (Throwable ignored) {}
        if (!lyricConfig.enabled && !onlineLyrics.isEmpty()) {
            onlineLyrics = ""; onlineSongKey = ""; onlineMissNote = "";
            refreshLyrics();
        }
        return lyricConfig;
    }
    private void pollOnlineLyrics() {
        LyricSourceConfig config = lyricConfig();
        if (lyricController == null || !config.enabled
                || config.activeOrder().isEmpty()
                || !metadataLyrics.isEmpty()
                || !extraLyrics.isEmpty()
                || !cacheLyrics.isEmpty()) return;
        MediaMetadata meta = lyricController.getMetadata();
        if (meta == null) return;
        String title = meta.getString(MediaMetadata.METADATA_KEY_TITLE);
        if (title == null || title.isEmpty()) return;
        String artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST);
        String album = meta.getString(MediaMetadata.METADATA_KEY_ALBUM);
        long durationMs = meta.getLong(MediaMetadata.METADATA_KEY_DURATION);
        String pkg = lyricController.getPackageName();
        String mediaId = meta.getString(
                MediaMetadata.METADATA_KEY_MEDIA_ID);
        String songKey = title + "|" + artist + "|" + durationMs
                + "|" + config.serialize();
        if (songKey.equals(onlineSongKey)) return;
        onlineSongKey = songKey;
        new Thread(() -> {
            String found = fetchOnlineLyrics(title, artist, album,
                    durationMs, pkg, mediaId, config);
            MAIN.post(() -> {
                if (!songKey.equals(onlineSongKey)) return;
                if (found.isEmpty()) {
                    java.util.List<String> active = config.activeOrder();
                    StringBuilder sb = new StringBuilder("暂无歌词·已查");
                    for (int i = 0; i < Math.min(3, active.size()); i++) {
                        if (i > 0) sb.append("/");
                        sb.append(LyricSourceConfig.label(active.get(i)));
                    }
                    onlineMissNote = sb.toString();
                } else onlineMissNote = "";
                if (!found.equals(onlineLyrics)) {
                    onlineLyrics = found;
                    refreshLyrics();
                } else if (found.isEmpty()) refreshLyrics();
            });
        }, "mistep-lyrics").start();
    }
    private String fetchOnlineLyrics(String title, String artist, String album,
            long durationMs, String pkg, String mediaId, LyricSourceConfig config) {
        try {
            java.io.File dir = new java.io.File(
                    getContext().getCacheDir(), "mistep-lyrics");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            java.io.File cache = new java.io.File(dir,
                    Integer.toHexString((title + "|" + artist + "|" + album
                            + "|" + durationMs + "|" + config.serialize())
                            .hashCode()) + ".lrc");
            if (cache.isFile() && cache.length() > 0
                    && cache.length() <= 262144) {
                String text = new String(java.nio.file.Files
                        .readAllBytes(cache.toPath()), "UTF-8");
                if (MediaLyrics.looksLikeTimeline(text)) return text;
            }
            // 1000650 restored original lookup chain
            // (MediaLyricLookup from JIUSIS/MiStep, dropped
            // in the 1000476 rewrite): direct catalog IDs,
            // Kuwo, NetEase, Kugou, LRCLIB; title/artist/
            // duration match guards, only title/artist sent.
            String found = MediaLyricLookup.fetchSync(title,
                    artist, album, durationMs, pkg, mediaId, config);
            if (!found.isEmpty()) try {
                java.nio.file.Files.write(cache.toPath(),
                        found.getBytes("UTF-8"));
            } catch (Throwable ignored) {}
            return found;
        } catch (Throwable e) { return ""; }
    }
    private void refreshLyrics() {
        // 1000476: online lyric lookup deleted; only lyrics the
        // player itself provides (metadata/extras) are shown.
        String raw = !metadataLyrics.isEmpty() ? metadataLyrics
                : !extraLyrics.isEmpty() ? extraLyrics
                : !cacheLyrics.isEmpty() ? cacheLyrics
                : !onlineLyrics.isEmpty() ? onlineLyrics
                : notificationLyrics;
        if (!raw.equals(currentLyrics)) {
            currentLyrics = raw;
            timeline = MediaLyrics.parse(raw);
        }
        renderLyric();
    }

    private void renderLyric() {
        MAIN.removeCallbacks(lyricTick);
        if (!active || !isAttachedToWindow()) return;
        boolean playing = lyricPlayback != null && lyricPlayback.getState() == PlaybackState.STATE_PLAYING;
        float speed = lyricPlayback == null ? 0 : lyricPlayback.getPlaybackSpeed();
        long position = lyricPlayback == null ? 0 : MediaLyrics.position(lyricPlayback.getPosition(),
                lyricPlayback.getLastPositionUpdateTime(), SystemClock.elapsedRealtime(), speed, playing);
        // 1000651 user timing offset (LRC [offset:] already
        // applied at parse; this is the manual calibration).
        position = Math.max(0, position + lyricConfig().offsetMs);
        MediaLyrics.Window window=timeline.hasLyrics()
                ? timeline.windowAt(position,lyricRows)
                : new MediaLyrics.Window(onlineMissNote.isEmpty()
                        ? "暂无歌词" : onlineMissNote,0,1);
        String text=window.text.isEmpty()?"♪":window.text;
        // A10: rebuild the styled lyric only when something it depends on
        // changed (text, current line, line count, styled-or-plain, base
        // colour). Ticks that land on the same line previously rebuilt the
        // Spannable and re-set the text, forcing a relayout every time.
        boolean styled = timeline.hasLyrics() && window.lineCount > 1 && player != null;
        int base = styled ? headerTitle().getCurrentTextColor() : 0;
        if (!text.equals(renderedText) || window.currentLine != renderedLine
                || window.lineCount != renderedLines || styled != renderedStyled
                || base != renderedBase) {
            renderedText = text; renderedLine = window.currentLine;
            renderedLines = window.lineCount; renderedStyled = styled; renderedBase = base;
            if (styled) {
                SpannableStringBuilder styledText=new SpannableStringBuilder(text);
                int start=0;
                for (int row=0;row<window.lineCount;row++) {
                    int end=start;
                    while(end<text.length()&&text.charAt(end)!='\n')end++;
                    int alpha=row==window.currentLine?255:92;
                    styledText.setSpan(new ForegroundColorSpan(Color.argb(alpha,Color.red(base),Color.green(base),Color.blue(base))),
                            start,end,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                    start=Math.min(text.length(),end+1);
                }
                lyrics.setText(styledText);
            } else lyrics.setText(text);
        }
        float alpha = timeline.hasLyrics() ? 1f : .55f;
        if (lyrics.getAlpha() != alpha) lyrics.setAlpha(alpha);
        if (lyrics.getVisibility() != View.VISIBLE) lyrics.setVisibility(View.VISIBLE);
        if (player != null && lyrics.getTextColors() != headerTitle().getTextColors())
            lyrics.setTextColor(headerTitle().getTextColors());
        long delay = timeline.nextDelay(position, speed, playing);
        if (bound && delay >= 0) MAIN.postDelayed(lyricTick, delay);
        else if (bound && playing) {
            // No timed timeline (or notification single line):
            // keep polling the notification current line.
            pollNotificationLyrics();
            pollCacheLyrics();
            pollOnlineLyrics();
            MAIN.postDelayed(lyricTick, 1000L);
        }
    }

    private void clearLyricController() {
        MAIN.removeCallbacks(lyricTick);
        MediaController old = lyricController;
        MediaController.Callback callback = lyricCallback;
        lyricController = null;
        lyricCallback = null;
        if (old != null && callback != null) try { old.unregisterCallback(callback); }
        catch (Throwable e) { MiStepOs4Controls.failed("native music lyric detach", e); }
        lyricPlayback = null;
        metadataLyrics = extraLyrics = currentLyrics = notificationLyrics = cacheLyrics = onlineLyrics = ""; cacheSongKey = ""; onlineSongKey = "";
        timeline = MediaLyrics.EMPTY;
        renderedText = null; renderedLine = -2;
        lyrics.setText("暂无歌词");
        lyrics.setVisibility(View.GONE);
    }

    private View child(String name) {
        return player.requireViewById(resource("id", name));
    }

    private void enablePlayer() {
        player.setEnabled(true);
        player.setAlpha(1f);
        ImageView album = (ImageView) child(legacy ? "album_art" : "album_art_image");
        album.setImageTintList(null);
        album.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        album.setScaleType(ImageView.ScaleType.CENTER_CROP);
        for (String name : new String[]{"media_progress_bar", "media_seamless", "media_seamless_button",
                "media_seamless_image", "action0", "action1", "action2", "action3", "action4"}) {
            View view = child(name);
            view.setEnabled(true);
            view.setAlpha(1f);
            // The empty LaunchableLinearLayout is only an output-dialog anchor.
            // Its native GONE state must not become a separate accent-colored pill.
            if (!"media_seamless_button".equals(name)) view.setVisibility(View.VISIBLE);
            if (name.startsWith("action")) ((ImageView) view).setImageTintList(null);
        }
    }

    private void showPlaceholder() {
        // Keep the OEM layout and its native drawables even before a media session exists.
        // No fabricated MediaData/token/actions: controls remain inert until native binding.
        player.setOnClickListener(null);
        player.setClickable(false);
        player.setEnabled(false);
        if (legacy) {
            applyConstraints(player, "media_session_expanded");
        } else {
            applyConstraints(player, "miui_media_session_normal");
            anchorHeader(player);
            applyConstraints(child("album_art"), "miui_media_session_album_normal");
        }
        ((TextView) child("header_title")).setText("暂无播放内容");
        ((TextView) child("header_artist")).setText("");
        ((TextView) child("media_elapsed_time")).setText("00:00");
        ((TextView) child("media_total_time")).setText("00:00");
        ImageView album = (ImageView) child(legacy ? "album_art" : "album_art_image");
        album.setImageResource(resource("drawable", "ic_music_note"));
        album.setImageTintList(android.content.res.ColorStateList.valueOf(0x99ffffff));
        album.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        album.setBackgroundColor(0x668a97a5);
        ((ImageView) child("icon")).setImageDrawable(null);
        ((ImageView) child("media_bg")).setImageDrawable(null);
        String[] icons = {"miuix_action_icon_favorite_normal_light", "ic_media_prev", "ic_media_play_light", "ic_media_next"};
        for (int i = 0; i < 5; i++) {
            ImageView action = (ImageView) child("action" + i);
            action.setOnClickListener(null);
            action.setEnabled(false);
            action.setAlpha(.45f);
            action.setVisibility(i < icons.length ? View.VISIBLE : View.INVISIBLE);
            action.setImageDrawable(i < icons.length ? getContext().getDrawable(resource("drawable", icons[i])) : null);
            action.setImageTintList(ColorStateList.valueOf(HyperOsStyle.textPrimary(getContext())));
        }
        if (legacy) for (String name : new String[] {"actionPrev", "actionPlayPause", "actionNext"})
            child(name).setVisibility(View.GONE);
        View output = child("media_seamless_button");
        output.setVisibility(View.GONE);
        output.setEnabled(false);
        output.setAlpha(.45f);
        ImageView outputIcon = (ImageView) child("media_seamless_image");
        outputIcon.setImageResource(resource("drawable", "ic_media_seamless"));
        outputIcon.setImageTintList(ColorStateList.valueOf(HyperOsStyle.textPrimary(getContext())));
        outputIcon.setEnabled(false);
        outputIcon.setOnClickListener(null);
        child("media_seamless").setEnabled(false);
        SeekBar seek = (SeekBar) seekBar;
        seek.setOnTouchListener(null);
        seek.setOnSeekBarChangeListener(null);
        seek.setEnabled(false);
        seek.setProgress(0);
        seek.setSecondaryProgress(0);
        seek.setAlpha(.45f);
        applyGlassStyle();
        player.setVisibility(View.VISIBLE);
        empty.setVisibility(View.GONE);
        renderLyric();
        requestLayout();
    }

    /**
     * v1.0.64 style-only unification with the top toolbar page: primary /
     * secondary text colours and the model-name typeface, accent seek bar,
     * and the native blurred-album background faded so the panel's blurred
     * wallpaper shows through (frosted glass instead of a solid card).
     * Called after every native bind / placeholder render because the OEM
     * controller rewrites colours and the background image on bind; no
     * playback state, listeners or layout are touched. Bound action icons
     * keep their native tint (favourite state etc.); only the placeholder
     * tints them, in showPlaceholder.
     */
    private void applyGlassStyle() {
        if (player == null) return;
        Context context = getContext();
        int primary = HyperOsStyle.textPrimary(context);
        int secondary = HyperOsStyle.textSecondary(context);
        Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        TextView title = (TextView) child("header_title");
        title.setTextColor(primary);
        title.setTypeface(medium);
        TextView artist = (TextView) child("header_artist");
        artist.setTextColor(secondary);
        artist.setTypeface(medium);
        for (String name : new String[]{"media_elapsed_time", "media_total_time"}) {
            TextView time = (TextView) child(name);
            time.setTextColor(secondary);
            time.setTypeface(medium);
        }
        lyrics.setTextColor(primary);
        View bg = child("media_bg");
        bg.setAlpha(0.38f);
        if (seekBar instanceof SeekBar) {
            SeekBar seek = (SeekBar) seekBar;
            ColorStateList accent = ColorStateList.valueOf(HyperOsStyle.CONTROL_ACCENT);
            seek.setProgressTintList(accent);
            seek.setThumbTintList(accent);
            seek.setProgressBackgroundTintList(ColorStateList.valueOf(
                    HyperOsStyle.dark(context) ? 0x8c454a54 : 0x8c68717e));
        }
    }

    private void round(View view, String dimension) {
        int id = getResources().getIdentifier(dimension, "dimen", "com.android.systemui");
        if (id == 0) return;
        float radius = getResources().getDimension(id);
        view.setClipToOutline(true);
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
    }

    private int resource(String type, String name) {
        int id = getResources().getIdentifier(name, type, "com.android.systemui");
        if (id == 0) throw new IllegalStateException("Missing native media " + type + "/" + name);
        return id;
    }

    private void applyConstraints(View root, String xml) {
        Class<?> type = XposedHelpers.findClass("androidx.constraintlayout.widget.ConstraintSet", getContext().getClassLoader());
        Object set = XposedHelpers.newInstance(type);
        ShellCompat.loadConstraints(set, getContext(), resource("xml", xml));
        XposedHelpers.callMethod(set, "applyTo", root);
    }

    private void anchorHeader(View root) {
        Class<?> type = XposedHelpers.findClass("androidx.constraintlayout.widget.ConstraintSet", getContext().getClassLoader());
        Object set = XposedHelpers.newInstance(type);
        XposedHelpers.callMethod(set, "clone", root);
        // OEM cover END <-> title START forms a spread chain. Fixed title widths
        // would spread its free space before BOTH widgets and squeeze the lyrics.
        // Keep the native START/top margins, with no horizontal end dependency.
        for (String name : new String[]{"album_art", "header_title", "header_artist"})
            XposedHelpers.callMethod(set, "clear", resource("id", name), 7); // ConstraintSet.END
        XposedHelpers.callMethod(set, "applyTo", root);
    }

    private static Object allocate(Class<?> type) throws Exception {
        // R8 inlined this data holder's Object constructor, so no declared ctor remains.
        Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
        for (Field field : unsafeType.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == unsafeType) {
                field.setAccessible(true);
                return XposedHelpers.callMethod(field.get(null), "allocateInstance", type);
            }
        }
        throw new IllegalStateException("Native holder allocation unavailable");
    }

    private void unbind() {
        clearLyricController();
        if (bound) {
            bound = false;
            try {
                if (legacy) {
                    Object own = controller;
                    controller = null;
                    MiStepLegacyMedia.release(own);
                } else XposedHelpers.callMethod(controller, "detach");
            }
            catch (Throwable e) { MiStepOs4Controls.failed("native music detach", e); }
        }
        if (player != null) player.setVisibility(View.GONE);
        empty.setVisibility(View.VISIBLE);
    }

    private void releasePlayer() {
        headerTitle = null;
        unbind();
        if (player != null) {
            XposedHelpers.removeAdditionalInstanceField(player, "mistep.media.holder");
            removeView(player);
        }
        player = seekBar = null;
        if (legacy) MiStepLegacyMedia.release(controller);
        controller = null;
        if (scope != null && scope != NO_SCOPE) try {
            XposedHelpers.callStaticMethod(XposedHelpers.findClass("kotlinx.coroutines.CoroutineScopeKt", getContext().getClassLoader()),
                    "cancel", new Class<?>[]{XposedHelpers.findClass("kotlinx.coroutines.CoroutineScope", getContext().getClassLoader()),
                            CancellationException.class}, scope, null);
        } catch (Throwable e) { MiStepOs4Controls.failed("native music scope", e); }
        scope = null;
    }

    boolean ownsHorizontalGesture(float x, float y) {
        if (!bound || seekBar == null || !seekBar.isShown()) return false;
        // 1000474 audit: getGlobalVisibleRect ignores the player
        // card's fit scale; use transformed origin + cumulative
        // scale, same as MiStepTopBar.pagerSeekBarHit.
        int[] loc = new int[2];
        seekBar.getLocationOnScreen(loc);
        float scaleX = 1f, scaleY = 1f;
        for (View v = seekBar; v != null;
                v = v.getParent() instanceof View
                        ? (View) v.getParent() : null) {
            scaleX *= v.getScaleX();
            scaleY *= v.getScaleY();
        }
        Rect bounds = new Rect(loc[0], loc[1],
                loc[0] + Math.round(seekBar.getWidth() * scaleX),
                loc[1] + Math.round(seekBar.getHeight() * scaleY));
        int[] origin = new int[2];
        getLocationOnScreen(origin);
        bounds.offset(-origin[0], -origin[1]);
        // 1000476: cap the owning band to the visible strip.
        // The native seek view's touch height can cover most of
        // the card; uncapped it swallowed page swipes starting
        // anywhere on the upper music page (user: only corner
        // blank swiped). Centre a <=24dp band on the strip.
        int maxBand = Math.round(24
                * getResources().getDisplayMetrics().density);
        if (bounds.height() > maxBand) {
            int centre = bounds.centerY();
            bounds.top = centre - maxBand / 2;
            bounds.bottom = bounds.top + maxBand;
        }
        bounds.inset(0, -Math.round(2 * getResources().getDisplayMetrics().density));
        return bounds.contains(Math.round(x), Math.round(y));
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        listeners.add(new WeakReference<>(this));
        if (active) update();
    }

    @Override protected void onDetachedFromWindow() {
        MAIN.removeCallbacks(scheduledUpdate);
        updatePending = false;
        listeners.removeIf(ref -> ref.get() == null || ref.get() == this);
        releasePlayer();
        super.onDetachedFromWindow();
    }

    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws), h = MeasureSpec.getSize(hs);
        empty.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        if (player != null && player.getVisibility() != View.GONE && w > 0 && h > 0) {
            MediaPanelGeometry panel = panelGeometry(w,h);
            int leftWidth = panel.playerWidth;
            int minimum = Math.round(300 * getResources().getDisplayMetrics().density);
            nativeWidth = Math.max(leftWidth,minimum);
            if (legacy) {
                if (bound) MiStepLegacyMedia.measure(controller, nativeWidth);
                else MiStepLegacyMedia.measurePlaceholder(player, nativeWidth);
            }
            if (!legacy) fitHeader(nativeWidth);
            player.measure(MeasureSpec.makeMeasureSpec(nativeWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            nativeHeight = Math.max(1, player.getMeasuredHeight());
            fit = Math.max(.001f,Math.min(leftWidth / (float)nativeWidth, h / (float) nativeHeight));
            nativeWidth = Math.max(minimum, Math.round(leftWidth / fit));
            if (legacy) {
                if (bound) MiStepLegacyMedia.measure(controller, nativeWidth);
                else MiStepLegacyMedia.measurePlaceholder(player, nativeWidth);
            }
            if (!legacy) fitHeader(nativeWidth);
            player.measure(MeasureSpec.makeMeasureSpec(nativeWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            nativeHeight = Math.max(1, player.getMeasuredHeight());
            fit = Math.min(leftWidth / (float) nativeWidth, h / (float) nativeHeight);
        }
        setMeasuredDimension(w, h);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r-l, h = b-t;
        empty.layout(0, 0, w, h);
        if (player != null && player.getVisibility() != View.GONE) {
            MediaPanelGeometry panel = panelGeometry(w,h);
            int x = Math.round((panel.playerWidth - nativeWidth * fit) / 2), y = Math.round((h - nativeHeight * fit) / 2);
            player.layout(x, y, x+nativeWidth, y+nativeHeight);
            player.setPivotX(0); player.setPivotY(0);
            player.setScaleX(fit); player.setScaleY(fit);
            layoutLyrics(panel);
        }
    }

    private MediaPanelGeometry panelGeometry(int width,int height) {
        float density=getResources().getDisplayMetrics().density;
        return new MediaPanelGeometry(width,height,Math.round(12*density),Math.round(14*density));
    }

    private void fitHeader(int width) {
        ViewGroup.MarginLayoutParams cover = (ViewGroup.MarginLayoutParams) child("album_art").getLayoutParams();
        ViewGroup.MarginLayoutParams output = (ViewGroup.MarginLayoutParams) child("media_seamless").getLayoutParams();
        ViewGroup.MarginLayoutParams title = (ViewGroup.MarginLayoutParams) child("header_title").getLayoutParams();
        int available = width - player.getPaddingStart() - player.getPaddingEnd() - cover.getMarginStart()
                - Math.max(0,cover.width) - title.getMarginStart() - output.getMarginEnd()
                - Math.max(0,output.width) - title.getMarginEnd();
        int metadataWidth = Math.max(0,available);
        for (String name : new String[]{"header_title", "header_artist"}) {
            View text = child(name);
            ViewGroup.LayoutParams lp = text.getLayoutParams();
            if (lp.width != metadataWidth) { lp.width = metadataWidth; text.setLayoutParams(lp); }
        }
    }

    private void layoutLyrics(MediaPanelGeometry panel) {
        TextView nativeArtist = (TextView)child("header_artist"), nativeTitle = (TextView)child("header_title");
        float scaledDensity=getResources().getDisplayMetrics().scaledDensity;
        lyrics.setTextSize(TypedValue.COMPLEX_UNIT_PX,nativeTitle.getTextSize()*fit+scaledDensity);
        lyrics.setTextColor(nativeTitle.getTextColors());
        lyrics.setTypeface(nativeArtist.getTypeface());
        lyrics.setLineSpacing(0,1.12f);
        int availableHeight=Math.max(1,panel.lyricBottom-panel.lyricTop);
        lyricRows=Math.max(3,Math.min(7,availableHeight/Math.max(1,lyrics.getLineHeight()+Math.round(3*scaledDensity))));
        lyrics.setMaxLines(lyricRows);
        lyrics.measure(MeasureSpec.makeMeasureSpec(panel.lyricRight-panel.lyricLeft,MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(panel.lyricBottom-panel.lyricTop,MeasureSpec.EXACTLY));
        lyrics.layout(panel.lyricLeft,panel.lyricTop,panel.lyricRight,panel.lyricBottom);
        MAIN.removeCallbacks(lyricsLayoutRefresh);
        MAIN.post(lyricsLayoutRefresh);
    }
}
