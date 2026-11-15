package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.ReactorPersistState;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Optional;

/** Durable store for per-ship reactor/thermal state. */
public interface ReactorStore {

    /**
     * Loads one ship's reactor state if the file exists.
     *
     * @param ship the ship
     * @return the durable state, or empty when no file exists
     */
    Optional<ReactorPersistState> load(ShipKey ship);

    /** A transfer requires a bounded selected-file read; unsupported stores must refuse rather than scan. */
    default Optional<ReactorPersistState> loadForTransfer(ShipKey ship) {
        throw new UnsupportedOperationException("selected reactor reads are unavailable");
    }

    /**
     * Writes one ship's reactor state.
     *
     * @param state the durable state
     */
    void save(ReactorPersistState state);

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
    List<ReactorPersistState> loadAll();
}
