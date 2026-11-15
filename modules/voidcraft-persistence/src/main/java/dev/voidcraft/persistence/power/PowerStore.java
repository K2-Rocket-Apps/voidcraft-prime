package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.PowerGraphPersistState;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Optional;

/** Durable store for per-ship power graphs. */
public interface PowerStore {

    /**
     * Loads one ship's graph if the file exists.
     *
     * @param ship the ship
     * @return the durable graph, or empty when no file exists
     */
    Optional<PowerGraphPersistState> load(ShipKey ship);

    /** In-memory stores may reuse load; file stores must bound transfer reads and decoding to the 1 MiB bundle cap. */
    default Optional<PowerGraphPersistState> loadForTransfer(ShipKey ship) { return load(ship); }

    /**
     * Writes one ship's graph.
     *
     * @param state the durable graph
     */
    void save(PowerGraphPersistState state);

    /**
     * Deletes one ship's file if it exists.
     *
     * @param ship the ship
     */
    void delete(ShipKey ship);

    /**
     * Every ship file currently in the store.
     *
     * @return durable graphs
     */
    List<PowerGraphPersistState> loadAll();
}
