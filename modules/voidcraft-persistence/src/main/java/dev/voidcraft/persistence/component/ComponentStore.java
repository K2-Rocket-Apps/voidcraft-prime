package dev.voidcraft.persistence.component;

import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Optional;

/**
 * Durable storage for the component catalog and per-ship component snapshots.
 *
 * <p>Writes are per dirty ship plus the catalog counter. A ship that has not changed is not
 * rewritten. Load of a missing ship file is empty, not an error; load of a corrupt or future-schema
 * file is an exception and must not delete the file.
 */
public interface ComponentStore {

    /**
     * Loads the minting counter, or {@link ComponentCatalogSnapshot#EMPTY} when no catalog file
     * exists yet.
     *
     * @return the catalog snapshot
     */
    ComponentCatalogSnapshot loadCatalog();

    /**
     * Atomically replaces the catalog file.
     *
     * @param snapshot the catalog to persist
     */
    void saveCatalog(ComponentCatalogSnapshot snapshot);

    /**
     * Loads one ship's components, or empty when that ship has no file.
     *
     * @param ship the ship
     * @return the snapshot, or empty
     */
    Optional<ComponentShipSnapshot> loadShip(ShipKey ship);

    /**
     * Atomically replaces one ship's file.
     *
     * @param snapshot the ship snapshot
     */
    void saveShip(ComponentShipSnapshot snapshot);

    /** Deletes a tombstoned ship's durable component file when one exists. */
    void deleteShip(ShipKey ship);

    /**
     * Every ship that currently has a component file.
     *
     * @return the ship keys, in directory iteration order
     */
    List<ShipKey> listShips();
}
