package dev.voidcraft.model.transporter;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;

/**
 * Where a passenger's feet go, in the space it is meaningful in (ADR-0152 D4).
 *
 * <p>A position aboard a hull is always a {@link Ship} anchor in that ship's model space and is resolved through the
 * ship's live frame at the commit tick, so a moving or turning destination is landed on where it is then, not where
 * it was when the target was chosen. A {@link World} anchor is for a place that is not a ship.
 */
public sealed interface TransportAnchor permits TransportAnchor.Ship, TransportAnchor.World {

    /**
     * Feet on a ship, in its model space.
     *
     * @param ship the ship
     * @param feet the feet position, ship-local
     */
    record Ship(ShipKey ship, ModelPoint feet) implements TransportAnchor {

        public Ship {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(feet, "feet");
            requireFinite(feet.x(), feet.y(), feet.z());
        }
    }

    /**
     * Feet in a dimension, in world space.
     *
     * @param dimension the dimension
     * @param feet the feet position
     */
    record World(DimensionKey dimension, WorldPoint feet) implements TransportAnchor {

        public World {
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(feet, "feet");
            requireFinite(feet.x(), feet.y(), feet.z());
        }
    }

    private static void requireFinite(double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("anchor coordinates must be finite, got " + x + ", " + y + ", " + z);
        }
    }
}
