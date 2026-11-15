package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.ReactorPersistState;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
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
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * Writes only dirty reactor state and stages persisted snapshots into a
 * {@link ReactorThermalSystem}.
 *
 * <p>Reactor stocks, breaker stress, and unprotected counters are the durable truth; views and
 * trip queues rebuild in P5. A failed {@link #loadAll} unstages any snapshots already staged so
 * the system is never left half-restored.
 */
@CalledOn(ThreadRole.GAME)
public final class ReactorPersister {

    private final ReactorStore store;
    private final PlanetCheckpointFence transferFence;

    /**
     * @param store the durable store
     */
    public ReactorPersister(ReactorStore store) {
        this(store, Runnable::run);
    }

    /** Ordinary writes remain synchronous; transfer encoding and writes use the caller's bounded storage writer. */
    public ReactorPersister(ReactorStore store, Executor checkpointWriter) {
        this.store = Objects.requireNonNull(store, "store");
        transferFence = new PlanetCheckpointFence(checkpointWriter);
    }

    public CompletionStage<Void> fenceForTransfer(Id id, ShipKey ship) { return transferFence.hold(id, ship); }

    public CompletionStage<Checkpoint> retainTransferCheckpoint(Id id, ReactorCheckpointCodec.Captured captured,
            long generation, ReactorCheckpointCodec codec) {
        Objects.requireNonNull(captured, "captured"); Objects.requireNonNull(codec, "codec");
        var retained = new AtomicReference<Checkpoint>();
        return transferFence.write(id, captured.ship(), () -> {
            var state = captured.flatten();
            var checkpoint = codec.encode(state, generation);
            requireReadableOwner(state.ship());
            store.save(state);
            retained.set(checkpoint);
        }).thenApply(ignored -> retained.get());
    }

    public CompletionStage<Checkpoint> restoreTransferCheckpoint(Id id, ShipKey ship, Checkpoint retained,
            ReactorCheckpointCodec codec) {
        Objects.requireNonNull(retained, "retained"); Objects.requireNonNull(codec, "codec");
        return transferFence.write(id, ship, () -> {
            var state = codec.decode(retained, ship);
            requireReadableOwner(ship);
            store.save(state);
        }).thenApply(ignored -> retained);
    }

    private void requireReadableOwner(ShipKey ship) {
        if (store.loadForTransfer(ship).filter(value -> !value.ship().equals(ship)).isPresent()) {
            throw new IllegalArgumentException("reactor participant file belongs to another ship");
        }
    }

    /** Only after independently resolved ownership; a failed write alone never authorizes release. */
    public void releaseTransferFence(Id id, ShipKey ship) { transferFence.release(id, ship); }

    /**
     * Persists currently dirty reactor state and acknowledges the captures that were written.
     *
     * @param system the live reactor system
     */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public void saveDirty(ReactorThermalSystem system) {
        Objects.requireNonNull(system, "system");
        List<ReactorPersistState> dirty = system.snapshotDirty(transferFence::allows);
        for (ReactorPersistState state : dirty) {
            store.save(state);
        }
        if (!dirty.isEmpty()) {
            system.acknowledge(dirty);
        }
        Set<ShipKey> retired = system.retired().stream().filter(transferFence::allows).collect(Collectors.toSet());
        for (ShipKey ship : retired) {
            store.delete(ship);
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
    public int loadAll(ReactorThermalSystem system) {
        Objects.requireNonNull(system, "system");
        List<ReactorPersistState> states = store.loadAll();
        List<ReactorPersistState> staged = new ArrayList<>();
        try {
            for (ReactorPersistState state : states) {
                if (!transferFence.allows(state.ship())) { continue; }
                system.install(state);
                staged.add(state);
            }
        } catch (RuntimeException failed) {
            for (ReactorPersistState state : staged) {
                system.uninstall(state.ship());
            }
            throw failed;
        }
        return staged.size();
    }
}
