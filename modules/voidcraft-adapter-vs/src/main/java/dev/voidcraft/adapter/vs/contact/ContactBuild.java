package dev.voidcraft.adapter.vs.contact;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;

/** Single-use handoff from a bounded worker back to the owning thread. */
final class ContactBuild<T> implements AutoCloseable {
    private final Thread owner = Thread.currentThread();
    private final long generation;
    private CompletableFuture<T> building;
    private RuntimeException failure;

    ContactBuild(Executor worker, long generation, Supplier<T> build) {
        this.generation = generation;
        var caller = owner;
        try {
            building = CompletableFuture.supplyAsync(() -> {
                if (Thread.currentThread() == caller) throw new IllegalStateException("inline contact build");
                return build.get();
            }, worker);
        } catch (RejectedExecutionException busy) {
            failure = busy;
        }
    }

    RuntimeException failure() {
        checkOwner();
        return failure;
    }

    T poll(long current) {
        checkOwner();
        if (current != generation) close();
        var result = building;
        if (result == null || !result.isDone()) return null;
        building = null;
        try {
            return result.getNow(null);
        } catch (CompletionException broken) {
            // Never let a stale census take down the host physics thread.
            // Preserve the failure for the owner. VM errors remain fatal.
            if (broken.getCause() instanceof Error error) throw error;
            failure = broken.getCause() instanceof RuntimeException problem ? problem : broken;
            return null;
        }
    }

    private void checkOwner() {
        if (owner != Thread.currentThread()) throw new IllegalStateException("wrong survey thread");
    }

    @Override
    public void close() {
        checkOwner();
        // A running job can finish. Detach its result permanently.
        if (building != null) building.cancel(false);
        building = null;
    }
}
