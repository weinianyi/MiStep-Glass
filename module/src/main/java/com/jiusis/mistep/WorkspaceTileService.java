package com.jiusis.mistep;

import android.app.KeyguardManager;
import android.graphics.drawable.Icon;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * QS tile: tap collapses the panel and enters the workspace through
 * the same guarded path as the desktop shortcut. When the tile switch
 * is off in settings the tap only explains itself; the tile itself can
 * only be removed by the user dragging it out of the QS editor.
 */
public final class WorkspaceTileService extends TileService {
    @Override public void onTileAdded() { refresh(); }

    @Override public void onStartListening() { refresh(); }

    private void refresh() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean enabled = QuickOpen.tileEnabled(this);
        tile.setLabel("MiStep-Glass");
        tile.setSubtitle(enabled ? "进入工作台" : "已关闭");
        int icon = getResources().getIdentifier(
                "ic_tile_foot", "drawable", getPackageName());
        if (icon != 0) tile.setIcon(Icon.createWithResource(this, icon));
        // Stay clickable while disabled so the tap can explain itself
        // (toast) instead of silently doing nothing.
        tile.setState(Tile.STATE_INACTIVE);
        tile.updateTile();
    }

    @Override public void onClick() {
        super.onClick();
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        Runnable open = () -> startActivityAndCollapse(
                QuickOpen.openPendingIntent(this, QuickOpen.SOURCE_TILE));
        if (keyguard != null && keyguard.isKeyguardLocked()) {
            // Entry guard on the SystemUI side also refuses while locked;
            // unlock first so a deliberate tap still lands in the workspace.
            unlockAndRun(open);
        } else {
            open.run();
        }
    }
}
