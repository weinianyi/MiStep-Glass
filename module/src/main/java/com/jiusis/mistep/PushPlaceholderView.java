package com.jiusis.mistep;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;

/**
 * 1000482 push/pull placeholder: ONE synthetic layer per side
 * cell (glass + icon + label + double stroke + anti-clip wedge)
 * drawn from a single float rect + frozen radii, so the motion
 * frame has exactly one geometry to move. The real task surface
 * is faded out and SF-hidden for the episode; this view is the
 * only thing that follows the finger, which removes the
 * content/border/backing three-geometry corner jitter the user
 * reported (not a frame-rate problem). No plus sign: an occupied
 * cell must never read as empty mid-push.
 */
final class PushPlaceholderView extends View {
    private final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokeOuter = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokeInner = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wedgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bitmapPaint = new Paint(
            Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path clipPath = new Path();
    private final Path outerPath = new Path();
    private final Path innerPath = new Path();
    private final Path tipPath = new Path();
    private final RectF rect = new RectF();
    private final RectF outer = new RectF();
    private final RectF inner = new RectF();
    private final float[] innerRadii = new float[8];
    // 1000492: hardware-layer cache. The placeholder is sized
    // once at its gesture-start cell and moved by translation+
    // scale only, so the rounded clip/strokes/icon rasterise
    // ONCE and the GPU transforms the texture per frame.
    // Before, place() invalidated the union rect every motion
    // frame and onDraw re-ran clipPath(roundRect)+wallpaper
    // bitmap+two stroke paths per cell -- square radii took
    // the cheap path in the compositor and felt smooth,
    // rounded radii flashed at the four corners (user
    // 2026-12-23). Square radii additionally skip every
    // round-rect path in onDraw.
    private int baseW, baseH;
    private boolean square;
    private String shownLabel;
    private float shownLabelWidth = -1f;
    private float[] radii = new float[8];
    // 1000624: visual radius constant = bound default radii;
    // local radii counter the uniform transform scale.
    private final float[] effRadii = new float[8];
    private float lastScale = 1f;
    private int wedgeMask;
    private Drawable icon;
    private Bitmap snapshot;
    private String label = "";
    private float strokeWidth = 2f;
    private float density = 2.75f;

    PushPlaceholderView(Context ctx) {
        super(ctx);
        setClickable(false);
        setFocusable(false);
        tint.setStyle(Paint.Style.FILL);
        tint.setColor(HyperOsStyle.tintArgb(
                RenderGeometry.CELL_TINT, RenderGeometry.CELL_ALPHA));
        strokeOuter.setStyle(Paint.Style.STROKE);
        strokeOuter.setColor(0xb3ffffff);
        strokeInner.setStyle(Paint.Style.STROKE);
        strokeInner.setColor(0x66000000);
        wedgePaint.setStyle(Paint.Style.FILL);
        wedgePaint.setColor(HyperOsStyle.tintArgb(
                RenderGeometry.MAIN_TINT, RenderGeometry.GLOBAL_ALPHA));
        text.setColor(RenderGeometry.PLUS);
        text.setTextAlign(Paint.Align.CENTER);
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    /** 1000493: snapshot placeholder (user scheme for push/pull
     *  and drag-swap): the cached app frame is drawn into the
     *  same single synthetic layer, per-corner radii clip it,
     *  name pill at the bottom. Null snapshot = icon fallback.
     *  The bitmap is cache-owned; never recycled here. */
    void bind(Drawable icon, String label, float[] frozenRadii,
            int wedgeMask, float strokeWidth, float density,
            Bitmap snapshot) {
        this.icon = icon;
        this.label = label == null ? "" : label;
        this.radii = frozenRadii != null && frozenRadii.length == 8
                ? frozenRadii.clone() : new float[8];
        this.wedgeMask = wedgeMask;
        this.strokeWidth = Math.max(1f, strokeWidth);
        this.density = density > 0f ? density : 2.75f;
        this.snapshot = snapshot != null && !snapshot.isRecycled()
                ? snapshot : null;
        System.arraycopy(this.radii,0,effRadii,0,8);
        lastScale = 1f;
        square = true;
        for (float r : this.radii) if (r > 0.5f) square = false;
        shownLabel = null;
        shownLabelWidth = -1f;
        invalidate();
    }

    /** Move to the cell rect (root coords). One float rect is the
     *  whole geometry: clip, glass, icon, label and both strokes
     *  derive from it in onDraw. */
    /** Host sizes the view to the first (gesture-start) cell;
     *  later places are pure GPU transform, no redraw. */
    void place(float left, float top, float right, float bottom) {
        if (baseW <= 0 || baseH <= 0) {
            baseW = Math.max(1, Math.round(right - left));
            baseH = Math.max(1, Math.round(bottom - top));
            rect.set(0f, 0f, baseW, baseH);
        }
        // 1000498 user: uniform scale only, radii frozen.
        // Independent X/Y scale turned the frozen arcs into
        // ellipses that changed shape every motion frame.
        float scale = Math.min((right - left) / baseW,
                (bottom - top) / baseH);
        setPivotX(0f);
        setPivotY(0f);
        setTranslationX(left + ((right - left) - baseW * scale) / 2f);
        setTranslationY(top + ((bottom - top) - baseH * scale) / 2f);
        setScaleX(scale);
        setScaleY(scale);
        if (Math.abs(scale - lastScale) > 0.02f && scale > 0.01f) {
            lastScale = scale;
            for (int i = 0; i < 8; i++)
                effRadii[i] = Math.min(radii[i] / scale,
                        0.40f * baseW);
            invalidate();
        }
    }

    /** 1000493 settle sync: frozen gesture-start radii can
     *  differ from settle radii at a notch crossing (anti-clip
     *  mask moves cells). Rebind once before fade-in so
     *  placeholder/content/frame share one radii set in the
     *  same frame; HW layer redraws once, not per frame. */

    // 1000498: no setRadii -- radii are bound once and
    // scale naturally with the uniform transform.

    void clearRect() {
        rect.setEmpty();
        baseW = 0;
        baseH = 0;
        icon = null;
        snapshot = null;
        label = "";
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (rect.isEmpty() || rect.width() < 8f || rect.height() < 8f)
            return;
        canvas.save();
        if (square) {
            // 1000492 square fast path: no round-rect clip.
            canvas.clipRect(rect);
        } else {
            clipPath.reset();
            clipPath.addRoundRect(rect, effRadii, Path.Direction.CW);
            canvas.clipPath(clipPath);
        }
        // Glass: translucent tint over the global backdrop,
        // which already paints the exact wallpaper composite
        // under every side cell. Re-sampling the wallpaper
        // bitmap here cost a full bitmap draw per cell per
        // frame and could band against the backdrop.
        if (snapshot != null) {
            canvas.drawBitmap(snapshot, null, rect, bitmapPaint);
        } else {
            canvas.drawRect(rect, tint);
        }
        // Icon + label, centred; sized off the smaller cell axis
        // so six-cell and two-big notches both read cleanly.
        float cx = rect.centerX();
        float cy = rect.centerY();
        if (snapshot != null) {
            // 1000506 user: no app-name label, snapshot only.
            canvas.restore();
            drawWedges(canvas);
            drawStrokes(canvas);
            return;
        }
        float iconSize = Math.min(rect.width(), rect.height()) * 0.34f;
        iconSize = Math.max(24f * density / 2.75f,
                Math.min(iconSize, 72f * density / 2.75f));
        if (icon != null) {
            int half = Math.round(iconSize / 2f);
            icon.setBounds(Math.round(cx) - half,
                    Math.round(cy) - half,
                    Math.round(cx) + half,
                    Math.round(cy) + half);
            icon.draw(canvas);
        }
        // 1000506 user: no app-name label, icon only.
        canvas.restore();
        // Anti-clip wedge: the masked screen corner tip outside
        // the floored arc, painted in the same layer (never a
        // second drawable with its own geometry).
        drawWedges(canvas);
        drawStrokes(canvas);
    }

    private void drawStrokes(Canvas canvas) {
        // Double stroke on the same radii: outer highlight inset
        // half a stroke, inner dark line inside it.
        // 1000491: per-corner radii, same array as the clip.
        // The old uniform radii[0] stroke disagreed with the
        // floored anti-clip corner (and with the frame that
        // returns at settle), so that corner jumped between
        // square and rounded across a push/pull episode.
        strokeOuter.setStrokeWidth(strokeWidth);
        outer.set(rect);
        outer.inset(strokeWidth / 2f, strokeWidth / 2f);
        if (square) {
            canvas.drawRect(outer, strokeOuter);
        } else {
            outerPath.reset();
            outerPath.addRoundRect(outer, effRadii, Path.Direction.CW);
            canvas.drawPath(outerPath, strokeOuter);
        }
        strokeInner.setStrokeWidth(Math.max(1f, strokeWidth * 0.7f));
        inner.set(rect);
        inner.inset(strokeWidth * 1.2f, strokeWidth * 1.2f);
        if (inner.width() > 4f && inner.height() > 4f) {
            if (square) {
                canvas.drawRect(inner, strokeInner);
            } else {
                for (int i = 0; i < 8; i++)
                    innerRadii[i] = Math.max(0f, effRadii[i] - strokeWidth);
                innerPath.reset();
                innerPath.addRoundRect(inner, innerRadii,
                        Path.Direction.CW);
                canvas.drawPath(innerPath, strokeInner);
            }
        }
    }

    private void drawWedges(Canvas canvas) {
        if (wedgeMask == 0 || square) return;
        // Corner order in radii: TL, TR, BR, BL (x,y pairs).
        int[] masks = {RenderGeometry.CORNER_TL,
                RenderGeometry.CORNER_TR, RenderGeometry.CORNER_BR,
                RenderGeometry.CORNER_BL};
        float[][] corners = {
                {rect.left, rect.top}, {rect.right, rect.top},
                {rect.right, rect.bottom}, {rect.left, rect.bottom}};
        for (int i = 0; i < 4; i++) {
            if ((wedgeMask & masks[i]) == 0) continue;
            float r = Math.max(effRadii[i * 2], effRadii[i * 2 + 1]);
            if (r <= 1f) continue;
            float cx = corners[i][0], cy = corners[i][1];
            float dx = (i == 0 || i == 3) ? r : -r;
            float dy = (i == 0 || i == 1) ? r : -r;
            tipPath.reset();
            tipPath.moveTo(cx, cy);
            tipPath.lineTo(cx + dx, cy);
            tipPath.quadTo(cx, cy, cx, cy + dy);
            tipPath.close();
            canvas.drawPath(tipPath, wedgePaint);
        }
    }

    private String ellipsize(String value, float maxWidth) {
        if (text.measureText(value) <= maxWidth) return value;
        String suffix = "…";
        int end = value.length();
        while (end > 1 && text.measureText(
                value.substring(0, end) + suffix) > maxWidth) end--;
        return value.substring(0, end) + suffix;
    }
}
