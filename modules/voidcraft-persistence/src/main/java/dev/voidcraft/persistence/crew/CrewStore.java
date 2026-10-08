package dev.voidcraft.persistence.crew;

import dev.voidcraft.model.crew.CrewIdentities;
import dev.voidcraft.model.crew.CrewShipSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Per-ship durable store for crew rosters and task boards, and the framework's identity marks. */
public interface CrewStore {

    /**
     * Every stored ship, readable or not. An unreadable one is set aside where no save will overwrite it, and
     * reported with the name it was set aside under.
     *
     * @return every stored ship
     */
    List<StoredShip> loadAll();

    /** @param snapshot one ship's state; an empty one deletes the ship's file */
    void save(CrewShipSnapshot snapshot);

    /** @param ship a ship whose stored state is to be deleted */
    void delete(ShipKey ship);

    /**
     * @return the stored identity marks, empty when none were ever saved
     * @throws UnreadableCrewFileException when they cannot be read and the file has been set aside
     * @throws CorruptCrewDataException when they cannot be read
     * @throws UnsupportedCrewSchemaException when they were written by a schema this runtime does not know
     */
    Optional<CrewIdentities> loadIdentities();

    /** @param identities the identity marks to keep */
    void saveIdentities(CrewIdentities identities);

    /** A decoded file, or a failure set aside for a compatible future build. */
    record StoredShip(String file, Optional<CrewShipSnapshot> snapshot, Optional<RuntimeException> failure) {

        public StoredShip {
            Objects.requireNonNull(file, "file");
            Objects.requireNonNull(snapshot, "snapshot");
            Objects.requireNonNull(failure, "failure");
            if (snapshot.isPresent() == failure.isPresent()) {
                throw new IllegalArgumentException("a stored crew entry needs exactly one outcome");
            }
        }

        public static StoredShip loaded(String file, CrewShipSnapshot snapshot) {
            return new StoredShip(file, Optional.of(snapshot), Optional.empty());
        }

        public static StoredShip unreadable(String file, RuntimeException failure) {
            return new StoredShip(file, Optional.empty(), Optional.of(failure));
        }
    }
}
