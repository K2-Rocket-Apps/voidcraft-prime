package dev.voidcraft.domain.power;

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
 * bounded; {@link #submit(PowerTopologyJob)} returns false on overload instead of growing without
 * limit.
 */
public final class ThreadPoolJobExecutor implements PowerJobExecutor, AutoCloseable {

    private final ThreadPoolExecutor pool;
    private final ConcurrentLinkedQueue<PowerTopologyJob> completed = new ConcurrentLinkedQueue<>();

    public ThreadPoolJobExecutor(int workers) {
        this(workers, workers);
    }

    public ThreadPoolJobExecutor(int workers, int queueCapacity) {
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
                    Thread thread = new Thread(runnable, "voidcraft-power-topology");
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    @Override
    public boolean submit(PowerTopologyJob job) {
        Objects.requireNonNull(job, "job");
        try {
            pool.execute(() -> {
                job.run();
                completed.add(job);
            });
            return true;
        } catch (RejectedExecutionException rejected) {
            return false;
        }
    }

    @Override
    public List<PowerTopologyJob> drainCompleted() {
        List<PowerTopologyJob> drained = new ArrayList<>();
        PowerTopologyJob job;
        while ((job = completed.poll()) != null) {
            drained.add(job);
        }
        return List.copyOf(drained);
    }

    int queueCapacity() {
        return pool.getQueue().remainingCapacity() + pool.getQueue().size();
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
