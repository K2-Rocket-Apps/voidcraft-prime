package dev.voidcraft.persistence.drone;

import dev.voidcraft.model.drone.DroneFleetSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Durable per-ship drone fleet saves. */
public interface DroneFleetStore {

    /** @return every saved fleet, each loaded or with the reason it could not be */
    List<StoredFleet> loadAll();

    /** Writes one fleet, replacing its previous save atomically. */
    void save(DroneFleetSnapshot snapshot);

    /** Forgets a retired ship's fleet. */
    void delete(ShipKey ship);

    /** One file's outcome. */
    record StoredFleet(String file, Optional<DroneFleetSnapshot> snapshot, Optional<RuntimeException> failure) {

        public StoredFleet {
            Objects.requireNonNull(file, "file");
            Objects.requireNonNull(snapshot, "snapshot");
            Objects.requireNonNull(failure, "failure");
            if (snapshot.isPresent() == failure.isPresent()) {
                throw new IllegalArgumentException("a stored fleet needs exactly one outcome");
            }
        }

        public static StoredFleet loaded(String file, DroneFleetSnapshot snapshot) {
            return new StoredFleet(file, Optional.of(snapshot), Optional.empty());
        }

        public static StoredFleet unreadable(String file, RuntimeException failure) {
            return new StoredFleet(file, Optional.empty(), Optional.of(failure));
        }
    }
}
