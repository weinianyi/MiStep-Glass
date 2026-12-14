package com.jiusis.mistep;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * v1.0.62 exit-sweep identity binding.
 *
 * The delayed exit sweep (700ms..20s) used to re-hide every surface in
 * its snapshot, including the leash of a task the desktop had already
 * released to fullscreen inside that window: the app opened black and
 * stayed hidden until the sweep window passed. Each snapshot row now
 * carries the taskId/token it was captured for. Task-bound rows
 * (parent/leash/carrier) are removed when that exact task is released
 * and restored if the release fails; workspace-owned rows
 * (backing/stroke/viewport/mirror/root) always stay swept so the exit
 * ghost cannot resurrect.
 */
final class MiStepExitSweep {
    static final class Row {
        final int slot;
        final String name;
        final Object surface;
        final int taskId;
        final Object token;

        Row(int slot, String name, Object surface, int taskId, Object token) {
            this.slot = slot;
            this.name = name;
            this.surface = surface;
            this.taskId = taskId;
            this.token = token;
        }
    }

    /** Rows that name a task surface; everything else is ours to hide. */
    static boolean taskBound(String name) {
        if (name == null) return false;
        String base = name.endsWith("-live")
                ? name.substring(0, name.length() - "-live".length()) : name;
        return "parent".equals(base) || "leash".equals(base) || "carrier".equals(base);
    }

    /**
     * Remove the task-bound rows of one exact slot/task identity.
     * Backing/stroke/viewport/mirror rows are deliberately kept.
     * Returns the removed rows so a failed release can restore them.
     */
    static List<Row> removeForRelease(List<Row> rows, int slot, int taskId, Object token) {
        List<Row> removed = new ArrayList<>();
        if (rows == null || taskId < 0) return removed;
        Iterator<Row> it = rows.iterator();
        while (it.hasNext()) {
            Row row = it.next();
            if (row.slot != slot || row.taskId != taskId || !taskBound(row.name)) continue;
            boolean sameToken = token == null ? row.token == null
                    : token.equals(row.token);
            // Carrier rows carry no token (carrier slot has none either);
            // a token-bound release of the same taskId still owns them.
            if (!sameToken && !(row.token == null && "carrier".equals(row.name))) continue;
            it.remove();
            removed.add(row);
        }
        return removed;
    }

    /** Put removed rows back after a failed/abandoned release. */
    static int restore(List<Row> rows, List<Row> removed) {
        if (rows == null || removed == null) return 0;
        int restored = 0;
        for (Row row : removed) {
            boolean present = false;
            for (Row current : rows) if (current == row) { present = true; break; }
            if (!present) { rows.add(row); restored++; }
        }
        return restored;
    }

    /**
     * True while a task-bound row still names the slot's current task.
     * A cleared/reused slot, or a controller that no longer owns the
     * token (native fullscreen took it), means the surface belongs to
     * the desktop now and must never be hidden by the sweep. Parked
     * rows stay bound: their controller detached on purpose and the
     * sweep is what keeps the parked ghost down.
     */
    static boolean stillBound(Row row, boolean occupied, boolean parked, boolean carrier,
            int slotTaskId, int carrierTaskId, Object slotToken,
            Object controllerToken, boolean controllerKnown) {
        if (!taskBound(row.name)) return true;
        if ("carrier".equals(row.name) || "carrier-live".equals(row.name))
            return carrier && carrierTaskId == row.taskId && row.taskId >= 0;
        if (!occupied || slotTaskId != row.taskId || row.taskId < 0) return false;
        if (row.token == null || !row.token.equals(slotToken)) return false;
        return parked || !controllerKnown || row.token.equals(controllerToken);
    }

    /**
     * Serial native-fullscreen release queue. transferBusy used to
     * silently drop every release but the first (releaseVisible loop,
     * desktop preannounce, onTaskInfo mode-1); entries now wait their
     * turn, deduplicated by task token, native-fullscreen flag upgraded
     * if a later call learns the task already went fullscreen.
     */
    static final class ReleaseQueue<S> {
        static final class Entry<S> {
            final S slot;
            final int slotIndex;
            final int taskId;
            final Object token;
            boolean nativeFullscreen;
            int attempts;
            List<Row> removedRows;
            long sweepEpoch = -1;

            Entry(S slot, int slotIndex, int taskId, Object token, boolean nativeFullscreen) {
                this.slot = slot;
                this.slotIndex = slotIndex;
                this.taskId = taskId;
                this.token = token;
                this.nativeFullscreen = nativeFullscreen;
            }
        }

        private final ArrayList<Entry<S>> entries = new ArrayList<>();

        /** Returns the queued entry, or null if token is unusable. */
        Entry<S> offer(S slot, int slotIndex, int taskId, Object token,
                boolean nativeFullscreen) {
            if (slot == null || taskId < 0 || token == null) return null;
            for (Entry<S> entry : entries) {
                if (token.equals(entry.token)) {
                    entry.nativeFullscreen |= nativeFullscreen;
                    return entry;
                }
            }
            Entry<S> entry = new Entry<>(slot, slotIndex, taskId, token, nativeFullscreen);
            entries.add(entry);
            return entry;
        }

        Entry<S> peek() { return entries.isEmpty() ? null : entries.get(0); }

        Entry<S> poll() { return entries.isEmpty() ? null : entries.remove(0); }

        boolean remove(Entry<S> entry) { return entries.remove(entry); }

        boolean isEmpty() { return entries.isEmpty(); }

        int size() { return entries.size(); }

        boolean containsNative(int slotIndex, int taskId, Object token) {
            for (Entry<S> entry : entries)
                if (entry.nativeFullscreen && entry.slotIndex == slotIndex
                        && entry.taskId == taskId && entry.token.equals(token)) return true;
            return false;
        }
    }
}
