package com.jiusis.mistep;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraManager;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Workbench tools: clipboard history+phrases, todo+timer, QR
 * generate, measure, network check, plus habit/daily-quote widget
 * data. 1000443 user deleted screenshot-pin, OCR/translate, doc
 * scan, calc/convert and stash shelf -- their panels and entries
 * are gone, stored bar orders drop the ids on parse. All local,
 * zero dependency; panels reuse the shared popup-glass dialog.
 */
final class MiStepTools {
    private MiStepTools() {}

    private static final String PREFS = "mistep_tools";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static boolean isTool(String id) {
        if (id == null) return false;
        switch (id) {
            case "clip_history": case "todo_timer":
            case "qr_generate": case "measure_tools":
            case "network_tools":
                return true;
            default: return false;
        }
    }

    static void open(Context context, View anchor, String id,
            Runnable screenshot) {
        // 1000443 crash guard: a null context/id (stale stored
        // order, host mid-teardown) must never NPE the panel path.
        if (context == null || id == null) return;
        try {
            switch (id) {
                case "clip_history": clipHistory(context, anchor); return;
                case "todo_timer": todoTimer(context, anchor); return;
                case "qr_generate": qrGenerate(context, anchor); return;
                case "measure_tools": measure(context, anchor); return;
                case "network_tools": network(context, anchor); return;
                default: toast(context, "这个工具暂时用不了");
            }
        } catch (Throwable error) {
            MiStepLog.w("tool panel failed " + id, error);
            toast(context, BarCustomPolicy.bottomLabel(id) + "暂时用不了");
        }
    }

    // ---- shared helpers ------------------------------------------------

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static void toast(Context c, String text) {
        if (c == null || text == null) return;
        try {
            Toast.makeText(c, text, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {}
    }

    private static int dp(Context c, float v) { return MiStepBarCustom.dp(c, v); }

    private static LinearLayout head(Context c, String title, Dialog dialog) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = MiStepBarCustom.label(c, title, 17, true);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView close = MiStepBarCustom.chip(c, "关闭", false,
                () -> { if (dialog != null) if (dialog != null) dialog.dismiss(); });
        row.addView(close, new LinearLayout.LayoutParams(-2, -2));
        return row;
    }

    private static TextView note(Context c, String text) {
        TextView view = MiStepBarCustom.label(c, text, 12, false);
        view.setAlpha(0.65f);
        return view;
    }

    private static void copy(Context c, String text) {
        try {
            ClipboardManager cm = (ClipboardManager)
                    c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(
                    ClipData.newPlainText("Mi Step", text));
            toast(c, "已复制");
        } catch (Throwable error) {
            toast(c, "复制失败");
        }
    }

    private static String clipText(Context c) {
        try {
            String text = MiStepClipboard.get(c).currentText();
            return text == null ? "" : text;
        } catch (Throwable error) {
            return "";
        }
    }

    private static List<String> lines(String stored) {
        List<String> out = new ArrayList<>();
        if (stored != null) for (String line : stored.split("\n"))
            if (!line.trim().isEmpty()) out.add(line);
        return out;
    }

    private static String join(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (String item : items) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(item.replace('\n', ' '));
        }
        return sb.toString();
    }

