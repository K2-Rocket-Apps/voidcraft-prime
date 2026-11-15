package dev.voidcraft.persistence.shield;

import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Optional;

/** Durable store for per-ship shield banks. */
public interface ShieldStore {

    /**
     * Loads one ship's bank if the file exists.
     *
     * @param ship the ship
     * @return the snapshot, or empty when no file exists
     */
    Optional<ShieldBankSnapshot> load(ShipKey ship);

    /** Selected transfer file, with bounded reads and owner validation in filesystem implementations. */
    default Optional<ShieldBankSnapshot> loadForTransfer(ShipKey ship) { return load(ship); }

    /**
     * Writes one ship's bank.
     *
     * @param snapshot the bank
     */
    void save(ShieldBankSnapshot snapshot);

    /**
     * Deletes one ship's file if it exists.
     *
     * @param ship the ship
     */
    void delete(ShipKey ship);

    /**
     * Every ship file currently in the store.
     *
     * @return snapshots
     */
    List<ShieldBankSnapshot> loadAll();
}
