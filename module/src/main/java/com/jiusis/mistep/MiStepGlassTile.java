package com.jiusis.mistep;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * Top-panel tiles in the render style: thin white line icon on a translucent
 * glass circle (blue glass when on, grey glass when off), same visual
 * language as the bottom pill icons. Replaces the coarse native QS tile
 * artwork; click actions and state observation are unchanged.
 */
final class MiStepGlassTile extends View {
    static final int WIFI = 0, CELL = 1, BT = 2, VPN = 3, PAY = 4, SCAN = 5, TRANSIT = 6;

    private final int kind;
    private final String label;
    private final boolean iconOnly;
    /** Frameless style: glyph (and label) only, no glass circle.
     *  State reads from ink colour instead of the circle fill. */
    private final boolean bare;
    private boolean active;
    /** Optional circle cap in dp (codes group): icon stops growing
     *  with the widget so the label stays visible under it. */
    private float maxCircleDp;
    private float fontScale = 1f;

    void setMaxCircleDp(float dp) { maxCircleDp = dp; invalidate(); }
    void setFontScale(float scale) { fontScale = scale; invalidate(); }
    private int ink = 0xffffffff;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();
    private static final float[][] FINDERS = {{4f, 4f}, {14.5f, 4f}, {4f, 14.5f}};
    private static final float[][] MODULES_DENSE = {{12, 12}, {15, 12}, {18, 12}, {12, 15},
            {18, 15}, {15, 18}, {18, 18}, {12, 18}, {15, 15}};
    private static final float[][] MODULES = {{12, 12}, {18, 12}, {15, 15}, {12, 18}, {18, 18}};

    MiStepGlassTile(Context context, int kind, String label, boolean iconOnly, Runnable action) {
        this(context, kind, label, iconOnly, action, false);
    }

    MiStepGlassTile(Context context, int kind, String label, boolean iconOnly,
            Runnable action, boolean bare) {
        super(context);
        this.kind = kind;
        this.label = label;
        this.iconOnly = iconOnly;
        this.bare = bare;
        setClickable(true);
        setFocusable(true);
        setContentDescription(label);
        setOnClickListener(v -> action.run());
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        text.setTextAlign(Paint.Align.CENTER);
    }

    void setActive(boolean value) {
        if (active == value) return;
        active = value;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        float labelH = iconOnly ? 0f : Math.min(h * 0.30f,
                HyperOsStyle.dp(getContext(), 16f) * fontScale);
        float d = Math.min(w, h - labelH) * 0.94f;
        if (maxCircleDp > 0f)
            d = Math.min(d, Math.min(
                    HyperOsStyle.dp(getContext(), maxCircleDp),
                    Math.min(w, h) * 0.72f));
        float cx = w / 2f;
        // Icon + label centred as one group: label sits directly
        // under the circle instead of pinned to the tile bottom.
        float groupTop = Math.max(0f, (h - d - labelH) / 2f);
        float cy = groupTop + d / 2f;
        if (!bare) {
            // Glass circle: blue when on, grey when off, white hairline rim.
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(active ? 0x8c2e7cf6 : 0x668a97a5);
            canvas.drawCircle(cx, cy, d / 2f, fill);
            line.setColor(0x8cffffff);
            line.setStrokeWidth(Math.max(1f, d * 0.022f));
            canvas.drawCircle(cx, cy, d / 2f - line.getStrokeWidth() / 2f, line);
        }
        // Thin line icon in a 24-unit box, like the pill icons. Bare
        // tiles have no dark circle to carry a white glyph, so ink
        // follows the theme: accent when a switch is on, muted when
        // off, primary for the stateless code glyphs. The glyph also
        // grows into the space the circle used to frame.
        ink = !bare ? 0xffffffff
                : active ? HyperOsStyle.CONTROL_ACCENT
                : kind >= PAY ? HyperOsStyle.textPrimary(getContext())
                : HyperOsStyle.textSecondary(getContext());
        float size = bare ? Math.min(w, h - labelH) * 0.80f : d * 0.56f;
        int save = canvas.save();
        canvas.translate(cx - size / 2f, cy - size / 2f);
        canvas.scale(size / 24f, size / 24f);
        line.setColor(ink);
        line.setStrokeWidth(1.6f);
        drawIcon(canvas);
        canvas.restoreToCount(save);
        if (!iconOnly) {
            text.setColor(HyperOsStyle.textPrimary(getContext()));
            text.setTextSize(Math.min(labelH * 0.82f,
                    HyperOsStyle.dp(getContext(), 11f) * fontScale));
            canvas.drawText(label, cx, groupTop + d + labelH * 0.82f, text);
        }
    }