    private static LinearLayout chipRow(Context c, String[] labels,
            java.util.function.IntConsumer pick) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView chip = MiStepBarCustom.chip(c, labels[i], false,
                    () -> pick.accept(index));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(c, 8);
            row.addView(chip, lp);
        }
        return row;
    }

    // ---- 1 clipboard history + phrases --------------------------------

    private static void clipHistory(Context context, View anchor) {
        MiStepBarCustom.showDialogAnchored(context, anchor, (c, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(c);
            column.addView(head(c, "剪贴板历史", dialog));
            LinearLayout body = MiStepBarCustom.column(c);
            Runnable[] render = new Runnable[1];
            render[0] = () -> {
                body.removeAllViews();
                List<String> history;
                try {
                    history = MiStepClipboard.get(c).historySnapshot();
                } catch (Throwable error) {
                    history = Collections.emptyList();
                }
                MiStepBarCustom.addSpaced(body,
                        note(c, "点一条复制；历史只存内存，重启清空"), 8);
                if (history.isEmpty())
                    MiStepBarCustom.addSpaced(body,
                            note(c, "暂无记录，复制点东西再来"), 8);
                for (String value : history) {
                    LinearLayout row = new LinearLayout(c);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    TextView item = MiStepBarCustom.rowButton(c,
                            value.length() > 60
                                    ? value.substring(0, 60) + "…" : value,
                            "", () -> { copy(c, value); if (dialog != null) dialog.dismiss(); });
                    row.addView(item, new LinearLayout.LayoutParams(0, -2, 1f));
                    TextView del = MiStepBarCustom.chip(c, "删", false, () -> {
                        try { MiStepClipboard.get(c).historyRemove(value); }
                        catch (Throwable ignored) {}
                        render[0].run();
                    });
                    LinearLayout.LayoutParams lp =
                            new LinearLayout.LayoutParams(-2, -2);
                    lp.leftMargin = dp(c, 8);
                    row.addView(del, lp);
                    MiStepBarCustom.addSpaced(body, row, 8);
                }
                MiStepBarCustom.addSpaced(body, MiStepBarCustom.rowButton(c,
                        "清空历史", "", () -> {
                            try { MiStepClipboard.get(c).historyClear(); }
                            catch (Throwable ignored) {}
                            render[0].run();
                        }), 12);
                MiStepBarCustom.addSpaced(body,
                        MiStepBarCustom.label(c, "常用语", 14, true), 16);
                List<String> phrases = lines(prefs(c).getString("phrases", ""));
                for (String phrase : phrases) {
                    LinearLayout row = new LinearLayout(c);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    TextView item = MiStepBarCustom.rowButton(c, phrase, "",
                            () -> { copy(c, phrase); if (dialog != null) dialog.dismiss(); });
                    row.addView(item, new LinearLayout.LayoutParams(0, -2, 1f));
                    TextView del = MiStepBarCustom.chip(c, "删", false, () -> {
                        List<String> next = lines(
                                prefs(c).getString("phrases", ""));
                        next.remove(phrase);
                        prefs(c).edit().putString("phrases", join(next)).apply();
                        render[0].run();
                    });
                    LinearLayout.LayoutParams lp =
                            new LinearLayout.LayoutParams(-2, -2);
                    lp.leftMargin = dp(c, 8);
                    row.addView(del, lp);
                    MiStepBarCustom.addSpaced(body, row, 8);
                }
                EditText input = MiStepBarCustom.input(c, "", "输入常用语");
                MiStepBarCustom.addSpaced(body, input, 10);
                MiStepBarCustom.addSpaced(body, MiStepBarCustom.rowButton(c,
                        "添加常用语", "", () -> {
                            String value = input.getText().toString().trim();
                            if (value.isEmpty()) return;
                            List<String> next = lines(
                                    prefs(c).getString("phrases", ""));
                            next.add(0, value);
                            prefs(c).edit().putString("phrases", join(next)).apply();
                            render[0].run();
                        }), 8);
            };
            render[0].run();
            MiStepBarCustom.addSpaced(column,
                    MiStepBarCustom.scroll(c, body, 460), 4);
            return column;
        });
    }

    // ---- 3 todo + timer ------------------------------------------------

    private static long timerEndAt;
    private static String timerLabel = "";

    private static void todoTimer(Context context, View anchor) {
        MiStepBarCustom.showDialogAnchored(context, anchor, (c, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(c);
            column.addView(head(c, "待办计时", dialog));
            LinearLayout body = MiStepBarCustom.column(c);
            Runnable[] render = new Runnable[1];
            render[0] = () -> {
                body.removeAllViews();
                List<String> todos = lines(prefs(c).getString("todos", ""));
                if (todos.isEmpty())
                    MiStepBarCustom.addSpaced(body, note(c, "暂无待办"), 10);
                for (String todo : todos) {
                    boolean done = todo.startsWith("✓ ");
                    String text = done ? todo.substring(2) : todo;
                    LinearLayout row = new LinearLayout(c);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    TextView item = MiStepBarCustom.rowButton(c,
                            (done ? "✓ " : "○ ") + text, "", () -> {
                                List<String> next = lines(
                                        prefs(c).getString("todos", ""));
                                int i = next.indexOf(todo);
                                if (i >= 0) next.set(i,
                                        done ? text : "✓ " + text);
                                prefs(c).edit().putString("todos",
                                        join(next)).apply();
                                render[0].run();
                            });
                    if (done) item.setAlpha(0.5f);
                    row.addView(item, new LinearLayout.LayoutParams(0, -2, 1f));
                    TextView del = MiStepBarCustom.chip(c, "删", false, () -> {
                        List<String> next = lines(prefs(c).getString("todos", ""));
                        next.remove(todo);
                        prefs(c).edit().putString("todos", join(next)).apply();
                        render[0].run();
                    });
                    LinearLayout.LayoutParams lp =
                            new LinearLayout.LayoutParams(-2, -2);
                    lp.leftMargin = dp(c, 8);
                    row.addView(del, lp);
                    MiStepBarCustom.addSpaced(body, row, 8);
                }
                EditText input = MiStepBarCustom.input(c, "", "记一件事");
                input.setImeOptions(android.view.inputmethod.EditorInfo
                        .IME_ACTION_DONE);
                MiStepBarCustom.addSpaced(body, input, 10);
                // 1000443 "添加待办点不开": an empty input used to
                // return silently, so the button looked dead; and
                // the tool itself sat in the capsule lower row,
                // unreachable behind the X-only hit test (fixed in
                // MiStepTopBar.pillViewAt). Now empty taps say what
                // to do and focus the input; keyboard Done adds too.
                Runnable addTodo = () -> {
                    String value = input.getText() == null ? ""
                            : input.getText().toString().trim();
                    if (value.isEmpty()) {
                        toast(c, "先在上面输入要记的事");
                        input.requestFocus();
                        try {
                            android.view.inputmethod.InputMethodManager imm =
                                    (android.view.inputmethod
                                            .InputMethodManager)
                                            c.getSystemService(Context
                                                    .INPUT_METHOD_SERVICE);
                            if (imm != null) imm.showSoftInput(input,
                                    android.view.inputmethod
                                            .InputMethodManager
                                            .SHOW_IMPLICIT);
                        } catch (Throwable ignored) {}
                        return;
                    }
                    List<String> next = lines(
                            prefs(c).getString("todos", ""));
                    next.add(value);
                    prefs(c).edit().putString("todos", join(next)).apply();
                    toast(c, "已添加待办");
                    render[0].run();
                };
                input.setOnEditorActionListener((v, actionId, event) -> {
                    if (actionId == android.view.inputmethod.EditorInfo
                            .IME_ACTION_DONE) {
                        addTodo.run();
                        return true;
                    }
                    return false;
                });
                MiStepBarCustom.addSpaced(body, MiStepBarCustom.rowButton(c,
                        "添加待办", "", addTodo), 8);
                MiStepBarCustom.addSpaced(body,
                        MiStepBarCustom.label(c, "计时 / 番茄钟", 14, true), 16);
                TextView remain = MiStepBarCustom.label(c, "", 22, true);
                remain.setGravity(Gravity.CENTER);
                Runnable tick = new Runnable() {
                    @Override public void run() {
                        long left = timerEndAt - System.currentTimeMillis();
                        if (timerEndAt == 0) {
                            remain.setText("未开始");
                            return;
                        }
                        if (left <= 0) {
                            remain.setText(timerLabel + " 到时");
                            timerEndAt = 0;
                            toast(c, timerLabel + "到时");
                            try {
                                android.os.Vibrator vib = (android.os.Vibrator)
                                        c.getSystemService(Context.VIBRATOR_SERVICE);
                                if (vib != null) vib.vibrate(
                                        android.os.VibrationEffect.createOneShot(
                                                600, android.os.VibrationEffect
                                                        .DEFAULT_AMPLITUDE));
                            } catch (Throwable ignored) {}
                            return;
                        }
                        long sec = left / 1000;
                        remain.setText(String.format(Locale.US, "%s %02d:%02d",
                                timerLabel, sec / 60, sec % 60));
                        if (remain.isAttachedToWindow())
                            MAIN.postDelayed(this, 500);
                    }
                };
                MiStepBarCustom.addSpaced(body, remain, 8);
                MiStepBarCustom.addSpaced(body, chipRow(c,
                        new String[]{"番茄25分", "休息5分", "10分", "30分"},
                        index -> {
                            int[] mins = {25, 5, 10, 30};
                            timerLabel = index == 0 ? "番茄钟"
                                    : index == 1 ? "休息" : "计时";
                            timerEndAt = System.currentTimeMillis()
                                    + mins[index] * 60_000L;
                            MAIN.removeCallbacks(tick);
                            tick.run();
                        }), 8);
                // 1000443 custom timer: minutes/seconds inputs +
                // steppers; starting saves the preset for next time.
                MiStepBarCustom.addSpaced(body,
                        MiStepBarCustom.label(c, "自定义计时", 14, true), 16);
                int presetMin = prefs(c).getInt("timer_custom_min", 15);
                int presetSec = prefs(c).getInt("timer_custom_sec", 0);
                LinearLayout customRow = new LinearLayout(c);
                customRow.setOrientation(LinearLayout.HORIZONTAL);
                customRow.setGravity(Gravity.CENTER_VERTICAL);
                EditText minInput = MiStepBarCustom.input(c,
                        String.valueOf(presetMin), "分钟");
                EditText secInput = MiStepBarCustom.input(c,
                        String.valueOf(presetSec), "秒");
                int numberType = android.text.InputType.TYPE_CLASS_NUMBER;
                minInput.setInputType(numberType);
                secInput.setInputType(numberType);
                LinearLayout.LayoutParams half =
                        new LinearLayout.LayoutParams(0, -2, 1f);
                half.rightMargin = dp(c, 8);
                customRow.addView(minInput, half);
                customRow.addView(MiStepBarCustom.label(c, "分", 14, false));
                LinearLayout.LayoutParams half2 =
                        new LinearLayout.LayoutParams(0, -2, 1f);
                half2.leftMargin = dp(c, 8);
                half2.rightMargin = dp(c, 8);
                customRow.addView(secInput, half2);
                customRow.addView(MiStepBarCustom.label(c, "秒", 14, false));
                MiStepBarCustom.addSpaced(body, customRow, 8);
                MiStepBarCustom.addSpaced(body, chipRow(c,
                        new String[]{"-5分", "+5分", "-10秒", "+10秒"},
                        index -> {
                            int m = BarCustomPolicy.parseTimerField(
                                    minInput.getText() == null ? ""
                                            : minInput.getText().toString());
                            int sec = BarCustomPolicy.parseTimerField(
                                    secInput.getText() == null ? ""
                                            : secInput.getText().toString());
                            if (index == 0)
                                m = BarCustomPolicy.stepTimerField(m, -5);
                            else if (index == 1)
                                m = BarCustomPolicy.stepTimerField(m, 5);
                            else if (index == 2)
                                sec = BarCustomPolicy.stepTimerField(sec, -10);
                            else
                                sec = BarCustomPolicy.stepTimerField(sec, 10);
                            minInput.setText(String.valueOf(m));
                            secInput.setText(String.valueOf(sec));
                        }), 8);
                MiStepBarCustom.addSpaced(body, MiStepBarCustom.rowButton(c,
                        "开始自定义计时（保存预设）", "", () -> {
                            int total = BarCustomPolicy.customTimerSeconds(
                                    minInput.getText() == null ? ""
                                            : minInput.getText().toString(),
                                    secInput.getText() == null ? ""
                                            : secInput.getText().toString());
                            if (total <= 0) {
                                toast(c, "先填分钟或秒");
                                return;
                            }
                            prefs(c).edit()
                                    .putInt("timer_custom_min", total / 60)
                                    .putInt("timer_custom_sec", total % 60)
                                    .apply();
                            timerLabel = "自定义计时";
                            timerEndAt = System.currentTimeMillis()
                                    + total * 1000L;
                            MAIN.removeCallbacks(tick);
                            tick.run();
                            toast(c, "开始计时 " + (total / 60) + "分"
                                    + (total % 60) + "秒");
                        }), 8);
                MiStepBarCustom.addSpaced(body, MiStepBarCustom.rowButton(c,
                        "停止计时", "", () -> {
                            timerEndAt = 0;
                            remain.setText("未开始");
                        }), 8);
                tick.run();
            };
            render[0].run();
            MiStepBarCustom.addSpaced(column,
                    MiStepBarCustom.scroll(c, body, 460), 4);
            return column;
        });
    }

    // ---- 4 QR generate --------------------------------------------------

    private static void qrGenerate(Context context, View anchor) {
        MiStepBarCustom.showDialogAnchored(context, anchor, (c, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(c);
            column.addView(head(c, "二维码生成", dialog));
            EditText input = MiStepBarCustom.input(c, clipText(c),
                    "文字 / 链接 / Wi-Fi");
            MiStepBarCustom.addSpaced(column, input, 12);
            ImageView image = new ImageView(c);
            image.setBackgroundColor(0xffffffff);
            int size = dp(c, 220);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            MiStepBarCustom.addSpaced(column, image, 12);
            column.getChildAt(column.getChildCount() - 1).setLayoutParams(lp);
            TextView status = note(c, "输入后点生成，别人扫这个码");
            status.setGravity(Gravity.CENTER);
            Runnable generate = () -> {
                String text = input.getText().toString();
                boolean[][] matrix = QrCodeGen.encode(text);
                if (matrix == null) {
                    status.setText("太长了，装不下（中文约71字以内）");
                    image.setImageBitmap(null);
                    return;
                }
                int n = matrix.length;
                int quiet = 4;
                Bitmap bitmap = Bitmap.createBitmap(n + quiet * 2,
                        n + quiet * 2, Bitmap.Config.ARGB_8888);
                for (int y = 0; y < n + quiet * 2; y++)
                    for (int x = 0; x < n + quiet * 2; x++) {
                        boolean black = x >= quiet && y >= quiet
                                && x < n + quiet && y < n + quiet
                                && matrix[y - quiet][x - quiet];
                        bitmap.setPixel(x, y,
                                black ? 0xff000000 : 0xffffffff);
                    }
                image.setImageBitmap(Bitmap.createScaledBitmap(
                        bitmap, size, size, false));
                status.setText("已生成，长按图片保存到相册");
            };
            image.setOnLongClickListener(v -> {
                try {
                    image.setDrawingCacheEnabled(true);
                    Bitmap shot = Bitmap.createBitmap(image.getDrawingCache());
                    saveImage(c, shot, "MiStep-QR");
                    toast(c, "已保存到相册");
                } catch (Throwable error) {
                    toast(c, "保存失败");
                }
                return true;
            });
            MiStepBarCustom.addSpaced(column, MiStepBarCustom.rowButton(c,
                    "生成二维码", "", generate), 10);
            MiStepBarCustom.addSpaced(column, chipRow(c,
                    new String[]{"粘贴剪贴板", "Wi-Fi模板", "复制文字"},
                    index -> {
                        if (index == 0) input.setText(clipText(c));
                        else if (index == 1) input.setText(
                                "WIFI:T:WPA;S:WiFi名;P:密码;;");
                        else copy(c, input.getText().toString());
                    }), 8);
            MiStepBarCustom.addSpaced(column, status, 10);
            if (!input.getText().toString().isEmpty()) generate.run();
            return column;
        });
    }

    private static Uri saveImage(Context c, Bitmap bitmap, String name)
            throws Exception {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME,
                name + "-" + System.currentTimeMillis() + ".png");
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        values.put(MediaStore.Images.Media.RELATIVE_PATH,
                Environment.DIRECTORY_PICTURES + "/MiStep");
        Uri uri = c.getContentResolver().insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IllegalStateException("insert failed");
        try (OutputStream out = c.getContentResolver().openOutputStream(uri)) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        return uri;
    }

    // ---- 6 measure -------------------------------------------------------

    private static void measure(Context context, View anchor) {
        MiStepBarCustom.showDialogAnchored(context, anchor, (c, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(c);
            column.addView(head(c, "测量工具", dialog));
            TextView level = MiStepBarCustom.label(c, "水平仪：--", 17, true);
            TextView compass = MiStepBarCustom.label(c, "指南针：--", 17, true);
            MiStepBarCustom.addSpaced(column, level, 14);
            MiStepBarCustom.addSpaced(column, compass, 8);
            SensorManager sm = (SensorManager)
                    c.getSystemService(Context.SENSOR_SERVICE);
            float[] accel = new float[3];
            float[] magnet = new float[3];
            SensorEventListener listener = new SensorEventListener() {
                @Override public void onSensorChanged(SensorEvent e) {
                    if (e.sensor.getType() == Sensor.TYPE_ACCELEROMETER)
                        System.arraycopy(e.values, 0, accel, 0, 3);
                    else if (e.sensor.getType() == Sensor.TYPE_MAGNETIC_FIELD)
                        System.arraycopy(e.values, 0, magnet, 0, 3);
                    double pitch = Math.toDegrees(Math.atan2(-accel[0],
                            Math.sqrt(accel[1] * accel[1] + accel[2] * accel[2])));
                    double roll = Math.toDegrees(Math.atan2(accel[1], accel[2]));
                    level.setText(String.format(Locale.US,
                            "水平仪 前后 %.1f° 左右 %.1f°", pitch, roll));
                    float[] r = new float[9];
                    float[] orient = new float[3];
                    if (SensorManager.getRotationMatrix(r, null, accel, magnet)) {
                        SensorManager.getOrientation(r, orient);
                        double deg = (Math.toDegrees(orient[0]) + 360) % 360;
                        String[] dirs = {"北", "东北", "东", "东南",
                                "南", "西南", "西", "西北"};
                        compass.setText(String.format(Locale.US,
                                "指南针 %.0f° %s", deg,
                                dirs[(int) Math.round(deg / 45) % 8]));
                    }
                }
                @Override public void onAccuracyChanged(Sensor s, int a) {}
            };
            if (sm != null) {
                Sensor a = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
                Sensor m = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
                if (a != null) sm.registerListener(listener, a,
                        SensorManager.SENSOR_DELAY_UI);
                if (m != null) sm.registerListener(listener, m,
                        SensorManager.SENSOR_DELAY_UI);
            }
            dialog.setOnDismissListener(d -> {
                if (sm != null) sm.unregisterListener(listener);
                stopSos(c);
            });
            RulerView ruler = new RulerView(c);
            MiStepBarCustom.addSpaced(column, ruler, 14);
            column.getChildAt(column.getChildCount() - 1).setLayoutParams(
                    new LinearLayout.LayoutParams(-1, dp(c, 64)));
            MiStepBarCustom.addSpaced(column, note(c,
                    "尺子按屏幕物理密度估算，仅供参考"), 6);
            MiStepBarCustom.addSpaced(column, chipRow(c,
                    new String[]{"手电筒", "SOS闪烁"},
                    index -> {
                        if (index == 0) toggleTorch(c);
                        else toggleSos(c);
                    }), 12);
            return column;
        });
    }

    private static final class RulerView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        RulerView(Context c) {
            super(c);
            paint.setColor(HyperOsStyle.textPrimary(c));
            paint.setTextSize(dp(c, 11));
            setBackgroundColor(0x14000000);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float pxPerCm = getResources().getDisplayMetrics().xdpi / 2.54f;
            if (pxPerCm <= 0) pxPerCm = dp(getContext(), 38);
            for (int mm = 0; mm * pxPerCm / 10 < getWidth(); mm++) {
                float x = mm * pxPerCm / 10f;
                float len = mm % 10 == 0 ? dp(getContext(), 28)
                        : mm % 5 == 0 ? dp(getContext(), 18) : dp(getContext(), 10);
                canvas.drawLine(x, 0, x, len, paint);
                if (mm % 10 == 0)
                    canvas.drawText(String.valueOf(mm / 10),
                            x + dp(getContext(), 2), dp(getContext(), 44), paint);
            }
        }
    }

    private static boolean torchOn;
    private static String torchId;

    private static void setTorch(Context c, boolean on) {
        try {
            CameraManager cm = (CameraManager)
                    c.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) return;
            if (torchId == null) {
                for (String id : cm.getCameraIdList()) {
                    Boolean flash = cm.getCameraCharacteristics(id).get(
                            android.hardware.camera2.CameraCharacteristics
                                    .FLASH_INFO_AVAILABLE);
                    if (Boolean.TRUE.equals(flash)) { torchId = id; break; }
                }
            }
            if (torchId != null) {
                cm.setTorchMode(torchId, on);
                torchOn = on;
            }
        } catch (Throwable error) {
            toast(c, "手电筒暂时用不了");
        }
    }

    private static void toggleTorch(Context c) { setTorch(c, !torchOn); }

    private static boolean sosRunning;
    private static final Runnable SOS_STEP = new Runnable() {
        private int step;
        @Override public void run() {
            if (!sosRunning) return;
            int[] pattern = {200, 200, 200, 200, 200, 600,
                    600, 200, 600, 200, 600, 600,
                    200, 200, 200, 200, 200, 1000};
            Context c = sosContext;
            if (c == null) return;
            setTorch(c, step % 2 == 0);
            MAIN.postDelayed(this, pattern[step % pattern.length]);
            step++;
        }
    };
    private static Context sosContext;

    private static void toggleSos(Context c) {
        sosContext = c.getApplicationContext();
        sosRunning = !sosRunning;
        if (sosRunning) MAIN.post(SOS_STEP);
        else stopSos(c);
        toast(c, sosRunning ? "SOS闪烁中，再点停止" : "SOS已停");
    }

    private static void stopSos(Context c) {
        sosRunning = false;
        MAIN.removeCallbacks(SOS_STEP);
        if (torchOn) setTorch(c, false);
    }

    private static void launch(Context c, Intent intent, String fail) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(intent);
        } catch (Throwable error) {
            toast(c, fail);
        }
    }

    // ---- 12 network --------------------------------------------------------

    private static void network(Context context, View anchor) {
        MiStepBarCustom.showDialogAnchored(context, anchor, (c, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(c);
            column.addView(head(c, "网络检测", dialog));
            TextView report = MiStepBarCustom.label(c, "检测中…", 14, false);
            report.setLineSpacing(dp(c, 4), 1f);
            MiStepBarCustom.addSpaced(column, report, 12);
            Runnable run = () -> new Thread(() -> {
                String text = networkReport(c);
                MAIN.post(() -> report.setText(text));
            }).start();
            MiStepBarCustom.addSpaced(column, chipRow(c,
                    new String[]{"重新检测", "复制报告", "Wi-Fi设置"},
                    index -> {
                        if (index == 0) { report.setText("检测中…"); run.run(); }
                        else if (index == 1) copy(c, report.getText().toString());
                        else launch(c, new Intent(
                                android.provider.Settings.ACTION_WIFI_SETTINGS),
                                "设置打不开");
                    }), 12);
            run.run();
            return column;
        });
    }

    private static String networkReport(Context c) {
        StringBuilder sb = new StringBuilder();
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    c.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network active = cm == null ? null : cm.getActiveNetwork();
            NetworkCapabilities caps = active == null ? null
                    : cm.getNetworkCapabilities(active);
            sb.append("连接：");
            if (caps == null) sb.append("无网络");
            else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
                sb.append("Wi-Fi");
            else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))
                sb.append("移动数据");
            else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
                sb.append("VPN/代理");
            else sb.append("其他");
            if (caps != null && caps.hasCapability(
                    NetworkCapabilities.NET_CAPABILITY_VALIDATED))
                sb.append("（已联网验证）");
            sb.append('\n');
            LinkProperties props = active == null ? null
                    : cm.getLinkProperties(active);
            if (props != null) {
                sb.append("DNS：").append(props.getDnsServers()).append('\n');
                sb.append("网关/路由：").append(props.getRoutes()).append('\n');
            }
        } catch (Throwable error) {
            sb.append("连接信息读取失败\n");
        }
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            WifiInfo info = wm == null ? null : wm.getConnectionInfo();
            if (info != null && info.getSSID() != null
                    && !"<unknown ssid>".equals(info.getSSID())) {
                sb.append("Wi-Fi：").append(info.getSSID())
                        .append(" 信号 ").append(info.getRssi()).append("dBm")
                        .append(" 速率 ").append(info.getLinkSpeed())
                        .append("Mbps\n");
            }
        } catch (Throwable ignored) {}
        try {
            List<NetworkInterface> ifaces = Collections.list(
                    NetworkInterface.getNetworkInterfaces());
            for (NetworkInterface iface : ifaces) {
                if (!iface.isUp() || iface.isLoopback()) continue;
                for (InetAddress addr : Collections.list(iface.getInetAddresses())) {
                    if (addr.isLoopbackAddress()) continue;
                    sb.append(iface.getName()).append("：")
                            .append(addr.getHostAddress()).append('\n');
                }
            }
        } catch (Throwable ignored) {}
        sb.append("延迟测试（TCP连接）：\n");
        String[][] targets = {{"223.5.5.5", "53"}, {"119.29.29.29", "53"},
                {"www.baidu.com", "443"}};
        for (String[] target : targets) {
            long start = System.currentTimeMillis();
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(target[0],
                        Integer.parseInt(target[1])), 3000);
                sb.append(target[0]).append("：")
                        .append(System.currentTimeMillis() - start)
                        .append("ms\n");
            } catch (Throwable error) {
                sb.append(target[0]).append("：不通/超时\n");
            }
        }
        return sb.toString().trim();
    }

    // ---- top widgets data: habit + daily quote ---------------------------

    // 1000452: toxic-chicken-soup library (user: no more
    // classical poetry). Self-written short lines, local only.
    static final String[] QUOTES = {
            "努力不一定成功，不努力真舒服。",
            "工资像蜗牛，物价像猎豹。",
            "年轻多吃苦，老了习惯吃苦。",
            "人生起起落落落落落。",
            "梦想还是要有的，万一见鬼呢。",
            "条条大路通罗马，有人生在罗马。",
            "有钱使鬼推磨，没钱自己推。",
            "别灰心，坏事还没完呢。",
            "咸鱼翻身，还是咸鱼。",
            "你不是懒，你是真没天赋。",
            "勤能补拙，拙能气死勤。",
            "早起的虫儿被鸟吃。",
            "失败乃成功之母，母子平安难。",
            "世上无难事，难事在后面。",
            "有志者立长志，无志者常立志。",
            "天生我材，说明书丢了。",
            "读书破万卷，考试全不会。",
            "不经历风雨，怎知伞是坏的。",
            "阳光总在风雨后，天气预报除外。",
            "坚持就是胜利，坚持不住算了。",
            "机会留给有准备的人和关系户。",
            "你的努力，感动了你自己。",
            "越努力越幸运，越躺平越安逸。",
            "人定胜天，天说你再想想。",
            "吃得苦中苦，还有更多苦。",
            "万事开头难，中间难，结尾难。",
            "船到桥头，桥在维修。",
            "车到山前，导航没信号。",
            "导航说到达，目的地是墙。",
            "路痴不可怕，可怕还自信。",
            "想去远方，先看看余额。",
            "消息发出去，石沉大海。",
            "月亮不睡我不睡，我是秃头小宝贝。",
            "道理都懂，工资不懂我。",
            "钱没了可以再挣，挣不着另说。",
            "出门五分钟，忘带三样东西。",
            "朋友多了路好走，借钱的先走。",
            "愿你长寿，退休金多领几年。",
            "站得高看得远，摔得也疼。",
            "眼神不好，看谁都像好人。",
            "看不清前路，就先看脚下坑。",
            "水至清则无鱼，人至察则没朋友。",
            "不怕吃苦，就怕苦没结果。",
            "月底的钱包，比脸还干净。",
            "花开花落，保洁最忙。",
            "活着不容易，房贷更不容易。",
            "再坚强的人，也怕手机没电。",
            "知足常乐，不知足常加班。",
            "心有光芒，电费照样交。",
            "慢一点没关系，迟到扣钱。",
            "今天的努力，明天继续努力。",
            "保持热爱，热爱不能当饭吃。",
            "凡是过往，皆为序章和账单。",
            "星光不问赶路人，路灯要收费。",
            "生活明朗，万物可爱，唯独账单。",
            "把简单的事做好，难事放着。",
            "越是没钱，越是想花钱。",
            "年轻就是本钱，可惜没本钱。",
            "成年人的崩溃，从查余额开始。",
            "别问我过得好不好，问就是还活着。",
    };

    static int quoteDailyIndex() {
        Calendar now = Calendar.getInstance();
        int day = now.get(Calendar.YEAR) * 372
                + now.get(Calendar.DAY_OF_YEAR);
        return Math.floorMod(day, QUOTES.length);
    }

    static String quoteToday() {
        return QUOTES[quoteDailyIndex()];
    }

    /** 1000443: what the top widget shows -- the saved quote when
     *  the user pressed 保存, otherwise the daily rotation. */
    static String quoteShown(Context c) {
        int saved = c == null ? -1
                : prefs(c).getInt("quote_saved_index_toxic_v1", -1);
        return QUOTES[BarCustomPolicy.quoteShownIndex(
                saved, quoteDailyIndex(), QUOTES.length)];
    }

    static List<String> habits(Context c) {
        List<String> list = lines(prefs(c).getString("habits", ""));
        if (list.isEmpty()) { list.add("喝水"); list.add("锻炼"); }
        return list;
    }

    static String todayKey() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    static boolean habitDone(Context c, String habit) {
        return prefs(c).getBoolean("habit_" + todayKey() + "_" + habit, false);
    }

    static void habitConfig(Context context, View anchor, Runnable refresh) {
        MiStepBarCustom.showDialogAnchored(context, anchor, (c, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(c);
            column.addView(head(c, "习惯提醒", dialog));
            LinearLayout body = MiStepBarCustom.column(c);
            Runnable[] render = new Runnable[1];
            render[0] = () -> {
                body.removeAllViews();
                MiStepBarCustom.addSpaced(body,
                        note(c, "点一项打卡今天，顶栏同步显示"), 8);
                for (String habit : habits(c)) {
                    boolean done = habitDone(c, habit);
                    LinearLayout row = new LinearLayout(c);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    TextView item = MiStepBarCustom.rowButton(c,
                            (done ? "✓ " : "○ ") + habit,
                            done ? "今天已打卡" : "点按打卡", () -> {
                                prefs(c).edit().putBoolean(
                                        "habit_" + todayKey() + "_" + habit,
                                        !done).apply();
                                render[0].run();
                                if (refresh != null) refresh.run();
                            });
                    row.addView(item, new LinearLayout.LayoutParams(0, -2, 1f));
                    TextView del = MiStepBarCustom.chip(c, "删", false, () -> {
                        List<String> next = habits(c);
                        next.remove(habit);
                        prefs(c).edit().putString("habits", join(next)).apply();
                        render[0].run();
                        if (refresh != null) refresh.run();
                    });
                    LinearLayout.LayoutParams lp =
                            new LinearLayout.LayoutParams(-2, -2);
                    lp.leftMargin = dp(c, 8);
                    row.addView(del, lp);
                    MiStepBarCustom.addSpaced(body, row, 8);
                }
                EditText input = MiStepBarCustom.input(c, "", "如 吃药 / 护眼 / 久坐");
                MiStepBarCustom.addSpaced(body, input, 10);
                MiStepBarCustom.addSpaced(body, MiStepBarCustom.rowButton(c,
                        "添加习惯", "", () -> {
                            String v = input.getText().toString().trim();
                            if (v.isEmpty()) return;
                            List<String> next = habits(c);
                            if (!next.contains(v)) next.add(v);
                            prefs(c).edit().putString("habits", join(next)).apply();
                            render[0].run();
                            if (refresh != null) refresh.run();
                        }), 8);
                MiStepBarCustom.addSpaced(body, chipRow(c,
                        new String[]{"喝水", "吃药", "护眼", "久坐"},
                        index -> input.setText(
                                new String[]{"喝水", "吃药", "护眼", "久坐"}[index])),
                        8);
            };
            render[0].run();
            MiStepBarCustom.addSpaced(column,
                    MiStepBarCustom.scroll(c, body, 440), 4);
            return column;
        });
    }

    static void quoteConfig(Context context, View anchor) {
        quoteConfig(context, anchor, null);
    }

    /** 1000443: 换一句 only previews inside this dialog; the top
     *  widget changes (and persists) only when 保存 is tapped.
     *  恢复每日 clears the saved quote back to daily rotation. */
    static void quoteConfig(Context context, View anchor,
            Runnable refresh) {
        if (context == null) return;
        MiStepBarCustom.showDialogAnchored(context, anchor, (c, dialog) -> {
            LinearLayout column = MiStepBarCustom.column(c);
            column.addView(head(c, "每日毒鸡汤", dialog));
            int[] preview = {BarCustomPolicy.quoteShownIndex(
                    prefs(c).getInt("quote_saved_index_toxic_v1", -1),
                    quoteDailyIndex(), QUOTES.length)};
            TextView quote = MiStepBarCustom.label(c,
                    QUOTES[preview[0]], 18, true);
            quote.setGravity(Gravity.CENTER);
            quote.setLineSpacing(dp(c, 6), 1f);
            MiStepBarCustom.addSpaced(column, quote, 18);
            TextView hint = note(c, "已换毒鸡汤库，换一句只是预览，点保存顶栏才换");
            hint.setGravity(Gravity.CENTER);
            MiStepBarCustom.addSpaced(column, hint, 10);
            MiStepBarCustom.addSpaced(column, chipRow(c,
                    new String[]{"换一句", "保存"},
                    index -> {
                        if (index == 0) {
                            preview[0] = Math.floorMod(preview[0] + 1,
                                    QUOTES.length);
                            quote.setText(QUOTES[preview[0]]);
                        } else {
                            prefs(c).edit().putInt("quote_saved_index_toxic_v1",
                                    preview[0]).apply();
                            if (refresh != null) refresh.run();
                            toast(c, "已保存，顶栏已换上这一句");
                        }
                    }), 16);
            MiStepBarCustom.addSpaced(column, chipRow(c,
                    new String[]{"复制", "分享", "恢复每日"},
                    index -> {
                        if (index == 0) {
                            copy(c, quote.getText().toString());
                        } else if (index == 1) {
                            Intent send = new Intent(Intent.ACTION_SEND);
                            send.setType("text/plain");
                            send.putExtra(Intent.EXTRA_TEXT,
                                    quote.getText().toString());
                            launch(c, Intent.createChooser(send, "分享每日毒鸡汤"),
                                    "没有可分享的应用");
                        } else {
                            prefs(c).edit().remove("quote_saved_index_toxic_v1")
                                    .apply();
                            preview[0] = quoteDailyIndex();
                            quote.setText(QUOTES[preview[0]]);
                            if (refresh != null) refresh.run();
                            toast(c, "已恢复每日轮换");
                        }
                    }), 8);
            return column;
        });
    }
}
