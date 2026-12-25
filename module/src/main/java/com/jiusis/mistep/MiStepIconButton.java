package com.jiusis.mistep;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;

/** Toolbar icons keep their touch target without painting a button plate. */
final class MiStepIconButton extends View {
    static final int SETTINGS = 0, EXIT = 1, PREVIOUS = 2, NEXT = 3, CLIPBOARD = 4,
            TORCH = 5, SCREENSHOT = 6, RECORD = 7, CLEAR = 8, DELETE = 9, CLOSE = 10,
            TOOLS = 11, PORTRAIT_TASK = 12,
            // v1.0.41 bottom-bar library glyphs.
            SWAP_SIDE = 13, NOTE = 14, SEARCH = 15, RINGER = 16, DARK = 17,
            CALCULATOR = 18, MIC = 19, TIMER = 20, NAV_BACK = 21, NAV_HOME = 22,
            NAV_RECENTS = 23, DND = 24, CAST = 25, LOCK = 26, APP = 27,
            SHORTCUT = 28, PLUS = 29,
            QR = 30, RULER = 32, NETWORK = 36,
            // 1000443: todo/timer = small alarm clock.
            ALARM = 37;
    private final int icon;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private boolean exitLeft;
    private boolean whiteIcon;
    private int iconColorOverride; // 0 = follow whiteIcon/system
    private android.graphics.drawable.Drawable appIcon;

    MiStepIconButton(Context context, int icon, String description) {
        super(context);
        this.icon = icon;
        paint.setColor(HyperOsStyle.textPrimary(context));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        setBackground(null);
        setClickable(true);
        setFocusable(true);
        setContentDescription(description);
    }

    /** Bottom pill sits on dark glass: white thin icons like the render. */
    void setWhiteIcon(boolean white) { whiteIcon = white; invalidate(); }

    /** 1000431 capsule theme: explicit glyph colour. */
    void setIconColor(int color) {
        iconColorOverride = color;
        whiteIcon = color == 0xffffffff;
        invalidate();
    }

    /** Custom-app tool: real app icon instead of a glyph. */
    void setAppIcon(android.graphics.drawable.Drawable icon) {
        appIcon = icon;
        invalidate();
    }

    static int iconForTool(String toolId) {
        if (toolId == null) return APP;
        if (toolId.startsWith("app:")) return APP;
        if (toolId.startsWith("shortcut:")) return SHORTCUT;
        switch (toolId) {
            case "exit": return EXIT;
            case "settings": return SETTINGS;
            case "clipboard": return CLIPBOARD;
            case "prev": return PREVIOUS;
            case "next": return NEXT;
            case "torch": return TORCH;
            case "shot": return SCREENSHOT;
            case "record": return RECORD;
            case "swap_side": return SWAP_SIDE;
            case "note": return NOTE;
            case "app_search": return SEARCH;
            case "ringer": return RINGER;
            case "dark_mode": return DARK;
            case "calculator": return CALCULATOR;
            case "recorder": return MIC;
            case "timer": return TIMER;
            case "nav_back": return NAV_BACK;
            case "nav_home": return NAV_HOME;
            case "nav_recents": return NAV_RECENTS;
            case "dnd": return DND;
            case "cast": return CAST;
            case "lock_screen": return LOCK;
            case "custom_shortcut": return SHORTCUT;
            case "clip_history": return CLIPBOARD;
            case "todo_timer": return ALARM;
            case "qr_generate": return QR;
            case "measure_tools": return RULER;
            case "network_tools": return NETWORK;
            default: return APP;
        }
    }

    void setExitLeft(boolean left) {
        exitLeft = left;
        setContentDescription(left ? "退出 Mi Step，方向朝左上" : "退出 Mi Step，方向朝右上");
        invalidate();
    }

