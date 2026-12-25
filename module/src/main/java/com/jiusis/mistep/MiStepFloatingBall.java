package com.jiusis.mistep;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 1000430 floating ball: glass disc with two small metric lines
 * (memory / network / approx power / temperature, rotating every
 * 3s unless a fixed pair is chosen). Sampling runs only while the
 * ball is shown inside the workspace; detach / hide stops it, so
 * outside the workspace there is zero sampling cost. Touch handling
 * (tap / drag / long-press) lives in MiStepHost, which owns the
 * workspace touch region; this view only renders.
 */
final class MiStepFloatingBall extends View {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Map<String, String> values = new HashMap<>();
    private final long[] netState = {-1L, 0L};
    private int metricsMode = FloatingBallPolicy.METRICS_ROTATE;
    private long tick;
    private boolean sampling;
    private boolean pressedVisual;
    private boolean closeArmed;
    /** -1 left edge, +1 right edge, 0 not half-hidden (1000431). */
    private int halfHiddenSide;

    private final Runnable sampler = new Runnable() {
        @Override public void run() {
            if (!sampling) return;
            if (!isShown()) { sampling = false; return; }
            Set<String> want = new HashSet<>();
            want.add("memory");
            want.add("network");
            want.add("power");
            want.add("temperature");
            values.putAll(MiStepBarCustom.sampleMetricValues(
                    getContext(), want, netState));
            tick++;
            invalidate();
            // One sample per rotation step: no faster cadence, the
            // ball must not raise workspace power draw.
            main.postDelayed(this, FloatingBallPolicy.METRIC_ROTATE_MS);
        }
    };

    MiStepFloatingBall(Context context) {
        super(context);
        setClickable(true);
        setLongClickable(true);
        setContentDescription("悬浮球工具栏，点按展开工具，长按打开菜单，可拖动");
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    void setMetricsMode(int mode) {
        metricsMode = mode;
        tick = 0;
        invalidate();
    }

    void setHalfHiddenSide(int side) {
        if (halfHiddenSide == side) return;
        halfHiddenSide = side;
        invalidate();
    }

    void setPressedVisual(boolean pressed) {
        if (pressedVisual == pressed) return;
        pressedVisual = pressed;
        invalidate();
    }

    /** Dragging over the x zone: ball turns warning-red. */
    void setCloseArmed(boolean armed) {
        if (closeArmed == armed) return;
        closeArmed = armed;
        invalidate();
    }

    private void updateSampling() {
        boolean want = isShown();
        if (want == sampling) return;
        sampling = want;
        if (sampling) main.post(sampler);
        else main.removeCallbacks(sampler);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        post(this::updateSampling);
    }

    @Override protected void onDetachedFromWindow() {
        sampling = false;
        main.removeCallbacks(sampler);
        super.onDetachedFromWindow();
    }

    @Override protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);
        post(this::updateSampling);
    }

    private String line(String id) {
        String value = values.get(id);
        if (value == null) value = "--";
        switch (id) {
            case "memory": return "内存 " + value;
            case "network": return value;
            case "power": return value;
            case "temperature": return value;
            default: return value;
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f, cy = h / 2f;
        float r = Math.min(w, h) / 2f - 1f;
        float density = getResources().getDisplayMetrics().density;
        // Glass disc: same tint family as the pill, double stroke
        // (outer white highlight + inner dark hairline) so it reads
        // on light and dark content alike.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(closeArmed ? 0xd9c0392b
                : pressedVisual ? 0x8c2f3542 : 0x732f3542);
        canvas.drawCircle(cx, cy, r, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, 0.75f * density));
        paint.setColor(0xb3ffffff);
        canvas.drawCircle(cx, cy, r - paint.getStrokeWidth() / 2f, paint);
        paint.setColor(0x40000000);
        canvas.drawCircle(cx, cy, r - Math.max(1.5f, density), paint);
        paint.setStyle(Paint.Style.FILL);
        // Two metric lines, shrunk to fit the disc chord.
        String[] pair = FloatingBallPolicy.metricPair(metricsMode, tick);
        paint.setColor(0xffffffff);
        paint.setTypeface(Typeface.create("sans-serif-medium", 0));
        paint.setTextAlign(Paint.Align.CENTER);
        // Half-hidden: shift text inward and cap width so both
        // metric lines stay fully on-screen (1000431).
        // 1000441: font follows ball size (radius-proportional,
        // clamped), so a smaller ball shrinks its metric lines
        // instead of clipping them at the disc chord.
        float textCx = cx - halfHiddenSide * r * 0.21f;
        float maxWidth = halfHiddenSide != 0
                ? r * 1.36f : r * 1.55f;
        for (int i = 0; i < 2; i++) {
            String text = line(pair[i]);
            float size = Math.max(6f * density,
                    Math.min(13f * density, r * 0.375f));
            paint.setTextSize(size);
            float measured = paint.measureText(text);
            if (measured > maxWidth && measured > 0)
                paint.setTextSize(Math.max(6f * density,
                        size * maxWidth / measured));
            float y = cy + (i == 0 ? -0.14f : 0.30f) * r
                    + paint.getTextSize() * 0.35f;
            canvas.drawText(text, textCx, y, paint);
        }
        paint.setTextAlign(Paint.Align.LEFT);
    }
}
