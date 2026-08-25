package dev.voidcraft.domain.hazard;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;

/** Bounded lookup of configured combustible neighbours for one active fire. */
@FunctionalInterface
public interface HazardSpreadPort {

    /**
     * Whether a configured local fuel/material condition permits initial ignition at this cell.
     *
     * <p>Implementations that only provide spread targets may retain the compatibility default;
     * the production Ship API implementation samples the exact cell.
     */
    default boolean ignitable(ShipHandle ship, BlockCell cell) {
        return true;
    }

    List<BlockCell> targets(ShipHandle ship, BlockCell source, int limit);
}
