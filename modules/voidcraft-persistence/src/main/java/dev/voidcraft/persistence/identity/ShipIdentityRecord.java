package dev.voidcraft.persistence.identity;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Objects;

/**
 * A durable binding between a Voidcraft {@link ShipKey} and the engine id it was minted from.
 *
 * <p>ADR-0005 found that Valkyrien Skies keeps one ship id for the whole lifetime of a structure,
 * including across a server save and restart, and ADR-0005 D4.8 permits keying per-ship state on it
 * behind the adapter. This is that binding, made durable: the adapter mints a {@link ShipKey} for an
 * engine id once, this record lets that mapping survive a restart, and every later sighting of the
 * same engine id resolves back to the same key rather than minting a new one.
 *
 * <p>The dimension is carried alongside the mapping because ADR-0002 treats it as part of a ship's
 * identity snapshot, not because resolving an engine id needs it.
 *
 * @param key the stable Voidcraft identity
 * @param engineId the Valkyrien Skies ship id this key was minted from
 * @param dimension the dimension the ship was last seen in
 */
public record ShipIdentityRecord(ShipKey key, long engineId, DimensionKey dimension) {

    public ShipIdentityRecord {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(dimension, "dimension");
    }
}
