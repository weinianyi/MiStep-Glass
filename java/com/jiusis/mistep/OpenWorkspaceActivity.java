package com.jiusis.mistep;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Toast;

/**
 * Transparent tap target for the QS tile and desktop shortcuts.
 * Validates the enable switch + per-install token, fires the guarded
 * open broadcast, and finishes immediately: no UI flash, no settings.
 */
public final class OpenWorkspaceActivity extends Activity {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            String source = getIntent() == null ? null
                    : getIntent().getStringExtra(QuickOpen.EXTRA_SOURCE);
            if (source == null && getIntent() != null
                    && android.content.Intent.ACTION_MAIN.equals(getIntent().getAction()))
                source = QuickOpen.SOURCE_LAUNCHER;
            boolean tokenOk = getIntent() != null && QuickOpen.tokenMatches(this,
                    getIntent().getStringExtra(QuickOpen.EXTRA_TOKEN));
            int decision = QuickOpen.decide(source,
                    QuickOpen.tileEnabled(this), QuickOpen.shortcutEnabled(this), tokenOk);
            if (decision == QuickOpen.DECIDE_OPEN) {
                QuickOpen.requestOpen(this);
            } else if (decision == QuickOpen.DECIDE_DISABLED) {
                Toast.makeText(this,
                        "快捷开关已关闭，请在 MiStep-Glass 设置里开启",
                        Toast.LENGTH_SHORT).show();
            }
        } catch (RuntimeException ignored) {
            // Never crash the launcher/tile tap path.
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
