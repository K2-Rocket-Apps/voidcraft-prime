package dev.voidcraft.persistence.drone;

import dev.voidcraft.domain.drone.RepairDroneSystem;
import dev.voidcraft.model.drone.DroneFleetSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Loads saved fleets into the drone system at server start and writes changed fleets on the save cadence. A fleet
 * is installed whole before the first tick; an unreadable file is reported and left on disk for an operator.
 */
public final class DroneFleetPersister {

    private final DroneFleetStore store;

    public DroneFleetPersister(DroneFleetStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    /** @return how many fleets were installed */
    public int loadAll(RepairDroneSystem drones, BiConsumer<String, RuntimeException> onUnreadable) {
        Objects.requireNonNull(drones, "drones");
        Objects.requireNonNull(onUnreadable, "onUnreadable");
        int loaded = 0;
        for (DroneFleetStore.StoredFleet stored : store.loadAll()) {
            if (stored.failure().isPresent()) {
                FileDroneFleetStore.carrierFromFilename(stored.file()).ifPresent(drones::unreadableSave);
                onUnreadable.accept(stored.file(), stored.failure().orElseThrow());
                continue;
            }
            try {
                drones.install(stored.snapshot().orElseThrow());
                loaded++;
            } catch (IllegalArgumentException | IllegalStateException refused) {
                drones.unreadableSave(stored.snapshot().orElseThrow().ship());
                onUnreadable.accept(stored.file(), refused);
            }
        }
        return loaded;
    }

    /** @return files written or deleted */
    public int saveDirty(RepairDroneSystem drones) {
        Objects.requireNonNull(drones, "drones");
        List<DroneFleetSnapshot> snapshots = drones.snapshotDirty();
        for (DroneFleetSnapshot snapshot : snapshots) {
            store.save(snapshot);
        }
        drones.acknowledge(snapshots);
        Set<ShipKey> retired = new LinkedHashSet<>(drones.retiredShips());
        for (ShipKey ship : retired) {
            store.delete(ship);
        }
        drones.acknowledgeRetired(retired);
        return snapshots.size() + retired.size();
    }
}
