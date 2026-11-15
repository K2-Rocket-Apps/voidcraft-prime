package dev.voidcraft.persistence.planet;

import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;

/**
 * One transfer's capture exclusion and barrier on an existing serial persistence writer. The barrier proves older
 * jobs finished, not that they succeeded or that any file is durable. A checkpoint still needs its durable journal
 * acknowledgement. Only immutable, already captured state may enter the writer callback; it never reads live state.
 */
@CalledOn(ThreadRole.GAME)
public final class PlanetCheckpointFence {
    private final Thread owner = Thread.currentThread();
    private final Executor writer;
    private Id request;
    private ShipKey ship;
    private CompletableFuture<Void> barrier;
    private CompletableFuture<Void> checkpoint;

    /** The same FIFO writer used by ordinary saves, never a separate executor racing that writer. */
    public PlanetCheckpointFence(Executor writer) { this.writer = Objects.requireNonNull(writer, "writer"); }

    /** Stops new ordinary captures immediately; the returned stage completes after every older queued write. */
    public CompletionStage<Void> hold(Id id, ShipKey key) {
        requireOwner();
        Objects.requireNonNull(id, "id"); Objects.requireNonNull(key, "key");
        if (key.reserved()) { throw new IllegalArgumentException("cannot fence a reserved ship"); }
        if (request != null) {
            requireClaim(id, key);
            return barrier.minimalCompletionStage();
        }
        request = id; ship = key;
        barrier = enqueue(() -> { });
        return barrier.minimalCompletionStage();
    }

    /** Ordinary saves and deletes, including shutdown saves, must consult this before capturing the ship. */
    public boolean allows(ShipKey key) {
        requireOwner();
        return !Objects.requireNonNull(key, "key").equals(ship);
    }

    /** One owned snapshot, queued only after the older-writer barrier; never an automatic retry after failure. */
    public CompletionStage<Void> write(Id id, ShipKey key, Runnable capturedWrite) {
        requireOwner(); requireClaim(id, key);
        Objects.requireNonNull(capturedWrite, "capturedWrite");
        if (!barrier.isDone() || barrier.isCompletedExceptionally() || checkpoint != null) {
            throw new IllegalStateException("checkpoint writer is not ready or was already invoked");
        }
        checkpoint = enqueue(capturedWrite);
        return checkpoint.minimalCompletionStage();
    }

    /** Only the coordinator's resolved ownership decision may release this; failure itself never does. */
    public void release(Id id, ShipKey key) {
        requireOwner(); requireClaim(id, key);
        if (!barrier.isDone() || checkpoint != null && !checkpoint.isDone()) {
            throw new IllegalStateException("cannot release a writer with an unfinished checkpoint obligation");
        }
        request = null; ship = null; barrier = null; checkpoint = null;
    }

    private CompletableFuture<Void> enqueue(Runnable work) {
        CompletableFuture<Void> result = new CompletableFuture<>();
        try {
            writer.execute(() -> {
                try { work.run(); result.complete(null); }
                catch (RuntimeException | Error failure) { result.completeExceptionally(failure); }
            });
        } catch (RuntimeException failure) {
            result.completeExceptionally(failure);
        }
        return result;
    }

    private void requireClaim(Id id, ShipKey key) {
        if (request == null || !request.equals(id) || !ship.equals(key)) {
            throw new IllegalStateException("checkpoint writer belongs to another transfer");
        }
    }

    private void requireOwner() {
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("checkpoint fence requires game thread");
        }
    }
}
