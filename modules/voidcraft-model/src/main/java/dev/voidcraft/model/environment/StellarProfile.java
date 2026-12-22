package dev.voidcraft.model.environment;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Objects;

/**
 * The thermal and ionizing character of one star.
 *
 * <p>Luminosity is in millionths of the solar luminosity so a profile is exact integer data.
 * Radiation index 1000 means Sol's ionizing output per unit bolometric flux. A hotter star can
 * share a luminosity and still dose a crew harder.
 *
 * @param body the celestial key this profile belongs to
 * @param spectral the catalog class
 * @param surfaceKelvin photospheric temperature, for display and for derived unknown stars
 * @param luminosityMicroSolar millionths of one solar luminosity; 1_000_000 is one sun
 * @param radiationIndexPermille ionizing output relative to Sol at the same bolometric flux
 */
public record StellarProfile(
        CelestialKey body,
        SpectralClass spectral,
        int surfaceKelvin,
        int luminosityMicroSolar,
        int radiationIndexPermille) {

    /** One solar luminosity, in millionths. */
    public static final int ONE_SOLAR = 1_000_000;

    /** Hottest photosphere a profile may name. */
    public static final int MAX_SURFACE_KELVIN = 100_000;

    /** Brightest profile, in millionths of a solar luminosity. */
    public static final int MAX_LUMINOSITY_MICRO_SOLAR = 1_000_000_000;

    /** Highest ionizing index, permille of Sol. */
    public static final int MAX_RADIATION_INDEX_PERMILLE = 10_000;

    public StellarProfile {
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(spectral, "spectral");
        if (surfaceKelvin < 1_000 || surfaceKelvin > MAX_SURFACE_KELVIN) {
            throw new IllegalArgumentException(
                    "surfaceKelvin must be in [1000, " + MAX_SURFACE_KELVIN + "], got " + surfaceKelvin);
        }
        if (luminosityMicroSolar < 1 || luminosityMicroSolar > MAX_LUMINOSITY_MICRO_SOLAR) {
            throw new IllegalArgumentException(
                    "luminosityMicroSolar must be in [1, " + MAX_LUMINOSITY_MICRO_SOLAR + "], got "
                            + luminosityMicroSolar);
        }
        if (radiationIndexPermille < 0 || radiationIndexPermille > MAX_RADIATION_INDEX_PERMILLE) {
            throw new IllegalArgumentException(
                    "radiationIndexPermille must be in [0, " + MAX_RADIATION_INDEX_PERMILLE + "], got "
                            + radiationIndexPermille);
        }
    }

    /**
     * Bolometric luminosity in solar units.
     *
     * @return {@code luminosityMicroSolar / 1_000_000}
     */
    public double luminositySolar() {
        return luminosityMicroSolar / (double) ONE_SOLAR;
    }
}
