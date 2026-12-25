package com.jiusis.mistep;

import android.content.Context;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;

/**
 * 1000515: still media-session pause/play, identity-safe.
 *
 * The old host path matched sessions by package name only: entering
 * still paused every session of that package, including the copy
 * the user was watching in the main window or a live small window,
 * and cancelling still sent play() to every session of the package,
 * including sessions the user had paused by hand or another copy
 * that was never stilled.
 *
 * Rules now:
 *   - Pause is skipped entirely while the same package is audible
 *     live (main window or a non-still occupied window): that
 *     session belongs to the visible copy. The still copy stays
 *     hidden and its uid ban is likewise skipped by the host, so
 *     nothing is silenced that the user can see.
 *   - Pause records the exact session tokens it paused.
 *   - Play goes only to those recorded tokens, only while they
 *     are not already playing, and the record is cleared after.
 *     A session we never paused is never started by us.
 */
final class StillMedia {
    private StillMedia() {}

    /** Returns {wasPlaying, acted}. */
    static boolean[] command(Context ctx, String pkg,
            java.util.Set<Object> pausedTokens, boolean pause,
            boolean audibleLive) {
        boolean wasPlaying = false, acted = false;
        if (pkg == null || pausedTokens == null)
            return new boolean[]{false, false};
        if (audibleLive) {
            MiStepLog.i("still media " + (pause ? "pause" : "play")
                    + " skipped, same pkg audible live pkg=" + pkg);
            if (!pause) pausedTokens.clear();
            return new boolean[]{false, false};
        }
        if (!pause && pausedTokens.isEmpty())
            return new boolean[]{false, false};
        try {
            MediaSessionManager manager = (MediaSessionManager)
                    ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (manager == null) return new boolean[]{false, false};
            java.util.List<MediaController> sessions =
                    manager.getActiveSessions(null);
            if (sessions == null) return new boolean[]{false, false};
            for (MediaController controller : sessions) {
                if (controller == null
                        || !pkg.equals(controller.getPackageName()))
                    continue;
                MediaSession.Token token = controller.getSessionToken();
                PlaybackState state = controller.getPlaybackState();
                int stateCode = state == null ? PlaybackState.STATE_NONE
                        : state.getState();
                boolean playing = stateCode == PlaybackState.STATE_PLAYING
                        || stateCode == PlaybackState.STATE_BUFFERING;
                long actions = state == null ? 0L : state.getActions();
                if (pause) {
                    if (playing) wasPlaying = true;
                    if (StillPolicy.shouldPauseOnEnter(playing,
                            (actions & PlaybackState.ACTION_PAUSE) != 0)) {
                        controller.getTransportControls().pause();
                        if (token != null) pausedTokens.add(token);
                        acted = true;
                    }
                } else {
                    // Only a session this still record paused, and
                    // never one already playing (user resumed it
                    // by hand, or the live copy is playing).
                    if (token == null || !pausedTokens.contains(token)
                            || playing) continue;
                    if ((actions & PlaybackState.ACTION_PLAY) != 0) {
                        controller.getTransportControls().play();
                        acted = true;
                    }
                }
            }
        } catch (Throwable error) {
            MiStepLog.i("still media " + (pause ? "pause" : "play")
                    + " pkg=" + pkg + " unavailable: " + error);
        }
        if (!pause) pausedTokens.clear();
        return new boolean[]{wasPlaying, acted};
    }
}
