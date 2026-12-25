package com.jiusis.mistep;

import android.app.WallpaperManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;

/* JADX INFO: loaded from: classes.dex */
final class HyperOsStyle {
    static final int CONTROL_ACCENT = 0xff3482ff;
    /** Small-window corner radius; shared by empty cells and live task surfaces. */
    static final float CELL_RADIUS_DP = 12f;
    private static final int DARK_PAGE = -15592682;
    private static final int DARK_TEXT = -657672;
    private static final int DARK_TEXT_SECONDARY = -5657163;
    private static final int FALLBACK_ACCENT_DARK = -8800001;
    private static final int FALLBACK_ACCENT_LIGHT = -13664019;
    private static final int LIGHT_PAGE = -657672;
    private static final int LIGHT_TEXT = -15263717;
    private static final int LIGHT_TEXT_SECONDARY = -8946814;

    private HyperOsStyle() {
    }

    static int controlFill(Context context, boolean selected) {
        return selected ? CONTROL_ACCENT : dark(context) ? 0xff363940 : 0xffe5e8ee;
    }

    static int nativeGlyphFill(Context context, boolean selected) {
        // OEM QS artwork and the two code symbols use white foreground strokes.
        return selected ? CONTROL_ACCENT : dark(context) ? 0xff454a54 : 0xff68717e;
    }

    /** Shared tonal surface and bounded ripple for workspace and settings actions. */
    static Drawable controlButton(Context context, boolean selected, float radius) {
        GradientDrawable base = new GradientDrawable();
        base.setColor(controlFill(context, selected));
        base.setCornerRadius(dp(context, radius));
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(dp(context, radius));
        return new RippleDrawable(ColorStateList.valueOf(selected || dark(context)
                ? 0x24ffffff : 0x12000000), base, mask);
    }

    static boolean dark(Context context) {
        return (context.getResources().getConfiguration().uiMode & 48) == 32;
    }

    static int textPrimary(Context context) {
        if (dark(context)) {
            return -657672;
        }
        return LIGHT_TEXT;
    }

    static int textSecondary(Context context) {
        return dark(context) ? DARK_TEXT_SECONDARY : LIGHT_TEXT_SECONDARY;
    }

    static int page(Context context) {
        if (dark(context)) {
            return DARK_PAGE;
        }
        return -657672;
    }

    static int scrim(Context context) {
        return dark(context) ? -1946157056 : 1376785176;
    }

    static int stroke(Context context) {
        return dark(context) ? 620756991 : 603979776;
    }

    static int accent(Context context) {
        int identifier = context.getResources().getIdentifier("system_accent1_200", "color", "android");
        if (identifier != 0) {
            try {
                return context.getResources().getColor(identifier, context.getTheme());
            } catch (Throwable th) {
            }
        }
        return dark(context) ? FALLBACK_ACCENT_DARK : FALLBACK_ACCENT_LIGHT;
    }

    static int accentSoft(Context context, int i) {
        return withAlpha(accent(context), i);
    }

