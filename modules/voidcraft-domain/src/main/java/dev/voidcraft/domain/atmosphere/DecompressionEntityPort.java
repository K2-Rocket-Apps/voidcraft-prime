package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.DecompressionEntityKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;

/** Engine-neutral, bounded server entity access owned by the Ship API adapter boundary. */
public interface DecompressionEntityPort {

    /** Query at most {@code limit} nearby entities, already mapped into ship-local space. */
    DecompressionCandidateBatch candidates(
            ShipHandle ship, ShipFrame frame, ModelPoint source, double radiusMetres, int limit);

    /** Whether an entity or other solid obstruction currently occupies a closing door cell. */
    boolean bulkheadObstructed(ShipHandle ship, ShipFrame frame, BlockCell cell);

    /** Apply one final server-authoritative ship-local velocity change. */
    boolean applyVelocityChange(
            ShipHandle ship,
            ShipFrame frame,
            DecompressionEntityKey entity,
            ModelVector velocityChangeModel);
}
