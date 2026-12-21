package dev.voidcraft.adapter.vs.contact;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/** Single-use handoff from a bounded worker back to the owning thread. */
final class ContactBuild<T> implements AutoCloseable {
    private final Thread owner = Thread.currentThread();
    private final long generation;
    private CompletableFuture<T> building;

    ContactBuild(Executor worker, long generation, Supplier<T> build) {
        this.generation = generation;
        var caller = owner;
        building = CompletableFuture.supplyAsync(() -> {
            if (Thread.currentThread() == caller) throw new IllegalStateException("inline contact build");
            return build.get();
        }, worker);
    }

    T poll(long current) {
        checkOwner();
        if (current != generation) close();
        var result = building;
        if (result == null || !result.isDone()) return null;
        building = null;
        return result.getNow(null);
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
