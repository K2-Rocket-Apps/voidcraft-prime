package dev.voidcraft.model.helm;

/**
 * How fast hover's Up and Down may climb and sink in clear air, high above everything a world holds.
 *
 * <p>Hover flies a climb rate, capped at {@link FlightController#HOVER_CLIMB_METRES_PER_SECOND} because a hull
 * sinking faster than that near the ground struck it before her pilot could stop her. That cap is right among
 * terrain and wrong eight kilometres above it: a planet's release height is 46,528 m over its surface world
 * (ADR-0163 D3), and at ten metres a second an Endeavour took 77 minutes to climb there and as long to come down
 * from an orbital insertion at 44 km (ADR-0170 Amendment 1). No block stands above a dimension's build height
 * (ADR-0170 D5), so above that height and a margin, the <b>clear-air floor</b>, the limit rises along a braking
 * curve: at a height {@code h} above the floor a hull may move vertically at {@code sqrt(10^2 + 2 B h)}, at most
 * {@link #MAX_METRES_PER_SECOND}, where {@code B} is {@link #PLANNED_BRAKING_METRES_PER_SECOND_SQUARED}. A hull
 * sinking on the curve with Down held is slowed by the curve itself, at {@code B}, and arrives at the floor at
 * exactly the terrain-layer rate. Below the floor, and in a dimension with no gravity, nothing changes.
 *
 * <p>The curve plans at most one metre a second squared of braking, and never more than half of what the hull's own
 * working lift can give beyond her weight ({@link #plannedBraking}, measured from the allocator's feasible set each
 * tick): the Endeavours, with about 2.4 g of lift, get the whole metre; a hull with no lift to spare keeps ten metres
 * a second everywhere. The autopilot does not fly the corridor: its guidance plans its own vertical braking on the
 * terrain-layer rate.
 */
public final class ClearAirCorridor {

    /** How far above a dimension's build height clear air begins. */
    public static final double FLOOR_MARGIN_METRES = 256.0;

    /** The deceleration the curve plans on, m/s^2. */
    public static final double PLANNED_BRAKING_METRES_PER_SECOND_SQUARED = 1.0;

    /** The fastest hover climbs or sinks anywhere: inside the speeds crew gravity was proven at (Issue #513). */
    public static final double MAX_METRES_PER_SECOND = 200.0;

    /** No clear air: the terrain-layer rate at every height. */
    public static final double NONE = Double.POSITIVE_INFINITY;

    private ClearAirCorridor() {
    }

    /**
     * @param maxBuildHeight the dimension's build height, the first y no block may stand at
     * @return its clear-air floor, the world y at which the corridor begins
     */
    public static double floorAbove(int maxBuildHeight) {
        return maxBuildHeight + FLOOR_MARGIN_METRES;
    }

    /**
     * @param worldY the hull's height, world y of her anchor
     * @param floorY the clear-air floor of her dimension, or {@link #NONE}
     * @return the most hover may climb or sink there, m/s; never below the terrain-layer rate
     */
    public static double verticalLimit(double worldY, double floorY) {
        return verticalLimit(worldY, floorY, PLANNED_BRAKING_METRES_PER_SECOND_SQUARED);
    }

    /**
     * As {@link #verticalLimit(double, double)}, on a curve planned on {@code braking} rather than
     * {@link #PLANNED_BRAKING_METRES_PER_SECOND_SQUARED}: the Helm passes the braking her own lift can give
     * ({@link #plannedBraking}), so a hull that cannot slow a fast descent is never asked for one.
     *
     * @param worldY the hull's height, world y of her anchor
     * @param floorY the clear-air floor of her dimension, or {@link #NONE}
     * @param braking the deceleration the curve may plan on, m/s^2; zero or less keeps the terrain-layer rate
     * @return the most hover may climb or sink there, m/s; never below the terrain-layer rate
     */
    public static double verticalLimit(double worldY, double floorY, double braking) {
        double base = FlightController.HOVER_CLIMB_METRES_PER_SECOND;
        if (!Double.isFinite(worldY) || Double.isNaN(floorY) || worldY <= floorY || !(braking > 0.0)) {
            return base;
        }
        double above = worldY - floorY;
        return Math.min(MAX_METRES_PER_SECOND, Math.sqrt(base * base
                + 2.0 * Math.min(braking, PLANNED_BRAKING_METRES_PER_SECOND_SQUARED) * above));
    }

    /**
     * The braking the curve may plan on for a hull: half of what her lift can give beyond carrying her weight, at
     * most {@link #PLANNED_BRAKING_METRES_PER_SECOND_SQUARED}. Half, as the autopilot plans on half its measured
     * deceleration, for the torque her thrusters must balance while they push.
     *
     * @param upwardAcceleration what her working thrusters could push straight up, m/s^2 (measured, not assumed)
     * @param gravity her dimension's gravity, m/s^2
     * @return m/s^2; zero when she has no lift to spare
     */
    public static double plannedBraking(double upwardAcceleration, double gravity) {
        if (!Double.isFinite(upwardAcceleration) || !Double.isFinite(gravity)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(PLANNED_BRAKING_METRES_PER_SECOND_SQUARED,
                0.5 * (upwardAcceleration - gravity)));
    }
}
