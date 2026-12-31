package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.PowerAllocationPersistState;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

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

    /**
     * @param store the durable store
     */
    public PowerAllocationPersister(PowerAllocationStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    /**
     * Persists currently dirty allocation state and acknowledges the captures that were written.
     *
     * @param system the live allocator
     */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public void saveDirty(PowerAllocationSystem system) {
        Objects.requireNonNull(system, "system");
        List<PowerAllocationPersistState> dirty = system.snapshotDirty();
        for (PowerAllocationPersistState state : dirty) {
            store.save(state);
        }
        if (!dirty.isEmpty()) {
            system.acknowledge(dirty);
        }
        Set<ShipKey> retired = system.retired();
        for (ShipKey ship : retired) {
            store.delete(ship);
        }
        if (!retired.isEmpty()) {
            system.acknowledgeRetirement(retired);
        }
    }

    /**
     * Writes everything, including stored energy still inside its save window. For shutdown.
     *
     * @param system the live allocator
     */
    public void flush(PowerAllocationSystem system) {
        Objects.requireNonNull(system, "system");
        system.flushAll();
        saveDirty(system);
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
