package dev.voidcraft.persistence.space;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Writes {@code space-objects.dat} off the server thread, in the way ADR-0109 D8 asks: <b>debounced</b>,
 * <b>atomic</b> (the sink is the store's temp-file-then-move save), from an <b>immutable snapshot</b>, with a
 * final <b>synchronous flush</b> on shutdown.
 *
 * <p>{@link #submit} hands over the newest snapshot and returns at once, replacing any snapshot not yet
 * written. A single daemon thread writes the newest one after {@code quietMillis} with no further submit, or
 * {@code maxDelayMillis} after the first unwritten one, whichever is first, so an observer who never stops
 * changing state is still written. A sink that throws is reported to {@code onFailure} and its snapshot is
 * kept to be retried after the quiet interval, unless a newer one has arrived, which replaces it: an older
 * snapshot is never written after a newer one.
 *
 * <p>Writes are serialized: {@link #flush} waits for a write that is in flight before it writes, so the file
 * only ever moves forward.
 *
 * <p>Thread ownership: {@link #submit}, {@link #flush} and {@link #close} are for the server thread; the sink
 * runs on the writer's own thread, except in {@link #flush} and {@link #close}, where it runs on the caller's.
 */
public final class DebouncedWriter implements AutoCloseable {

    private final Consumer<SpaceObjectsSnapshot> sink;
    private final long quietNanos;
    private final long maxDelayNanos;
    private final Consumer<RuntimeException> onFailure;
    private final Object lock = new Object();
    private final AtomicLong writes = new AtomicLong();
    private SpaceObjectsSnapshot pending;
    private long firstPendingAt;
    private long lastSubmitAt;
    private boolean writing;
    private boolean closed;
    private Thread thread;

    /**
     * @param sink writes one snapshot atomically; it may throw
     * @param quietMillis how long without a new snapshot before the newest is written
     * @param maxDelayMillis the longest an unwritten snapshot waits however often a newer one arrives
     * @param onFailure told of each failure of the sink; it must not throw
     */
    public DebouncedWriter(Consumer<SpaceObjectsSnapshot> sink, long quietMillis, long maxDelayMillis,
            Consumer<RuntimeException> onFailure) {
        this.sink = Objects.requireNonNull(sink, "sink");
        this.onFailure = Objects.requireNonNull(onFailure, "onFailure");
        if (quietMillis < 1 || maxDelayMillis < quietMillis) {
            throw new IllegalArgumentException("need 1 <= quietMillis <= maxDelayMillis, got " + quietMillis + " and "
                    + maxDelayMillis);
        }
        this.quietNanos = quietMillis * 1_000_000L;
        this.maxDelayNanos = maxDelayMillis * 1_000_000L;
    }

    /**
     * @param snapshot the newest state; replaces one not yet written
     * @throws IllegalStateException when the writer is closed
     */
    public void submit(SpaceObjectsSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        synchronized (lock) {
            if (closed) {
                throw new IllegalStateException("the writer is closed");
            }
            long now = System.nanoTime();
            if (pending == null) {
                firstPendingAt = now;
            }
            pending = snapshot;
            lastSubmitAt = now;
            if (thread == null) {
                thread = new Thread(this::loop, "voidcraft-space-objects-writer");
                thread.setDaemon(true);
                thread.start();
            }
            lock.notifyAll();
        }
    }

    /**
     * Write the pending snapshot now, on this thread, after any write already in flight. It does nothing when
     * nothing is pending. A failure is thrown, and the snapshot stays pending.
     */
    public void flush() {
        SpaceObjectsSnapshot next;
        boolean interrupted = false;
        synchronized (lock) {
            while (writing) {
                try {
                    lock.wait();
                } catch (InterruptedException interrupt) {
                    interrupted = true;
                }
            }
            next = pending;
            pending = null;
            if (next != null) {
                writing = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        if (next != null) {
            write(next, true);
        }
    }

    /** Flush, then stop the writer thread. A second close does nothing. */
    @Override
    public void close() {
        Thread stopping;
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            stopping = thread;
            lock.notifyAll();
        }
        flush();
        if (stopping != null) {
            try {
                stopping.join(5_000);
            } catch (InterruptedException interrupt) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** @return whether a snapshot is waiting to be written or being written now */
    public boolean pending() {
        synchronized (lock) {
            return pending != null || writing;
        }
    }

    /** @return how many snapshots the sink has written successfully */
    public long writes() {
        return writes.get();
    }

    private void loop() {
        while (true) {
            SpaceObjectsSnapshot next;
            synchronized (lock) {
                while (true) {
                    if (closed) {
                        return;
                    }
                    if (pending == null || writing) {
                        waitOn(0L);
                        continue;
                    }
                    long due = Math.min(lastSubmitAt + quietNanos, firstPendingAt + maxDelayNanos);
                    long remaining = due - System.nanoTime();
                    if (remaining <= 0L) {
                        break;
                    }
                    waitOn(remaining);
                }
                next = pending;
                pending = null;
                writing = true;
            }
            write(next, false);
        }
    }

    private void waitOn(long nanos) {
        try {
            if (nanos == 0L) {
                lock.wait();
            } else {
                lock.wait(nanos / 1_000_000L, (int) (nanos % 1_000_000L));
            }
        } catch (InterruptedException interrupt) {
            Thread.currentThread().interrupt();
        }
    }

    /** Write one snapshot that the caller has already taken and marked as in flight. */
    private void write(SpaceObjectsSnapshot next, boolean rethrow) {
        try {
            sink.accept(next);
            writes.incrementAndGet();
        } catch (RuntimeException failure) {
            synchronized (lock) {
                if (pending == null) {
                    pending = next;
                    firstPendingAt = System.nanoTime();
                    lastSubmitAt = firstPendingAt;
                }
            }
            try {
                onFailure.accept(failure);
            } catch (RuntimeException ignored) {
                // The contract says it must not throw; a throwing observer must not kill the writer.
            }
            if (rethrow) {
                throw failure;
            }
        } finally {
            synchronized (lock) {
                writing = false;
                lock.notifyAll();
            }
        }
    }
}
