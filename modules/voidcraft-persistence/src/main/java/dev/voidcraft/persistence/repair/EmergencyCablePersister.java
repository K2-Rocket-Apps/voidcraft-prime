package dev.voidcraft.persistence.repair;

import dev.voidcraft.domain.repair.EmergencyCableSystem;
import dev.voidcraft.model.repair.EmergencyCableShipSnapshot;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

/** P10 coordinator for restart-safe temporary-cable state. */
public final class EmergencyCablePersister {

    private final EmergencyCableStore store;
    private final Map<ShipKey, EmergencyCableShipSnapshot> pending = new LinkedHashMap<>();

    public EmergencyCablePersister(EmergencyCableStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    /** Reads cable files and leaves unreadable inputs untouched. */
    public int loadAll(BiConsumer<String, RuntimeException> onUnreadable) {
        Objects.requireNonNull(onUnreadable, "onUnreadable");
        int loaded = 0;
        for (EmergencyCableStore.StoredShip stored : store.loadAll()) {
            if (stored.failure().isPresent()) {
                onUnreadable.accept(stored.file(), stored.failure().orElseThrow());
            } else {
                EmergencyCableShipSnapshot snapshot = stored.snapshot().orElseThrow();
                pending.put(snapshot.ship(), snapshot);
                loaded++;
            }
        }
        return loaded;
    }

    /** Applies saved cables only once the matching ship incarnation is active. */
    public int installPending(EmergencyCableSystem cables, Iterable<ShipHandle> active, TickStamp tick) {
        Objects.requireNonNull(cables, "cables");
        Objects.requireNonNull(active, "active");
        Objects.requireNonNull(tick, "tick");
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
            EmergencyCableShipSnapshot snapshot = pending.remove(ship);
            cables.installSnapshot(handle, snapshot.cables(), tick);
            installed++;
        }
        return installed;
    }

    /** Saves dirty cable snapshots and deletes retired-ship files. */
    public int saveDirty(EmergencyCableSystem cables, TickStamp tick) {
        Objects.requireNonNull(cables, "cables");
        Objects.requireNonNull(tick, "tick");
        List<EmergencyCableShipSnapshot> snapshots = cables.snapshotDirty(tick);
        for (EmergencyCableShipSnapshot snapshot : snapshots) {
            store.save(snapshot);
        }
        cables.acknowledge(snapshots, tick);
        Set<ShipKey> retired = new LinkedHashSet<>(cables.retiredShips());
        for (ShipKey ship : retired) {
            pending.remove(ship);
            store.delete(ship);
        }
        cables.acknowledgeRetired(retired);
        return snapshots.size() + retired.size();
    }
}
