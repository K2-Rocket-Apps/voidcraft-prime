package dev.voidcraft.bootstrap.drone;

import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldVector;
import net.minecraft.world.phys.AABB;
import org.joml.Intersectiond;
import org.joml.Vector3d;

/** The bay's swept prism in world space or in a neighbour's model frame. Broad bounds select candidates only. */
final class BayClearanceVolume {
    private static final Vector3d X = new Vector3d(1, 0, 0);
    private static final Vector3d Y = new Vector3d(0, 1, 0);
    private static final Vector3d Z = new Vector3d(0, 0, 1);
    private final Vector3d centre;
    private final Vector3d xAxis;
    private final Vector3d yAxis;
    private final Vector3d zAxis;
    private final Vector3d half;
    private final AABB bounds;

    BayClearanceVolume(ShipFrame carrier, BlockRegion region, ShipFrame neighbour) {
        var lo = region.min();
        var hi = region.max();
        var worldCentre = carrier.toWorld(new ModelPoint((lo.x() + hi.x() + 1.0) * .5,
                (lo.y() + hi.y() + 1.0) * .5, (lo.z() + hi.z() + 1.0) * .5));
        if (neighbour == null) {
            centre = new Vector3d(worldCentre.x(), worldCentre.y(), worldCentre.z());
        } else {
            var local = neighbour.toModel(worldCentre);
            centre = new Vector3d(local.x(), local.y(), local.z());
        }
        xAxis = axis(carrier.toWorld(new ModelVector(1, 0, 0)), neighbour);
        yAxis = axis(carrier.toWorld(new ModelVector(0, 1, 0)), neighbour);
        zAxis = axis(carrier.toWorld(new ModelVector(0, 0, 1)), neighbour);
        double scale = carrier.scale() / (neighbour == null ? 1 : neighbour.scale());
        // A surface merely touching the pocket's boundary (e.g. its supporting roof) is not an intrusion.
        half = new Vector3d((hi.x() - lo.x() + 1) * .5, (hi.y() - lo.y() + 1) * .5,
                (hi.z() - lo.z() + 1) * .5).mul(scale).sub(.0001, .0001, .0001);
        double ex = radius(xAxis.x, yAxis.x, zAxis.x);
        double ey = radius(xAxis.y, yAxis.y, zAxis.y);
        double ez = radius(xAxis.z, yAxis.z, zAxis.z);
        bounds = new AABB(centre.x - ex, centre.y - ey, centre.z - ez, centre.x + ex, centre.y + ey, centre.z + ez);
    }

    private static Vector3d axis(WorldVector world, ShipFrame neighbour) {
        if (neighbour == null) {
            return new Vector3d(world.x(), world.y(), world.z());
        }
        var local = neighbour.toModel(world);
        return new Vector3d(local.x(), local.y(), local.z());
    }

    private double radius(double x, double y, double z) {
        return Math.abs(x) * half.x + Math.abs(y) * half.y + Math.abs(z) * half.z;
    }

    AABB bounds() {
        return bounds;
    }

    boolean intersects(AABB box) {
        if (!bounds.intersects(box)) {
            return false;
        }
        var other = new Vector3d((box.minX + box.maxX) * .5, (box.minY + box.maxY) * .5,
                (box.minZ + box.maxZ) * .5);
        var size = new Vector3d((box.maxX - box.minX) * .5, (box.maxY - box.minY) * .5,
                (box.maxZ - box.minZ) * .5);
        return Intersectiond.testObOb(centre, xAxis, yAxis, zAxis, half, other, X, Y, Z, size);
    }
}
