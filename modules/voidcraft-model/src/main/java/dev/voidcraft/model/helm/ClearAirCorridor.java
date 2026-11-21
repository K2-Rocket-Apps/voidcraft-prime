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
 * <p>The curve plans one metre a second squared of braking: well inside the lift margin of every hull that can
 * hover with room to spare (the Endeavours carry about 2.4 g of lift), and half the autopilot's planned vertical
 * braking. The throttle still scales the stick, so a pilot flying a hull with little lift to spare comes down on a
 * fraction of the curve.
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
        double base = FlightController.HOVER_CLIMB_METRES_PER_SECOND;
        if (!Double.isFinite(worldY) || Double.isNaN(floorY) || worldY <= floorY) {
            return base;
        }
        double above = worldY - floorY;
        return Math.min(MAX_METRES_PER_SECOND,
                Math.sqrt(base * base + 2.0 * PLANNED_BRAKING_METRES_PER_SECOND_SQUARED * above));
    }
}
