package dev.voidcraft.persistence.atmosphere;

import dev.voidcraft.model.atmosphere.AtmosphereShipSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Optional;

/** Durable store for per-ship breach cells. */
public interface AtmosphereStore {

    /**
     * Loads one ship's breaches if the file exists.
     *
     * @param ship the ship
     * @return the snapshot, or empty when no file exists
     */
    Optional<AtmosphereShipSnapshot> load(ShipKey ship);

    /**
     * Writes one ship's breaches.
     *
     * @param snapshot the breaches
     */
    void save(AtmosphereShipSnapshot snapshot);

    /**
     * Deletes one ship's file if it exists.
     *
     * @param ship the ship
     */
    void delete(ShipKey ship);

    /**
     * Every ship file currently in the store, paired with the ship it belongs to.
     *
     * <p>A file this build cannot read is reported as a {@link StoredShip} carrying the failure
     * rather than thrown, so one unreadable ship cannot stop every other ship from loading.
     *
     * @return one entry per file
     */
    List<StoredShip> loadAll();

    /**
     * One stored file: either a snapshot or the named reason it could not be read.
     *
     * @param file the file's name, for a log line that points at something real
     * @param snapshot the breaches, empty when the file was unreadable
     * @param failure why it was unreadable, empty when the snapshot is present
     */
    record StoredShip(
            String file,
            Optional<AtmosphereShipSnapshot> snapshot,
            Optional<RuntimeException> failure) {

        public StoredShip {
            if (snapshot.isPresent() == failure.isPresent()) {
                throw new IllegalArgumentException(
                        "a stored ship has exactly one of a snapshot or a failure");
            }
        }

        /**
         * A file that read cleanly.
         *
         * @param file the file name
         * @param snapshot the breaches
         * @return the entry
         */
        public static StoredShip loaded(String file, AtmosphereShipSnapshot snapshot) {
            return new StoredShip(file, Optional.of(snapshot), Optional.empty());
        }

        /**
         * A file this build could not read.
         *
         * @param file the file name
         * @param failure why
         * @return the entry
         */
        public static StoredShip unreadable(String file, RuntimeException failure) {
            return new StoredShip(file, Optional.empty(), Optional.of(failure));
        }
    }
}
