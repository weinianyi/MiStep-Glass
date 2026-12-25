package com.jiusis.mistep;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;

import java.util.List;

/**
 * Docked narrow-strip face: app icons (+names) instead of the
 * squeezed live picture, so each hung window is recognisable.
 * Side strip stacks the current page's cells in order; top strip
 * shows the top app, or a controls thumbnail on the controls face.
 * Drawing only -- touches are arbitrated by the host root.
 */
final class DockStripView extends View {
    static final class Entry {
        final Drawable icon;
        final String label;
        final boolean still;
        final boolean empty;
        final boolean parked;
        final boolean occupied;
        /** Segment bounds in strip-local px; side entries only. */
        int segTop, segBottom;
        Entry(Drawable icon, String label, boolean still, boolean empty) {
            this(icon, label, still, empty, false, !empty);
        }
        Entry(Drawable icon, String label, boolean still, boolean empty,
                boolean parked, boolean occupied) {
            this.icon = icon; this.label = label;
            this.still = still; this.empty = empty;
            this.parked = parked; this.occupied = occupied;
        }
    }

    private final boolean horizontal;
    private final float density;
    private List<Entry> entries = java.util.Collections.emptyList();
    private boolean controlsFace;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyph = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    DockStripView(Context ctx, boolean horizontal) {
        super(ctx);
        this.horizontal = horizontal;
        density = Math.max(1f, ctx.getResources().getDisplayMetrics().density);
        // Glass-transparent like the rest of the workspace, never a
        // black strip (device screenshot: docked top strip was solid
        // near-black). Same tint family as divider/wedge buttons.
        fill.setColor(0x66CDDDEE);
        ring.setStyle(Paint.Style.STROKE);
        ring.setColor(0xCCFFFFFF);
        ring.setStrokeWidth(Math.max(1f, density));
        text.setColor(0xE6333F4D);
        text.setTextAlign(Paint.Align.CENTER);
        glyph.setColor(0xCC333F4D);
        glyph.setStrokeCap(Paint.Cap.ROUND);
    }

    List<Entry> entries() { return entries; }



    void setEntries(List<Entry> next, boolean controls) {
        entries = next == null ? java.util.Collections.emptyList() : next;
        controlsFace = controls;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float radius = Math.min(18f * density, Math.min(w, h) / 2f);
        rect.set(1f, 1f, w - 1f, h - 1f);
        canvas.drawRoundRect(rect, radius, radius, fill);
        canvas.drawRoundRect(rect, radius, radius, ring);
        if (horizontal) drawTop(canvas, w, h);
        else drawSide(canvas, w, h);
    }

    private void drawSide(Canvas canvas, float w, float h) {
        for (Entry e : entries) {
            float segH = Math.max(1, e.segBottom - e.segTop);
            float cy = e.segTop + segH / 2f;
            if (e.empty) {
                drawPlus(canvas, w / 2f, cy - 8f * density, 8f * density);
                text.setTextSize(10f * density);
                canvas.drawText("空窗", w / 2f, cy + 16f * density, text);
                continue;
            }
            float icon = Math.min(16f * density, w - 6f * density);
            // 1000506 user: no app-name label, icon only.
            float iconTop = cy - icon / 2f;
            drawIcon(canvas, e, w / 2f, cy, icon);
            if (e.still) drawStillBadge(canvas, w / 2f + icon / 2f, iconTop);
        }
    }

    private void drawTop(Canvas canvas, float w, float h) {
        float cy = h / 2f;
        if (controlsFace) {
            Entry held = entries.isEmpty() ? null : entries.get(0);
            if (held != null && held.occupied) {
                float icon = Math.min(32f * density, h - 10f * density);
                float cx = 12f * density + icon / 2f;
                drawIcon(canvas, held, cx, cy, icon);
                text.setTextSize(13f * density);
                text.setTextAlign(Paint.Align.LEFT);
                String heldLabel = (held.parked ? "已保留" : "顶窗已占用")
                        + " · 点按展开";
                canvas.drawText(ellipsize(heldLabel,
                        w - cx - icon / 2f - 70f * density),
                        cx + icon / 2f + 10f * density, cy + 5f * density, text);
                text.setTextAlign(Paint.Align.CENTER);
                return;
            }
            // Controls face: caption only, centred in the strip
            // (user: drop the four glyph circles). Tap expands back
            // to the real controls.
            text.setTextSize(12f * density);
            text.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("顶栏控件 · 点按展开", w / 2f,
                    cy + 4.5f * density, text);
            return;
        }
        Entry e = entries.isEmpty() ? null : entries.get(0);
        if (e == null || e.empty) {
            drawPlus(canvas, 30f * density, cy, 10f * density);
            text.setTextSize(12f * density);
            text.setTextAlign(Paint.Align.LEFT);
            canvas.drawText("顶窗空窗 · 点按展开添加", 52f * density,
                    cy + 4.5f * density, text);
            text.setTextAlign(Paint.Align.CENTER);
            return;
        }
        float icon = Math.min(32f * density, h - 10f * density);
        float cx = 12f * density + icon / 2f;
        drawIcon(canvas, e, cx, cy, icon);
        if (e.still) drawStillBadge(canvas, cx + icon / 2f, cy - icon / 2f);
        text.setTextSize(13f * density);
        text.setTextAlign(Paint.Align.LEFT);
        String label = e.parked ? "已保留"
                : e.still ? "已静止" : "";
        canvas.drawText(ellipsize(label, w - cx - icon / 2f - 70f * density),
                cx + icon / 2f + 10f * density, cy + 5f * density, text);
        text.setTextAlign(Paint.Align.CENTER);
    }

