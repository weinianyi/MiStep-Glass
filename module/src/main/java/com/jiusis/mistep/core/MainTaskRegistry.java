package com.jiusis.mistep.core;

import java.util.Objects;

/**
 * system_server-side single source of truth for "which task is the
 * workspace main task" (audit P1-1).
 *
 * The Host already publishes its confirmed main binding on every role
 * change (the rotationMain row of the protected DESKTOP_SIDE_TASKS
 * registration: task token binder + taskId + userId + displayId, with a
 * per-owner monotonic sequence). This registry is fed from that same
 * registration, so no new Host protocol is needed: consumers that used
 * to guess identity from windowing mode alone (stretch matrix, input
 * transform) must instead match this registry exactly, and must still
 * re-check the live task (mode/activity type/package) before writing,
 * because a registration can lag a role change. A stale registration
 * therefore fails closed (no stretch), never onto the wrong task.
 *
 * Pure logic: owner/token are opaque identities compared with equals()
 * (IBinder in production). Owner liveness is supplied by the caller on
 * every read; a dead owner matches nothing.
 */
public final class MainTaskRegistry {

    /** Immutable snapshot of the registered main task. */
    public static final class Entry {
        public final Object owner;
        public final Object token;
        public final int taskId;
        public final int userId;
        public final int displayId;
        public final long sequence;

        Entry(Object owner, Object token, int taskId, int userId, int displayId,
                long sequence) {
            this.owner = owner;
            this.token = token;
            this.taskId = taskId;
            this.userId = userId;
            this.displayId = displayId;
            this.sequence = sequence;
        }
    }

    private Object owner;
    private long sequence = -1L;
    private Entry entry;

    /**
     * Accepts one Host registration. {@code token == null} means the
     * registration carried no main task (workspace inactive / empty
     * main) and clears the entry. Returns false for a stale sequence
     * from the same owner; a new owner always replaces the old one
     * (Host process restart), mirroring the side-task registry.
     */
    public synchronized boolean offer(Object newOwner, long newSequence, Object token,
            int taskId, int userId, int displayId) {
        if (newOwner == null || newSequence < 0) return false;
        if (owner != null && owner.equals(newOwner) && newSequence <= sequence) return false;
        owner = newOwner;
        sequence = newSequence;
        entry = token == null || taskId < 0 || userId < 0 || displayId < 0
                ? null
                : new Entry(newOwner, token, taskId, userId, displayId, newSequence);
        return true;
    }

    /** Owner died: forget everything, including the sequence watermark. */
    public synchronized void clearOwner(Object deadOwner) {
        if (deadOwner != null && deadOwner.equals(owner)) {
            owner = null;
            sequence = -1L;
            entry = null;
        }
    }

    /** Current entry, or null when none is registered / owner is dead. */
    public synchronized Entry snapshot(boolean ownerAlive) {
        return ownerAlive ? entry : null;
    }

    /**
     * Exact identity match for a live task candidate. Every field must
     * agree; token equality is the load-bearing check (taskIds recycle).
     */
    public synchronized boolean matches(boolean ownerAlive, Object token, int taskId,
            int userId, int displayId) {
        Entry current = snapshot(ownerAlive);
        return current != null
                && current.taskId == taskId
                && current.userId == userId
                && current.displayId == displayId
                && Objects.equals(current.token, token);
    }
}
