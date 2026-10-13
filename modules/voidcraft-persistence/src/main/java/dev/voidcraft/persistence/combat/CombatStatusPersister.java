package dev.voidcraft.persistence.combat;

import dev.voidcraft.domain.combat.ShipCombatStatusSystem;
import dev.voidcraft.model.combat.ShipCombatRecord;
import dev.voidcraft.model.ship.ShipKey;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * P10 save and P2 restore of every ship's combat status (Issue #312), the hazard persister's
 * pattern: loaded records wait until their ship is tracked, dirty records are written and
 * acknowledged, and a retired ship's file is deleted. An unreadable file is reported and left alone.
 */
public final class CombatStatusPersister {

    private final CombatStatusStore store;
    private final Map<ShipKey, ShipCombatRecord> pending = new LinkedHashMap<>();

    /**
     * @param store the store
     */
    public CombatStatusPersister(CombatStatusStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    /**
     * Reads every stored record into the pending set.
     *
     * @param onUnreadable told the name and failure of each file that could not be read
     * @return how many were read
     */
    public int loadAll(BiConsumer<String, RuntimeException> onUnreadable) {
        Objects.requireNonNull(onUnreadable, "onUnreadable");
        int loaded = 0;
        for (CombatStatusStore.StoredShip entry : store.loadAll()) {
            if (entry.failure().isPresent()) {
                onUnreadable.accept(entry.file(), entry.failure().orElseThrow());
            } else {
                ShipCombatRecord record = entry.record().orElseThrow();
                pending.put(record.ship(), record);
                loaded++;
            }
        }
        return loaded;
    }

    /**
     * Installs each pending record whose ship the system now tracks.
     *
     * @param system the status system
     * @return how many were installed
     */
    public int installPending(ShipCombatStatusSystem system) {
        Objects.requireNonNull(system, "system");
        if (pending.isEmpty()) {
            return 0;
        }
        Set<ShipKey> tracked = system.trackedShips();
        int installed = 0;
        for (ShipKey ship : List.copyOf(pending.keySet())) {
            if (tracked.contains(ship)) {
                system.install(pending.remove(ship));
                installed++;
            }
        }
        return installed;
    }

    /**
     * Writes every dirty record and deletes every retired ship's.
     *
     * @param system the status system
     * @return files written and deleted
     */
    public int saveDirty(ShipCombatStatusSystem system) {
        Objects.requireNonNull(system, "system");
        List<ShipCombatRecord> records = system.snapshotDirty();
        for (ShipCombatRecord record : records) {
            store.save(record);
        }
        system.acknowledge(records);
        Set<ShipKey> retired = new LinkedHashSet<>(system.retiredShips());
        for (ShipKey ship : retired) {
            pending.remove(ship);
            store.delete(ship);
        }
        system.acknowledgeRetired(retired);
        return records.size() + retired.size();
    }

    /** @return records loaded and not yet installed */
    public int pendingCount() {
        return pending.size();
    }
}
