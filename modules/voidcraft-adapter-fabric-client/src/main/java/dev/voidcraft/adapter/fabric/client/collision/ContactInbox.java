package dev.voidcraft.adapter.fabric.client.collision;

import java.util.ArrayDeque;

/**
 * One ordered presentation stream per connection. Take the prefix immediately
 * before preparing both meshes, independently of the client's task queue.
 * Dropping an individual packet would lose geometry, so a broken or lagging
 * stream must fall back to ordinary rendering and obtain a new survey.
 */
public final class ContactInbox implements AutoCloseable {
    @FunctionalInterface
    public interface Decoder {
        void accept(long receivedNanos, byte[] packet);
    }

    private record Arrival(long receivedNanos, byte[] packet) { }

    private final int maxBytes, maxPackets;
    private final ArrayDeque<Arrival> pending = new ArrayDeque<>();
    private int bytes;
    private volatile boolean closed;
    private boolean draining;

    public ContactInbox(int maxBytes, int maxPackets) {
        if (maxBytes <= 0 || maxPackets <= 0) throw new IllegalArgumentException("invalid inbox capacity");
        this.maxBytes = maxBytes;
        this.maxPackets = maxPackets;
    }

    /** Network thread. Transfer ownership of the detached payload. */
    public synchronized boolean offer(long receivedNanos, byte[] packet) {
        if (closed) return false;
        if (packet.length == 0 || packet.length > maxBytes - bytes || pending.size() >= maxPackets) {
            close();
            return false;
        }
        pending.addLast(new Arrival(receivedNanos, packet));
        bytes += packet.length;
        return true;
    }

    /** Render thread only. Never submit the pair if this returns false. */
    public boolean drain(Decoder decoder) {
        int count;
        synchronized (this) {
            if (closed) return false;
            if (draining) throw new IllegalStateException("recursive contact drain");
            count = pending.size();
            draining = true;
        }
        try {
            for (int i = 0; i < count; i++) {
                Arrival next;
                synchronized (this) {
                    if (closed) return false;
                    next = pending.removeFirst();
                    bytes -= next.packet.length;
                }
                decoder.accept(next.receivedNanos, next.packet);
            }
            return !closed;
        } catch (RuntimeException failure) {
            close();
            throw failure;
        } finally {
            draining = false;
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        pending.clear();
        bytes = 0;
    }
}
