package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.PowerGraphPersistState;
import dev.voidcraft.domain.power.PowerNetworkSystem;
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
 * Writes only dirty power graphs and stages persisted graphs into a {@link PowerNetworkSystem}.
 *
 * <p>Configuration — nodes, edges, mints — is the durable truth; derived networks are rebuilt on
 * adoption, per ADR-0012 D7. A failed {@link #loadAll} unstages any graphs already staged so the
 * system is never left half-restored.
 */
@CalledOn(ThreadRole.GAME)
public final class PowerPersister {

    private final PowerStore store;

    /**
     * @param store the durable store
     */
    public PowerPersister(PowerStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    /**
     * Persists currently dirty graphs and acknowledges the captures that were written.
     *
     * @param system the live graphs
     */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public void saveDirty(PowerNetworkSystem system) {
        Objects.requireNonNull(system, "system");
        List<PowerGraphPersistState> dirty = system.snapshotDirtyGraphs();
        for (PowerGraphPersistState state : dirty) {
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
     * Stages every persisted graph for adoption when its ship is admitted.
     *
     * @param system the system to stage into
     * @return how many graphs were staged
     */
    public int loadAll(PowerNetworkSystem system) {
        Objects.requireNonNull(system, "system");
        List<PowerGraphPersistState> states = store.loadAll();
        List<PowerGraphPersistState> staged = new ArrayList<>();
        try {
            for (PowerGraphPersistState state : states) {
                system.install(state);
                staged.add(state);
            }
        } catch (RuntimeException failed) {
            for (PowerGraphPersistState state : staged) {
                system.uninstall(state.ship());
            }
            throw failed;
        }
        return states.size();
    }
}