    static Drawable topBackground(Context context) {
        boolean zDark = dark(context);
        int i = zDark ? -15263716 : -394500;
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{blend(i, zDark ? -12371120 : -729880, zDark ? 0.07f : 0.1f), blend(i, accent(context), zDark ? 0.12f : 0.085f), blend(i, zDark ? -14857392 : -2493713, zDark ? 0.06f : 0.1f)});
    }

    static Drawable topWallpaperWash(Context context) {
        boolean zDark = dark(context);
        int i = zDark ? -652600544 : -956564739;
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{withAlpha(blend(i, zDark ? -12371120 : -729880, zDark ? 0.07f : 0.1f), 168), withAlpha(blend(i, accent(context), zDark ? 0.12f : 0.085f), 168), withAlpha(blend(i, zDark ? -14857392 : -2493713, zDark ? 0.06f : 0.1f), 168)});
    }

    static int wallpaperTint(Context context) {
        return dark(context) ? 1107296256 : 922746879;
    }

    static int topWallpaperTint(Context context) {
        return dark(context) ? 637534208 : 536870911;
    }

    static Bitmap blurredWallpaper(Context context, int i, int i2) throws Exception {
        Drawable drawable;
        if (i <= 0 || i2 <= 0 || (drawable = WallpaperManager.getInstance(context).getDrawable()) == null) {
            return null;
        }
        Bitmap bitmapCreateBitmap = Bitmap.createBitmap(i, i2, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmapCreateBitmap);
        drawable.setBounds(0, 0, i, i2);
        drawable.draw(canvas);
        try {
            return blurredBitmap(bitmapCreateBitmap, i, i2);
        } finally {
            bitmapCreateBitmap.recycle();
        }
    }

    static Bitmap blurredBitmap(Bitmap bitmap, int i, int i2) {
        if (bitmap == null || bitmap.isRecycled() || i <= 0 || i2 <= 0) {
            return null;
        }
        int iMax = Math.max(1, i / 3);
        int iMax2 = Math.max(1, i2 / 3);
        Bitmap bitmapCreateBitmap = Bitmap.createBitmap(iMax, iMax2, Bitmap.Config.ARGB_8888);
        new Canvas(bitmapCreateBitmap).drawBitmap(bitmap, (Rect) null, new RectF(0.0f, 0.0f, iMax, iMax2), new Paint(6));
        int[] iArrBoxBlur = new int[iMax * iMax2];
        bitmapCreateBitmap.getPixels(iArrBoxBlur, 0, iMax, 0, 0, iMax, iMax2);
        int iMax3 = Math.max(4, Math.min(iMax, iMax2) / 55);
        // Ping-pong two scratch buffers across the three passes instead of
        // allocating two fresh arrays per pass.
        int[] scratch = new int[iArrBoxBlur.length];
        int[] other = new int[iArrBoxBlur.length];
        int[] src = iArrBoxBlur, dst = other;
        for (int i3 = 0; i3 < 3; i3++) {
            boxBlur(src, scratch, dst, iMax, iMax2, iMax3);
            int[] swap = src; src = dst; dst = swap;
        }
        bitmapCreateBitmap.setPixels(src, 0, iMax, 0, 0, iMax, iMax2);
        // A7: keep the resident bitmap at 1/3 size; do not upscale back to
        // full screen (10.6MB -> 1.2MB). Every consumer maps by ratio:
        // WallpaperCropDrawable scales its source rect by
        // wallpaper.getWidth()/screenWidth (same for height) and stretches
        // it over the full-size bounds with a filtering paint, and
        // MiStepLiveBackdrop/drawLiveEmptyHints likewise scale by
        // bitmap/screen ratio. The old full-size bitmap was itself just a
        // bilinear upscale of this image, so the drawn result is the same
        // blurred wallpaper.
        return bitmapCreateBitmap;
    }

    /**
     * Separable box blur, sliding-window form of the original per-pixel
     * window sum. The window is clamped to the image exactly as before
     * ([max(0,x-r), min(w-1,x+r)] horizontally, same vertically), the
     * divisor is the clamped window size, channel sums and integer
     * division are identical, and alpha is forced opaque via the same
     * 0xff000000 base Color.rgb produced. Moving one pixel only drops the
     * column/row leaving the window and adds the one entering it, so the
     * running sum equals the original recomputed sum at every pixel;
     * verified against the original algorithm on random images including
     * 1-pixel and radius-larger-than-image cases (3 passes, bit-equal).
     */
    private static void boxBlur(int[] src, int[] tmp, int[] dst, int w, int h, int r) {
        for (int y = 0; y < h; y++) {
            int base = y * w;
            int red = 0, green = 0, blue = 0;
            int hi = Math.min(w - 1, r);
            for (int x = 0; x <= hi; x++) {
                int p = src[base + x];
                red += (p >> 16) & 0xff; green += (p >> 8) & 0xff; blue += p & 0xff;
            }
            for (int x = 0; x < w; x++) {
                int count = Math.min(w - 1, x + r) - Math.max(0, x - r) + 1;
                tmp[base + x] = 0xff000000 | (red / count) << 16
                        | (green / count) << 8 | (blue / count);
                int remove = x - r, add = x + 1 + r;
                if (remove >= 0) {
                    int p = src[base + remove];
                    red -= (p >> 16) & 0xff; green -= (p >> 8) & 0xff; blue -= p & 0xff;
                }
                if (add <= w - 1) {
                    int p = src[base + add];
                    red += (p >> 16) & 0xff; green += (p >> 8) & 0xff; blue += p & 0xff;
                }
            }
        }
        for (int x = 0; x < w; x++) {
            int red = 0, green = 0, blue = 0;
            int hi = Math.min(h - 1, r);
            for (int y = 0; y <= hi; y++) {
                int p = tmp[y * w + x];
                red += (p >> 16) & 0xff; green += (p >> 8) & 0xff; blue += p & 0xff;
            }
            for (int y = 0; y < h; y++) {
                int count = Math.min(h - 1, y + r) - Math.max(0, y - r) + 1;
                dst[y * w + x] = 0xff000000 | (red / count) << 16
                        | (green / count) << 8 | (blue / count);
                int remove = y - r, add = y + 1 + r;
                if (remove >= 0) {
                    int p = tmp[remove * w + x];
                    red -= (p >> 16) & 0xff; green -= (p >> 8) & 0xff; blue -= p & 0xff;
                }
                if (add <= h - 1) {
                    int p = tmp[add * w + x];
                    red += (p >> 16) & 0xff; green += (p >> 8) & 0xff; blue += p & 0xff;
                }
            }
        }
    }

    static Drawable glassPill(Context context, float f) {
        return glassPill(context, f, false);
    }

    static Drawable glassPill(Context context, float f, boolean z) {
        int i;
        int i2;
        if (dark(context)) {
            i = z ? -650887862 : -651481806;
            i2 = z ? -1037355966 : -1038213083;
        } else {
            i = z ? -219220481 : -218103809;
            i2 = z ? -572264449 : -571608844;
        }
        GradientDrawable gradientDrawable = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{i, i2});
        gradientDrawable.setCornerRadius(dp(context, f));
        gradientDrawable.setStroke(Math.max(1, dp(context, 0.75f)), stroke(context));
        return gradientDrawable;
    }

    /** v1.0.41 unified popup glass: every popup (page manager,
     *  clipboard, long-press/editor menus, tool library) shares this
     *  one translucency instead of per-popup alphas. */
    static final int POPUP_ALPHA_LIGHT = 0xd9; // 85%, same as other glass
    static final int POPUP_ALPHA_DARK = 0xd9;

    static Drawable popupGlass(Context context, float radiusDp) {
        boolean dark = dark(context);
        int alpha = dark ? POPUP_ALPHA_DARK : POPUP_ALPHA_LIGHT;
        int top = (alpha << 24) | (dark ? 0x2b3038 : 0xf6f8fb);
        int bottom = (alpha << 24) | (dark ? 0x1d2129 : 0xe9eef5);
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{top, bottom});
        g.setCornerRadius(dp(context, radiusDp));
        g.setStroke(Math.max(1, dp(context, 0.75f)), stroke(context));
        return g;
    }

    static Drawable popupGlassOpaque(Context context, float radiusDp) {
        boolean dark = dark(context);
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{dark ? 0xff2b3038 : 0xfff6f8fb,
                        dark ? 0xff1d2129 : 0xffe9eef5});
        g.setCornerRadius(dp(context, radiusDp));
        g.setStroke(Math.max(1, dp(context, 0.75f)), stroke(context));
        return g;
    }

    static Drawable glassSheet(Context context, float f) {
        return popupGlass(context, f);
    }

    static Drawable glassButton(Context context, float f, boolean z) {
        return controlButton(context, z, f);
    }

    static Drawable pressableItem(Context context, float f) {
        GradientDrawable gradientDrawable = new GradientDrawable();
        gradientDrawable.setCornerRadius(dp(context, f));
        gradientDrawable.setColor(dark(context) ? 268435455 : 16777215);
        GradientDrawable gradientDrawable2 = new GradientDrawable();
        gradientDrawable2.setCornerRadius(dp(context, f));
        gradientDrawable2.setColor(-1);
        return new RippleDrawable(ColorStateList.valueOf(accentSoft(context, dark(context) ? 102 : 56)), gradientDrawable, gradientDrawable2);
    }

    static Drawable softButton(Context context, int i, float f) {
        GradientDrawable gradientDrawable = new GradientDrawable();
        gradientDrawable.setCornerRadius(dp(context, f));
        gradientDrawable.setColor(i);
        gradientDrawable.setStroke(Math.max(1, dp(context, 0.75f)), stroke(context));
        GradientDrawable gradientDrawable2 = new GradientDrawable();
        gradientDrawable2.setCornerRadius(dp(context, f));
        gradientDrawable2.setColor(-1);
        return new RippleDrawable(ColorStateList.valueOf(accentSoft(context, dark(context) ? 85 : 48)), gradientDrawable, gradientDrawable2);
    }

    /** Translucent glass for the two top control blocks; wallpaper shows through. */
    static Drawable glassPanel(Context context, float f) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                dark(context) ? new int[]{0x40262b33, 0x26171b21}
                              : new int[]{0x4dffffff, 0x33eef2f8});
        g.setCornerRadius(dp(context, f));
        g.setStroke(Math.max(1, dp(context, 0.75f)), RenderGeometry.STROKE);
        return g;
    }

    static Drawable emptyCell(Context context) {
        int[] iArr;
        boolean zDark = dark(context);
        GradientDrawable.Orientation orientation = GradientDrawable.Orientation.TL_BR;
        if (zDark) {
            iArr = new int[]{0xd93a4250, 0xcc2e3542};
        } else {
            iArr = new int[]{0xf2eef2f8, 0xe6e2eaf4};
        }
        GradientDrawable gradientDrawable = new GradientDrawable(orientation, iArr);
        gradientDrawable.setCornerRadius(dp(context, CELL_RADIUS_DP));
        gradientDrawable.setStroke(Math.max(1, dp(context, 1f)), stroke(context));
        return gradientDrawable;
    }

    static int transitionBackground(Context context) {
        return dark(context) ? -15395045 : -789000;
    }

    /** Render glass block over the global blurred wallpaper: tint + white hairline. */
    static Drawable glassBlock(Bitmap wallpaper, int screenW, int screenH,
                               int x, int y, int tintArgb, float radiusPx, int strokeWidthPx) {
        if (wallpaper == null || wallpaper.isRecycled()) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(tintArgb | 0xff000000);
            g.setCornerRadius(radiusPx);
            if (strokeWidthPx > 0) g.setStroke(strokeWidthPx, RenderGeometry.STROKE);
            return g;
        }
        WallpaperCropDrawable d = new WallpaperCropDrawable(wallpaper, screenW, screenH, x, y, tintArgb);
        d.setCorner(radiusPx, RenderGeometry.STROKE, strokeWidthPx);
        return d;
    }

    static int tintArgb(int rgb, float alpha) {
        return (Math.round(alpha * 255f) << 24) | (rgb & 0xffffff);
    }

    /**
     * Bottom pill glass: translucent tint only, the global blurred wallpaper
     * behind it shows through. An opaque wallpaper crop turned solid grey
     * over the dark bottom wallpaper (v1.0.13); same tint/alpha as panel.
     */
    /** 1000431 capsule (弹出栏) glass: dark glass on light content,
     *  light glass on dark content; alphaPercent baked into the
     *  background so icons stay opaque and readable. */
    static Drawable capsuleGlass(float radiusPx, int strokeWidthPx,
            boolean darkGlass, int alphaPercent) {
        float a = Math.max(0.35f, Math.min(1f, alphaPercent / 100f));
        int top = darkGlass ? 0x2f3542 : 0xf6f8fb;
        int bottom = darkGlass ? 0x232833 : 0xe9eef5;
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{tintArgb(top, 0.88f * a),
                        tintArgb(bottom, 0.82f * a)});
        g.setCornerRadius(radiusPx);
        g.setStroke(strokeWidthPx, darkGlass ? 0x66ffffff : 0x33000000);
        return g;
    }

    static Drawable pillGlass(float radiusPx, int strokeWidthPx) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{tintArgb(RenderGeometry.PILL_TINT, RenderGeometry.PILL_ALPHA),
                        tintArgb(RenderGeometry.PILL_TINT, RenderGeometry.PILL_ALPHA * 0.75f)});
        g.setCornerRadius(radiusPx);
        g.setStroke(strokeWidthPx, RenderGeometry.STROKE);
        return g;
    }

    /**
     * Double-stroke frame overlay: outer white highlight + inner dark hairline.
     * White content hides a white-only border and dark content hides a dark
     * one; the pair keeps the boundary readable on both, still hairline-thin.
     * Used for main, cells and top window alike.
     */
    static Drawable glassBlock(Bitmap wallpaper, int screenW, int screenH,
                               int x, int y, int tintArgb, float[] radiiPx,
                               int strokeWidthPx) {
        if (wallpaper == null || wallpaper.isRecycled()) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(tintArgb | 0xff000000);
            g.setCornerRadii(radiiPx);
            if (strokeWidthPx > 0) g.setStroke(strokeWidthPx, RenderGeometry.STROKE);
            return g;
        }
        WallpaperCropDrawable d = new WallpaperCropDrawable(wallpaper, screenW, screenH, x, y, tintArgb);
        d.setCornerRadii(radiiPx, RenderGeometry.STROKE, strokeWidthPx);
        return d;
    }

    static Drawable frameStroke(float[] radiiPx, int strokeWidthPx) {
        // 1000451 hideBorders: width 0 means no border at all.
        // The inner hairline below floors at 1px, so without this
        // guard a hidden border still drew its inner line.
        if (strokeWidthPx <= 0) {
            GradientDrawable none = new GradientDrawable();
            none.setColor(0x00000000);
            none.setCornerRadii(radiiPx);
            return none;
        }
        GradientDrawable outer = new GradientDrawable();
        outer.setColor(0x00000000);
        outer.setCornerRadii(radiiPx);
        outer.setStroke(strokeWidthPx, RenderGeometry.STROKE);
        float[] innerRadii = new float[radiiPx.length];
        for (int i = 0; i < radiiPx.length; i++)
            innerRadii[i] = Math.max(0f, radiiPx[i] - strokeWidthPx);
        GradientDrawable inner = new GradientDrawable();
        inner.setColor(0x00000000);
        inner.setCornerRadii(innerRadii);
        inner.setStroke(Math.max(1, strokeWidthPx / 2), RenderGeometry.STROKE_INNER);
        android.graphics.drawable.LayerDrawable layers =
                new android.graphics.drawable.LayerDrawable(
                        new Drawable[]{outer, inner});
        layers.setLayerInset(1, strokeWidthPx, strokeWidthPx,
                strokeWidthPx, strokeWidthPx);
        return layers;
    }

    static Drawable frameStroke(float radiusPx, int strokeWidthPx) {
        if (strokeWidthPx <= 0) {
            GradientDrawable none = new GradientDrawable();
            none.setColor(0x00000000);
            none.setCornerRadius(radiusPx);
            return none;
        }
        GradientDrawable outer = new GradientDrawable();
        outer.setColor(0x00000000);
        outer.setCornerRadius(radiusPx);
        outer.setStroke(strokeWidthPx, RenderGeometry.STROKE);
        GradientDrawable inner = new GradientDrawable();
        inner.setColor(0x00000000);
        inner.setCornerRadius(Math.max(0f, radiusPx - strokeWidthPx));
        inner.setStroke(Math.max(1, strokeWidthPx / 2), RenderGeometry.STROKE_INNER);
        android.graphics.drawable.LayerDrawable layers =
                new android.graphics.drawable.LayerDrawable(
                        new Drawable[]{outer, inner});
        layers.setLayerInset(1, strokeWidthPx, strokeWidthPx,
                strokeWidthPx, strokeWidthPx);
        return layers;
    }

    static int dp(Context context, float f) {
        return Math.round(f * context.getResources().getDisplayMetrics().density);
    }

    static void pressScale(View view, float f) {
        view.animate().cancel();
        view.animate().scaleX(f).scaleY(f).setDuration(80L).start();
    }

    static void releaseScale(View view) {
        view.animate().cancel();
        view.animate().scaleX(1.0f).scaleY(1.0f).setDuration(150L).start();
    }

    private static int withAlpha(int i, int i2) {
        return (i & 16777215) | ((i2 & 255) << 24);
    }

    private static int blend(int i, int i2, float f) {
        float fMax = Math.max(0.0f, Math.min(1.0f, f));
        return Color.rgb(Math.round(Color.red(i) + ((Color.red(i2) - Color.red(i)) * fMax)), Math.round(Color.green(i) + ((Color.green(i2) - Color.green(i)) * fMax)), Math.round(Color.blue(i) + ((Color.blue(i2) - Color.blue(i)) * fMax)));
    }
}
