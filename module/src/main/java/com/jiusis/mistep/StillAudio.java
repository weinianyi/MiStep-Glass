package com.jiusis.mistep;

import android.app.AppOpsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import de.robv.android.xposed.XposedHelpers;

/**
 * 1000644 emergency fallback: still NEVER mutes audio.
 *
 * Douyin stayed silent through gain+ban (1000640), direct AppOps
 * mute with ledger (1000641/42) and still-zero + global clear
 * (1000643): dumpsys audio showed player muted source:opPlayAudio
 * while appops get read allow/default, i.e. a live still record /
 * heartbeat path kept re-pressing it (owned set protected the uid
 * from every sweep, suppressStill heartbeat re-sent the mute, and
 * the ledger re-mute repair rewrote MODE_IGNORED whenever the user
 * lifted it by hand). Restore kept losing to re-mute.
 *
 * This class now contains NO mute write at all: no AppOps
 * MODE_IGNORED write, no gain shaper, no ban lease. Still only
 * freezes the picture, hides the task and pauses the media
 * session (host side). The only audio writes left are unmute /
 * global-clear of historical residue, read-back verified, run
 * unconditionally on host start and workspace entry/exit.
 * (1000481 B9 mute-seq guard deleted with the mute route.)
 * Accepted cost: a still app may leak sound if it ignores the
 * media-session pause. Never stranding an app silent wins.
 */
final class StillAudio {
    static final String ACTION = "com.jiusis.mistep.STILL_AUDIO";
    static final int OP_PLAY_AUDIO = 28;
    static final String OPSTR_PLAY_AUDIO = "android:play_audio";
    static final int FIRST_APPLICATION_UID = 10000;
    // 1000641 ledger: uid:userId:pkg:prevMode entries, ';' joined.
    static final String LEDGER_SETTING = "mistep_still_audio_ledger_v1";

    static final int RESULT_FAILED = 0;
    static final int RESULT_APPOPS = 1;
    static final int RESULT_BANNED = 2;
    static final int RESULT_ALREADY_MUTED = 3;
    static final int RESULT_RESTORED = 4;

    private StillAudio() {}

    // ---- system_server side state ----
    private static final java.util.Map<Integer, Long> sLastUnmuteSeq =
            new java.util.HashMap<>();
    private static final java.util.Set<Integer> sPendingRestore =
            new java.util.HashSet<>();
    private static final java.util.concurrent.atomic.AtomicLong sSeq =
            new java.util.concurrent.atomic.AtomicLong(
                    System.currentTimeMillis());
    private static Handler sRetryHandler;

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

    static void request(Context context, int uid, String pkg, boolean mute,
                        boolean force, boolean forceOp, ResultCallback callback) {
        request(context, uid, pkg, mute, force, forceOp, false, callback);
    }

