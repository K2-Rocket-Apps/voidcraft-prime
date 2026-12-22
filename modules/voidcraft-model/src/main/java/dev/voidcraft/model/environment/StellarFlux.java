package dev.voidcraft.model.environment;

/**
 * Inverse-square stellar flux in registry metres.
 *
 * <p>One astronomical unit and the solar luminosity are the physical constants. Voidcraft's
 * compression ({@code metres_per_world_metre}) happens before this class is asked: callers pass
 * registry metres, which are world metres times that scale. A ship at Earth's packed orbit is
 * therefore one unit from Sol, and the solar constant falls out of the same formula rather than
 * from a second tuned number.
 */
public final class StellarFlux {

    /** IAU nominal solar luminosity, watts. */
    public static final double SOLAR_LUMINOSITY_WATTS = 3.828e26;

    /** One astronomical unit, metres. Earth's packed orbit uses this radius. */
    public static final double ASTRONOMICAL_UNIT_METRES = 149_597_870_700d;

    /**
     * The solar constant implied by {@link #SOLAR_LUMINOSITY_WATTS} at one astronomical unit,
     * watts per square metre. About 1361.
     */
    public static final double SOLAR_CONSTANT_WATTS_PER_SQUARE_METRE =
            SOLAR_LUMINOSITY_WATTS / (4.0 * Math.PI * ASTRONOMICAL_UNIT_METRES * ASTRONOMICAL_UNIT_METRES);

    private StellarFlux() {
    }

    /**
     * Bolometric flux relative to the solar constant.
     *
     * @param luminositySolar luminosity in solar units, non-negative
     * @param distanceRegistryMetres distance from the centre, or the photospheric radius when the
     *     sample is inside the star; positive and finite
     * @return {@code luminositySolar * (AU / distance)^2}; one at Sol's luminosity and one AU
     */
    public static double solarMultiples(double luminositySolar, double distanceRegistryMetres) {
        requireLuminosity(luminositySolar);
        requireDistance(distanceRegistryMetres);
        double astronomicalUnits = distanceRegistryMetres / ASTRONOMICAL_UNIT_METRES;
        return luminositySolar / (astronomicalUnits * astronomicalUnits);
    }

    /**
     * Bolometric flux in watts per square metre.
     *
     * @param luminositySolar luminosity in solar units
     * @param distanceRegistryMetres registry metres from the centre, outside the photosphere
     * @return {@link #solarMultiples} times the solar constant
     */
    public static double wattsPerSquareMetre(double luminositySolar, double distanceRegistryMetres) {
        return solarMultiples(luminositySolar, distanceRegistryMetres) * SOLAR_CONSTANT_WATTS_PER_SQUARE_METRE;
    }

    /**
     * The distance flux is allowed to use. A sample inside the photosphere stays at the surface
     * value instead of diverging.
     *
     * @param radiusMetres the star's registry radius
     * @param centreDistanceMetres distance from the centre, registry metres
     * @return the greater of the radius and the centre distance; the radius when the centre
     *     distance is zero so a ship at the registry point still has a finite flux
     */
    public static double exposureDistanceMetres(long radiusMetres, double centreDistanceMetres) {
        if (radiusMetres < 0) {
            throw new IllegalArgumentException("radiusMetres must not be negative, got " + radiusMetres);
        }
        if (!Double.isFinite(centreDistanceMetres) || centreDistanceMetres < 0.0) {
            throw new IllegalArgumentException(
                    "centreDistanceMetres must be finite and non-negative, got " + centreDistanceMetres);
        }
        return Math.max((double) radiusMetres, centreDistanceMetres);
    }

    private static void requireLuminosity(double luminositySolar) {
        if (!Double.isFinite(luminositySolar) || luminositySolar < 0.0) {
            throw new IllegalArgumentException(
                    "luminositySolar must be finite and non-negative, got " + luminositySolar);
        }
    }

    private static void requireDistance(double distanceRegistryMetres) {
        if (!Double.isFinite(distanceRegistryMetres) || distanceRegistryMetres <= 0.0) {
            throw new IllegalArgumentException(
                    "distanceRegistryMetres must be finite and positive, got " + distanceRegistryMetres);
        }
    }
}
