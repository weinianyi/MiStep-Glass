package com.jiusis.mistep;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/* JADX INFO: loaded from: classes.dex */
final class WallpaperCropDrawable extends Drawable {
    private final int screenHeight;
    private final int screenWidth;
    private int screenX;
    private int screenY;
    private final int tint;
    private final Bitmap wallpaper;
    private final Paint bitmapPaint = new Paint(7);
    private final Paint tintPaint = new Paint();
    private final Rect source = new Rect();
    private RectF mainHole;
    private float mainHoleRadius;
    private float cornerRadius;
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** Rounded glass block: clip wallpaper+tint to the corner, white hairline on top. */
    void setCorner(float radius, int strokeColor, float strokeWidth) {
        cornerRadius = radius;
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setColor(strokeColor);
        strokePaint.setStrokeWidth(strokeWidth);
        invalidateSelf();
    }

    void setMainHole(RectF hole) { setMainHole(hole, 0f); }

    /** Rounded hole: glass fills the main window's clipped corners. */
    void setMainHole(RectF hole, float radius) {
        // v1.0.45: identical hole must not invalidate (fade frames
        // re-asserted it every frame, redrawing the wallpaper bitmap).
        float r = Math.max(0f, radius);
        if (hole == null ? mainHole == null
                : mainHole != null && mainHole.equals(hole) && mainHoleRadius == r)
            return;
        mainHole = hole == null ? null : new RectF(hole);
        mainHoleRadius = r;
        invalidateSelf();
    }

    WallpaperCropDrawable(Bitmap bitmap, int i, int i2, int i3, int i4, int i5) {
        this.wallpaper = bitmap;
        this.screenWidth = Math.max(1, i);
        this.screenHeight = Math.max(1, i2);
        this.screenX = i3;
        this.screenY = i4;
        this.tint = i5;
        this.tintPaint.setColor(i5);
    }

    boolean matchesWallpaper(Bitmap bitmap, int width, int height, int tint) {
        return wallpaper == bitmap && screenWidth == width && screenHeight == height
                && this.tint == tint;
    }

    void setScreenOrigin(int x, int y) {
        if (screenX == x && screenY == y) return;
        screenX = x;
        screenY = y;
        invalidateSelf();
    }

    /** Main-thread offscreen rendering only; retain the live View's source without invalidating it. */
    void withScreenOrigin(int x, int y, Runnable draw) {
        int oldX = screenX, oldY = screenY;
        try {
            screenX = x;
            screenY = y;
            draw.run();
        } finally {
            screenX = oldX;
            screenY = oldY;
        }
    }

    @Override // android.graphics.drawable.Drawable
    public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) {
            return;
        }
        boolean fallback = this.wallpaper == null || this.wallpaper.isRecycled();
        int saved = canvas.save();
        android.graphics.Path clip = null;
        if (cornerRadius > 0) {
            clip = new android.graphics.Path();
            clip.addRoundRect(new RectF(bounds), cornerRadius, cornerRadius,
                    android.graphics.Path.Direction.CW);
            canvas.clipPath(clip);
        }
        if (mainHole != null) {
            RectF hole = new RectF(bounds.left + mainHole.left - screenX,
                    bounds.top + mainHole.top - screenY,
                    bounds.left + mainHole.right - screenX,
                    bounds.top + mainHole.bottom - screenY);
            if (mainHoleRadius > 0) {
                android.graphics.Path holePath = new android.graphics.Path();
                holePath.addRoundRect(hole, mainHoleRadius, mainHoleRadius,
                        android.graphics.Path.Direction.CW);
                canvas.clipOutPath(holePath);
            } else canvas.clipOutRect(hole);
        }
        if (fallback) {
            // Opaque tint fill (hole/corner clip already applied): the
            // backdrop paints even before/without a wallpaper bitmap.
            canvas.drawRect(bounds, this.tintPaint);
        } else {
            this.source.set(Math.round((this.screenX * this.wallpaper.getWidth()) / this.screenWidth), Math.round((this.screenY * this.wallpaper.getHeight()) / this.screenHeight), Math.round(((this.screenX + bounds.width()) * this.wallpaper.getWidth()) / this.screenWidth), Math.round(((this.screenY + bounds.height()) * this.wallpaper.getHeight()) / this.screenHeight));
            canvas.drawBitmap(this.wallpaper, this.source, new RectF(bounds), this.bitmapPaint);
            if ((this.tint >>> 24) != 0) {
                canvas.drawRect(bounds, this.tintPaint);
            }
        }
        canvas.restoreToCount(saved);
        if (cornerRadius > 0 && strokePaint.getStrokeWidth() > 0) {
            float inset = strokePaint.getStrokeWidth() / 2f;
            canvas.drawRoundRect(new RectF(bounds.left + inset, bounds.top + inset,
                    bounds.right - inset, bounds.bottom - inset),
                    cornerRadius, cornerRadius, strokePaint);
        }
    }

    @Override // android.graphics.drawable.Drawable
    public void setAlpha(int i) {
        if (this.bitmapPaint.getAlpha() == i) return;
        this.bitmapPaint.setAlpha(i);
        this.tintPaint.setAlpha(Math.round(((this.tint >>> 24) * i) / 255.0f));
        invalidateSelf();
    }

    @Override // android.graphics.drawable.Drawable
    public void setColorFilter(ColorFilter colorFilter) {
        this.bitmapPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override // android.graphics.drawable.Drawable
    public int getOpacity() {
        return -3;
    }
}
