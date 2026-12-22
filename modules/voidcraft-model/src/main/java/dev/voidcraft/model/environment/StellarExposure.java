package dev.voidcraft.model.environment;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Sums stellar flux at a ship from star positions already projected into world metres.
 *
 * <p>The registry and the sector layout stay with the caller. This class only turns a world
 * separation back into registry metres with the star's own {@code metresPerWorldMetre}, then adds
 * each star's inverse-square contribution. Four stars is the whole default sky; the cost is that
 * list, not the ship's blocks.
 *
 * @param solarMultiples summed bolometric flux relative to the solar constant
 * @param radiationIndexPermille flux-weighted ionizing index; zero when there is no flux
 * @param nearest the closest star by registry metres, empty when no star was sampled
 * @param nearestRegistryMetres registry metres to that star after the photosphere clamp
 * @param shelter what screened this sample, empty in open space
 * @param context flare, belt, shadow, direction and air of this sample
 */
public record StellarExposure(
        double solarMultiples,
        int radiationIndexPermille,
        Optional<CelestialKey> nearest,
        double nearestRegistryMetres,
        Optional<ShelterStatus> shelter,
        ExposureContext context) {

    /** A screened sample with nothing else about it. */
    public StellarExposure(
            double solarMultiples,
            int radiationIndexPermille,
            Optional<CelestialKey> nearest,
            double nearestRegistryMetres,
            Optional<ShelterStatus> shelter) {
        this(solarMultiples, radiationIndexPermille, nearest, nearestRegistryMetres, shelter, ExposureContext.NONE);
    }

    /** A sample nothing screened. */
    public StellarExposure(
            double solarMultiples,
            int radiationIndexPermille,
            Optional<CelestialKey> nearest,
            double nearestRegistryMetres) {
        this(solarMultiples, radiationIndexPermille, nearest, nearestRegistryMetres, Optional.empty());
    }

    public StellarExposure {
        Objects.requireNonNull(shelter, "shelter");
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(nearest, "nearest");
        if (!Double.isFinite(solarMultiples) || solarMultiples < 0.0) {
            throw new IllegalArgumentException("solarMultiples must be finite and non-negative");
        }
        if (radiationIndexPermille < 0) {
            throw new IllegalArgumentException("radiationIndexPermille must not be negative");
        }
        if (!Double.isFinite(nearestRegistryMetres) || nearestRegistryMetres < 0.0) {
            throw new IllegalArgumentException("nearestRegistryMetres must be finite and non-negative");
        }
    }

    /** No stars in range. */
    public static final StellarExposure NONE =
            new StellarExposure(0.0, 0, Optional.empty(), 0.0);

    /**
     * Where one star sits in world metres, plus the scale that turns that separation back into
     * registry metres.
     *
     * @param body the celestial key
     * @param radiusMetres photospheric radius, registry metres
     * @param worldX world metres
     * @param worldY world metres
     * @param worldZ world metres
     * @param metresPerWorldMetre registry metres per world metre, at least one
     * @param light multiplier on the light reaching the ship: a flare raises it, a planet's shadow lowers it
     * @param ionizing multiplier on the star's ionizing index
     * @param flare this star's flare, warned or erupting
     */
    public record StarSight(
            CelestialKey body,
            long radiusMetres,
            double worldX,
            double worldY,
            double worldZ,
            long metresPerWorldMetre,
            double light,
            double ionizing,
            Optional<FlareStatus> flare) {

        /** A quiet, unshadowed star. */
        public StarSight(
                CelestialKey body,
                long radiusMetres,
                double worldX,
                double worldY,
                double worldZ,
                long metresPerWorldMetre) {
            this(body, radiusMetres, worldX, worldY, worldZ, metresPerWorldMetre, 1.0, 1.0, Optional.empty());
        }

        public StarSight {
            Objects.requireNonNull(body, "body");
            Objects.requireNonNull(flare, "flare");
            if (!(light >= 0.0 && ionizing >= 0.0)) {
                throw new IllegalArgumentException("light and ionizing must not be negative");
            }
            if (radiusMetres < 0) {
                throw new IllegalArgumentException("radiusMetres must not be negative");
            }
            if (!Double.isFinite(worldX) || !Double.isFinite(worldY) || !Double.isFinite(worldZ)) {
                throw new IllegalArgumentException("star world position must be finite");
            }
            if (metresPerWorldMetre < 1) {
                throw new IllegalArgumentException(
                        "metresPerWorldMetre must be at least 1, got " + metresPerWorldMetre);
            }
        }
    }

    /**
     * Samples every supplied star. An empty list is {@link #NONE}.
     *
     * @param shipX the ship's world position
     * @param shipY the ship's world position
     * @param shipZ the ship's world position
     * @param stars the stars to sum; not copied
     * @param catalog profiles, with a radius fallback for a star the catalog does not name
     * @return the summed exposure
     */
    public static StellarExposure sample(
            double shipX, double shipY, double shipZ, List<StarSight> stars, StellarCatalog catalog) {
        if (!Double.isFinite(shipX) || !Double.isFinite(shipY) || !Double.isFinite(shipZ)) {
            throw new IllegalArgumentException("ship position must be finite");
        }
        Objects.requireNonNull(stars, "stars");
        Objects.requireNonNull(catalog, "catalog");
        if (stars.isEmpty()) {
            return NONE;
        }
        double multiples = 0.0;
        double unshadowed = 0.0;
        double weightedIndex = 0.0;
        CelestialKey nearest = null;
        double nearestRegistry = Double.POSITIVE_INFINITY;
        double brightest = -1.0;
        double[] toward = new double[3];
        Optional<FlareStatus> flare = Optional.empty();
        double flaring = -1.0;
        for (StarSight star : stars) {
            Objects.requireNonNull(star, "star");
            double dx = star.worldX() - shipX;
            double dy = star.worldY() - shipY;
            double dz = star.worldZ() - shipZ;
            double worldMetres = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double registryMetres = StellarFlux.exposureDistanceMetres(
                    star.radiusMetres(), worldMetres * star.metresPerWorldMetre());
            StellarProfile profile = catalog.resolve(star.body(), star.radiusMetres());
            double open = StellarFlux.solarMultiples(profile.luminositySolar(), registryMetres);
            double contribution = open * star.light();
            double index = Math.min(StellarProfile.MAX_RADIATION_INDEX_PERMILLE,
                    profile.radiationIndexPermille() * star.ionizing());
            double flared = star.flare().map(status -> status.luminosityPermille() / 1_000.0).orElse(1.0);
            unshadowed += open * Math.max(flared, star.light());
            multiples += contribution;
            weightedIndex += contribution * index;
            if (registryMetres < nearestRegistry) {
                nearestRegistry = registryMetres;
                nearest = star.body();
            }
            if (contribution > brightest && worldMetres > 0.0) {
                brightest = contribution;
                toward = new double[] {dx / worldMetres, dy / worldMetres, dz / worldMetres};
            }
            // Only the star that lights this ship most has a flare she is warned of, shadowed or not.
            if (open > flaring) {
                flaring = open;
                flare = star.flare();
            }
        }
        int index = multiples == 0.0 ? 0 : (int) Math.round(weightedIndex / multiples);
        int shadow = unshadowed > 0.0
                ? (int) Math.max(0L, Math.min(1_000L, Math.round(1_000.0 * (1.0 - multiples / unshadowed))))
                : 0;
        ExposureContext context = new ExposureContext(
                0.0, flare, shadow, toward[0], toward[1], toward[2], OptionalDouble.empty());
        return new StellarExposure(
                multiples, index, Optional.of(nearest), nearestRegistry, Optional.empty(), context);
    }
}