    private void drawIcon(Canvas canvas, Entry e, float cx, float cy, float size) {
        if (e.icon != null) {
            int half = Math.round(size / 2f);
            e.icon.setBounds(Math.round(cx) - half, Math.round(cy) - half,
                    Math.round(cx) + half, Math.round(cy) + half);
            e.icon.draw(canvas);
        } else {
            glyph.setColor(0xCC333F4D);
            glyph.setStyle(Paint.Style.STROKE);
            glyph.setStrokeWidth(Math.max(1.2f, 1.5f * density));
            canvas.drawCircle(cx, cy, size / 2f, glyph);
        }
    }

    private void drawStillBadge(Canvas canvas, float cx, float cy) {
        float r = 7f * density;
        glyph.setStyle(Paint.Style.FILL);
        glyph.setColor(0xE61E242E);
        canvas.drawCircle(cx, cy, r, glyph);
        glyph.setColor(0xFFFFFFFF);
        float bar = Math.max(1.6f * density, r * 0.22f);
        float arm = r * 0.42f;
        canvas.drawRoundRect(cx - arm, cy - arm, cx - arm + bar, cy + arm,
                bar / 2f, bar / 2f, glyph);
        canvas.drawRoundRect(cx + arm - bar, cy - arm, cx + arm, cy + arm,
                bar / 2f, bar / 2f, glyph);
    }

    private void drawPlus(Canvas canvas, float cx, float cy, float arm) {
        glyph.setColor(0xCC333F4D);
        glyph.setStyle(Paint.Style.STROKE);
        glyph.setStrokeWidth(Math.max(1.2f, 1.6f * density));
        canvas.drawLine(cx - arm, cy, cx + arm, cy, glyph);
        canvas.drawLine(cx, cy - arm, cx, cy + arm, glyph);
    }

    /** Centre label, wrapping by characters into at most maxLines. */
    private void drawLabel(Canvas canvas, String label, float cx,
            float firstBaseline, float maxWidth, int maxLines) {
        if (label == null || label.isEmpty()) return;
        String rest = label;
        float y = firstBaseline;
        for (int line = 0; line < maxLines && !rest.isEmpty(); line++) {
            int count = text.breakText(rest, true, maxWidth, null);
            if (count <= 0) count = 1;
            String part = rest.substring(0, count);
            rest = rest.substring(count);
            if (line == maxLines - 1 && !rest.isEmpty()) {
                part = ellipsize(part + rest, maxWidth);
                rest = "";
            }
            canvas.drawText(part, cx, y, text);
            y += 12f * density;
        }
    }

    private String ellipsize(String s, float maxWidth) {
        if (s == null || maxWidth <= 0) return "";
        if (text.measureText(s) <= maxWidth) return s;
        int count = text.breakText(s, true,
                Math.max(0f, maxWidth - text.measureText("…")), null);
        return s.substring(0, Math.max(0, count)) + "…";
    }
}

/**
 * Corner grab wedge: the old small wedge shape, translucent blurred-
 * looking glass (gradient tint + white ring + inner dark line, same
 * family as the workspace blocks) stuffed into the seam at the main
 * window's top corner on the side-column side. The view box bottom
 * sits above main content, so the wedge occludes zero main pixels;
 * only the arc wedge is painted, the rest of the box stays clear.
 * Three grip dots run diagonally through the seam cross
 * (user-picked face, screenshot 7129): drag outward+up to dock
 * both, inward+down / tap to restore.
 */
final class CornerGrabView extends View {
    private final float density;
    private boolean mainOnRight = true;
    private boolean docked;
    private boolean pressed;
    // Seam-local geometry: main corner inside the view box, so the
    // painted wedge fills only the gap cross + rounded-corner
    // cutout and never rises above the seam top edge.
    private float cornerLocalX = -1f;
    private float mainTopLocalY = -1f;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyph = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path wedge = new Path();
    private final Path head = new Path();

