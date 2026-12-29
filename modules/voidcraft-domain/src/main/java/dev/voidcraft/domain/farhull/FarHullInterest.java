package dev.voidcraft.domain.farhull;

/**
 * Plain sight for far hulls (Issue #999): how far a hull of a given size can be seen, and how often its motion is
 * worth sending at a given distance. Sensors (ADR-0031) decide what a crew knows; this decides only what an eye could
 * see, so its one input is size against distance.
 */
public final class FarHullInterest {

    /** The most metres an operator may let a hull be seen from. */
    public static final double CEILING_METRES = 200_000;

    /**
     * @param sizeFactor visual range per metre of bounding radius: 200 makes a hull about 2 px across at 1080p, 70 deg
     * @param minRange the least visual range of any hull, metres
     * @param cap the server's longest visual range, metres, at most {@link #CEILING_METRES}
     * @param innerRadius inside this the engine itself sends her, and nothing is sent here
     * @param maxPerPlayer the most hulls one player is sent
     */
    public record Config(double sizeFactor, double minRange, double cap, double innerRadius, int maxPerPlayer) {

        public Config {
            if (!(sizeFactor > 0) || !(minRange >= 0) || !(cap > 0) || !(innerRadius >= 0) || maxPerPlayer < 1
                    || !Double.isFinite(sizeFactor) || !Double.isFinite(cap) || !Double.isFinite(innerRadius)) {
                throw new IllegalArgumentException("far hull interest settings out of range");
            }
            cap = Math.min(cap, CEILING_METRES);
            maxPerPlayer = Math.min(maxPerPlayer, 256);
        }

        /**
         * @param shipLoadDistance the engine's own send distance, metres
         * @return the defaults: factor 200, 1 km at least, 48 km at most, half the engine's distance inside, 64 hulls
         */
        public static Config defaults(double shipLoadDistance) {
            return new Config(200, 1_000, 48_000, Math.max(0, shipLoadDistance * 0.5), 64);
        }
    }

    private FarHullInterest() {
    }

    /**
     * @param config the server's settings
     * @param radius the hull's bounding radius, metres
     * @param clientMax the player's own setting, metres; 0 or less turns far hulls off for them
     * @return how far away she can be seen, metres; 0 when not at all
     */
    public static double range(Config config, double radius, double clientMax) {
        if (!(clientMax > 0) || !(radius > 0) || !Double.isFinite(radius)) {
            return 0;
        }
        double limit = Math.min(config.cap(), clientMax);
        return Math.min(limit, Math.max(config.minRange(), radius * config.sizeFactor()));
    }

    /**
     * @param distance metres to the hull
     * @return ticks between two motion updates: 2 (10 Hz) within 500 m, one more per 250 m, at most 40 (0.5 Hz)
     */
    public static int intervalTicks(double distance) {
        if (!(distance >= 0)) {
            return 2;
        }
        return (int) Math.max(2, Math.min(40, Math.round(distance / 250.0)));
    }

    /**
     * @param distance metres to the hull
     * @return how far the client's extrapolation may drift before an update goes early, metres
     */
    public static double positionTolerance(double distance) {
        return Math.max(0.5, 0.002 * distance);
    }

    /**
     * @param distance metres moved in one tick
     * @param speed metres a second the engine reported
     * @return whether that step is a jump (a warp, a teleport), not flight
     */
    public static boolean isJump(double distance, double speed) {
        return distance > Math.max(200, 4 * Math.abs(speed) / 20.0);
    }
}
