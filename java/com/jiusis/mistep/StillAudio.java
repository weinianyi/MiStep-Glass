package com.jiusis.mistep;

import android.app.AppOpsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * v1.0.42 strong still-audio suppression.
 *
 * v1.0.41 re-suppression (re-hide + TaskView invisible + session pause)
 * did not hold on device: the system revives a hidden TaskView task's
 * lifecycle on workspace re-entry and left/right layout swaps, and
 * Douyin/Bilibili autoplay audio under the frozen snapshot.
 *
 * This layer makes the still application's uid physically unable to
 * be heard, independent of lifecycle revives:
 *   1. AudioManagerInternal.disableAudioForUid(true, uid) inside
 *      system_server (PlaybackActivityMonitor banned-uid list; in
 *      memory only, dies with system_server, nothing persists).
 *   2. Fallback: AppOps OP_PLAY_AUDIO (28) -> MODE_IGNORED. Every
 *      PlayerBase player watches this op and mutes itself to volume 0
 *      while ignored, unmuting when allowed again. The previous mode
 *      is recorded and restored exactly, so an app the user had
 *      already muted stays muted and a normal app returns to normal.
 *
 * Requests travel SystemUI -> system_server over the existing ordered
 * broadcast bridge (WRITE_SECURE_SETTINGS gated). Refcounted per uid
 * so two still windows of one app cannot unmute each other early.
 * Only application uids are ever muted; system uids are refused.
 */
final class StillAudio {
    static final String ACTION = "com.jiusis.mistep.STILL_AUDIO";
    static final int OP_PLAY_AUDIO = 28;
    static final String OPSTR_PLAY_AUDIO = "android:play_audio";
    static final int FIRST_APPLICATION_UID = 10000;

    static final int RESULT_FAILED = 0;
    static final int RESULT_APPOPS = 1;
    static final int RESULT_BANNED = 2;
    static final int RESULT_ALREADY_MUTED = 3;
    static final int RESULT_RESTORED = 4;

    private StillAudio() {}

    // ---- system_server side state ----
    private static final java.util.Map<Integer, Integer> sRefCount =
            new java.util.HashMap<>();
    private static final java.util.Map<Integer, Integer> sPrevMode =
            new java.util.HashMap<>();
    private static final java.util.Set<Integer> sBanned =
            new java.util.HashSet<>();
    // v1.0.49 lease: ban expires unless host heartbeat refreshes.
    static final long LEASE_MS = 16000L;
    private static final java.util.Map<Integer, Long> sLeaseExpiry =
            new java.util.HashMap<>();
    // v1.0.59: last unmute sequence per uid. A mute broadcast sent
    // before a resume/close but delivered after its unmute must not
    // re-ban the uid (Bilibili silent after cancel). Sequence is
    // seeded from wall time so a SystemUI restart stays monotonic.
    private static final java.util.Map<Integer, Long> sLastUnmuteSeq =
            new java.util.HashMap<>();
    private static final java.util.Map<Integer, String> sPkg =
            new java.util.HashMap<>();
    private static final java.util.concurrent.atomic.AtomicLong sSeq =
            new java.util.concurrent.atomic.AtomicLong(
                    System.currentTimeMillis());
    private static Handler sLeaseHandler;

    static boolean muteableUid(int uid) {
        return uid >= FIRST_APPLICATION_UID;
    }

    /** Mode to restore on unmute; -1 means leave the op untouched. */
    static int restoreMode(int prevMode, int currentMode) {
        if (prevMode == AppOpsManager.MODE_IGNORED) return -1;
        if (currentMode != AppOpsManager.MODE_IGNORED) return -1;
        return prevMode;
    }

    // ---- SystemUI (host) side ----

    interface ResultCallback { void onResult(int code); }

    static void request(Context context, int uid, String pkg, boolean mute,
                        ResultCallback callback) {
        request(context, uid, pkg, mute, false, false, callback);
    }

