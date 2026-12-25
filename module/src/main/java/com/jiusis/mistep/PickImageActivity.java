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
    /** 1000476: -1 music page, 0 home, 1 side page. */
    static final String EXTRA_PAGE = "widget_page";
    static final String EXTRA_X = "widget_x";
    static final String EXTRA_Y = "widget_y";
    static final String EXTRA_W = "widget_w";
    static final String EXTRA_H = "widget_h";
    static final String EXTRA_TOKEN = "pick_token";
    private static final int REQUEST_PICK = 41;

    /** Exported trampoline, so launch requires the per-install
     *  token only SystemUI/system/this app can fetch from the
     *  settings provider; any other app forging the extras (it
     *  could otherwise overwrite a widget image after the user
     *  picks a photo) is turned away before the picker opens. */
    private boolean authorized() {
        String presented = getIntent() == null ? null
                : getIntent().getStringExtra(EXTRA_TOKEN);
        return QuickOpen.tokenMatches(this, presented);
    }

    private boolean saneGeometry() {
        int index = getIntent().getIntExtra(EXTRA_INDEX, -1);
        int x = getIntent().getIntExtra(EXTRA_X, -1);
        int y = getIntent().getIntExtra(EXTRA_Y, -1);
        int w = getIntent().getIntExtra(EXTRA_W, -1);
        int h = getIntent().getIntExtra(EXTRA_H, -1);
        return index >= 0 && index < 64 && x >= 0 && x < 64
                && y >= 0 && y < 64 && w > 0 && w <= 64 && h > 0 && h <= 64;
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!authorized() || !saneGeometry()) {
            finish();
            return;
        }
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
        try {
            // Bounds first, then a sampled decode near the 512px
            // store size: a full-resolution gallery photo must not
            // be decoded whole just to be shrunk (OOM on 100MP+).
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) return null;
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sampleSize(
                    bounds.outWidth, bounds.outHeight, 512);
            Bitmap bitmap;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) return null;
                bitmap = BitmapFactory.decodeStream(in, null, options);
            }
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

    /** Largest power-of-two sample keeping the long edge >= target. */
    static int sampleSize(int width, int height, int target) {
        int sample = 1;
        int longest = Math.max(width, height);
        while (longest / (sample * 2) >= target) sample *= 2;
        return sample;
    }

    private boolean saveToWidget(String encoded) {
        WorkspaceOptions options = WorkspaceSettingsStore.read(this);
        int page = getIntent().getIntExtra(EXTRA_PAGE,
                getIntent().getBooleanExtra(EXTRA_SIDE, false) ? 1 : 0);
        List<BarCustomPolicy.Widget> widgets = page < 0
                ? BarCustomPolicy.parseTopMusic(options.topWidgetsMusic)
                : page > 0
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
        return WorkspaceSettingsStore.write(this, page < 0
                ? options.withTopWidgetsMusic(
                        BarCustomPolicy.serializeTop(widgets))
                : page > 0
                ? options.withTopWidgetsSide(
                        BarCustomPolicy.serializeTop(widgets))
                : options.withTopWidgets(
                        BarCustomPolicy.serializeTop(widgets)));
    }
}
