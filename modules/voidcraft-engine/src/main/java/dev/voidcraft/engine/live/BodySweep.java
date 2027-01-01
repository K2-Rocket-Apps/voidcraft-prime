package dev.voidcraft.engine.live;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Continuous collision of an entity's world box with the boxes of one ship at a given pose.
 * Use the motion relative to the ship for this interval. Take a new sweep when the pose changes.
 * The caller selects nearby cells and supplies their actual collision shapes, including empty ones.
 */
public final class BodySweep {
    /** First contact in [0, 1]. The unit normal points out of the hull. Positive depth means initial overlap. */
    public record Hit(double fraction, WorldVector normal, double penetration) {
    }

    private static final WorldVector X = new WorldVector(1, 0, 0);
    private static final WorldVector Y = new WorldVector(0, 1, 0);
    private static final WorldVector Z = new WorldVector(0, 0, 1);

    private record Axis(WorldVector direction, ModelVector local, double radius, double speed, double rounding) {
    }

    private final ShipFrame ship;
    private final WorldVector centre;
    private final List<Axis> axes = new ArrayList<>(15);
    private final WorldVector coordinateError;

    public BodySweep(WorldAabb box, WorldVector relativeMotion, ShipFrame ship) {
        this.ship = ship;
        WorldVector half = box.max().minus(box.min()).scaled(0.5);
        centre = box.min().minus(ship.worldAnchor()).plus(half);
        coordinateError = new WorldVector(error(box.min().x(), box.max().x()), error(box.min().y(), box.max().y()),
                error(box.min().z(), box.max().z()));
        if (!ship.dimension().equals(box.dimension())) {
            return;
        }
        // Face normals of both boxes and the cross products of their edges.
        add(X, half, relativeMotion);
        add(Y, half, relativeMotion);
        add(Z, half, relativeMotion);
        var x = ship.toWorld(new ModelVector(1, 0, 0));
        var y = ship.toWorld(new ModelVector(0, 1, 0));
        var z = ship.toWorld(new ModelVector(0, 0, 1));
        // At the same entry time a face shared by adjacent blocks takes precedence over a seam.
        // The two edge normals at a seam can otherwise push a stationary body off a rolling deck.
        add(x, half, relativeMotion);
        add(y, half, relativeMotion);
        add(z, half, relativeMotion);
        edge(x, half, relativeMotion);
        edge(y, half, relativeMotion);
        edge(z, half, relativeMotion);
    }

    private static double error(double min, double max) {
        return Math.ulp(Math.max(1, Math.max(Math.abs(min), Math.abs(max))));
    }

    private static double extent(WorldVector axis, WorldVector half) {
        return Math.abs(axis.x()) * half.x() + Math.abs(axis.y()) * half.y() + Math.abs(axis.z()) * half.z();
    }

    private void edge(WorldVector direction, WorldVector half, WorldVector motion) {
        add(X.cross(direction), half, motion);
        add(Y.cross(direction), half, motion);
        add(Z.cross(direction), half, motion);
    }

    private void add(WorldVector direction, WorldVector half, WorldVector motion) {
        double length = direction.length();
        if (length <= 8 * Math.ulp(1.0)) {
            return;
        }
        WorldVector axis = direction.scaled(1 / length);
        // Project coordinate precision too. Near the world border X must not widen a gap along Y.
        double rounding = 4 * extent(axis, coordinateError);
        // Rotating perpendicular vectors independently can leave a few ulps of cancelling products.
        double speed = axis.dot(motion);
        double magnitude = Math.max(Math.abs(motion.x()), Math.max(Math.abs(motion.y()), Math.abs(motion.z())));
        if (direction != X && direction != Y && direction != Z && Math.abs(speed) <= 16 * Math.ulp(magnitude)) {
            speed = 0;
        }
        axes.add(new Axis(axis, ship.toModel(axis), extent(axis, half), speed, rounding));
    }

    /** Sweep against one box of a cell. Motion along a surface or away from it is free. */
    public Optional<Hit> hit(BlockCell cell, BlockCollisionBox shape) {
        if (axes.isEmpty()) {
            return Optional.empty();
        }
        // Subtract the ship anchor before adding fractional block coordinates in the private band.
        ModelPoint origin = ship.modelAnchor();
        var offset = new ModelVector(cell.x() - origin.x() + (shape.minX() + shape.maxX()) * 0.5,
                cell.y() - origin.y() + (shape.minY() + shape.maxY()) * 0.5,
                cell.z() - origin.z() + (shape.minZ() + shape.maxZ()) * 0.5);
        WorldVector delta = centre.minus(ship.toWorld(offset).scaled(ship.scale()));
        // Near world zero the location of the cell can still involve rotations of long lever arms.
        double arm = Math.max(Math.abs(offset.x()), Math.max(Math.abs(offset.y()), Math.abs(offset.z())));
        double transformedError = 12 * Math.ulp(Math.max(1, arm * ship.scale()));
        double x = (shape.maxX() - shape.minX()) * 0.5 * ship.scale();
        double y = (shape.maxY() - shape.minY()) * 0.5 * ship.scale();
        double z = (shape.maxZ() - shape.minZ()) * 0.5 * ship.scale();
        double enter = Double.NEGATIVE_INFINITY;
        double leave = Double.POSITIVE_INFINITY;
        double enterError = 0;
        double leaveError = 0;
        double depth = Double.POSITIVE_INFINITY;
        WorldVector separating = null;
        WorldVector entry = null;
        for (Axis axis : axes) {
            ModelVector n = axis.local();
            double radius = axis.radius() + Math.abs(n.x()) * x + Math.abs(n.y()) * y + Math.abs(n.z()) * z;
            double distance = delta.dot(axis.direction());
            double error = axis.rounding() + transformedError;
            if (Math.abs(Math.abs(distance) - radius) <= error) {
                distance = Math.copySign(radius, distance);
            }
            double overlap = radius - Math.abs(distance);
            if (overlap < depth) {
                depth = overlap;
                separating = axis.direction().scaled(distance < 0 ? -1 : 1);
            }
            double speed = axis.speed();
            if (speed == 0) {
                if (overlap <= 0) {
                    return Optional.empty();
                }
                continue;
            }
            double near = (-Math.copySign(radius, speed) - distance) / speed;
            double far = (Math.copySign(radius, speed) - distance) / speed;
            // Measure rounding at each boundary in units of this move. A fixed time tolerance would
            // miss thin shapes on long journeys. An exact initial touch was already snapped above.
            double timeError = error / Math.abs(speed);
            if (near > enter) {
                enter = near;
                enterError = near == 0 ? 0 : timeError;
                entry = axis.direction().scaled(speed < 0 ? 1 : -1);
            }
            if (far < leave) {
                leave = far;
                leaveError = timeError;
            }
            if (leave <= 0 || enter > 1 + enterError || enter >= leave) {
                return Optional.empty();
            }
        }
        if (depth > 0) {
            return Optional.of(new Hit(0, separating, depth));
        }
        // Two edges meeting at just one instant exchange no volume.
        if (entry == null || leave - enter <= enterError + leaveError) {
            return Optional.empty();
        }
        return Optional.of(new Hit(Math.min(1, Math.max(0, enter)), entry, 0));
    }
}
