package dev.voidcraft.persistence.atmosphere;

import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.model.atmosphere.AtmosphereShipSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Writes only ships whose breach set changed, and re-stages persisted breaches onto a live
 * {@link CompartmentTopologySystem}.
 *
 * <p>Loading is deliberately per-ship tolerant. One unreadable file must not stop the other ships
 * on the server from loading, and it must not be deleted: it is reported through the caller's
 * handler and left on disk. The ship it belongs to simply rebuilds its topology from authored
 * blocks with no breaches — the safe direction, because a lost breach reports a room as merged
 * with the exterior rather than as sealed when it is not.
 */
public final class AtmospherePersister {

    private final AtmosphereStore store;
    private final Map<ShipKey, AtmosphereShipSnapshot> pendingInstall = new LinkedHashMap<>();

    /**
     * @param store the durable store
     */
    public AtmospherePersister(AtmosphereStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    /**
     * Reads every persisted ship, retaining what it finds until the ships are admitted.
     *
     * <p>A ship is normally not tracked yet when the server starts, so breaches are held here and
     * applied by {@link #installPending(CompartmentTopologySystem)} once the ship exists.
     *
     * @param onUnreadable called once per file this build could not read
     * @return how many ships were read successfully
     */
    public int loadAll(BiConsumer<String, RuntimeException> onUnreadable) {
        Objects.requireNonNull(onUnreadable, "onUnreadable");
        int loaded = 0;
        for (AtmosphereStore.StoredShip stored : store.loadAll()) {
            if (stored.failure().isPresent()) {
                onUnreadable.accept(stored.file(), stored.failure().orElseThrow());
                continue;
            }
            AtmosphereShipSnapshot snapshot = stored.snapshot().orElseThrow();
            pendingInstall.put(snapshot.ship(), snapshot);
            loaded++;
        }
        return loaded;
    }

    /**
     * Stage retained breaches onto every ship the system now tracks.
     *
     * @param system the live topology
     * @return how many ships were staged
     */
    public int installPending(CompartmentTopologySystem system) {
        Objects.requireNonNull(system, "system");
        if (pendingInstall.isEmpty()) {
            return 0;
        }
        Set<ShipKey> tracked = system.trackedShips();
        int installed = 0;
        for (ShipKey ship : List.copyOf(pendingInstall.keySet())) {
            if (!tracked.contains(ship)) {
                continue;
            }
            AtmosphereShipSnapshot snapshot = pendingInstall.remove(ship);
            system.installBreaches(ship, snapshot.breaches());
            installed++;
        }
        return installed;
    }

    /** Ships whose persisted breaches have been read but whose ship is not tracked yet. */
    public int pendingShips() {
        return pendingInstall.size();
    }

    /**
     * Persists ships whose breach set changed and acknowledges them.
     *
     * @param system the live topology
     * @return how many ships were written or deleted
     */
    public int saveDirty(CompartmentTopologySystem system) {
        Objects.requireNonNull(system, "system");
        int written = 0;
        for (ShipKey ship : system.dirtyShips()) {
            store.save(new AtmosphereShipSnapshot(ship, system.breachCells(ship)));
            system.markClean(ship);
            written++;
        }
        // A retired ship is no longer dirty — it is no longer tracked at all — so the delete its
        // last state implied would never happen without this. Same shape ShieldPersister uses.
        Set<ShipKey> retired = system.retiredShips();
        for (ShipKey ship : retired) {
            forget(ship);
            written++;
        }
        if (!retired.isEmpty()) {
            system.acknowledgeRetired(retired);
        }
        return written;
    }

    /**
     * Forget a retired ship's durable breaches.
     *
     * @param ship the ship
     */
    public void forget(ShipKey ship) {
        pendingInstall.remove(Objects.requireNonNull(ship, "ship"));
        store.delete(ship);
    }
}
