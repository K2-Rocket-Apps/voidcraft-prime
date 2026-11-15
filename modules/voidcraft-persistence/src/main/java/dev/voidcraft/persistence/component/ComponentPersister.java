package dev.voidcraft.persistence.component;

import dev.voidcraft.domain.component.ComponentPersistBatch;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentShipPersist;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Writes only dirty ships plus a dirty minting catalog, and rehydrates a registry from the store.
 *
 * <p>The game thread takes an immutable {@link ComponentPersistBatch} and this class writes bytes.
 * The caller decides the thread. ADR-0003 D7 forbids performing the write inline on the tick; tests
 * may call {@link #saveDirty} directly because they are not a tick. A failed {@link #loadAll} rolls
 * the registry back to empty rather than leaving a half-restored live set.
 */
public final class ComponentPersister {

    private final ComponentStore store;

    /**
     * @param store the durable store
     */
    public ComponentPersister(ComponentStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    /**
     * Persists the dirty catalog counter and every currently dirty ship, then acknowledges the
     * snapshot so later mutations keep their dirty bits.
     *
     * @param registry the live registry
     */
    public void saveDirty(ComponentRegistry registry) {
        Objects.requireNonNull(registry, "registry");
        Optional<ComponentPersistBatch> snapshot = registry.snapshotDirty();
        if (snapshot.isEmpty()) {
            return;
        }
        ComponentPersistBatch batch = snapshot.get();
        saveBatch(batch);
        registry.acknowledge(batch);
    }

    /**
     * A scoped transfer snapshot may predate ordinary saves for other ships. Preserve their newer mint counter on
     * this same serial writer; restoring one ship must never allow another ship's component IDs to be reused.
     */
    void saveTransferCheckpoint(ComponentPersistBatch captured) {
        long next = Math.max(captured.nextKeyValue(), store.loadCatalog().nextKeyValue());
        saveBatch(new ComponentPersistBatch(captured.catalogGeneration(), true, next, captured.ships()));
    }

    /** Writes one immutable game-thread snapshot; safe for a dedicated writer thread. */
    void saveBatch(ComponentPersistBatch batch) {
        Objects.requireNonNull(batch, "batch");
        if (batch.catalogDirty()) {
            store.saveCatalog(new ComponentCatalogSnapshot(batch.nextKeyValue()));
        }
        for (ComponentShipPersist ship : batch.ships()) {
            if (ship.deleted()) {
                store.deleteShip(ship.ship());
            } else {
                store.saveShip(new ComponentShipSnapshot(ship.ship(), ship.records()));
            }
        }
    }

    /**
     * Loads the catalog and every persisted ship into {@code registry}, which must be empty.
     *
     * <p>All ship files are decoded before any live record is inserted. If any file is corrupt or
     * any restore is refused, the registry is returned to empty and the failure is thrown.
     *
     * @param registry the registry to fill
     * @return the ships that were restored
     */
    public List<ShipKey> loadAll(ComponentRegistry registry) {
        Objects.requireNonNull(registry, "registry");
        if (registry.size() != 0) {
            throw new IllegalStateException("cannot load components into a non-empty registry");
        }
        long resumeAt = registry.nextKeyValue();
        try {
            ComponentCatalogSnapshot catalog = store.loadCatalog();
            List<ComponentShipSnapshot> snapshots = new ArrayList<>();
            for (ShipKey ship : store.listShips()) {
                Optional<ComponentShipSnapshot> snapshot = store.loadShip(ship);
                snapshot.ifPresent(snapshots::add);
            }
            registry.advanceNextKeyToAtLeast(catalog.nextKeyValue());
            List<ShipKey> restored = new ArrayList<>(snapshots.size());
            for (ComponentShipSnapshot snapshot : snapshots) {
                ComponentResult<?> result = registry.restoreShip(snapshot.ship(), snapshot.records());
                if (!result.isAvailable()) {
                    throw new CorruptComponentDataException(
                            "persisted components for " + snapshot.ship() + " were refused: "
                                    + result.fault().orElseThrow().code());
                }
                restored.add(snapshot.ship());
            }
            registry.advanceNextKeyToAtLeast(catalog.nextKeyValue());
            if (registry.nextKeyValue() == catalog.nextKeyValue()) {
                registry.markCatalogClean();
            }
            return List.copyOf(restored);
        } catch (RuntimeException failed) {
            registry.abandonLiveState(resumeAt);
            throw failed;
        }
    }
}
