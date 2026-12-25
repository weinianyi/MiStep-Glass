package com.jiusis.mistep;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** 1000458 push/pull key: a small pill squeezed into the seam
 *  between main and side windows. Its width never exceeds the
 *  seam gap, so it cannot overlap either window; the host
 *  re-centres it on the seam after every layout move. */
final class PushPullKeyView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean pushLeft = true;
    private boolean canPush = true, canPull;
    private boolean dark;

    PushPullKeyView(Context context) {
        super(context);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setContentDescription("推拉键，横向拖动推拉窗口");
    }

    void setState(boolean pushLeft, boolean canPush, boolean canPull,
            boolean dark) {
        if (this.pushLeft == pushLeft && this.canPush == canPush
                && this.canPull == canPull && this.dark == dark) return;
        this.pushLeft = pushLeft;
        this.canPush = canPush;
        this.canPull = canPull;
        this.dark = dark;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w < 3f || h < 12f) return;
        float r = w / 2f;
        // 1000490: dark dual-contrast scheme only at the
        // fullscreen notch (user: invisible on fullscreen
        // white there; other notches keep the original light
        // tone, more harmonious against the glass seam).
        // Geometry, seam fit and touch strip are unchanged.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(dark ? 0x99141820 : 0x59ffffff);
        canvas.drawRoundRect(0f, 0f, w, h, r, r, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, w * 0.09f));
        paint.setColor(dark ? 0xe6ffffff : 0xb3ffffff);
        float inset = paint.getStrokeWidth() / 2f;
        canvas.drawRoundRect(inset, inset, w - inset, h - inset, r, r, paint);
        // Chevrons: bright toward the push direction while a
        // further notch exists, dim toward pull; both lit mid-way.
        float cx = w / 2f, cy = h / 2f;
        float arm = Math.max(2f, w * 0.26f);
        float spread = Math.max(3f, h * 0.10f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(Math.max(1.2f, w * 0.13f));
        drawChevron(canvas, cx, cy - spread, arm, pushLeft, canPush);
        drawChevron(canvas, cx, cy + spread, arm, !pushLeft, canPull);
    }

    private void drawChevron(Canvas canvas, float cx, float cy,
            float arm, boolean left, boolean lit) {
        paint.setColor(lit ? 0xffffffff : (dark ? 0x99ffffff : 0x66ffffff));
        float tipX = cx + (left ? -arm : arm);
        float backX = cx + (left ? arm : -arm);
        canvas.drawLine(backX, cy - arm, tipX, cy, paint);
        canvas.drawLine(tipX, cy, backX, cy + arm, paint);
    }
}
