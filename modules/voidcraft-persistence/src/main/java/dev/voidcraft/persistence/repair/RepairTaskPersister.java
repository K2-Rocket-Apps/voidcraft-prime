package dev.voidcraft.persistence.repair;

import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.model.repair.RepairShipSnapshot;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

/** P10 coordinator for restart-safe outstanding physical repair tasks. */
public final class RepairTaskPersister {

    private final RepairTaskStore store;
    private final Map<ShipKey, RepairShipSnapshot> pending = new LinkedHashMap<>();

    public RepairTaskPersister(RepairTaskStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    /** Reads retained tasks and leaves unreadable inputs untouched. */
    public int loadAll(BiConsumer<String, RuntimeException> onUnreadable) {
        Objects.requireNonNull(onUnreadable, "onUnreadable");
        int loaded = 0;
        for (RepairTaskStore.StoredShip stored : store.loadAll()) {
            if (stored.failure().isPresent()) {
                onUnreadable.accept(stored.file(), stored.failure().orElseThrow());
            } else {
                RepairShipSnapshot snapshot = stored.snapshot().orElseThrow();
                pending.put(snapshot.ship(), snapshot);
                loaded++;
            }
        }
        return loaded;
    }

    /** Reserves all loaded work-order identities before any active ship can mint a new task. */
    public void reservePendingTaskIds(RepairSystem repairs) {
        Objects.requireNonNull(repairs, "repairs");
        for (RepairShipSnapshot snapshot : pending.values()) {
            for (var task : snapshot.tasks()) {
                repairs.reserveTaskIdsThrough(task.id());
            }
        }
    }

    /** Applies saved work only once the matching logical ship incarnation is active. */
    public int installPending(RepairSystem repairs, Iterable<ShipHandle> active) {
        Objects.requireNonNull(repairs, "repairs");
        Objects.requireNonNull(active, "active");
        Map<ShipKey, ShipHandle> handles = new LinkedHashMap<>();
        for (ShipHandle handle : active) {
            handles.put(handle.ship(), handle);
        }
        int installed = 0;
        for (ShipKey ship : List.copyOf(pending.keySet())) {
            ShipHandle handle = handles.get(ship);
            if (handle == null) {
                continue;
            }
            repairs.installSnapshot(handle, pending.get(ship));
            pending.remove(ship);
            installed++;
        }
        return installed;
    }

    /** Saves dirty repair task snapshots and deletes retired-ship files. */
    public int saveDirty(RepairSystem repairs) {
        Objects.requireNonNull(repairs, "repairs");
        List<RepairShipSnapshot> snapshots = repairs.snapshotDirty();
        for (RepairShipSnapshot snapshot : snapshots) {
            store.save(snapshot);
        }
        repairs.acknowledge(snapshots);
        Set<ShipKey> retired = new LinkedHashSet<>(repairs.retiredShips());
        for (ShipKey ship : retired) {
            pending.remove(ship);
            store.delete(ship);
        }
        repairs.acknowledgeRetired(retired);
        return snapshots.size() + retired.size();
    }
}
