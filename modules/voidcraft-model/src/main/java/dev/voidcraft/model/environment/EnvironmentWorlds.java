package dev.voidcraft.model.environment;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The data-driven sources besides starlight: planet discs that cast shadows, their air, ambient
 * temperature and radiation belts, stars' flares, re-entry heating and reactor-loop cooling.
 *
 * @param planets per body
 * @param flares per star
 * @param reentry how fast air heats a moving hull
 * @param cooling how much spare reactor cooling takes off the interior
 */
public record EnvironmentWorlds(
        Map<CelestialKey, Planet> planets,
        Map<CelestialKey, SolarFlare> flares,
        Reentry reentry,
        Cooling cooling) {

    /** Stars only: no shadows, air, belts, flares, re-entry or cooling. */
    public static final EnvironmentWorlds EMPTY =
            new EnvironmentWorlds(Map.of(), Map.of(), new Reentry(100.0, 0.0), new Cooling(0.0, 0.0));

    public EnvironmentWorlds {
        planets = Map.copyOf(planets);
        flares = Map.copyOf(flares);
        Objects.requireNonNull(reentry, "reentry");
        Objects.requireNonNull(cooling, "cooling");
    }

    /**
     * A planet or moon.
     *
     * @param body the key
     * @param occluderRadiusMetres the disc it casts a shadow with, registry metres (what players see)
     * @param atmospherePermille air density, 0 for none
     * @param ambientCelsius air temperature at the surface, never below the engine's floor of 0
     * @param belt trapped radiation around it
     */
    public record Planet(
            CelestialKey body,
            long occluderRadiusMetres,
            int atmospherePermille,
            double ambientCelsius,
            Optional<Belt> belt) {
        public Planet {
            Objects.requireNonNull(body, "body");
            Objects.requireNonNull(belt, "belt");
            if (occluderRadiusMetres < 0 || atmospherePermille < 0 || atmospherePermille > 1_000
                    || !(ambientCelsius >= 0.0 && ambientCelsius <= 2_000.0)) {
                throw new IllegalArgumentException("planet " + body + " is out of range");
            }
        }
    }

    /**
     * A shell of trapped particles, strongest half way between its radii.
     *
     * @param innerMetres from the body's centre, registry metres
     * @param outerMetres outer edge
     * @param nanoGrayPerSecond peak rate outside the hull
     */
    public record Belt(long innerMetres, long outerMetres, int nanoGrayPerSecond) {
        public Belt {
            if (innerMetres < 0 || outerMetres <= innerMetres || nanoGrayPerSecond < 0
                    || nanoGrayPerSecond > 1_000_000) {
                throw new IllegalArgumentException("a belt needs 0 <= inner < outer and a rate in [0, 1000000]");
            }
        }
    }

    /**
     * @param thresholdMetresPerSecond speed in air below which there is no heating
     * @param solarAtDouble heat, in solar constants, at twice the threshold in air of density 1000
     */
    public record Reentry(double thresholdMetresPerSecond, double solarAtDouble) {
        public Reentry {
            // The heat grows with (speed / threshold)^2, so a tiny threshold would overflow it.
            if (!(thresholdMetresPerSecond >= 1.0 && thresholdMetresPerSecond <= 1.0e9
                    && solarAtDouble >= 0.0 && solarAtDouble <= 1_000.0)) {
                throw new IllegalArgumentException("re-entry needs a threshold of at least 1 m/s and 0..1000 solar");
            }
        }
    }

    /**
     * @param degreesPerUnit interior degrees removed per unit of spare reactor cooling
     * @param maxCelsius the most it removes
     */
    public record Cooling(double degreesPerUnit, double maxCelsius) {
        public Cooling {
            if (!(degreesPerUnit >= 0.0 && degreesPerUnit <= 10.0 && maxCelsius >= 0.0 && maxCelsius <= 1_000.0)) {
                throw new IllegalArgumentException("cooling needs 0..10 degrees per unit and 0..1000 at most");
            }
        }
    }
}