    CornerGrabView(Context ctx) {
        super(ctx);
        density = Math.max(1f, ctx.getResources().getDisplayMetrics().density);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeJoin(Paint.Join.ROUND);
        glyph.setColor(0xCC333F4D);
        glyph.setStrokeCap(Paint.Cap.ROUND);
        glyph.setStrokeJoin(Paint.Join.ROUND);
        setContentDescription("推拉抓角：斜向外上拉开大屏，斜向内下拉恢复，点按切换");
    }

    void setState(boolean right, boolean isDocked, boolean isPressed) {
        if (mainOnRight == right && docked == isDocked && pressed == isPressed) return;
        mainOnRight = right; docked = isDocked; pressed = isPressed;
        invalidate();
    }

    void setSeamGeometry(float cornerX, float mainTopY) {
        if (Math.abs(cornerLocalX - cornerX) < 0.5f
                && Math.abs(mainTopLocalY - mainTopY) < 0.5f) return;
        cornerLocalX = cornerX; mainTopLocalY = mainTopY;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float scale = pressed ? 0.94f : 1f;
        canvas.save();
        canvas.scale(scale, scale, w / 2f, h / 2f);
        float inset = Math.max(1f, 0.7f * density);
        // Seam wedge filling the actual gap cross: top edge flush
        // with the seam top (panel/strip bottom, never higher),
        // side edge flush with the side column, and a concave arc
        // below main-top hugging the main rounded corner. Only
        // gap + corner-cutout pixels are painted; main content
        // inside the rounded rect stays uncovered. Mirrored with
        // the side column. Same glass as the side divider button.
        float seamX = mainOnRight ? inset : w - inset;
        float farX = mainOnRight ? w - inset : inset;
        float cornerX = cornerLocalX >= 0f ? cornerLocalX
                : (mainOnRight ? w * 0.62f : w * 0.38f);
        float mainTopY = mainTopLocalY >= 0f ? mainTopLocalY : h * 0.4f;
        wedge.reset();
        // Soft glass wedge stuffed into the seam gap: straight
        // top/seam edges (right-angle side), concave arc hugging
        // the main rounded corner, outer top corner rounded and
        // the arc ending partway down the seam so there is no
        // sharp spike (user: old wedge looked ugly). No stark
        // white outline; a faint ring + soft shadow only.
        float outerR = Math.min(10f * density,
                Math.abs(farX - seamX) * 0.35f);
        float arcEndY = mainTopY + (h - mainTopY) * 0.52f;
        wedge.moveTo(seamX, inset);
        wedge.lineTo(farX - Math.signum(farX - seamX) * outerR, inset);
        wedge.quadTo(farX, inset, farX, inset + outerR);
        wedge.lineTo(farX, mainTopY);
        wedge.lineTo(cornerX, mainTopY);
        wedge.quadTo(cornerX, arcEndY, seamX, arcEndY);
        wedge.close();
        fill.setShader(null);
        fill.setColor(0x2E3D5A78);
        canvas.save();
        canvas.translate(0f, 1.2f * density);
        canvas.drawPath(wedge, fill);
        canvas.restore();
        fill.setShader(new android.graphics.LinearGradient(0, 0, w, h,
                pressed ? 0xF0A9C6E4 : 0xE6F2F8FF,
                pressed ? 0xD98FB4D6 : 0xCCB9D2E8,
                android.graphics.Shader.TileMode.CLAMP));
        canvas.drawPath(wedge, fill);
        fill.setShader(null);
        ring.setColor(0x99FFFFFF);
        ring.setStrokeWidth(Math.max(0.8f, 0.55f * density));
        canvas.drawPath(wedge, ring);
        // User-picked face (screenshot 7129): three grip dots on
        // the inward+down diagonal, pulled close to the concave
        // arc so the row hugs the rounded corner: first dot near
        // the seam/top, last dot just inside the arc at main-top
        // level by the main corner. Mirrored with the side
        // column; clamped inside the box, never above seam top
        // and never over main content.
        float inDir = mainOnRight ? 1f : -1f;
        float seamWidth = Math.abs(cornerX - seamX);
        float dotR = Math.max(1.3f * density,
                Math.min(1.9f * density, seamWidth * 0.16f));
        glyph.setStyle(Paint.Style.FILL);
        glyph.setColor(0xFF2F4A66);
        for (int i = 0; i < 3; i++) {
            float t = i / 2f;
            float cx = seamX + inDir * seamWidth * (0.30f + 0.46f * t);
            float cy = inset + (mainTopY - inset) * (0.34f + 0.52f * t);
            cx = Math.max(dotR + inset, Math.min(w - dotR - inset, cx));
            cy = Math.max(dotR + inset, Math.min(h - dotR - inset, cy));
            canvas.drawCircle(cx, cy, dotR, glyph);
        }
        canvas.restore();
    }
}
