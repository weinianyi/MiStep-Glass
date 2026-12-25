package com.jiusis.mistep;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Single-Canvas push/pull corner-mask layer (1000631 refactor).
 *
 * User decision 2026-12-24: the mask covers ONLY the four corner
 * flash zones, never the whole window. The previous opaque block
 * (1000626) turned side windows into white square frames and hid
 * the app content -- that is deleted. Now: transparent body, glass
 * tint painted only in (corner square - arc) to cover black
 * wedges during motion, double stroke from the same radii array
 * (WindowGeometry, the one radius owner), no icon, no fill.
 */
final class PushCoverLayer extends View {
    static final class Block {
        final RectF rect = new RectF();
        float[] radii = new float[8];
        Drawable icon;
        boolean occupied;
        boolean clipToViewport;
    }

    private final List<Block> pool = new ArrayList<>();
    private int blockCount;
    private int clipLeft, clipTop, clipRight, clipBottom;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokeOuter = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokeInner = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final Path outerPath = new Path();
    private final Path innerPath = new Path();
    private final RectF outer = new RectF();
    private final RectF inner = new RectF();
    private final float[] innerRadii = new float[8];
    private int fillColor = 0x59cdddee; // translucent glass, never opaque
    private float strokeWidth = 2f;
    private float density = 2.75f;

    PushCoverLayer(Context context) {
        super(context);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        fill.setStyle(Paint.Style.FILL);
        strokeOuter.setStyle(Paint.Style.STROKE);
        strokeOuter.setColor(0xb3ffffff);
        strokeInner.setStyle(Paint.Style.STROKE);
        strokeInner.setColor(0x66000000);
    }

    void configure(float density, float strokeWidth, int fillColor) {
        this.density = density > 0f ? density : 2.75f;
        this.strokeWidth = Math.max(1f, strokeWidth);
        this.fillColor = fillColor;
        fill.setColor(fillColor);
    }

    void startFrame(int clipLeft, int clipTop, int clipRight, int clipBottom) {
        blockCount = 0;
        this.clipLeft = clipLeft;
        this.clipTop = clipTop;
        this.clipRight = clipRight;
        this.clipBottom = clipBottom;
    }

    /** Adds one opaque cover block. radii is the shared pure-function
     *  array; the same array clips the fill and draws both strokes. */
    void addBlock(int left, int top, int right, int bottom,
            float[] radii, Drawable icon, boolean occupied,
            boolean clipToViewport) {
        Block block;
        if (blockCount < pool.size()) {
            block = pool.get(blockCount);
        } else {
            block = new Block();
            pool.add(block);
        }
        block.rect.set(left, top, right, bottom);
        block.radii = radii != null && radii.length == 8
                ? radii : new float[8];
        block.icon = icon;
        block.occupied = occupied;
        block.clipToViewport = clipToViewport;
        blockCount++;
    }

    void commitFrame() {
        invalidate();
    }

    void clearBlocks() {
        blockCount = 0;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        for (int i = 0; i < blockCount; i++) {
            Block block = pool.get(i);
            if (block.rect.width() < 4f || block.rect.height() < 4f)
                continue;
            drawBlock(canvas, block);
        }
    }

    private void drawBlock(Canvas canvas, Block block) {
        RectF rect = block.rect;
        float[] radii = block.radii;
        canvas.save();
        if (block.clipToViewport
                && clipRight > clipLeft && clipBottom > clipTop)
            canvas.clipRect(clipLeft, clipTop, clipRight, clipBottom);
        // Four-corner mask only: paint glass tint in each corner
        // square OUTSIDE the arc (even-odd), covering the black
        // wedge flash while the window body stays transparent.
        int[][] zones = WindowGeometry.cornerMaskZones(
                Math.round(rect.left), Math.round(rect.top),
                Math.round(rect.right), Math.round(rect.bottom), radii);
        fill.setColor(fillColor);
        for (int i = 0; i < 4; i++) {
            int[] z = zones[i];
            if (z[2] - z[0] < 2 || z[3] - z[1] < 2) continue;
            clipPath.reset();
            clipPath.setFillType(Path.FillType.EVEN_ODD);
            clipPath.addRect(z[0], z[1], z[2], z[3], Path.Direction.CW);
            clipPath.addRoundRect(rect, radii, Path.Direction.CW);
            canvas.save();
            canvas.clipRect(z[0], z[1], z[2], z[3]);
            canvas.drawPath(clipPath, fill);
            canvas.restore();
        }
        canvas.restore();

        // Double stroke (user choice B): outer white highlight +
        // inner dark line, same radii array as mask/content/frame.
        strokeOuter.setStrokeWidth(strokeWidth);
        outer.set(rect);
        outer.inset(strokeWidth / 2f, strokeWidth / 2f);
        outerPath.reset();
        outerPath.addRoundRect(outer, radii, Path.Direction.CW);
        canvas.drawPath(outerPath, strokeOuter);

        strokeInner.setStrokeWidth(Math.max(1f, strokeWidth * 0.7f));
        inner.set(rect);
        inner.inset(strokeWidth * 1.2f, strokeWidth * 1.2f);
        if (inner.width() > 4f && inner.height() > 4f) {
            for (int i = 0; i < 8; i++)
                innerRadii[i] = Math.max(0f, radii[i] - strokeWidth);
            innerPath.reset();
            innerPath.addRoundRect(inner, innerRadii, Path.Direction.CW);
            canvas.drawPath(innerPath, strokeInner);
        }
    }
}
