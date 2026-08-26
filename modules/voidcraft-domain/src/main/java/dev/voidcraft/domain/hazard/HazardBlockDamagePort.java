package dev.voidcraft.domain.hazard;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;

/** P8-only bounded hull consequence for already-retained fires. */
@FunctionalInterface
public interface HazardBlockDamagePort {
    int damage(ShipHandle ship, List<BlockCell> cells);
}
