package dev.voidcraft.domain.drone;

import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Conservative swept body reservations. Inputs are model-space poses on the same carrier. */
final class DroneTraffic {
    private static final double GAP = .10;
    /** Two drones that stop exactly the gap apart must both read it as clear, whichever way round it is summed. */
    private static final double ROUNDING = 1e-6;
    /** One checked sweep reaches 32 blocks; a hold further off than this is no way to make room. */
    static final double MAX_HOLD_DISTANCE = 24;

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

    static boolean intersects(ModelPoint from, ModelPoint to, DroneAirframeBounds body, BlockRegion region) {
        return intersects(from, to, body, ReservedSpace.of(region));
    }

    static boolean intersects(ModelPoint from, ModelPoint to, DroneAirframeBounds body, ReservedSpace space) {
        double radius = body.radius() + GAP;
        return overlaps(Math.min(from.x(), to.x()) - radius, Math.max(from.x(), to.x()) + radius,
                        space.minX(), space.maxX())
                && overlaps(Math.min(from.y(), to.y()) - body.below() - GAP,
                        Math.max(from.y(), to.y()) + body.above() + GAP, space.minY(), space.maxY())
                && overlaps(Math.min(from.z(), to.z()) - radius, Math.max(from.z(), to.z()) + radius,
                        space.minZ(), space.maxZ());
    }

    /** Axis-aligned exits may leave an occupied reservation but must never enter another active bay's region. */
    static List<ModelPoint> exits(ModelPoint from, DroneAirframeBounds body, List<BlockRegion> regions) {
        List<BlockRegion> occupied = regions.stream().filter(r -> intersects(from, from, body, r)).toList();
        if (occupied.isEmpty()) {
            return List.of(from);
        }
        double lowX = from.x(), highX = from.x(), lowY = from.y(), highY = from.y();
        double lowZ = from.z(), highZ = from.z();
        double gap = GAP + .01;
        for (BlockRegion region : occupied) {
            lowX = Math.min(lowX, region.min().x() - body.radius() - gap);
            highX = Math.max(highX, region.max().x() + 1.0 + body.radius() + gap);
            lowY = Math.min(lowY, region.min().y() - body.above() - gap);
            highY = Math.max(highY, region.max().y() + 1.0 + body.below() + gap);
            lowZ = Math.min(lowZ, region.min().z() - body.radius() - gap);
            highZ = Math.max(highZ, region.max().z() + 1.0 + body.radius() + gap);
        }
        List<ModelPoint> goals = new ArrayList<>(List.of(new ModelPoint(lowX, from.y(), from.z()),
                new ModelPoint(highX, from.y(), from.z()), new ModelPoint(from.x(), lowY, from.z()),
                new ModelPoint(from.x(), highY, from.z()), new ModelPoint(from.x(), from.y(), lowZ),
                new ModelPoint(from.x(), from.y(), highZ)));
        goals.removeIf(goal -> !clearExit(from, goal, body, regions));
        goals.sort(Comparator.comparingDouble(goal -> goal.minus(from).length()));
        return goals;
    }

    static boolean clearExit(ModelPoint from, ModelPoint goal, DroneAirframeBounds body, List<BlockRegion> regions) {
        return regions.stream().noneMatch(region -> intersects(goal, goal, body, region)
                || intersects(from, goal, body, region) && !intersects(from, from, body, region));
    }

    /**
     * The nearest place in each of the six directions where a body is clear of every taken space, nearest first. The
     * way there may cross taken space; places reached without entering any come before those.
     */
    static List<ModelPoint> holds(ModelPoint from, DroneAirframeBounds body, List<ReservedSpace> taken) {
        if (taken.stream().noneMatch(space -> intersects(from, from, body, space))) {
            return List.of(from);
        }
        double gap = GAP + .01;
        List<ModelPoint> goals = new ArrayList<>(6);
        for (int axis = 0; axis < 3; axis++) {
            for (int sign = -1; sign <= 1; sign += 2) {
                ModelPoint goal = from;
                // Every pass leaves one space behind for good, so the passes are bounded by the spaces.
                for (int pass = 0; pass <= taken.size() && goal != null; pass++) {
                    ModelPoint at = goal;
                    ReservedSpace inside = taken.stream().filter(space -> intersects(at, at, body, space))
                            .findFirst().orElse(null);
                    if (inside == null) {
                        break;
                    }
                    goal = switch (axis) {
                        case 0 -> new ModelPoint(sign < 0 ? inside.minX() - body.radius() - gap
                                : inside.maxX() + body.radius() + gap, at.y(), at.z());
                        case 1 -> new ModelPoint(at.x(), sign < 0 ? inside.minY() - body.above() - gap
                                : inside.maxY() + body.below() + gap, at.z());
                        default -> new ModelPoint(at.x(), at.y(), sign < 0 ? inside.minZ() - body.radius() - gap
                                : inside.maxZ() + body.radius() + gap);
                    };
                    if (goal.minus(from).length() > MAX_HOLD_DISTANCE) {
                        goal = null;
                    }
                }
                if (goal != null) {
                    goals.add(goal);
                }
            }
        }
        goals.sort(Comparator.<ModelPoint>comparingInt(goal -> taken.stream()
                .anyMatch(space -> intersects(from, goal, body, space) && !intersects(from, from, body, space)) ? 1 : 0)
                .thenComparingDouble(goal -> goal.minus(from).length()));
        return goals;
    }

    private static boolean overlaps(double min, double max, double otherMin, double otherMax) {
        return min < otherMax - ROUNDING && max > otherMin + ROUNDING;
    }
}