    /**
     * v1.0.45: force unmute clears every trace for the uid (refcount,
     * banned list, AppOps mode) regardless of pairing. Device showed
     * Douyin permanently silent after still: a leaked refcount or a
     * mute whose result callback reported failure left the uid muted
     * with no path back. Normal open / resume / close must always win.
     */
    static void request(Context context, int uid, String pkg, boolean mute,
                        boolean force, boolean forceOp, ResultCallback callback) {
        if (!muteableUid(uid) || pkg == null) {
            if (callback != null) callback.onResult(RESULT_FAILED);
            return;
        }
        Intent request = new Intent(ACTION).setPackage("android")
                .putExtra("uid", uid).putExtra("pkg", pkg)
                .putExtra("mute", mute).putExtra("force", force).putExtra("forceOp", forceOp)
                .putExtra("seq", sSeq.incrementAndGet());
        try {
            context.sendOrderedBroadcast(request,
                    android.Manifest.permission.WRITE_SECURE_SETTINGS,
                    new BroadcastReceiver() {
                        @Override public void onReceive(Context c, Intent result) {
                            if (callback != null) callback.onResult(getResultCode());
                        }
                    }, new Handler(Looper.getMainLooper()), RESULT_FAILED, null, null);
        } catch (Throwable error) {
            XposedBridge.log("[Mi Step] still audio request failed uid=" + uid
                    + " mute=" + mute + ": " + error);
            if (callback != null) callback.onResult(RESULT_FAILED);
        }
    }

    /**
     * v1.0.59: server-side residue sweep. The host only knows uids it
     * persisted or sees in slots; a banned/AppOps uid it forgot (lost
     * record, false restore, SystemUI restart) was never cleared.
     * system_server clears every uid it holds that no live still
     * record owns, plus any persisted OP_PLAY_AUDIO=IGNORED residue
     * found by enumerating installed packages (such residue is in
     * no held set after a system_server restart). Owned uids are
     * untouched.
     */
    static void requestSweep(Context context,
                             java.util.Set<Integer> ownedUids) {
        int[] owned = new int[ownedUids.size()];
        int i = 0;
        for (int uid : ownedUids) owned[i++] = uid;
        Intent request = new Intent(ACTION).setPackage("android")
                .putExtra("sweep", true).putExtra("ownedUids", owned)
                .putExtra("seq", sSeq.incrementAndGet());
        try {
            context.sendOrderedBroadcast(request,
                    android.Manifest.permission.WRITE_SECURE_SETTINGS,
                    new BroadcastReceiver() {
                        @Override public void onReceive(Context c, Intent result) {
                            XposedBridge.log("[Mi Step] still audio sweep result="
                                    + getResultCode() + " owned=" + owned.length);
                        }
                    }, new Handler(Looper.getMainLooper()), RESULT_FAILED, null, null);
        } catch (Throwable error) {
            XposedBridge.log("[Mi Step] still audio sweep request failed: " + error);
        }
    }

    // ---- system_server side ----

    static synchronized int receive(Context context, ClassLoader loader, Intent intent) {
        int uid = intent.getIntExtra("uid", -1);
        String pkg = intent.getStringExtra("pkg");
        boolean mute = intent.getBooleanExtra("mute", false);
        boolean force = intent.getBooleanExtra("force", false);
        boolean forceOp = intent.getBooleanExtra("forceOp", false);
        long seq = intent.getLongExtra("seq", 0L);
        if (intent.getBooleanExtra("sweep", false))
            return sweep(context, loader, intent.getIntArrayExtra("ownedUids"), seq);
        if (!muteableUid(uid) || pkg == null) return RESULT_FAILED;
        return mute ? mute(context, loader, uid, pkg, seq)
                : unmute(context, loader, uid, pkg, force, forceOp, seq);
    }

    private static int mute(Context context, ClassLoader loader, int uid, String pkg,
                            long seq) {
        long lastUnmute = sLastUnmuteSeq.getOrDefault(uid, 0L);
        if (seq > 0 && seq <= lastUnmute) {
            log("still audio stale mute ignored uid=" + uid + " pkg=" + pkg
                    + " seq=" + seq + " lastUnmuteSeq=" + lastUnmute);
            return RESULT_RESTORED;
        }
        // v1.0.49 ban-only: disableAudioForUid banned list is
        // in-memory in system_server (AOSP PlaybackActivityMonitor),
        // dies on reboot, never persists. AppOps OP_PLAY_AUDIO is
        // persisted and stranded Douyin silent (v1.0.42-47), so it
        // is NEVER set here anymore; unmute only clears residue.
        boolean banned = disableAudioForUid(loader, true, uid);
        if (!banned) {
            log("still audio suppress FAILED (ban unavailable) uid=" + uid
                    + " pkg=" + pkg);
            return RESULT_FAILED;
        }
        sBanned.add(uid);
        sPkg.put(uid, pkg);
        sRefCount.put(uid, 1);
        sLeaseExpiry.put(uid, System.currentTimeMillis() + LEASE_MS);
        armLeaseWatchdog(context, loader);
        log("still audio suppressed uid=" + uid + " pkg=" + pkg
                + " route=ban-only leaseMs=" + LEASE_MS);
        return RESULT_BANNED;
    }

