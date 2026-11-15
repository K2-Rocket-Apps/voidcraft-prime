package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.PowerAllocationPersistState;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Optional;

/** Durable store for per-ship allocation state. */
public interface PowerAllocationStore {

    /**
     * Loads one ship's allocation state if the file exists.
     *
     * @param ship the ship
     * @return the durable state, or empty when no file exists
     */
    Optional<PowerAllocationPersistState> load(ShipKey ship);

    /** In-memory stores may reuse load; file stores must bound transfer reads and decoding to the 1 MiB bundle cap. */
    default Optional<PowerAllocationPersistState> loadForTransfer(ShipKey ship) { return load(ship); }

    /**
     * Writes one ship's allocation state.
     *
     * @param state the durable state
     */
    void save(PowerAllocationPersistState state);

    /**
     * Deletes one ship's file if it exists.
     *
     * @param ship the ship
     */
    void delete(ShipKey ship);

    /**
     * Every ship file currently in the store.
     *
     * @return durable states
     */
    List<PowerAllocationPersistState> loadAll();
}
