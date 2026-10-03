package dev.voidcraft.bootstrap.scenario;

/**
 * Whether a ship has come to rest: slow enough, and turning slowly enough, for long enough in a row.
 *
 * <p>A ship let go of on its drydock bounces, rises a metre or three and settles (Issue #337 measured the Tempest
 * rise 3 m and tilt 1.4° in the first five seconds and then hold her pose to within a hundredth of a degree), so a
 * position read the instant she is released is wrong by the bounce. The sandbox waits for this before it tells the
 * player where her bridge, her consoles and her airlocks are.
 */
final class RestWatch {

    private final double speedLimit;
    private final double spinLimit;
    private final int ticksRequired;
    private int still;

    /**
     * @param speedLimit the fastest linear speed, in metres per second, that still counts as at rest
     * @param spinLimit the fastest angular speed, in radians per second, that still counts as at rest
     * @param ticksRequired how many consecutive observations at or under both limits make a rest
     */
    RestWatch(double speedLimit, double spinLimit, int ticksRequired) {
        if (speedLimit <= 0.0 || spinLimit <= 0.0 || ticksRequired < 1) {
            throw new IllegalArgumentException("limits and ticks are positive");
        }
        this.speedLimit = speedLimit;
        this.spinLimit = spinLimit;
        this.ticksRequired = ticksRequired;
    }

    /**
     * One tick's reading.
     *
     * @param speed her linear speed, metres per second
     * @param spin her angular speed, radians per second
     * @return true once she has been under both limits for the required number of observations in a row
     */
    boolean observe(double speed, double spin) {
        if (speed < speedLimit && spin < spinLimit) {
            still++;
        } else {
            still = 0;
        }
        return still >= ticksRequired;
    }
}
