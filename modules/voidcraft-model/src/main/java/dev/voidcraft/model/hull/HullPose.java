package dev.voidcraft.model.hull;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/** The ship's fixed pivot, orientation, linear velocity and angular velocity in region space. */
public record HullPose(RegionId region, double px, double py, double pz, double qx, double qy, double qz, double qw,
        double vx, double vy, double vz, double wx, double wy, double wz) {

    public HullPose {
        Objects.requireNonNull(region, "region");
        // Use the space types' checks, also when reading scalars off the wire.
        new WorldPoint(px, py, pz);
        new Rotation(qx, qy, qz, qw);
        new WorldVector(vx, vy, vz);
        new WorldVector(wx, wy, wz);
    }

    /** The concrete world point occupied by the fixed pivot. */
    public WorldPoint pivot() {
        return new WorldPoint(px, py, pz);
    }

    /** The rotation from deck to world axes. */
    public Rotation rotation() {
        return new Rotation(qx, qy, qz, qw);
    }

    /** Subtract the fixed deck pivot before rotating, so only the small displacement turns. */
    public WorldPoint toWorld(ModelPoint point) {
        return pivot().plus(rotation().rotate(point.minus(ShipBand.PIVOT)));
    }

    /** Return the same point in the ship level's shared band. */
    public ModelPoint toShip(WorldPoint point) {
        return ShipBand.PIVOT.plus(rotation().unrotate(point.minus(pivot())));
    }
}
