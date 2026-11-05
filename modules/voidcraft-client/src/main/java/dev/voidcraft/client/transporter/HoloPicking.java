package dev.voidcraft.client.transporter;

import java.util.List;
import java.util.OptionalInt;

/**
 * What a click on the transporter hologram hits (ADR-0152 Amendment 6, plan section 6.8): a ray against axis-aligned
 * boxes (a region's bounds, a pad), nearest first, and a click against markers as the server sent them, by their
 * projected positions. Only what the server sent can be picked: the client never invents a destination.
 */
public final class HoloPicking {

    /** How far from a marker's centre a click still takes it, GUI pixels. */
    public static final double MARKER_HIT_PIXELS = 7.0;

    private HoloPicking() {
    }

    /**
     * An axis-aligned box.
     *
     * @param minX its lowest x
     * @param minY its lowest y
     * @param minZ its lowest z
     * @param maxX its highest x
     * @param maxY its highest y
     * @param maxZ its highest z
     */
    public record Box(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {

        public Box {
            if (!(minX <= maxX && minY <= maxY && minZ <= maxZ)) {
                throw new IllegalArgumentException("a box's minimum must not exceed its maximum");
            }
        }
    }

    /**
     * A marker where it was drawn this frame.
     *
     * @param x its GUI x
     * @param y its GUI y
     * @param depth its normalised depth, -1 near to 1 far
     */
    public record Projected(double x, double y, double depth) {
    }

    /**
     * The distance along a ray to a box, by the slab method.
     *
     * @param origin the ray's start, three values
     * @param direction its direction, three values, not all zero
     * @param box the box
     * @return the distance to the first hit, or negative infinity for none
     */
    public static double hit(double[] origin, double[] direction, Box box) {
        double near = Double.NEGATIVE_INFINITY;
        double far = Double.POSITIVE_INFINITY;
        double[] min = {box.minX(), box.minY(), box.minZ()};
        double[] max = {box.maxX(), box.maxY(), box.maxZ()};
        for (int axis = 0; axis < 3; axis++) {
            double o = origin[axis];
            double d = direction[axis];
            if (Math.abs(d) < 1.0e-12) {
                if (o < min[axis] || o > max[axis]) {
                    return Double.NEGATIVE_INFINITY;
                }
                continue;
            }
            double t1 = (min[axis] - o) / d;
            double t2 = (max[axis] - o) / d;
            near = Math.max(near, Math.min(t1, t2));
            far = Math.min(far, Math.max(t1, t2));
            if (near > far) {
                return Double.NEGATIVE_INFINITY;
            }
        }
        if (far < 0) {
            return Double.NEGATIVE_INFINITY;
        }
        return Math.max(0.0, near);
    }

    /**
     * @param origin the ray's start
     * @param direction its direction
     * @param boxes the candidates
     * @return the nearest box the ray hits, by index
     */
    public static OptionalInt nearest(double[] origin, double[] direction, List<Box> boxes) {
        int best = -1;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int i = 0; i < boxes.size(); i++) {
            double distance = hit(origin, direction, boxes.get(i));
            if (distance != Double.NEGATIVE_INFINITY && distance < bestDistance) {
                bestDistance = distance;
                best = i;
            }
        }
        return best < 0 ? OptionalInt.empty() : OptionalInt.of(best);
    }

    /**
     * @param clickX the click's GUI x
     * @param clickY its GUI y
     * @param markers the markers as drawn
     * @return the marker under the click, the nearest to the eye when several are, by index
     */
    public static OptionalInt marker(double clickX, double clickY, List<Projected> markers) {
        int best = -1;
        double bestDepth = Double.POSITIVE_INFINITY;
        double reach = MARKER_HIT_PIXELS * MARKER_HIT_PIXELS;
        for (int i = 0; i < markers.size(); i++) {
            Projected marker = markers.get(i);
            double dx = marker.x() - clickX;
            double dy = marker.y() - clickY;
            if (dx * dx + dy * dy <= reach && marker.depth() < bestDepth && marker.depth() <= 1.0) {
                bestDepth = marker.depth();
                best = i;
            }
        }
        return best < 0 ? OptionalInt.empty() : OptionalInt.of(best);
    }
}
