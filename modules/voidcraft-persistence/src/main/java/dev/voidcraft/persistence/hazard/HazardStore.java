package dev.voidcraft.persistence.hazard;

import dev.voidcraft.model.hazard.HazardShipSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Durable store boundary for one ship's retained hazards. */
public interface HazardStore {
    List<StoredShip> loadAll();
    void save(HazardShipSnapshot snapshot);
    void delete(ShipKey ship);

    record StoredShip(String file, Optional<HazardShipSnapshot> snapshot, Optional<RuntimeException> failure) {
        public StoredShip {
            Objects.requireNonNull(file, "file");
            Objects.requireNonNull(snapshot, "snapshot");
            Objects.requireNonNull(failure, "failure");
            if (snapshot.isPresent() == failure.isPresent()) {
                throw new IllegalArgumentException("stored ship holds exactly one of snapshot or failure");
            }
        }

        public static StoredShip loaded(String file, HazardShipSnapshot snapshot) {
            return new StoredShip(file, Optional.of(snapshot), Optional.empty());
        }

        public static StoredShip unreadable(String file, RuntimeException failure) {
            return new StoredShip(file, Optional.empty(), Optional.of(failure));
        }
    }
}
