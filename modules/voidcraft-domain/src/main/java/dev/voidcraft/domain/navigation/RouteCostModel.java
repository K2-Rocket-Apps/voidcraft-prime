package dev.voidcraft.domain.navigation;

import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.warp.Warp;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * The estimate hooks a route's times and energies come from (ADR-0169 D5). The planner never decides what a ship
 * can do; it asks this. Issue #43 replaces {@link #standard()} with one built from a ship's own drive and power
 * when warp exists, without changing the planner.
 */
public interface RouteCostModel {

    /** @return cruise speed through {@code voidcraft:space}, world metres a second; positive */
    double sublightMetresPerSecond();

    /** @return speed of orbit insertion, change and departure, world metres a second; positive */
    double orbitalMetresPerSecond();

    /**
     * @param mode a leg's mode
     * @return the fixed seconds the leg adds besides its distance: a planet transfer's staging, a warp's spool
     */
    long overheadSeconds(LegMode mode);

    /** @return warp speed, celestial metres a second; positive */
    double warpCelestialMetresPerSecond();

    /**
     * ADR-0194: whether the ship has a working drive of a kind, which a lane that needs one asks. The standard model
     * stands for a ship whose drive is not known, so it flies only an ordinary warp.
     *
     * @param kind a drive
     * @return whether she can fly a lane that needs it
     */
    default boolean flies(Warp.Kind kind) {
        return kind == Warp.Kind.NORMAL;
    }

    /**
     * @param laneMetres the whole lane's length, celestial metres
     * @param drive the drive the lane needs, which she flies it by; empty for an ordinary lane, flown as she is set
     * @return warp speed along that lane, celestial metres a second; positive
     */
    default double laneWarpCelestialMetresPerSecond(double laneMetres, Optional<Warp.Kind> drive) {
        return warpCelestialMetresPerSecond();
    }

    /**
     * @param drive the drive a lane needs; empty for an ordinary lane
     * @return the fixed seconds a warp along it adds, as {@link #overheadSeconds(LegMode)} for {@link LegMode#WARP}
     */
    default long laneOverheadSeconds(Optional<Warp.Kind> drive) {
        return overheadSeconds(LegMode.WARP);
    }

    /**
     * @param laneMetres the whole lane's length, celestial metres
     * @param drive the drive a lane needs; empty for an ordinary lane
     * @return the energy a warp along it costs, as {@link #energyJoules(LegMode, double)} for {@link LegMode#WARP}
     */
    default OptionalDouble laneEnergyJoules(double laneMetres, Optional<Warp.Kind> drive) {
        return energyJoules(LegMode.WARP, laneMetres);
    }

    /**
     * The A* bound: no lane she can fly is faster than this, so the planner's estimate never overstates.
     *
     * @return the fastest warp speed of any lane she flies, celestial metres a second; positive
     */
    default double fastestWarpCelestialMetresPerSecond() {
        return warpCelestialMetresPerSecond();
    }

    /**
     * @param mode a leg's mode
     * @param distanceMetres its distance, in the mode's frame
     * @return the energy the leg costs beyond ordinary flight, in joules; empty when this model has no estimate
     */
    OptionalDouble energyJoules(LegMode mode, double distanceMetres);

    /**
     * The defaults, chosen for play rather than physics, in the issue's own words: "not literal astronomical scale
     * accuracy at gameplay's expense". A light-year in 30 seconds of warp plus a 20-second spool, 2 GJ of warp
     * energy a light-year, 200 m/s sublight cruise, 100 m/s in orbit, and 30 seconds for a capture or a release.
     * Sublight and orbital legs cost nothing beyond ordinary flight, which the power system already charges.
     *
     * @return the standard model
     */
    static RouteCostModel standard() {
        return StandardCosts.INSTANCE;
    }

    /** The standard model's figures. */
    final class StandardCosts implements RouteCostModel {

        /** Cruise speed, m/s. */
        public static final double SUBLIGHT_METRES_PER_SECOND = 200.0;
        /** Orbital manoeuvring speed, m/s. */
        public static final double ORBITAL_METRES_PER_SECOND = 100.0;
        /** Seconds a planet capture or release adds (ADR-0163 D5's staging). */
        public static final long TRANSFER_SECONDS = 30L;
        /** Seconds a warp spool adds. */
        public static final long WARP_SPOOL_SECONDS = 20L;
        /** Seconds of warp a light-year. */
        public static final double WARP_SECONDS_PER_LIGHT_YEAR = 30.0;
        /** Warp energy a light-year, joules. */
        public static final double WARP_JOULES_PER_LIGHT_YEAR = 2.0e9;

        static final StandardCosts INSTANCE = new StandardCosts();

        private StandardCosts() {
        }

        @Override
        public double sublightMetresPerSecond() {
            return SUBLIGHT_METRES_PER_SECOND;
        }

        @Override
        public double orbitalMetresPerSecond() {
            return ORBITAL_METRES_PER_SECOND;
        }

        @Override
        public long overheadSeconds(LegMode mode) {
            return switch (mode) {
                case DESCENT, ASCENT -> TRANSFER_SECONDS;
                case WARP -> WARP_SPOOL_SECONDS;
                default -> 0L;
            };
        }

        @Override
        public double warpCelestialMetresPerSecond() {
            return NavigationChartsParser.METRES_PER_LIGHT_YEAR / WARP_SECONDS_PER_LIGHT_YEAR;
        }

        @Override
        public OptionalDouble energyJoules(LegMode mode, double distanceMetres) {
            return mode == LegMode.WARP
                    ? OptionalDouble.of(distanceMetres / NavigationChartsParser.METRES_PER_LIGHT_YEAR
                            * WARP_JOULES_PER_LIGHT_YEAR)
                    : OptionalDouble.empty();
        }
    }
}
