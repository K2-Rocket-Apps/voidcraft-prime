package dev.voidcraft.domain.collision;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;

/** Pure launch geometry: turning the approach must also move its origin so it still reaches the target. */
public record CollisionLaunch(WorldPoint origin, WorldVector velocity) {
    /** Dominant world axis for the launch plane and developer range face selection. */
    public static String axis(WorldVector direction) {
        if (Math.abs(direction.y()) > Math.max(Math.abs(direction.x()), Math.abs(direction.z()))) { return "y"; }
        return Math.abs(direction.x()) > Math.abs(direction.z()) ? "x" : "z";
    }

    public static CollisionLaunch graze(WorldPoint origin, WorldPoint aim, double speed, double angleDegrees) {
        WorldVector offset = aim.minus(origin);
        double distance = offset.length();
        if (distance < 0.01) { throw new IllegalArgumentException("collision run-up has zero length"); }
        WorldVector unit = offset.scaled(1.0 / distance);
        double angle = Math.toRadians(angleDegrees);
        WorldVector direction = new WorldVector(unit.x() * Math.cos(angle) + unit.z() * Math.sin(angle),
                unit.y(), unit.z() * Math.cos(angle) - unit.x() * Math.sin(angle));
        return new CollisionLaunch(aim.plus(direction.scaled(-distance)), direction.scaled(speed));
    }
}
