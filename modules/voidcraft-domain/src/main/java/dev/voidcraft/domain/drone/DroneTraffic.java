package dev.voidcraft.domain.drone;

import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.space.ModelPoint;

/** Conservative swept body reservations. Inputs are model-space poses on the same carrier. */
final class DroneTraffic {
    private static final double GAP = .10;

    private DroneTraffic() {}

    static boolean conflicts(ModelPoint from, ModelPoint to, DroneAirframeBounds body,
            ModelPoint otherFrom, ModelPoint otherTo, DroneAirframeBounds other) {
        double radius = body.radius() + GAP;
        double otherRadius = other.radius();
        return overlaps(Math.min(from.x(), to.x()) - radius, Math.max(from.x(), to.x()) + radius,
                        Math.min(otherFrom.x(), otherTo.x()) - otherRadius,
                        Math.max(otherFrom.x(), otherTo.x()) + otherRadius)
                && overlaps(Math.min(from.y(), to.y()) - body.below() - GAP,
                        Math.max(from.y(), to.y()) + body.above() + GAP,
                        Math.min(otherFrom.y(), otherTo.y()) - other.below(),
                        Math.max(otherFrom.y(), otherTo.y()) + other.above())
                && overlaps(Math.min(from.z(), to.z()) - radius, Math.max(from.z(), to.z()) + radius,
                        Math.min(otherFrom.z(), otherTo.z()) - otherRadius,
                        Math.max(otherFrom.z(), otherTo.z()) + otherRadius);
    }

    private static boolean overlaps(double min, double max, double otherMin, double otherMax) {
        return min < otherMax && max > otherMin;
    }
}
