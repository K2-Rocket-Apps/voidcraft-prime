package dev.voidcraft.domain.transit;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Optional;

/**
 * Where a pad's own name comes from, when it has one: a name a builder gave the placed block.
 * Installed by the platform, which is the side that stores it.
 */
@FunctionalInterface
public interface TurboliftNames {

    /** No pad is named; every stop is labelled by its deck and position. */
    TurboliftNames NONE = (ship, dimension, cell) -> Optional.empty();

    /**
     * @param ship the pad's ship
     * @param dimension the dimension the ship's blocks are stored in
     * @param cell the pad's ship-local cell
     * @return the name the pad was given, empty when it has none
     */
    Optional<String> nameOf(ShipKey ship, DimensionKey dimension, BlockCell cell);
}
