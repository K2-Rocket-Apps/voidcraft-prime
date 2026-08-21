package dev.voidcraft.persistence.damage;

import dev.voidcraft.model.damage.DamageStateSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Optional;

/** Durable store for partial block integrity and queued damage, partitioned by ship. */
public interface DamageStore {

    Optional<DamageStateSnapshot> load(ShipKey ship);

    void save(DamageStateSnapshot snapshot);

    void delete(ShipKey ship);

    List<DamageStateSnapshot> loadAll();
}
