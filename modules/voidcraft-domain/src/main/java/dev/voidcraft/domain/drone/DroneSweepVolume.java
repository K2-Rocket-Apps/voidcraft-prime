package dev.voidcraft.domain.drone;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;

/**
 * A continuous oriented-prism sweep for external obstacles. The prism conservatively contains the flight
 * cylinder. Its coordinates are world coordinates, or one explicitly supplied neighbour's model coordinates.
 */
public final class DroneSweepVolume {
    private static final double EPSILON = 1e-8;
    private static final double[][] WORLD_AXES = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}};
    private final double[] centre;
    private final double[] velocity;
    private final double[][] axes;
    private final double[] half;
    private final BlockCollisionBox bounds;

    public DroneSweepVolume(ShipFrame carrier, ModelPoint from, ModelPoint to,
            DroneAirframeBounds body, ShipFrame obstacleFrame) {
        if (!carrier.isUnitScale() || obstacleFrame != null && !obstacleFrame.isUnitScale()) {
            throw new IllegalArgumentException("drone sweep requires unit-scale frames");
        }
        double pivot = (body.above() - body.below()) * .5;
        centre = point(carrier.toWorld(new ModelPoint(from.x(), from.y() + pivot, from.z())), obstacleFrame);
        double[] end = point(carrier.toWorld(new ModelPoint(to.x(), to.y() + pivot, to.z())), obstacleFrame);
        velocity = new double[] {end[0] - centre[0], end[1] - centre[1], end[2] - centre[2]};
        axes = new double[][] {
            axis(carrier.toWorld(new ModelVector(1, 0, 0)), obstacleFrame),
            axis(carrier.toWorld(new ModelVector(0, 1, 0)), obstacleFrame),
            axis(carrier.toWorld(new ModelVector(0, 0, 1)), obstacleFrame)
        };
        half = new double[] {body.radius(), (body.above() + body.below()) * .5, body.radius()};
        double x = radius(WORLD_AXES[0]), y = radius(WORLD_AXES[1]), z = radius(WORLD_AXES[2]);
        bounds = new BlockCollisionBox(Math.min(centre[0], end[0]) - x, Math.min(centre[1], end[1]) - y,
                Math.min(centre[2], end[2]) - z, Math.max(centre[0], end[0]) + x,
                Math.max(centre[1], end[1]) + y, Math.max(centre[2], end[2]) + z);
    }

    public BlockCollisionBox bounds() {
        return bounds;
    }

    /** Continuous separating-axis test: a thin obstacle between both endpoints still blocks the segment. */
    public boolean intersects(BlockCollisionBox box) {
        double[] middle = {(box.minX() + box.maxX()) * .5, (box.minY() + box.maxY()) * .5,
            (box.minZ() + box.maxZ()) * .5};
        double[] extent = {(box.maxX() - box.minX()) * .5, (box.maxY() - box.minY()) * .5,
            (box.maxZ() - box.minZ()) * .5};
        double[] delta = {centre[0] - middle[0], centre[1] - middle[1], centre[2] - middle[2]};
        double[] interval = {0, 1};
        for (double[] axis : WORLD_AXES) {
            if (!overlap(axis, delta, extent, interval)) {
                return false;
            }
        }
        for (double[] axis : axes) {
            if (!overlap(axis, delta, extent, interval)) {
                return false;
            }
            for (double[] worldAxis : WORLD_AXES) {
                double[] cross = {axis[1] * worldAxis[2] - axis[2] * worldAxis[1],
                    axis[2] * worldAxis[0] - axis[0] * worldAxis[2],
                    axis[0] * worldAxis[1] - axis[1] * worldAxis[0]};
                if (!overlap(cross, delta, extent, interval)) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean overlap(double[] axis, double[] delta, double[] extent, double[] interval) {
        double length = Math.sqrt(dot(axis, axis));
        if (length < EPSILON) {
            return true;
        }
        double reach = radius(axis) + Math.abs(axis[0]) * extent[0] + Math.abs(axis[1]) * extent[1]
                + Math.abs(axis[2]) * extent[2] - EPSILON * length;
        double position = dot(axis, delta), speed = dot(axis, velocity);
        if (Math.abs(speed) < EPSILON) {
            return Math.abs(position) < reach;
        }
        double a = (-reach - position) / speed, b = (reach - position) / speed;
        interval[0] = Math.max(interval[0], Math.min(a, b));
        interval[1] = Math.min(interval[1], Math.max(a, b));
        return interval[0] <= interval[1];
    }

    private double radius(double[] axis) {
        return Math.abs(dot(axis, axes[0])) * half[0] + Math.abs(dot(axis, axes[1])) * half[1]
                + Math.abs(dot(axis, axes[2])) * half[2];
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    private static double[] point(WorldPoint point, ShipFrame frame) {
        if (frame == null) {
            return new double[] {point.x(), point.y(), point.z()};
        }
        ModelPoint local = frame.toModel(point);
        return new double[] {local.x(), local.y(), local.z()};
    }

    private static double[] axis(WorldVector vector, ShipFrame frame) {
        if (frame == null) {
            return new double[] {vector.x(), vector.y(), vector.z()};
        }
        ModelVector local = frame.toModel(vector);
        return new double[] {local.x(), local.y(), local.z()};
    }
}
