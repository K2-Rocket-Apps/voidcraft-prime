package dev.voidcraft.model.hull;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;

/** The ship's fixed pivot, orientation, linear velocity and angular velocity in region space. */
public record HullPose(RegionId region, double px, double py, double pz, double qx, double qy, double qz, double qw,
        double vx, double vy, double vz, double wx, double wy, double wz) {

    public WorldPoint toWorld(ModelPoint point) {
        return new WorldPoint(px + point.x(), py + point.y(), pz + point.z());
    }

    public ModelPoint toShip(WorldPoint point) {
        return new ModelPoint(point.x() - px, point.y() - py, point.z() - pz);
    }
}
