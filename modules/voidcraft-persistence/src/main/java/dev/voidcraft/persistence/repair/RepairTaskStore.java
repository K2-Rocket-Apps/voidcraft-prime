package dev.voidcraft.persistence.repair;

import dev.voidcraft.model.repair.RepairShipSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Per-ship durable store for retained server-issued repair work. */
public interface RepairTaskStore {

    List<StoredShip> loadAll();

    void save(RepairShipSnapshot snapshot);

    void delete(ShipKey ship);

    /** A successfully decoded file or a failure left in place for a compatible future build. */
    record StoredShip(String file, Optional<RepairShipSnapshot> snapshot, Optional<RuntimeException> failure) {

        public StoredShip {
            Objects.requireNonNull(file, "file");
            Objects.requireNonNull(snapshot, "snapshot");
            Objects.requireNonNull(failure, "failure");
            if (snapshot.isPresent() == failure.isPresent()) {
                throw new IllegalArgumentException("stored repair task entry needs exactly one outcome");
            }
        }

        public static StoredShip loaded(String file, RepairShipSnapshot snapshot) {
            return new StoredShip(file, Optional.of(snapshot), Optional.empty());
        }

        public static StoredShip unreadable(String file, RuntimeException failure) {
            return new StoredShip(file, Optional.empty(), Optional.of(failure));
        }
    }
}
