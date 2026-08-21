package dev.voidcraft.persistence.damage;

import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.model.damage.DamageStateSnapshot;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;

/** Dirty-only persistence and all-or-none startup rehydration for damage state. */
public final class DamagePersister {

    private final DamageStore store;

    public DamagePersister(DamageStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    public void saveDirty(DamageState state) {
        Objects.requireNonNull(state, "state");
        List<DamageStateSnapshot> dirty = state.snapshotDirty();
        for (DamageStateSnapshot snapshot : dirty) {
            store.save(snapshot);
        }
        state.acknowledge(dirty);
        Set<ShipKey> retired = state.retiredShips();
        for (ShipKey ship : retired) {
            store.delete(ship);
        }
        state.acknowledgeRetired(retired);
    }

    public int loadAll(DamageState state) {
        return loadAll(state, new TickStamp(0L));
    }

    /** Loads state and rebases durable delays to the new server process's tick timeline. */
    public int loadAll(DamageState state, TickStamp now) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(now, "now");
        List<DamageStateSnapshot> snapshots = store.loadAll();
        List<DamageStateSnapshot> restored = new ArrayList<>();
        try {
            for (DamageStateSnapshot snapshot : snapshots) {
                state.install(snapshot);
                restored.add(snapshot);
            }
        } catch (RuntimeException failed) {
            for (DamageStateSnapshot snapshot : restored) {
                state.uninstall(snapshot.ship());
            }
            throw failed;
        }
        state.acknowledge(snapshots);
        state.rebaseEligibility(now);
        return snapshots.size();
    }
}
