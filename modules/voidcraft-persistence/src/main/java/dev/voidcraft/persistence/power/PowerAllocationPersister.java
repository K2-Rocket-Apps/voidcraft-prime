package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.PowerAllocationPersistState;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.persistence.planet.PlanetCheckpointFence;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.HashSet;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Writes only dirty allocation state and stages persisted snapshots into a
 * {@link PowerAllocationSystem}.
 *
 * <p>Stored energy and priorities are the durable truth; derived flows rebuild in P5. A failed
 * {@link #loadAll} unstages any snapshots already staged so the system is never left half-restored.
 */
@CalledOn(ThreadRole.GAME)
public final class PowerAllocationPersister {

    private final PowerAllocationStore store;
    private final PlanetCheckpointFence transferFence;

    /**
     * @param store the durable store
     */
    public PowerAllocationPersister(PowerAllocationStore store) {
        this(store, Runnable::run);
    }

    /** Ordinary writes are synchronous; transfer checkpoints use the caller's bounded storage writer. */
    public PowerAllocationPersister(PowerAllocationStore store, Executor checkpointWriter) {
        this.store = Objects.requireNonNull(store, "store");
        this.transferFence = new PlanetCheckpointFence(checkpointWriter);
    }

    /** Earlier ordinary writes already finished on this thread; exclude later captures and retirement immediately. */
    public CompletionStage<Void> fenceForTransfer(Id request, ShipKey ship) {
        return transferFence.hold(request, ship);
    }

    /** Writes the one owned immutable energy/priority state without acknowledging later ordinary mutations. */
    public CompletionStage<Void> writeTransferCheckpoint(Id request, PowerAllocationPersistState captured) {
        Objects.requireNonNull(captured, "captured");
        return transferFence.write(request, captured.ship(), () -> store.save(captured));
    }

    /** Aggregates only owned immutable pages on the supplied storage worker. */
    public CompletionStage<Checkpoint> retainTransferCheckpoint(
            Id request, PowerCheckpointCodec.Allocation captured, long generation, PowerCheckpointCodec codec) {
        var retained = new AtomicReference<Checkpoint>();
        return transferFence.write(request, captured.ship(), () -> {
            var state = captured.flatten();
            var checkpoint = codec.allocation(state, generation);
            requireReadableOwner(state.ship());
            store.save(state);
            retained.set(checkpoint);
        }).thenApply(ignored -> retained.get());
    }

    /** Replays the original journal values once; no current-energy recapture or ordinary dirty acknowledgement. */
    public CompletionStage<Checkpoint> restoreTransferCheckpoint(
            Id request, ShipKey ship, Checkpoint checkpoint, PowerCheckpointCodec codec) {
        return transferFence.write(request, ship, () -> {
            var state = codec.allocation(checkpoint, ship);
            requireReadableOwner(ship);
            store.save(state);
        }).thenApply(ignored -> checkpoint);
    }

    private void requireReadableOwner(ShipKey ship) {
        if (store.loadForTransfer(ship).filter(value -> !value.ship().equals(ship)).isPresent()) {
            throw new IllegalArgumentException("power allocation file belongs to another ship");
        }
    }

    /** Release follows the coordinator's independently resolved ownership and durable receipt. */
    public void releaseTransferFence(Id request, ShipKey ship) { transferFence.release(request, ship); }

    /**
     * Persists currently dirty allocation state and acknowledges the captures that were written.
     *
     * @param system the live allocator
     */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public void saveDirty(PowerAllocationSystem system) {
        Objects.requireNonNull(system, "system");
        List<PowerAllocationPersistState> dirty = system.snapshotDirty(transferFence::allows);
        for (PowerAllocationPersistState state : dirty) {
            store.save(state);
        }
        if (!dirty.isEmpty()) {
            system.acknowledge(dirty);
        }
        Set<ShipKey> retired = new HashSet<>();
        for (ShipKey ship : system.retired()) {
            if (!transferFence.allows(ship)) { continue; }
            store.delete(ship);
            retired.add(ship);
        }
        if (!retired.isEmpty()) {
            system.acknowledgeRetirement(retired);
        }
    }

    /**
     * Stages every persisted snapshot for adoption when its ship is admitted.
     *
     * @param system the system to stage into
     * @return how many snapshots were staged
     */
    public int loadAll(PowerAllocationSystem system) {
        Objects.requireNonNull(system, "system");
        List<PowerAllocationPersistState> states = store.loadAll();
        List<PowerAllocationPersistState> staged = new ArrayList<>();
        try {
            for (PowerAllocationPersistState state : states) {
                system.install(state);
                staged.add(state);
            }
        } catch (RuntimeException failed) {
            for (PowerAllocationPersistState state : staged) {
                system.uninstall(state.ship());
            }
            throw failed;
        }
        return states.size();
    }
}
