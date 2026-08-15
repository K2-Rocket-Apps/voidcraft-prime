package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.ReactorPersistState;
import dev.voidcraft.domain.power.ReactorThermalSystem;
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

    /**
     * @param store the durable store
     */
    public ReactorPersister(ReactorStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    /**
     * Persists currently dirty reactor state and acknowledges the captures that were written.
     *
     * @param system the live reactor system
     */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public void saveDirty(ReactorThermalSystem system) {
        Objects.requireNonNull(system, "system");
        List<ReactorPersistState> dirty = system.snapshotDirty();
        for (ReactorPersistState state : dirty) {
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
                system.install(state);
                staged.add(state);
            }
        } catch (RuntimeException failed) {
            for (ReactorPersistState state : staged) {
                system.uninstall(state.ship());
            }
            throw failed;
        }
        return states.size();
    }
}
