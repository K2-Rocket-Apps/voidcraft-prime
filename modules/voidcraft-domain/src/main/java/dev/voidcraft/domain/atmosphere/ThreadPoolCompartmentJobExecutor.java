package dev.voidcraft.domain.atmosphere;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Bounded worker pool for race tests. Jobs still receive only snapshots. The work queue is
 * bounded; {@link #submit(CompartmentTopologyJob)} returns false on overload instead of growing
 * without limit.
 */
public final class ThreadPoolCompartmentJobExecutor
        implements CompartmentJobExecutor, AutoCloseable {

    private final ThreadPoolExecutor pool;
    private final ConcurrentLinkedQueue<CompartmentTopologyJob> completed =
            new ConcurrentLinkedQueue<>();

    public ThreadPoolCompartmentJobExecutor(int workers) {
        this(workers, workers);
    }

    public ThreadPoolCompartmentJobExecutor(int workers, int queueCapacity) {
        if (workers < 1 || queueCapacity < 1) {
            throw new IllegalArgumentException("workers and queue capacity must be positive");
        }
        this.pool = new ThreadPoolExecutor(
                workers,
                workers,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                runnable -> {
                    Thread thread = new Thread(runnable, "voidcraft-compartment-topology");
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    @Override
    public boolean submit(CompartmentTopologyJob job) {
        Objects.requireNonNull(job, "job");
        try {
            pool.execute(() -> {
                try {
                    job.run();
                } finally {
                    // A job that threw still completes, or its ship's in-flight tracking would
                    // block async resubmission for ever. Found by independent review.
                    completed.add(job);
                }
            });
            return true;
        } catch (RejectedExecutionException rejected) {
            return false;
        }
    }

    @Override
    public List<CompartmentTopologyJob> drainCompleted() {
        List<CompartmentTopologyJob> drained = new ArrayList<>();
        CompartmentTopologyJob job;
        while ((job = completed.poll()) != null) {
            drained.add(job);
        }
        return List.copyOf(drained);
    }

    @Override
    public void close() {
        pool.shutdownNow();
        try {
            pool.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
