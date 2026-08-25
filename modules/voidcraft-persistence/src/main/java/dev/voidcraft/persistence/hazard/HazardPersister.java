package dev.voidcraft.persistence.hazard;

import dev.voidcraft.domain.hazard.HazardSystem;
import dev.voidcraft.model.hazard.HazardShipSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

/** P10 save/load coordinator that never replaces an unreadable file with guessed state. */
public final class HazardPersister {
    private final HazardStore store;
    private final Map<ShipKey, HazardShipSnapshot> pending = new LinkedHashMap<>();

    public HazardPersister(HazardStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    public int loadAll(BiConsumer<String, RuntimeException> onUnreadable) {
        Objects.requireNonNull(onUnreadable, "onUnreadable");
        int loaded = 0;
        for (HazardStore.StoredShip entry : store.loadAll()) {
            if (entry.failure().isPresent()) {
                onUnreadable.accept(entry.file(), entry.failure().orElseThrow());
            } else {
                HazardShipSnapshot snapshot = entry.snapshot().orElseThrow();
                pending.put(snapshot.ship(), snapshot);
                loaded++;
            }
        }
        return loaded;
    }

    public int installPending(HazardSystem hazards) {
        Objects.requireNonNull(hazards, "hazards");
        int installed = 0;
        for (ShipKey ship : List.copyOf(pending.keySet())) {
            if (hazards.trackedShips().contains(ship)) {
                hazards.install(pending.remove(ship));
                installed++;
            }
        }
        return installed;
    }

    public int saveDirty(HazardSystem hazards) {
        Objects.requireNonNull(hazards, "hazards");
        List<HazardShipSnapshot> snapshots = hazards.snapshotDirty();
        for (HazardShipSnapshot snapshot : snapshots) {
            store.save(snapshot);
        }
        hazards.acknowledge(snapshots);
        Set<ShipKey> retired = new LinkedHashSet<>(hazards.retiredShips());
        for (ShipKey ship : retired) {
            pending.remove(ship);
            store.delete(ship);
        }
        hazards.acknowledgeRetired(retired);
        return snapshots.size() + retired.size();
    }
}
