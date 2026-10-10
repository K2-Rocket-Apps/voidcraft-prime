package dev.voidcraft.persistence.space;

import java.util.Objects;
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
 * kept to be retried after the quiet interval, unless a newer one has arrived (even while the failing write was
 * still in the sink), which replaces it: an older snapshot is never written after a newer one. A disk that stays
 * full is reported to the {@link Listener} once, then once per summary interval with the count, and its recovery
 * once, so it does not fill a log with a stack trace every retry.
 *
 * <p>Writes are serialized: the final flush in {@link #close} waits for a write that is in flight before it
 * writes, so the file only ever moves forward.
 *
 * <p>Thread ownership: {@link #submit} and {@link #close} are for the server thread; the sink runs on the
 * writer's own thread, except in {@link #close}, where the final write runs on the caller's.
 */
public final class DebouncedWriter implements AutoCloseable {

    /** What the writer tells whoever runs it. Neither method may throw. */
    public interface Listener {

        /**
         * A write failed. Told for the first failure of a streak and then at most once per summary interval, so
         * a disk that stays full is said once a minute and not every retry.
         *
         * @param failure what the sink threw
         * @param failuresInARow how many writes have failed since one last succeeded, this one included
         */
        void failed(RuntimeException failure, long failuresInARow);

        /** @param failuresInARow how many writes failed before this one succeeded */
        void recovered(long failuresInARow);
    }

    private final Consumer<SpaceObjectsSnapshot> sink;
    private final long quietNanos;
    private final long maxDelayNanos;
    private final long summaryNanos;
    private final Listener listener;
    private final Object lock = new Object();
    private long failuresInARow;
    private long lastReportedAt;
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
     * @param summaryMillis how often a failure that keeps happening is reported again, with its count
     * @param listener told of failures and of a recovery
     */
    public DebouncedWriter(Consumer<SpaceObjectsSnapshot> sink, long quietMillis, long maxDelayMillis,
            long summaryMillis, Listener listener) {
        this.sink = Objects.requireNonNull(sink, "sink");
        this.listener = Objects.requireNonNull(listener, "listener");
        if (summaryMillis < 1) {
            throw new IllegalArgumentException("summaryMillis must be at least 1, got " + summaryMillis);
        }
        this.summaryNanos = summaryMillis * 1_000_000L;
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
     * Write the pending snapshot now, on this thread, after any write already in flight; what {@link #close}
     * does first. It does nothing when nothing is pending. A failure is thrown, and the snapshot stays pending.
     */
    void flush() {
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

    private void loop() {
        try {
            while (true) {
                SpaceObjectsSnapshot next;
                synchronized (lock) {
                    while (true) {
                        if (closed) {
                            return;
                        }
                        if (pending == null || writing) {
                            lock.wait();
                            continue;
                        }
                        long due = Math.min(lastSubmitAt + quietNanos, firstPendingAt + maxDelayNanos);
                        long remaining = due - System.nanoTime();
                        if (remaining <= 0L) {
                            break;
                        }
                        lock.wait(remaining / 1_000_000L, (int) (remaining % 1_000_000L));
                    }
                    next = pending;
                    pending = null;
                    writing = true;
                }
                write(next, false);
            }
        } catch (InterruptedException interrupt) {
            stopAfterInterrupt();
        }
    }

    /**
     * The writer thread was interrupted from outside. Re-setting the flag and carrying on would make its next wait
     * throw at once, for ever, so it makes one last attempt at what is pending and ends; the next submit starts a
     * new thread.
     */
    private void stopAfterInterrupt() {
        SpaceObjectsSnapshot last = null;
        synchronized (lock) {
            thread = null;
            if (!closed && !writing && pending != null) {
                last = pending;
                pending = null;
                writing = true;
            }
        }
        if (last != null) {
            write(last, false);
        }
    }

    /** Write one snapshot that the caller has already taken and marked as in flight. */
    private void write(SpaceObjectsSnapshot next, boolean rethrow) {
        try {
            sink.accept(next);
            long recoveredFrom;
            synchronized (lock) {
                recoveredFrom = failuresInARow;
                failuresInARow = 0;
            }
            if (recoveredFrom > 0) {
                tell(() -> listener.recovered(recoveredFrom));
            }
        } catch (RuntimeException failure) {
            long streak;
            boolean report;
            synchronized (lock) {
                if (pending == null) {
                    pending = next;
                    firstPendingAt = System.nanoTime();
                    lastSubmitAt = firstPendingAt;
                }
                streak = ++failuresInARow;
                long now = System.nanoTime();
                report = streak == 1 || now - lastReportedAt >= summaryNanos;
                if (report) {
                    lastReportedAt = now;
                }
            }
            if (report) {
                tell(() -> listener.failed(failure, streak));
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

    /** The contract says a listener must not throw; one that does must not kill the writer. */
    private static void tell(Runnable call) {
        try {
            call.run();
        } catch (RuntimeException ignored) {
            // Nothing to do: there is nowhere left to report it.
        }
    }
}