    private static void armLeaseWatchdog(Context context, ClassLoader loader) {
        if (sLeaseHandler == null)
            sLeaseHandler = new Handler(Looper.getMainLooper());
        sLeaseHandler.removeCallbacksAndMessages("still-lease");
        // Fire at the EARLIEST lease expiry (v1.0.57): re-arming a
        // full LEASE_MS on every companion heartbeat mute postponed
        // the check forever, so a uid whose unmute was lost stayed
        // banned as long as any other still app kept heartbeating.
        long earliest = Long.MAX_VALUE;
        for (long expiry : sLeaseExpiry.values())
            earliest = Math.min(earliest, expiry);
        long delay = earliest == Long.MAX_VALUE ? LEASE_MS + 1000L
                : Math.max(0L, earliest - System.currentTimeMillis()) + 50L;
        sLeaseHandler.postDelayed(() -> {
            synchronized (StillAudio.class) {
                long now = System.currentTimeMillis();
                java.util.List<Integer> expired = new java.util.ArrayList<>();
                for (java.util.Map.Entry<Integer, Long> e
                        : sLeaseExpiry.entrySet())
                    if (e.getValue() <= now) expired.add(e.getKey());
                for (int uid : expired) {
                    sLeaseExpiry.remove(uid);
                    sRefCount.remove(uid);
                    sBanned.remove(uid);
                    sPkg.remove(uid);
                    disableAudioForUid(loader, false, uid);
                    log("still audio lease expired, auto-unbanned uid=" + uid);
                }
                if (!sLeaseExpiry.isEmpty()) armLeaseWatchdog(context, loader);
            }
        }, "still-lease", delay);
    }

    private static int unmute(Context context, ClassLoader loader, int uid, String pkg,
                              boolean force, boolean forceOp, long seq) {
        if (seq > 0) sLastUnmuteSeq.merge(uid, seq, Math::max);
        int refs = sRefCount.getOrDefault(uid, 0);
        if (!force && refs > 1) {
            sRefCount.put(uid, refs - 1);
            log("still audio restore deferred uid=" + uid + " pkg=" + pkg
                    + " refs=" + (refs - 1));
            return RESULT_RESTORED;
        }
        sRefCount.remove(uid);
        sBanned.remove(uid);
        sLeaseExpiry.remove(uid);
        Integer prev = sPrevMode.remove(uid);
        // v1.0.46: ALWAYS clear both routes and verify before
        // reporting RESTORED. v1.0.45 force-unmute ignored an unban
        // failure and reported success, the host dropped the pending
        // record, and Douyin stayed silent with no retry path.
        boolean unbanned = disableAudioForUid(loader, false, uid);
        boolean opOk = true;
        int opNow = -1;
        try {
            AppOpsManager appOps = context.getSystemService(AppOpsManager.class);
            if (appOps == null) throw new IllegalStateException("no AppOpsManager");
            int now = appOps.unsafeCheckOpNoThrow(OPSTR_PLAY_AUDIO, uid, pkg);
            // A recorded user mute (prev=ignored, paired unmute) is
            // respected; every other ignored state is our residue.
            boolean keepUserMute = !force && prev != null
                    && prev == AppOpsManager.MODE_IGNORED;
            if (now == AppOpsManager.MODE_IGNORED && !keepUserMute) {
                // Double-write: per-package mode and uid mode, then
                // back to default so no explicit mode lingers.
                try {
                    XposedHelpers.callMethod(appOps, "setMode", OP_PLAY_AUDIO,
                            uid, pkg, AppOpsManager.MODE_ALLOWED);
                } catch (Throwable ignored) {}
                setUidMode(appOps, uid, AppOpsManager.MODE_ALLOWED);
                setUidMode(appOps, uid, AppOpsManager.MODE_DEFAULT);
            }
            opNow = appOps.unsafeCheckOpNoThrow(OPSTR_PLAY_AUDIO, uid, pkg);
            if (opNow == AppOpsManager.MODE_IGNORED && !keepUserMute) opOk = false;
        } catch (Throwable error) {
            opOk = false;
            log("still audio restore appops FAILED uid=" + uid + " pkg=" + pkg
                    + ": " + error);
        }
        boolean ok = unbanned && opOk;
        log("still audio restored uid=" + uid + " pkg=" + pkg + " ok=" + ok
                + " unbanned=" + unbanned + " opNow=" + opNow
                + " force=" + force + " forceOp=" + forceOp + " refs=" + refs);
        return ok ? RESULT_RESTORED : RESULT_FAILED;
    }