    private void drawIcon(Canvas c) {
        switch (kind) {
            case WIFI: {
                rect.set(3, 5, 21, 21); c.drawArc(rect, 215, 110, false, line);
                rect.set(6.2f, 8.2f, 17.8f, 19.8f); c.drawArc(rect, 215, 110, false, line);
                rect.set(9.2f, 11.2f, 14.8f, 16.8f); c.drawArc(rect, 215, 110, false, line);
                fill.setColor(ink);
                c.drawCircle(12, 18.6f, 1.25f, fill);
                break;
            }
            case CELL: {
                for (int i = 0; i < 4; i++) {
                    float x = 5.5f + i * 4.3f;
                    c.drawLine(x, 19.5f, x, 15.5f - i * 3.4f, line);
                }
                break;
            }
            case BT: {
                // Standard Bluetooth rune (feather geometry): vertical spine
                // with two right-pointing triangles and crossing diagonals.
                // The old path drew a left spine with a bowtie, unreadable.
                Path p = path; p.reset();
                p.moveTo(7.5f, 7.5f); p.lineTo(16.5f, 16.5f); p.lineTo(12, 21.5f);
                p.lineTo(12, 2.5f); p.lineTo(16.5f, 7.5f); p.lineTo(7.5f, 16.5f);
                c.drawPath(p, line);
                break;
            }
            case VPN: {
                c.drawCircle(9, 15, 4.6f, line);
                c.drawLine(12.4f, 11.6f, 19.5f, 4.5f, line);
                c.drawLine(16.4f, 7.6f, 19.2f, 10.4f, line);
                c.drawLine(13.8f, 10.2f, 16.2f, 12.6f, line);
                break;
            }
            case PAY: {
                drawQr(c, false);
                break;
            }
            case SCAN: {
                Path p = path; p.reset();
                p.moveTo(4, 8); p.lineTo(4, 5.5f); p.quadTo(4, 4, 5.5f, 4); p.lineTo(8, 4);
                p.moveTo(16, 4); p.lineTo(18.5f, 4); p.quadTo(20, 4, 20, 5.5f); p.lineTo(20, 8);
                p.moveTo(20, 16); p.lineTo(20, 18.5f); p.quadTo(20, 20, 18.5f, 20); p.lineTo(16, 20);
                p.moveTo(8, 20); p.lineTo(5.5f, 20); p.quadTo(4, 20, 4, 18.5f); p.lineTo(4, 16);
                c.drawPath(p, line);
                c.drawLine(7, 12, 17, 12, line);
                break;
            }
            default: { // TRANSIT: QR code, denser module pattern than PAY
                drawQr(c, true);
                break;
            }
        }
    }

    /**
     * QR code glyph: three finder squares (rounded outline + filled core)
     * at top-left/top-right/bottom-left plus a module dot field bottom-right.
     * Replaces the old card outline that rendered as a solid white block.
     */
    private void drawQr(Canvas c, boolean dense) {
        for (float[] f : FINDERS) {
            rect.set(f[0], f[1], f[0] + 5.5f, f[1] + 5.5f);
            c.drawRoundRect(rect, 1.4f, 1.4f, line);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(ink);
            rect.set(f[0] + 1.9f, f[1] + 1.9f, f[0] + 3.6f, f[1] + 3.6f);
            c.drawRoundRect(rect, 0.5f, 0.5f, fill);
        }
        // Module dots in the remaining field (deterministic pattern).
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(ink);
        for (float[] m : dense ? MODULES_DENSE : MODULES) {
            rect.set(m[0], m[1], m[0] + 2f, m[1] + 2f);
            c.drawRoundRect(rect, 0.4f, 0.4f, fill);
        }
        // Timing dots between finders.
        c.drawCircle(12, 6.75f, 0.8f, fill);
        c.drawCircle(6.75f, 12, 0.8f, fill);
    }
}