    @Override public void setPressed(boolean pressed) {
        super.setPressed(pressed);
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (isPressed()) {
            // Press feedback centred on the icon (v1.0.31): host-mapped
            // pill taps show exactly which icon is being hit.
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(iconColorOverride != 0
                    ? (iconColorOverride & 0xffffff) | 0x33000000
                    : whiteIcon ? 0x33ffffff : 0x22000000);
            float r = Math.min(getWidth(), getHeight()) * 0.42f;
            canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, r, paint);
        }
        if (appIcon != null) {
            float iconSize = Math.min(HyperOsStyle.dp(getContext(), 22f),
                    Math.min(getWidth(), getHeight()) * .8f);
            int left = Math.round((getWidth() - iconSize) / 2f);
            int top = Math.round((getHeight() - iconSize) / 2f);
            appIcon.setBounds(left, top, left + Math.round(iconSize),
                    top + Math.round(iconSize));
            appIcon.draw(canvas);
            return;
        }
        int save = canvas.save();
        float size = Math.min(HyperOsStyle.dp(getContext(), whiteIcon ? 20f : 23f), Math.min(getWidth(), getHeight()) * .84f);
        canvas.translate((getWidth() - size) / 2f, (getHeight() - size) / 2f);
        canvas.scale(size / 24f, size / 24f);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(iconColorOverride != 0 ? iconColorOverride
                : whiteIcon ? 0xffffffff
                : HyperOsStyle.textPrimary(getContext()));
        paint.setStrokeWidth(whiteIcon ? 1.5f : 1.8f);
        if (icon == TOOLS) {
            for (int row = 0; row < 2; row++) for (int column = 0; column < 2; column++) {
                float x = 4f + column * 9f, y = 4f + row * 9f;
                canvas.drawRoundRect(x, y, x + 6f, y + 6f, 1f, 1f, paint);
            }
        } else if (icon == PORTRAIT_TASK) {
            canvas.drawRoundRect(6, 2.5f, 18, 21.5f, 1.5f, 1.5f, paint);
            canvas.drawLine(10, 18.5f, 14, 18.5f, paint);
        } else if (icon == CLIPBOARD) {
            // A folded page and a small clamp, all at the same light stroke weight.
            Path page = path; page.reset();
            page.moveTo(8, 4); page.lineTo(5.5f, 4); page.quadTo(4, 4, 4, 5.5f);
            page.lineTo(4, 20); page.quadTo(4, 21.5f, 5.5f, 21.5f);
            page.lineTo(18.5f, 21.5f); page.quadTo(20, 21.5f, 20, 20);
            page.lineTo(20, 5.5f); page.quadTo(20, 4, 18.5f, 4); page.lineTo(16, 4);
            canvas.drawPath(page, paint);
            canvas.drawRoundRect(8, 2.5f, 16, 6.5f, 1.4f, 1.4f, paint);
            canvas.drawLine(8, 11, 16, 11, paint);
            canvas.drawLine(8, 15.5f, 13.5f, 15.5f, paint);
        } else if (icon == CLEAR || icon == DELETE) {
            canvas.drawLine(5, 7, 19, 7, paint);
            canvas.drawLine(9, 4, 15, 4, paint);
            canvas.drawRoundRect(7, 8, 17, 20.5f, 1.5f, 1.5f, paint);
            canvas.drawLine(10, 11, 10, 17.5f, paint);
            canvas.drawLine(14, 11, 14, 17.5f, paint);
        } else if (icon == CLOSE) {
            canvas.drawLine(6, 6, 18, 18, paint);
            canvas.drawLine(18, 6, 6, 18, paint);
        } else if (icon == TORCH) {
            // Rounded flashlight head and grip; the short rays stay inside the icon box.
            Path body = path; body.reset();
            body.moveTo(6.5f, 7); body.lineTo(17.5f, 7);
            body.quadTo(18, 7, 17.5f, 8); body.lineTo(15, 11.5f);
            body.lineTo(15, 20); body.quadTo(15, 21.5f, 13.5f, 21.5f);
            body.lineTo(10.5f, 21.5f); body.quadTo(9, 21.5f, 9, 20);
            body.lineTo(9, 11.5f); body.lineTo(6.5f, 8);
            body.quadTo(6, 7, 6.5f, 7); body.close();
            canvas.drawPath(body, paint);
            canvas.drawLine(9, 11.5f, 15, 11.5f, paint);
            canvas.drawLine(12, 14.5f, 12, 17, paint);
            canvas.drawLine(7.5f, 3.5f, 6.5f, 2.5f, paint);
            canvas.drawLine(12, 3, 12, 1.5f, paint);
            canvas.drawLine(16.5f, 3.5f, 17.5f, 2.5f, paint);
        } else if (icon == SCREENSHOT) {
            // A clear capture frame, without a second tiny camera outline inside it.
            Path frame = path; frame.reset();
            frame.moveTo(8, 3.5f); frame.lineTo(5, 3.5f); frame.quadTo(3.5f, 3.5f, 3.5f, 5); frame.lineTo(3.5f, 8);
            frame.moveTo(16, 3.5f); frame.lineTo(19, 3.5f); frame.quadTo(20.5f, 3.5f, 20.5f, 5); frame.lineTo(20.5f, 8);
            frame.moveTo(3.5f, 16); frame.lineTo(3.5f, 19); frame.quadTo(3.5f, 20.5f, 5, 20.5f); frame.lineTo(8, 20.5f);
            frame.moveTo(20.5f, 16); frame.lineTo(20.5f, 19); frame.quadTo(20.5f, 20.5f, 19, 20.5f); frame.lineTo(16, 20.5f);
            canvas.drawPath(frame, paint);
            canvas.drawCircle(12, 12, 3.5f, paint);
        } else if (icon == RECORD) {
            // Same theme paint as its neighbours; every edge is an open stroke.
            canvas.drawLine(4, 6, 14, 6, paint);
            canvas.drawLine(4, 18, 14, 18, paint);
            canvas.drawLine(2.5f, 7.5f, 2.5f, 16.5f, paint);
            canvas.drawLine(15.5f, 7.5f, 15.5f, 16.5f, paint);
            Path corners = path; corners.reset();
            corners.moveTo(2.5f, 7.5f); corners.quadTo(2.5f, 6, 4, 6);
            corners.moveTo(14, 6); corners.quadTo(15.5f, 6, 15.5f, 7.5f);
            corners.moveTo(15.5f, 16.5f); corners.quadTo(15.5f, 18, 14, 18);
            corners.moveTo(4, 18); corners.quadTo(2.5f, 18, 2.5f, 16.5f);
            canvas.drawPath(corners, paint);
            canvas.drawLine(15.5f, 10, 21.5f, 6.5f, paint);
            canvas.drawLine(21.5f, 6.5f, 21.5f, 17.5f, paint);
            canvas.drawLine(21.5f, 17.5f, 15.5f, 14, paint);
        } else if (icon == SETTINGS) {
            Path gear = path; gear.reset();
            for (int i = 0; i < 32; i++) {
                double angle = Math.PI * 2 * i / 32 - Math.PI / 2;
                float radius = (i % 4 == 0 || i % 4 == 3) ? 10f : 8f;
                float x = 12 + (float) Math.cos(angle) * radius;
                float y = 12 + (float) Math.sin(angle) * radius;
                if (i == 0) gear.moveTo(x, y); else gear.lineTo(x, y);
            }
            gear.close();
            canvas.drawPath(gear, paint);
            canvas.drawCircle(12, 12, 3.5f, paint);
        } else if (icon == EXIT) {
            if (exitLeft) canvas.scale(-1, 1, 12, 12);
            canvas.drawLine(5, 19, 19, 5, paint);
            canvas.drawLine(9, 5, 19, 5, paint);
            canvas.drawLine(19, 5, 19, 15, paint);
        } else if (icon >= SWAP_SIDE) {
            drawLibraryGlyph(canvas, paint, path);
        } else {
            if (icon == NEXT) canvas.scale(-1, 1, 12, 12);
            Path chevron = path; chevron.reset();
            chevron.moveTo(15, 5);
            chevron.lineTo(8, 12);
            chevron.lineTo(15, 19);
            canvas.drawPath(chevron, paint);
        }
        canvas.restoreToCount(save);
    }

    /** Simple 24-grid stroke glyphs for the v1.0.41 tool library. */
    private void drawLibraryGlyph(Canvas canvas, Paint paint, Path path) {
        // Never inherit a FILL style from press feedback: these are
        // outline glyphs, and a filled rect reads as a black block.
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.9f);
        switch (icon) {
            case SWAP_SIDE:
                canvas.drawLine(4, 8, 17, 8, paint);
                canvas.drawLine(14, 5, 17, 8, paint);
                canvas.drawLine(14, 11, 17, 8, paint);
                canvas.drawLine(20, 16, 7, 16, paint);
                canvas.drawLine(10, 13, 7, 16, paint);
                canvas.drawLine(10, 19, 7, 16, paint);
                break;
            case NOTE:
                // Folded-corner note page with writing lines + pencil.
                path.reset();
                path.moveTo(6, 3.5f); path.lineTo(15, 3.5f);
                path.lineTo(19, 7.5f); path.lineTo(19, 20.5f);
                path.lineTo(6, 20.5f); path.close();
                canvas.drawPath(path, paint);
                path.reset();
                path.moveTo(15, 3.5f); path.lineTo(15, 7.5f);
                path.lineTo(19, 7.5f);
                canvas.drawPath(path, paint);
                canvas.drawLine(9, 11, 16, 11, paint);
                canvas.drawLine(9, 14.5f, 16, 14.5f, paint);
                canvas.drawLine(9, 18, 13, 18, paint);
                break;
            case SEARCH:
                canvas.drawCircle(10.5f, 10.5f, 6f, paint);
                canvas.drawLine(15, 15, 20, 20, paint);
                break;
            case RINGER:
                path.reset();
                path.moveTo(4, 10); path.lineTo(8, 10); path.lineTo(14, 5);
                path.lineTo(14, 19); path.lineTo(8, 14); path.lineTo(4, 14);
                path.close();
                canvas.drawPath(path, paint);
                canvas.drawLine(17, 9.5f, 20, 14.5f, paint);
                canvas.drawLine(20, 9.5f, 17, 14.5f, paint);
                break;
            case DARK:
                path.reset();
                path.moveTo(19, 14.5f);
                path.arcTo(4.5f, 4.5f, 19.5f, 19.5f, 55f, 250f, false);
                path.arcTo(8f, 3f, 21f, 16f, 130f, -215f, false);
                path.close();
                canvas.drawPath(path, paint);
                break;
            case CALCULATOR:
                // Display window + 3x3 keypad squares.
                path.reset();
                path.moveTo(6, 3.5f); path.lineTo(18, 3.5f);
                path.lineTo(18, 20.5f); path.lineTo(6, 20.5f);
                path.close();
                canvas.drawPath(path, paint);
                canvas.drawLine(8.5f, 7f, 15.5f, 7f, paint);
                canvas.drawLine(8.5f, 9.5f, 15.5f, 9.5f, paint);
                for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) {
                    float x = 8.2f + c * 3.1f, y = 12f + r * 3f;
                    canvas.drawLine(x, y, x + 1.8f, y, paint);
                    canvas.drawLine(x, y + 1.8f, x + 1.8f, y + 1.8f, paint);
                    canvas.drawLine(x, y, x, y + 1.8f, paint);
                    canvas.drawLine(x + 1.8f, y, x + 1.8f, y + 1.8f, paint);
                }
                break;
            case MIC:
                canvas.drawRoundRect(9, 3.5f, 15, 14, 3f, 3f, paint);
                path.reset();
                path.arcTo(5.5f, 8f, 18.5f, 19f, 0f, 180f, false);
                canvas.drawPath(path, paint);
                canvas.drawLine(12, 19, 12, 21.5f, paint);
                break;
            case TIMER:
                canvas.drawCircle(12, 13.5f, 7.5f, paint);
                canvas.drawLine(12, 9.5f, 12, 13.5f, paint);
                canvas.drawLine(12, 13.5f, 15, 15.5f, paint);
                canvas.drawLine(9.5f, 3.5f, 14.5f, 3.5f, paint);
                canvas.drawLine(12, 3.5f, 12, 6f, paint);
                break;
            case NAV_BACK:
                path.reset();
                path.moveTo(15, 5); path.lineTo(8, 12); path.lineTo(15, 19);
                canvas.drawPath(path, paint);
                break;
            case NAV_HOME:
                canvas.drawCircle(12, 12, 6.5f, paint);
                break;
            case NAV_RECENTS:
                canvas.drawRoundRect(4, 6, 15, 18, 1.5f, 1.5f, paint);
                path.reset();
                path.moveTo(8, 6); path.lineTo(8, 4.5f);
                path.quadTo(8, 3.5f, 9.5f, 3.5f); path.lineTo(18.5f, 3.5f);
                path.quadTo(20, 3.5f, 20, 5); path.lineTo(20, 15);
                path.quadTo(20, 16.5f, 18.5f, 16.5f); path.lineTo(15, 16.5f);
                canvas.drawPath(path, paint);
                break;
            case DND:
                canvas.drawCircle(12, 12, 8f, paint);
                canvas.drawLine(6.5f, 6.5f, 17.5f, 17.5f, paint);
                break;
            case CAST:
                // TV screen with broadcast arcs + play triangle.
                path.reset();
                path.moveTo(3.5f, 5); path.lineTo(20.5f, 5);
                path.lineTo(20.5f, 17); path.lineTo(3.5f, 17);
                path.close();
                canvas.drawPath(path, paint);
                canvas.drawLine(9, 20.5f, 15, 20.5f, paint);
                canvas.drawLine(12, 17, 12, 20.5f, paint);
                path.reset();
                path.moveTo(10.5f, 8.5f); path.lineTo(10.5f, 13.5f);
                path.lineTo(15, 11); path.close();
                canvas.drawPath(path, paint);
                path.reset();
                path.arcTo(4f, 9f, 11f, 16f, 90f, -90f, false);
                canvas.drawPath(path, paint);
                break;
            case LOCK:
                canvas.drawRoundRect(5.5f, 10.5f, 18.5f, 20.5f, 1.5f, 1.5f, paint);
                path.reset();
                path.arcTo(8f, 3.5f, 16f, 13.5f, 180f, 180f, false);
                canvas.drawPath(path, paint);
                canvas.drawPoint(12, 15.5f, paint);
                break;
            case SHORTCUT:
                canvas.drawLine(7, 17, 17, 7, paint);
                canvas.drawLine(10, 7, 17, 7, paint);
                canvas.drawLine(17, 7, 17, 14, paint);
                path.reset();
                path.moveTo(14, 14); path.lineTo(14, 19.5f);
                path.quadTo(14, 20.5f, 13, 20.5f); path.lineTo(4.5f, 20.5f);
                path.quadTo(3.5f, 20.5f, 3.5f, 19.5f); path.lineTo(3.5f, 11);
                path.quadTo(3.5f, 10, 4.5f, 10); path.lineTo(10, 10);
                canvas.drawPath(path, paint);
                break;
            case PLUS:
                canvas.drawLine(12, 5, 12, 19, paint);
                canvas.drawLine(5, 12, 19, 12, paint);
                break;
            case QR:
                canvas.drawRoundRect(4, 4, 11, 11, 1.5f, 1.5f, paint);
                canvas.drawRoundRect(13, 4, 20, 11, 1.5f, 1.5f, paint);
                canvas.drawRoundRect(4, 13, 11, 20, 1.5f, 1.5f, paint);
                canvas.drawPoint(7.5f, 7.5f, paint);
                canvas.drawPoint(16.5f, 7.5f, paint);
                canvas.drawPoint(7.5f, 16.5f, paint);
                canvas.drawLine(14, 14, 17, 14, paint);
                canvas.drawLine(17, 14, 17, 17, paint);
                canvas.drawLine(14, 20, 20, 20, paint);
                canvas.drawLine(20, 17, 20, 20, paint);
                break;
            case RULER:
                canvas.drawRoundRect(3, 9, 21, 15, 1.5f, 1.5f, paint);
                for (int i = 0; i < 5; i++) {
                    float x = 6 + i * 3;
                    canvas.drawLine(x, 9, x, i % 2 == 0 ? 12.5f : 11.5f, paint);
                }
                break;
            case NETWORK:
                canvas.drawCircle(12, 5, 2.5f, paint);
                canvas.drawCircle(5, 19, 2.5f, paint);
                canvas.drawCircle(19, 19, 2.5f, paint);
                canvas.drawLine(10.5f, 7, 6.5f, 16.5f, paint);
                canvas.drawLine(13.5f, 7, 17.5f, 16.5f, paint);
                canvas.drawLine(7.5f, 19, 16.5f, 19, paint);
                break;
            case ALARM:
                // 1000443 small alarm clock: twin bells, round face,
                // hands, two feet -- reads at capsule size.
                canvas.drawLine(5.5f, 6.5f, 3.5f, 4f, paint);
                canvas.drawLine(18.5f, 6.5f, 20.5f, 4f, paint);
                canvas.drawCircle(4.8f, 5.2f, 1.7f, paint);
                canvas.drawCircle(19.2f, 5.2f, 1.7f, paint);
                canvas.drawCircle(12, 13.5f, 7.5f, paint);
                canvas.drawLine(12, 13.5f, 12, 9.5f, paint);
                canvas.drawLine(12, 13.5f, 15, 15f, paint);
                canvas.drawLine(7, 19.5f, 5.5f, 21.5f, paint);
                canvas.drawLine(17, 19.5f, 18.5f, 21.5f, paint);
                break;
            default: // APP: four app squares, custom-app picker
                for (int r = 0; r < 2; r++) for (int c = 0; c < 2; c++) {
                    float x = 4.5f + c * 8f, y = 4.5f + r * 8f;
                    path.reset();
                    path.moveTo(x, y); path.lineTo(x + 7f, y);
                    path.lineTo(x + 7f, y + 7f); path.lineTo(x, y + 7f);
                    path.close();
                    canvas.drawPath(path, paint);
                }
                break;
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return super.onTouchEvent(event);
        boolean handled = super.onTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            animate().cancel();
            animate().scaleX(0.96f).scaleY(0.96f).setDuration(80).start();
        } else if (event.getActionMasked() == MotionEvent.ACTION_UP
                || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            animate().cancel();
            animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(120).start();
        }
        return handled;
    }
}
