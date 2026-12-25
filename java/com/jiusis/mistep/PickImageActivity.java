package com.jiusis.mistep;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;

/**
 * Photo-picker trampoline for the custom-image top widget. Runs in the
 * module app (SystemUI cannot host a picker or read the gallery), uses
 * the system photo picker (no storage permission), downscales the
 * chosen image and stores it base64 in the widget extra so SystemUI
 * can render it without any file/uri permission.
 */
public final class PickImageActivity extends Activity {
    static final String EXTRA_INDEX = "widget_index";
    static final String EXTRA_SIDE = "widget_side";
    static final String EXTRA_X = "widget_x";
    static final String EXTRA_Y = "widget_y";
    static final String EXTRA_W = "widget_w";
    static final String EXTRA_H = "widget_h";
    private static final int REQUEST_PICK = 41;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent pick = new Intent("android.provider.action.PICK_IMAGES");
        pick.setType("image/*");
        try {
            startActivityForResult(pick, REQUEST_PICK);
        } catch (RuntimeException noPicker) {
            Intent open = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            open.addCategory(Intent.CATEGORY_OPENABLE);
            open.setType("image/*");
            try {
                startActivityForResult(open, REQUEST_PICK);
            } catch (RuntimeException noDocuments) {
                Toast.makeText(this, "打不开选图", Toast.LENGTH_SHORT).show();
                finish();
            }
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        Uri uri = data == null ? null : data.getData();
        if (request != REQUEST_PICK || result != RESULT_OK || uri == null) {
            finish();
            return;
        }
        new Thread(() -> {
            String encoded = encodeImage(uri);
            runOnUiThread(() -> {
                if (encoded == null || !saveToWidget(encoded)) {
                    Toast.makeText(this, "图片保存失败，换一张试试",
                            Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "已设为自定义图片",
                            Toast.LENGTH_SHORT).show();
                }
                finish();
            });
        }, "mistep-pick-image").start();
    }

    /** Downscale to at most 512px and encode; null on failure.
     *  Alpha images (cut-outs) must never go through JPEG: it has no
     *  alpha channel and flattens transparency to black. WebP lossy
     *  keeps alpha at a similar size; opaque photos stay JPEG. */
    private String encodeImage(Uri uri) {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            Bitmap bitmap = BitmapFactory.decodeStream(in);
            if (bitmap == null) return null;
            int max = Math.max(bitmap.getWidth(), bitmap.getHeight());
            if (max > 512) {
                float scale = 512f / max;
                bitmap = Bitmap.createScaledBitmap(bitmap,
                        Math.max(1, Math.round(bitmap.getWidth() * scale)),
                        Math.max(1, Math.round(bitmap.getHeight() * scale)),
                        true);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (bitmap.hasAlpha()) {
                if (!bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 85, out)) {
                    out.reset();
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
                }
            } else {
                bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out);
            }
            return "b64:" + Base64.encodeToString(
                    out.toByteArray(), Base64.NO_WRAP);
        } catch (Throwable error) {
            return null;
        }
    }

    private boolean saveToWidget(String encoded) {
        WorkspaceOptions options = WorkspaceSettingsStore.read(this);
        boolean side = getIntent().getBooleanExtra(EXTRA_SIDE, false);
        List<BarCustomPolicy.Widget> widgets = side
                ? BarCustomPolicy.parseTopSide(options.topWidgetsSide)
                : BarCustomPolicy.parseTop(options.topWidgets);
        int index = getIntent().getIntExtra(EXTRA_INDEX, -1);
        int x = getIntent().getIntExtra(EXTRA_X, -1);
        int y = getIntent().getIntExtra(EXTRA_Y, -1);
        int w = getIntent().getIntExtra(EXTRA_W, -1);
        int h = getIntent().getIntExtra(EXTRA_H, -1);
        // Exact identity only (index + type + geometry, else unique
        // geometry match). The old "first image widget" fallback
        // wrote the picture into the wrong widget when several
        // image widgets existed.
        BarCustomPolicy.Widget target = null;
        if (index >= 0 && index < widgets.size()) {
            BarCustomPolicy.Widget at = widgets.get(index);
            if ("custom_image".equals(BarCustomPolicy.topBaseType(at.type))
                    && at.x == x && at.y == y && at.w == w && at.h == h)
                target = at;
        }
        if (target == null) {
            for (BarCustomPolicy.Widget widget : widgets) {
                if ("custom_image".equals(BarCustomPolicy.topBaseType(widget.type))
                        && widget.x == x && widget.y == y
                        && widget.w == w && widget.h == h) {
                    if (target != null) return false; // ambiguous
                    target = widget;
                }
            }
        }
        if (target == null) return false;
        target.extra = encoded;
        return WorkspaceSettingsStore.write(this, side
                ? options.withTopWidgetsSide(
                        BarCustomPolicy.serializeTop(widgets))
                : options.withTopWidgets(
                        BarCustomPolicy.serializeTop(widgets)));
    }
}
