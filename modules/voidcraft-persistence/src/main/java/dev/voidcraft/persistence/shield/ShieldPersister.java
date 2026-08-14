package dev.voidcraft.persistence.shield;

import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Writes only dirty shield banks and rehydrates a {@link ShieldSystem} from the store.
 *
 * <p>A failed {@link #loadAll} uninstalls any banks already restored so the live set is never
 * left half-full.
 */
public final class ShieldPersister {

    private final ShieldStore store;

    /**
     * @param store the durable store
     */
    public ShieldPersister(ShieldStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    /**
     * Persists currently dirty banks and acknowledges the snapshots that were written.
     *
     * @param system the live banks
     */
    public void saveDirty(ShieldSystem system) {
        Objects.requireNonNull(system, "system");
        List<ShieldBankSnapshot> dirty = system.snapshotDirty();
        for (ShieldBankSnapshot snapshot : dirty) {
            store.save(snapshot);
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
     * Loads every persisted bank into an empty system.
     *
     * @param system the system to fill
     * @return how many banks were restored
     */
    public int loadAll(ShieldSystem system) {
        Objects.requireNonNull(system, "system");
        List<ShieldBankSnapshot> snapshots = store.loadAll();
        List<ShieldBankSnapshot> restored = new ArrayList<>();
        try {
            for (ShieldBankSnapshot snapshot : snapshots) {
                system.install(snapshot);
                restored.add(snapshot);
            }
        } catch (RuntimeException failed) {
            for (ShieldBankSnapshot snapshot : restored) {
                system.uninstall(snapshot.ship());
            }
            throw failed;
        }
        system.acknowledge(snapshots);
        return snapshots.size();
    }
}
