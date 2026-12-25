package com.jiusis.mistep;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Single log sink. Callers only offer to a bounded queue — never
 * write — so a log call made under the WM global lock (or any other
 * lock) cannot do file/logd IO while holding it. One daemon writer
 * thread drains the queue to logcat under the MiStepProbe tag
 * (the tag the diagnostic bundle already collects) and feeds the
 * filtered persistent-events history. The old triple write
 * (events file + logcat + XposedBridge module log, synchronously
 * on the caller's thread) is gone; when the queue is full, lines
 * are dropped and counted instead of blocking the caller.
 */
final class MiStepLog {
    private static final int QUEUE_CAPACITY = 512;
    private static final ArrayBlockingQueue<Object[]> QUEUE =
            new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private static final AtomicLong DROPPED = new AtomicLong();
    private static volatile boolean writerStarted;

    private MiStepLog() {}

    static void i(String message) { offer(0, message, null); }
    static void w(String message) { offer(1, message, null); }
    static void w(String message, Throwable error) { offer(1, message, error); }
    static void e(String message, Throwable error) { offer(2, message, error); }

    private static void offer(int level, String message, Throwable error) {
        try {
            ensureWriter();
            if (!QUEUE.offer(new Object[]{level,
                    message == null ? "null" : message, error}))
                DROPPED.incrementAndGet();
        } catch (Throwable ignored) {
            // Logging must never break the caller.
        }
    }

    private static void ensureWriter() {
        if (writerStarted) return;
        synchronized (MiStepLog.class) {
            if (writerStarted) return;
            writerStarted = true;
            Thread writer = new Thread(MiStepLog::drain, "MiStep-log");
            writer.setDaemon(true);
            writer.start();
        }
    }

    private static void drain() {
        while (true) {
            Object[] entry;
            try {
                entry = QUEUE.take();
            } catch (InterruptedException interrupted) {
                continue;
            }
            int level = (Integer) entry[0];
            String message = (String) entry[1];
            Throwable error = (Throwable) entry[2];
            try {
                if (level == 2) android.util.Log.e("MiStepProbe", message, error);
                else if (level == 1 && error != null)
                    android.util.Log.w("MiStepProbe", message, error);
                else if (level == 1) android.util.Log.w("MiStepProbe", message);
                else android.util.Log.i("MiStepProbe", message);
            } catch (Throwable ignored) {}
            try {
                RuntimeDiagnosticEvents.fromHostLog(message);
            } catch (Throwable ignored) {}
            long dropped = DROPPED.getAndSet(0L);
            if (dropped > 0) {
                try {
                    android.util.Log.w("MiStepProbe",
                            "log queue full; dropped " + dropped + " lines");
                } catch (Throwable ignored) {}
            }
        }
    }
}
