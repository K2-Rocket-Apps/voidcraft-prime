package dev.voidcraft.engine.solver;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

/**
 * The threads that solve the groups of one region at the same time. The thread that asks works along, so with one
 * worker there is no other thread. Which thread takes which group is chance, so a group may only read what it shares
 * with others and may only write what is its own.
 *
 * <p>The threads do not keep the program alive, and end by themselves when there was nothing to do for a while.
 */
final class Workers {

    private static final long IDLE_SECONDS = 10;

    private final int helpers;
    private final ThreadPoolExecutor threads;

    Workers(int workers) {
        this.helpers = workers - 1;
        if (helpers == 0) {
            this.threads = null;
            return;
        }
        this.threads = new ThreadPoolExecutor(helpers, helpers, IDLE_SECONDS, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(), work -> {
                    Thread thread = new Thread(work, "voidcraft-engine-worker");
                    thread.setDaemon(true);
                    return thread;
                });
        threads.allowCoreThreadTimeOut(true);
    }

    /**
     * Does work number 0 to count - 1, each once, and returns what came out, in the order of the numbers. When one of
     * them fails, no other is begun, and the failure is thrown here after the last thread has stopped.
     */
    <T> List<T> run(int count, IntFunction<T> work) {
        Object[] results = new Object[count];
        Throwable[] failures = new Throwable[count];
        AtomicInteger next = new AtomicInteger();
        AtomicBoolean failed = new AtomicBoolean();
        Runnable take = () -> {
            for (int at = next.getAndIncrement(); at < count && !failed.get(); at = next.getAndIncrement()) {
                try {
                    results[at] = work.apply(at);
                } catch (RuntimeException | Error failure) {
                    failures[at] = failure;
                    failed.set(true);
                }
            }
        };
        List<Future<?>> others = new ArrayList<>();
        for (int helper = 0; helper < Math.min(helpers, count - 1); helper++) {
            others.add(threads.submit(take));
        }
        take.run();
        await(others);
        for (Throwable failure : failures) {
            if (failure instanceof RuntimeException exception) {
                throw exception;
            } else if (failure instanceof Error error) {
                throw error;
            }
        }
        @SuppressWarnings("unchecked")
        List<T> list = (List<T>) Arrays.asList(results);
        return list;
    }

    /** Waits for all of them, also when somebody wants this thread to stop: a step is not left half done. */
    private static void await(List<Future<?>> others) {
        boolean interrupted = false;
        for (Future<?> other : others) {
            while (true) {
                try {
                    other.get();
                    break;
                } catch (InterruptedException stop) {
                    interrupted = true;
                } catch (ExecutionException impossible) {
                    throw new IllegalStateException(impossible);
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