    private static int sweep(Context context, ClassLoader loader, int[] ownedUids, long seq) {
        java.util.Set<Integer> owned = new java.util.HashSet<>();
        if (ownedUids != null) for (int uid : ownedUids) owned.add(uid);
        java.util.Set<Integer> held = new java.util.HashSet<>();
        held.addAll(sBanned); held.addAll(sRefCount.keySet());
        held.addAll(sLeaseExpiry.keySet()); held.addAll(sPrevMode.keySet());
        int cleared = 0;
        int failed = 0;
        // (uid:pkg) pairs already force-restored below, so the AppOps
        // scan does not redo them; a held uid restored under a wrong
        // or placeholder pkg still gets its real package cleared.
        java.util.Set<String> restored = new java.util.HashSet<>();
        for (int uid : held) {
            if (owned.contains(uid) || !muteableUid(uid)) continue;
            String pkg = sPkg.get(uid);
            int code = unmute(context, loader, uid,
                    pkg != null ? pkg : "android", true, true, seq);
            log("still audio sweep cleared uid=" + uid + " pkg=" + pkg
                    + " route=" + code);
            if (code == RESULT_RESTORED) {
                cleared++;
                if (pkg != null) restored.add(uid + ":" + pkg);
            } else failed++;
        }
        // Persisted OP_PLAY_AUDIO residue (set by pre-ban-only builds)
        // outlives system_server, so it is in none of the held sets
        // above and a held-only sweep clears nothing (Bilibili stayed
        // silent until uninstall/reinstall wiped its AppOps entry).
        // Enumerate every installed package here in system_server and
        // force-restore any non-owned app uid whose play-audio op is
        // still IGNORED. Owned (live still) uids are never touched;
        // mute() still writes no AppOps at all, so this can only ever
        // unmute, never strand an app silent.
        int scanned = 0;
        int appOpsCleared = 0;
        try {
            AppOpsManager appOps = context.getSystemService(AppOpsManager.class);
            if (appOps == null) throw new IllegalStateException("no AppOpsManager");
            for (android.content.pm.ApplicationInfo info
                    : context.getPackageManager().getInstalledApplications(0)) {
                int uid = info.uid;
                String pkg = info.packageName;
                if (!muteableUid(uid) || owned.contains(uid) || pkg == null
                        || restored.contains(uid + ":" + pkg)) continue;
                scanned++;
                int mode;
                try {
                    mode = appOps.unsafeCheckOpNoThrow(OPSTR_PLAY_AUDIO, uid, pkg);
                } catch (Throwable ignored) {
                    continue;
                }
                if (mode != AppOpsManager.MODE_IGNORED) continue;
                int code = unmute(context, loader, uid, pkg, true, true, seq);
                log("still audio sweep appops residue uid=" + uid + " pkg=" + pkg
                        + " route=" + code);
                if (code == RESULT_RESTORED) appOpsCleared++;
                else failed++;
            }
        } catch (Throwable error) {
            failed++;
            log("still audio sweep appops scan FAILED: " + error);
        }
        log("still audio sweep done held=" + held.size()
                + " owned=" + owned.size() + " cleared=" + cleared
                + " scanned=" + scanned + " appOpsCleared=" + appOpsCleared
                + " failed=" + failed);
        return failed == 0 ? RESULT_RESTORED : RESULT_FAILED;
    }

    private static void setUidMode(AppOpsManager appOps, int uid, int mode) {
        // Hidden API; system_server holds MANAGE_APP_OPS_MODES.
        XposedHelpers.callMethod(appOps, "setUidMode", OP_PLAY_AUDIO, uid, mode);
    }

    private static boolean disableAudioForUid(ClassLoader loader, boolean disable, int uid) {
        try {
            Class<?> internal = XposedHelpers.findClass(
                    "android.media.AudioManagerInternal", loader);
            Class<?> localServices = XposedHelpers.findClass(
                    "com.android.server.LocalServices", loader);
            Object service = XposedHelpers.callStaticMethod(
                    localServices, "getService", internal);
            if (service == null) return !disable;
            // v1.0.47: primitive signature. Boxed Boolean/Integer
            // lookup threw NoSuchMethodError on device (diag
            // 2026-12-13), so the banned-list route never applied
            // and v1.0.46 unmute verification could never pass.
            XposedHelpers.callMethod(service, "disableAudioForUid",
                    new Class<?>[]{boolean.class, int.class}, disable, uid);
            return true;
        } catch (Throwable error) {
            log("still audio disableAudioForUid unavailable disable=" + disable
                    + " uid=" + uid + ": " + error);
            // Method absent => nothing was ever banned via it, so
            // unmute is trivially satisfied; mute falls to AppOps.
            return !disable;
        }
    }

    private static void log(String message) {
        XposedBridge.log("[Mi Step] " + message);
    }
}
