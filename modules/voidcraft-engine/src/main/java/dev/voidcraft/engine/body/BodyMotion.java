package dev.voidcraft.engine.body;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * Where a body is and how it moves, in the region's own space.
 *
 * @param pivot    where the body's cell origin (0, 0, 0) is; it does not move in the body when blocks break
 * @param rotation from the body's axes to the region's
 * @param velocity of the centre of mass, in metres a second
 * @param spin     in radians a second, about the region's axes
 */
public record BodyMotion(WorldPoint pivot, Rotation rotation, WorldVector velocity, WorldVector spin) {

    public BodyMotion {
        Objects.requireNonNull(pivot, "pivot");
        Objects.requireNonNull(rotation, "rotation");
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(spin, "spin");
    }

    /** A body that lies still at a place. */
    public static BodyMotion still(WorldPoint pivot, Rotation rotation) {
        return new BodyMotion(pivot, rotation, WorldVector.ZERO, WorldVector.ZERO);
    }

    /** The same place and attitude with another speed. */
    public BodyMotion moving(WorldVector newVelocity) {
        return new BodyMotion(pivot, rotation, newVelocity, spin);
    }

    /** Where a point of the body is in the region. */
    public WorldPoint toRegion(ModelPoint point) {
        return pivot.plus(rotation.rotate(new ModelVector(point.x(), point.y(), point.z())));
    }

    /** Where a point of the region is in the body. */
    public ModelPoint toBody(WorldPoint point) {
        ModelVector at = rotation.unrotate(point.minus(pivot));
        return new ModelPoint(at.x(), at.y(), at.z());
    }
}
