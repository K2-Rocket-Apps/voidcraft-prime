package dev.voidcraft.adapter.vs.contact;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * One in-flight index per survey. The server supplies a bounded worker and
 * a generation covering the world, body and measured geometry. Only the
 * immutable material snapshot crosses to the worker. No level or ship does.
 */
final class TerrainBuild implements AutoCloseable {
    private final Thread owner = Thread.currentThread();
    private final long generation;
    private CompletableFuture<ContactSolver> building;

    TerrainBuild(Executor worker, List<ContactMaterial.Cell> cells, boolean excavate, long generation) {
        this.generation = generation;
        var stock = List.copyOf(cells);
        var caller = owner;
        building = CompletableFuture.supplyAsync(() -> {
            if (Thread.currentThread() == caller) throw new IllegalStateException("inline terrain build");
            return ContactSolver.terrain(stock, excavate);
        }, worker);
    }

    // Nonblocking, single-use handoff. An invalidated snapshot cannot be
    // revived by returning to an earlier generation.
    ContactSolver poll(long current) {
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
        // An already running build can finish on the worker. Detaching the
        // result prevents any subsequent publication to the physics thread.
        if (building != null) building.cancel(false);
        building = null;
    }
}