    static void request(Context context, int uid, String pkg, boolean mute,
                        boolean force, boolean forceOp, boolean globalClear,
                        ResultCallback callback) {
        if (!muteableUid(uid) || pkg == null) {
            if (callback != null) callback.onResult(RESULT_FAILED);
            return;
        }
        // 1000644: host never sends a mute; force clear semantics.
        Intent request = new Intent(ACTION).setPackage("android")
                .putExtra("uid", uid).putExtra("pkg", pkg)
                .putExtra("mute", false).putExtra("force", force).putExtra("forceOp", forceOp)
                .putExtra("globalClear", globalClear)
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
            MiStepLog.i("still audio request failed uid=" + uid
                    + " mute=" + mute + ": " + error);
            if (callback != null) callback.onResult(RESULT_FAILED);
        }
    }

    /**
     * Host-start / workspace-entry / workspace-exit sweep: restore
     * every ledger entry no live still record owns. This is the
     * boot-restore entry: after reboot or module restart the first
     * reconcile restores all non-owned mutes before anything else
     * can re-mute (heartbeat only re-mutes live still records).
     */
    static void requestSweep(Context context,
                             java.util.Set<Integer> ownedUids) {
        int[] owned = new int[ownedUids.size()];
        int i = 0;
        for (int uid : ownedUids) owned[i++] = uid;
        Intent request = new Intent(ACTION).setPackage("android")
                .putExtra("sweep", true).putExtra("ownedUids", owned)
                .putExtra("globalClear", true)
                .putExtra("seq", sSeq.incrementAndGet());
        try {
            context.sendOrderedBroadcast(request,
                    android.Manifest.permission.WRITE_SECURE_SETTINGS,
                    new BroadcastReceiver() {
                        @Override public void onReceive(Context c, Intent result) {
                            MiStepLog.i("still audio sweep result="
                                    + getResultCode() + " owned=" + owned.length);
                        }
                    }, new Handler(Looper.getMainLooper()), RESULT_FAILED, null, null);
        } catch (Throwable error) {
            MiStepLog.i("still audio sweep request failed: " + error);
        }
    }

    // ---- ledger (system_server side, Settings.Global) ----

    private static final class LedgerEntry {
        final int uid; final int userId; final String pkg; final int prevMode;
        LedgerEntry(int uid, int userId, String pkg, int prevMode) {
            this.uid = uid; this.userId = userId;
            this.pkg = pkg; this.prevMode = prevMode;
        }
    }

    private static java.util.Map<Integer, LedgerEntry> loadLedger(Context context) {
        java.util.Map<Integer, LedgerEntry> ledger = new java.util.HashMap<>();
        try {
            String value = Settings.Global.getString(
                    context.getContentResolver(), LEDGER_SETTING);
            if (value == null || value.isEmpty()) return ledger;
            for (String part : value.split(";")) {
                String[] f = part.split(":");
                if (f.length != 4) continue;
                int uid = Integer.parseInt(f[0]);
                ledger.put(uid, new LedgerEntry(uid,
                        Integer.parseInt(f[1]), f[2],
                        Integer.parseInt(f[3])));
            }
        } catch (Throwable error) {
            log("still audio ledger load failed: " + error);
        }
        return ledger;
    }

    /** Persist and read back; false means do not mute / keep entry. */
    private static boolean saveLedger(Context context,
            java.util.Map<Integer, LedgerEntry> ledger) {
        try {
            StringBuilder value = new StringBuilder();
            for (LedgerEntry e : ledger.values()) {
                if (value.length() > 0) value.append(';');
                value.append(e.uid).append(':').append(e.userId)
                        .append(':').append(e.pkg).append(':')
                        .append(e.prevMode);
            }
            Settings.Global.putString(context.getContentResolver(),
                    LEDGER_SETTING, value.toString());
            String back = Settings.Global.getString(
                    context.getContentResolver(), LEDGER_SETTING);
            return value.toString().equals(back == null ? "" : back);
        } catch (Throwable error) {
            log("still audio ledger save failed: " + error);
            return false;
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
        boolean globalClear = intent.getBooleanExtra("globalClear", false);
        if (intent.getBooleanExtra("sweep", false))
            return sweep(context, intent.getIntArrayExtra("ownedUids"),
                    seq, globalClear);
        if (!muteableUid(uid) || pkg == null) return RESULT_FAILED;
        // 1000644: a mute request can only come from a stale host;
        // answer it by clearing residue, never by muting.
        if (mute) log("still audio mute request refused uid=" + uid
                + " pkg=" + pkg + " (1000644 no-mute fallback)");
        return unmute(context, uid, pkg, true, true, seq, true);
    }

    private static int unmute(Context context, int uid, String pkg,
                              boolean force, boolean forceOp, long seq,
                              boolean globalClear) {
        if (seq > 0) sLastUnmuteSeq.merge(uid, seq, Math::max);
        AppOpsManager appOps = context.getSystemService(AppOpsManager.class);
        if (appOps == null) return RESULT_FAILED;
        java.util.Map<Integer, LedgerEntry> ledger = loadLedger(context);
        LedgerEntry entry = ledger.get(uid);
        if (entry == null && !forceOp) {
            // Not ours: never touch a possible manual mute.
            return RESULT_RESTORED;
        }
        int prevMode = entry != null ? entry.prevMode
                : AppOpsManager.MODE_DEFAULT;
        String entryPkg = entry != null ? entry.pkg : pkg;
        // 1000643 global clear: prevMode IGNORED (our residue
        // recorded as manual) must not strand the app silent.
        boolean ok = restoreModeVerified(appOps, uid, entryPkg,
                globalClear ? AppOpsManager.MODE_DEFAULT : prevMode);
        if (ok) {
            sPendingRestore.remove(uid);
            if (entry != null) {
                ledger.remove(uid);
                if (!saveLedger(context, ledger)) {
                    // Mode is restored but the record survives: a
                    // later sweep re-restores (idempotent) and
                    // retries the delete. Never claim clean.
                    log("still audio restored but ledger delete failed uid="
                            + uid + " pkg=" + entryPkg);
                    scheduleRestoreRetry(context, uid);
                    return RESULT_FAILED;
                }
            }
        } else {
            scheduleRestoreRetry(context, uid);
        }
        int opNow = appOps.unsafeCheckOpNoThrow(
                OPSTR_PLAY_AUDIO, uid, entryPkg);
        log("still audio restored uid=" + uid + " pkg=" + entryPkg
                + " ok=" + ok + " opNow=" + opNow
                + " prevMode=" + prevMode + " force=" + force
                + " forceOp=" + forceOp);
        return ok ? RESULT_RESTORED : RESULT_FAILED;
    }

    /** 1000481 B1: write prevMode back and read-back verify. Manual IGNORED
     *  prevMode is restored as IGNORED (left untouched). */
    private static boolean restoreModeVerified(AppOpsManager appOps,
            int uid, String pkg, int prevMode) {
        try {
            int now = appOps.unsafeCheckOpNoThrow(
                    OPSTR_PLAY_AUDIO, uid, pkg);
            if (prevMode == AppOpsManager.MODE_IGNORED)
                return now == AppOpsManager.MODE_IGNORED;
            if (now != AppOpsManager.MODE_IGNORED) return true;
            writeMode(appOps, uid, pkg, prevMode);
            int after = appOps.unsafeCheckOpNoThrow(
                    OPSTR_PLAY_AUDIO, uid, pkg);
            if (after == AppOpsManager.MODE_IGNORED) {
                // Uid-mode may hold it independently of package mode.
                setUidMode(appOps, uid, AppOpsManager.MODE_DEFAULT);
                writeMode(appOps, uid, pkg, prevMode);
                after = appOps.unsafeCheckOpNoThrow(
                        OPSTR_PLAY_AUDIO, uid, pkg);
            }
            return after != AppOpsManager.MODE_IGNORED;
        } catch (Throwable error) {
            log("still audio restore FAILED uid=" + uid + " pkg=" + pkg
                    + ": " + error);
            return false;
        }
    }

    /** Failed restores retry from the ledger every 2s until the
     *  read-back verifies; the entry is never dropped early. */
    private static void scheduleRestoreRetry(Context context, int uid) {
        sPendingRestore.add(uid);
        if (sRetryHandler == null)
            sRetryHandler = new Handler(Looper.getMainLooper());
        sRetryHandler.removeCallbacksAndMessages("still-restore");
        sRetryHandler.postDelayed(() -> {
            synchronized (StillAudio.class) {
                java.util.Map<Integer, LedgerEntry> ledger =
                        loadLedger(context);
                boolean anyLeft = false;
                for (int pending
                        : new java.util.ArrayList<>(sPendingRestore)) {
                    LedgerEntry entry = ledger.get(pending);
                    if (entry == null) {
                        sPendingRestore.remove(pending);
                        continue;
                    }
                    AppOpsManager appOps = context.getSystemService(
                            AppOpsManager.class);
                    boolean ok = appOps != null && restoreModeVerified(
                            appOps, pending, entry.pkg,
                            AppOpsManager.MODE_DEFAULT);
                    if (ok) {
                        ledger.remove(pending);
                        if (saveLedger(context, ledger)) {
                            sPendingRestore.remove(pending);
                            log("still audio restore retry ok uid=" + pending);
                            continue;
                        }
                    }
                    anyLeft = true;
                    log("still audio restore retry FAILED uid=" + pending
                            + "; ledger kept");
                }
                if (anyLeft) scheduleRestoreRetry(context, uid);
            }
        }, "still-restore", 2000L);
    }

    private static int sweep(Context context, int[] ownedUids, long seq,
                             boolean globalClear) {
        java.util.Set<Integer> owned = new java.util.HashSet<>();
        if (ownedUids != null) for (int uid : ownedUids) owned.add(uid);
        java.util.Map<Integer, LedgerEntry> ledger = loadLedger(context);
        int cleared = 0;
        int failed = 0;
        for (LedgerEntry entry
                : new java.util.ArrayList<>(ledger.values())) {
            if (owned.contains(entry.uid) || !muteableUid(entry.uid))
                continue;
            int code = unmute(context, entry.uid, entry.pkg,
                    true, true, seq, globalClear);
            if (code == RESULT_RESTORED) cleared++;
            else failed++;
        }
        log("still audio sweep done ledger=" + ledger.size()
                + " owned=" + owned.size() + " cleared=" + cleared
                + " failed=" + failed);
        return failed == 0 ? RESULT_RESTORED : RESULT_FAILED;
    }

    /** Package mode + uid mode together; uid mode is what
     *  `appops get` reports as "Uid mode" and what PLAY_AUDIO
     *  enforcement keys on for shared-uid apps. */
    private static boolean writeMode(AppOpsManager appOps, int uid,
            String pkg, int mode) {
        boolean ok = false;
        try {
            XposedHelpers.callMethod(appOps, "setMode", OP_PLAY_AUDIO,
                    uid, pkg, mode);
            ok = true;
        } catch (Throwable error) {
            log("still audio setMode failed uid=" + uid + ": " + error);
        }
        try {
            setUidMode(appOps, uid, mode);
            ok = true;
        } catch (Throwable error) {
            log("still audio setUidMode failed uid=" + uid + ": " + error);
        }
        return ok;
    }

    private static void setUidMode(AppOpsManager appOps, int uid, int mode) {
        // Hidden API; system_server holds MANAGE_APP_OPS_MODES.
        XposedHelpers.callMethod(appOps, "setUidMode", OP_PLAY_AUDIO, uid, mode);
    }

    private static void log(String message) {
        MiStepLog.i(message);
    }
}
