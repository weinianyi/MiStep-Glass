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
    private float[] cornerRadii;
    private int wedgeMask;
    // 1000624 side-cell frame redo: ONE drawable/Canvas owns
    // fill, anti-clip wedge and double stroke, same radii.
    private int sideFrameMask;
    private boolean sideFillInside;
    private boolean sideFrameActive;
    private final Paint innerStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    // 1000462: host views are placed by transform during push/pull
    // motion (either direction). The drawable must counter the
    // view scale or its corner radii, wedge arc and wallpaper
    // crop all stretch with the cell -- the wedge/rectangle the
    // user saw pushing both ways. Radii/origin stay in screen px;
    // draw() divides by this scale to get local px.
    private float drawScaleX = 1f, drawScaleY = 1f;
    private float baseStrokeWidth;
    void setDrawScale(float sx, float sy) {
        float nx = sx > 0.01f ? sx : 1f, ny = sy > 0.01f ? sy : 1f;
        if (Math.abs(nx - drawScaleX) < 0.001f
                && Math.abs(ny - drawScaleY) < 0.001f) return;
        drawScaleX = nx; drawScaleY = ny;
        // 1000473: counter-scale stroke width too; radii alone
        // left the hairline swelling/thinning mid-push and
        // snapping at settle (part of the乱跳 look).
        if (baseStrokeWidth > 0f)
            strokePaint.setStrokeWidth(baseStrokeWidth
                    / Math.min(drawScaleX, drawScaleY));
        invalidateSelf();
    }
    private float[] localRadii() {
        if (cornerRadii == null) return null;
        if (localRadiiCache == null
                || localRadiiCache.length < cornerRadii.length)
            localRadiiCache = new float[cornerRadii.length];
        for (int i = 0; i < cornerRadii.length; i++)
            localRadiiCache[i] = cornerRadii[i]
                    / (i % 2 == 0 ? drawScaleX : drawScaleY);
        return localRadiiCache;
    }
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    // 1000492: reused draw scratch; rounded redraws allocated
    // Path/RectF/localRadii per draw per cell.
    private final android.graphics.Path clipPath =
            new android.graphics.Path();
    private final android.graphics.Path holePath =
            new android.graphics.Path();
    private final android.graphics.Path strokePath =
            new android.graphics.Path();
    private final RectF tmpRect = new RectF();
    private final RectF holeRect = new RectF();
    private float[] localRadiiCache;

    /** Rounded glass block: clip wallpaper+tint to the corner, white hairline on top. */
    void setCorner(float radius, int strokeColor, float strokeWidth) {
        wedgeMask = 0;
        cornerRadius = radius;
        cornerRadii = null;
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setColor(strokeColor);
        baseStrokeWidth = strokeWidth;
        strokePaint.setStrokeWidth(strokeWidth
                / Math.min(drawScaleX, drawScaleY));
        invalidateSelf();
    }

    /** Per-corner radii (anti-clip screen corners only). */
    void setCornerRadii(float[] radii, int strokeColor, float strokeWidth) {
        wedgeMask = 0;
        cornerRadii = radii;
        cornerRadius = 0f;
        for (float r : radii) cornerRadius = Math.max(cornerRadius, r);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setColor(strokeColor);
        baseStrokeWidth = strokeWidth;
        strokePaint.setStrokeWidth(strokeWidth
                / Math.min(drawScaleX, drawScaleY));
        invalidateSelf();
    }

    /** 1000447 anti-clip wedge: fill ONLY the masked screen
     *  corner(s), outside the per-corner frame arc, with the
     *  exact backdrop composite. The task content keeps the
     *  slider radius on every corner (SF clip is uniform);
     *  this covers just the content tip between the slider
     *  arc and the floored frame arc at the screen corner.
     *  Other corners are never painted. */
    /** 1000624: side-cell frame, single layer. fillInside=true
     *  for empty cells (glass fill), false for occupied frames
     *  (wedge + double stroke only, content untouched). */
    void setSideCellFrame(float[] radii, int mask,
            float strokeWidth, boolean fillInside) {
        cornerRadii = radii;
        wedgeMask = 0;
        sideFrameMask = mask;
        sideFillInside = fillInside;
        sideFrameActive = true;
        cornerRadius = 0f;
        for (float r : radii) cornerRadius = Math.max(cornerRadius, r);
        baseStrokeWidth = strokeWidth;
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setColor(RenderGeometry.STROKE);
        strokePaint.setStrokeWidth(strokeWidth
                / Math.min(drawScaleX, drawScaleY));
        innerStrokePaint.setStyle(Paint.Style.STROKE);
        innerStrokePaint.setColor(RenderGeometry.STROKE_INNER);
        innerStrokePaint.setStrokeWidth(strokeWidth <= 0 ? 0f
                : Math.max(1f, strokeWidth / 2f)
                        / Math.min(drawScaleX, drawScaleY));
        invalidateSelf();
    }

    void setCornerWedges(float[] radii, int mask) {
        cornerRadii = radii;
        wedgeMask = mask;
        cornerRadius = 0f;
        baseStrokeWidth = 0f;
        strokePaint.setStrokeWidth(0f);
        invalidateSelf();
    }

    /** 1000498: live radii update. applyDrawableScale used
     *  to drop the radii for this drawable, so wedge/hint/
     *  backing arcs stayed at creation-time radii until a
     *  rebuild -- one of the unsynchronised corner layers.
     *  Wedge mask and stroke are preserved. */
    void updateRadii(float[] radii) {
        if (radii == null || radii.length != 8) return;
        // 1000498 audit: square backing (no radii bound)
        // must not become rounded by a radii update.
        if (cornerRadii == null) return;
        if (cornerRadii != null && cornerRadii.length == 8) {
            boolean same = true;
            for (int i = 0; i < 8; i++)
                if (Math.abs(cornerRadii[i] - radii[i]) >= 0.01f) {
                    same = false;
                    break;
                }
            if (same) return;
        }
        cornerRadii = radii.clone();
        cornerRadius = 0f;
        for (float r : radii) cornerRadius = Math.max(cornerRadius, r);
        invalidateSelf();
    }

    void setMainHole(RectF hole) { setMainHole(hole, 0f); }

    /** 1000503: hole moves in push/pull but the bottom
     *  wallpaper layer must not redraw whole. Invalidate only
     *  the four changed edge bands on the host view. */
    void setMainHoleBand(RectF hole, float radius,
            android.view.View host) {
        float r = Math.max(0f, radius);
        if (hole == null ? mainHole == null
                : mainHole != null && mainHole.equals(hole)
                        && mainHoleRadius == r)
            return;
        RectF old = mainHole;
        mainHole = hole == null ? null : new RectF(hole);
        mainHoleRadius = r;
        if (host == null || old == null || hole == null) {
            invalidateSelf();
            return;
        }
        int pad = Math.round(r) + 2;
        int top = Math.round(Math.min(old.top, hole.top)) - pad;
        int bottom = Math.round(Math.max(old.bottom, hole.bottom)) + pad;
        int left = Math.round(Math.min(old.left, hole.left)) - pad;
        int right = Math.round(Math.max(old.right, hole.right)) + pad;
        host.invalidate(Math.round(Math.min(old.left, hole.left)) - pad,
                top, Math.round(Math.max(old.left, hole.left)) + pad, bottom);
        host.invalidate(Math.round(Math.min(old.right, hole.right)) - pad,
                top, Math.round(Math.max(old.right, hole.right)) + pad, bottom);
        host.invalidate(left,
                Math.round(Math.min(old.top, hole.top)) - pad,
                right, Math.round(Math.max(old.top, hole.top)) + pad);
        host.invalidate(left,
                Math.round(Math.min(old.bottom, hole.bottom)) - pad,
                right, Math.round(Math.max(old.bottom, hole.bottom)) + pad);
    }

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
        if (cornerRadii != null && (sideFillInside || sideFrameMask != 0
                || baseStrokeWidth > 0) && sideFrameActive) {
            drawSideCellFrame(canvas, bounds, fallback);
            return;
        }
        if (wedgeMask != 0 && cornerRadii != null) {
            // Masked screen corner(s) only: backdrop outside the
            // floored frame arc, inside that corner's square.
            float[] radii = localRadii();
            clipPath.reset();
            tmpRect.set(bounds);
            clipPath.addRoundRect(tmpRect, radii,
                    android.graphics.Path.Direction.CW);
            android.graphics.Path arc = clipPath;
            int[] masks = {RenderGeometry.CORNER_TL, RenderGeometry.CORNER_TR,
                    RenderGeometry.CORNER_BR, RenderGeometry.CORNER_BL};
            for (int c = 0; c < 4; c++) {
                if ((wedgeMask & masks[c]) == 0) continue;
                float rx = radii[c * 2], ry = radii[c * 2 + 1];
                if (rx <= 0f || ry <= 0f) continue;
                int savedWedge = canvas.save();
                tmpRect.set(
                        c == 1 || c == 2 ? bounds.right - rx : bounds.left,
                        c >= 2 ? bounds.bottom - ry : bounds.top,
                        c == 1 || c == 2 ? bounds.right : bounds.left + rx,
                        c >= 2 ? bounds.bottom : bounds.top + ry);
                canvas.clipRect(tmpRect);
                canvas.clipOutPath(arc);
                // 1000498 black wedge: bitmap crop origin is
                // frozen during push/pull transform, so the
                // wedge sampled a stale (often dark) wallpaper
                // patch and jumped at settle. Paint only the
                // backdrop tint over the global backdrop,
                // which already shows the exact wallpaper
                // composite under the corner -- origin-free,
                // same paint motion and settle, no jump.
                // 1000633: tint-only double-tinted against
                // globalBacking; exact crop at live origin
                // (host re-asserts origin at settle) matches.
                if (fallback) canvas.drawRect(bounds, tintPaint);
                else drawBackdrop(canvas, bounds, false);
                canvas.restoreToCount(savedWedge);
            }
            return;
        }
        int saved = canvas.save();
        // 1000492 square fast path: cornerRadius==0 already
        // skipped the clip; keep it that way (no round path).
        if (cornerRadius > 0) {
            clipPath.reset();
            tmpRect.set(bounds);
            if (cornerRadii != null)
                clipPath.addRoundRect(tmpRect, localRadii(),
                        android.graphics.Path.Direction.CW);
            else
                clipPath.addRoundRect(tmpRect,
                        cornerRadius / drawScaleX, cornerRadius / drawScaleY,
                        android.graphics.Path.Direction.CW);
            canvas.clipPath(clipPath);
        }
        if (mainHole != null) {
            holeRect.set(
                    bounds.left + (mainHole.left - screenX) / drawScaleX,
                    bounds.top + (mainHole.top - screenY) / drawScaleY,
                    bounds.left + (mainHole.right - screenX) / drawScaleX,
                    bounds.top + (mainHole.bottom - screenY) / drawScaleY);
            if (mainHoleRadius > 0) {
                holePath.reset();
                holePath.addRoundRect(holeRect,
                        mainHoleRadius / drawScaleX,
                        mainHoleRadius / drawScaleY,
                        android.graphics.Path.Direction.CW);
                canvas.clipOutPath(holePath);
            } else canvas.clipOutRect(holeRect);
        }
        drawBackdrop(canvas, bounds, fallback);
        canvas.restoreToCount(saved);
        if (cornerRadius > 0 && strokePaint.getStrokeWidth() > 0) {
            float inset = strokePaint.getStrokeWidth() / 2f;
            tmpRect.set(bounds.left + inset, bounds.top + inset,
                    bounds.right - inset, bounds.bottom - inset);
            if (cornerRadius <= 0) {
                canvas.drawRect(tmpRect, strokePaint);
            } else if (cornerRadii != null) {
                strokePath.reset();
                strokePath.addRoundRect(tmpRect, localRadii(),
                        android.graphics.Path.Direction.CW);
                canvas.drawPath(strokePath, strokePaint);
            } else {
                canvas.drawRoundRect(tmpRect, cornerRadius / drawScaleX,
                        cornerRadius / drawScaleY, strokePaint);
            }
        }
    }

    private void drawSideCellFrame(Canvas canvas, Rect bounds,
            boolean fallback) {
        float[] radii = localRadii();
        clipPath.reset();
        tmpRect.set(bounds);
        clipPath.addRoundRect(tmpRect, radii,
                android.graphics.Path.Direction.CW);
        // Anti-clip wedge: masked screen corner only, outside
        // the same arc, same radii (mirror mask from host).
        if (sideFrameMask != 0) {
            int[] masks = {RenderGeometry.CORNER_TL,
                    RenderGeometry.CORNER_TR, RenderGeometry.CORNER_BR,
                    RenderGeometry.CORNER_BL};
            for (int c = 0; c < 4; c++) {
                if ((sideFrameMask & masks[c]) == 0) continue;
                float rx = radii[c * 2], ry = radii[c * 2 + 1];
                if (rx <= 0f || ry <= 0f) continue;
                int saved = canvas.save();
                tmpRect.set(c == 1 || c == 2 ? bounds.right - rx
                                : bounds.left,
                        c >= 2 ? bounds.bottom - ry : bounds.top,
                        c == 1 || c == 2 ? bounds.right
                                : bounds.left + rx,
                        c >= 2 ? bounds.bottom : bounds.top + ry);
                canvas.clipRect(tmpRect);
                canvas.clipOutPath(clipPath);
                // 1000633: exact backdrop crop, not tint-only.
                // Tint over globalBacking double-tinted the wedge
                // (darker square corner, user photo); the crop at
                // the live screen origin is pixel-identical.
                if (fallback) canvas.drawRect(bounds, tintPaint);
                else drawBackdrop(canvas, bounds, false);
                canvas.restoreToCount(saved);
            }
        }
        if (sideFillInside) {
            int saved = canvas.save();
            canvas.clipPath(clipPath);
            drawBackdrop(canvas, bounds, fallback);
            canvas.restoreToCount(saved);
        }
        if (baseStrokeWidth > 0) {
            float inset = strokePaint.getStrokeWidth() / 2f;
            tmpRect.set(bounds.left + inset, bounds.top + inset,
                    bounds.right - inset, bounds.bottom - inset);
            strokePath.reset();
            strokePath.addRoundRect(tmpRect, radii,
                    android.graphics.Path.Direction.CW);
            canvas.drawPath(strokePath, strokePaint);
            float innerInset = baseStrokeWidth
                    / Math.min(drawScaleX, drawScaleY)
                    + innerStrokePaint.getStrokeWidth() / 2f;
            tmpRect.set(bounds.left + innerInset,
                    bounds.top + innerInset,
                    bounds.right - innerInset,
                    bounds.bottom - innerInset);
            float[] inner = new float[8];
            for (int i = 0; i < 8; i++)
                inner[i] = Math.max(0f, radii[i] - baseStrokeWidth
                        / (i % 2 == 0 ? drawScaleX : drawScaleY));
            strokePath.reset();
            strokePath.addRoundRect(tmpRect, inner,
                    android.graphics.Path.Direction.CW);
            canvas.drawPath(strokePath, innerStrokePaint);
        }
    }

    private void drawBackdrop(Canvas canvas, Rect bounds, boolean fallback) {
        if (fallback) {
            // Opaque tint fill (clip already applied): the
            // backdrop paints even before/without a wallpaper bitmap.
            canvas.drawRect(bounds, this.tintPaint);
        } else {
            this.source.set(Math.round((this.screenX * this.wallpaper.getWidth()) / this.screenWidth), Math.round((this.screenY * this.wallpaper.getHeight()) / this.screenHeight), Math.round(((this.screenX + bounds.width() * drawScaleX) * this.wallpaper.getWidth()) / this.screenWidth), Math.round(((this.screenY + bounds.height() * drawScaleY) * this.wallpaper.getHeight()) / this.screenHeight));
            tmpRect.set(bounds);
            canvas.drawBitmap(this.wallpaper, this.source, tmpRect, this.bitmapPaint);
            if ((this.tint >>> 24) != 0) {
                canvas.drawRect(bounds, this.tintPaint);
            }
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
