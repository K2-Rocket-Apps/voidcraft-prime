package dev.voidcraft.verification.contact;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Server thread only. Share one tick's edit budget across separate drain opportunities. */
public final class EditWindow {
    private final long budget;
    private long remaining;
    private long start;
    private boolean entered;

    public EditWindow(long budgetNanos) {
        if (budgetNanos <= 0) throw new IllegalArgumentException("invalid budget");
        budget = budgetNanos;
    }

    public void beginTick() {
        if (entered) throw new IllegalStateException("drain still running");
        remaining = budget;
    }

    public void drain(java.util.function.LongSupplier clock, Runnable work) {
        if (entered || remaining <= 0) return;
        enter(clock.getAsLong());
        try {
            work.run();
        } finally {
            leave(clock.getAsLong());
        }
    }

    public void enter(long now) {
        if (entered) throw new IllegalStateException("recursive drain");
        start = now;
        entered = true;
    }

    public boolean permits(long now) {
        return entered && now - start >= 0 && now - start < remaining;
    }

    public void leave(long now) {
        if (!entered) throw new IllegalStateException("no drain");
        remaining = permits(now) ? remaining - (now - start) : 0;
        entered = false;
    }

    /**
     * Physics publishes after writing the volatile batch. Only the server
     * executor reads that batch and enters the same window as the tick
     * hooks. This signal is advisory. Those hooks still poll on rejection.
     */
    public static final class Signal implements AutoCloseable {
        private final Executor server;
        private final Runnable drain;
        private final AtomicBoolean pending = new AtomicBoolean();
        private volatile boolean closed;

        public Signal(Executor server, Runnable drain) {
            this.server = server;
            this.drain = drain;
        }

        public void publish() {
            if (closed || !pending.compareAndSet(false, true)) return;
            try {
                server.execute(() -> {
                    // A new batch can arrive while draining. Release the
                    // flag before sampling so that it can wake us again.
                    pending.set(false);
                    if (!closed) drain.run();
                });
            } catch (RejectedExecutionException stopped) {
                pending.set(false);
            }
        }

        /** Called by the server thread when unbinding the survey. */
        @Override
        public void close() {
            closed = true;
        }
    }
}
