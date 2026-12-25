package com.jiusis.mistep;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

public final class WorkspaceSettingsProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        int uid = Binder.getCallingUid();
        boolean allowed = uid == Process.myUid() || uid == Process.SYSTEM_UID;
        if (!allowed) {
            String[] packages = getContext().getPackageManager().getPackagesForUid(uid);
            if (packages != null) for (String name : packages)
                if ("com.android.systemui".equals(name)) allowed = true;
        }
        if (!allowed) throw new SecurityException("Settings snapshots are restricted to Mi Step and SystemUI");
        // Pick-image launch token: same caller restriction as above,
        // so only SystemUI/system/this app can obtain it and the
        // exported PickImageActivity can reject forged launches.
        if (WorkspaceSettingsStore.PICK_TOKEN.equals(method)) {
            Bundle reply = new Bundle();
            reply.putString("token", QuickOpen.token(getContext()));
            return reply;
        }
        if (WorkspaceSettingsStore.READ.equals(method)) {
            Bundle reply = WorkspaceSettingsStore.bundle(
                    WorkspaceSettingsStore.read(getContext()));
            reply.putString(WorkspaceSettingsStore.LYRIC_CONFIG,
                    WorkspaceSettingsStore.readLyricConfig(getContext()));
            return reply;
        }
        // v1.0.41: bar editors run in SystemUI; same caller restriction
        // as reads (module app, system, SystemUI only).
        if (WorkspaceSettingsStore.WRITE.equals(method)) {
            Bundle reply = new Bundle();
            WorkspaceOptions options = extras == null ? null
                    : WorkspaceSettingsStore.decode(extras);
            if (options != null && extras.getBoolean("preserve_ball_state", false))
                options = options.withBallState(
                        WorkspaceSettingsStore.read(getContext()).ballState);
            boolean saved = options != null && WorkspaceSettingsStore.write(
                    getContext(), options);
            reply.putBoolean("saved", saved);
            return reply;
        }
        if (WorkspaceSettingsStore.WRITE_FIELDS.equals(method)) {
            Bundle reply = new Bundle();
            boolean saved = extras != null && WorkspaceSettingsStore.writeFields(
                    getContext(), extras);
            reply.putBoolean("saved", saved);
            return reply;
        }
        throw new UnsupportedOperationException("Unknown method");
    }

    @Override public String getType(Uri uri) { return "vnd.android.cursor.item/vnd.com.jiusis.mistep.settings"; }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        throw new UnsupportedOperationException("Use the read snapshot call");
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException("Read only"); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException("Read only"); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException("Read only");
    }
}
