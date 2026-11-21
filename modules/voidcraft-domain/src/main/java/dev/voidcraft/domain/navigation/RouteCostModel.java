package dev.voidcraft.domain.navigation;

import dev.voidcraft.model.navigation.LegMode;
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
