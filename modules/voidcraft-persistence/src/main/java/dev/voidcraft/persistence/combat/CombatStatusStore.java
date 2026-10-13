package dev.voidcraft.persistence.combat;

import dev.voidcraft.model.combat.ShipCombatRecord;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Durable store boundary for each ship's combat status record. */
public interface CombatStatusStore {

    /** @return every stored record, or why one could not be read */
    List<StoredShip> loadAll();

    /** @param record the record to store, replacing the ship's previous one */
    void save(ShipCombatRecord record);

    /** @param ship the ship whose record to delete */
    void delete(ShipKey ship);

    /**
     * One stored file.
     *
     * @param file its name
     * @param record what it holds, when readable
     * @param failure why it could not be read, otherwise
     */
    record StoredShip(String file, Optional<ShipCombatRecord> record, Optional<RuntimeException> failure) {

        public StoredShip {
            Objects.requireNonNull(file, "file");
            Objects.requireNonNull(record, "record");
            Objects.requireNonNull(failure, "failure");
            if (record.isPresent() == failure.isPresent()) {
                throw new IllegalArgumentException("a stored ship holds exactly one of a record or a failure");
            }
        }

        public static StoredShip loaded(String file, ShipCombatRecord record) {
            return new StoredShip(file, Optional.of(record), Optional.empty());
        }

        public static StoredShip unreadable(String file, RuntimeException failure) {
            return new StoredShip(file, Optional.empty(), Optional.of(failure));
        }
    }
}
