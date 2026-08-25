package dev.voidcraft.domain.hazard;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;

/** Bounded lookup of configured combustible neighbours for one active fire. */
@FunctionalInterface
public interface HazardSpreadPort {
    List<BlockCell> targets(ShipHandle ship, BlockCell source, int limit);
}
