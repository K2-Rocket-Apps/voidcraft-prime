package dev.voidcraft.model.fighter;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;

/** The closed course of rings round the fighter scenario's arena, the same for the server and the client. */
public final class RingCourse {

    /** How many rings there are. */
    public static final int RINGS = 12;
    /** A ring's radius, metres. */
    public static final double RADIUS = 17;

    /**
     * @param centre its middle
     * @param facing the way through it, a unit direction
     */
    public record Ring(WorldPoint centre, WorldVector facing) {

        /** @return whether a straight move goes through the ring, either way round */
        public boolean crossed(WorldPoint from, WorldPoint to) {
            double a = along(from);
            double b = along(to);
            if (a * b > 0 || a == b) {
                return false;
            }
            double t = a / (a - b);
            double x = from.x() + (to.x() - from.x()) * t - centre.x();
            double y = from.y() + (to.y() - from.y()) * t - centre.y();
            double z = from.z() + (to.z() - from.z()) * t - centre.z();
            return x * x + y * y + z * z <= RADIUS * RADIUS;
        }

        private double along(WorldPoint p) {
            return (p.x() - centre.x()) * facing.x() + (p.y() - centre.y()) * facing.y()
                    + (p.z() - centre.z()) * facing.z();
        }
    }

    private RingCourse() {
    }

    /**
     * The course runs past the arena's middle: a craft that starts there and faces south (+Z) is on the line between
     * the last ring and the first, looking through it.
     *
     * @param middle the arena's middle
     * @return the rings in order
     */
    public static List<Ring> round(WorldPoint middle) {
        List<WorldPoint> at = new ArrayList<>();
        for (int i = 0; i < RINGS; i++) {
            double a = 2 * Math.PI * (i + 1) / RINGS - Math.PI / 2;
            double r = 205 + 45 * Math.sin(a * 3);
            at.add(new WorldPoint(middle.x() - Math.sin(a) * r - 250, middle.y() + 60 * Math.sin(a * 2),
                    middle.z() + Math.cos(a) * r));
        }
        List<Ring> rings = new ArrayList<>();
        for (int i = 0; i < RINGS; i++) {
            WorldPoint before = at.get((i + RINGS - 1) % RINGS);
            WorldPoint after = at.get((i + 1) % RINGS);
            rings.add(new Ring(at.get(i), FighterMath.unit(new WorldVector(after.x() - before.x(),
                    after.y() - before.y(), after.z() - before.z()))));
        }
        return List.copyOf(rings);
    }
}
