package dev.voidcraft.model.environment;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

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
 */
public record StellarExposure(
        double solarMultiples,
        int radiationIndexPermille,
        Optional<CelestialKey> nearest,
        double nearestRegistryMetres,
        Optional<ShelterStatus> shelter) {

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
     */
    public record StarSight(
            CelestialKey body,
            long radiusMetres,
            double worldX,
            double worldY,
            double worldZ,
            long metresPerWorldMetre) {

        public StarSight {
            Objects.requireNonNull(body, "body");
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
        double weightedIndex = 0.0;
        CelestialKey nearest = null;
        double nearestRegistry = Double.POSITIVE_INFINITY;
        for (StarSight star : stars) {
            Objects.requireNonNull(star, "star");
            double dx = shipX - star.worldX();
            double dy = shipY - star.worldY();
            double dz = shipZ - star.worldZ();
            double worldMetres = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double registryMetres = StellarFlux.exposureDistanceMetres(
                    star.radiusMetres(), worldMetres * star.metresPerWorldMetre());
            StellarProfile profile = catalog.resolve(star.body(), star.radiusMetres());
            double contribution = StellarFlux.solarMultiples(profile.luminositySolar(), registryMetres);
            multiples += contribution;
            weightedIndex += contribution * profile.radiationIndexPermille();
            if (registryMetres < nearestRegistry) {
                nearestRegistry = registryMetres;
                nearest = star.body();
            }
        }
        int index = multiples == 0.0 ? 0 : (int) Math.round(weightedIndex / multiples);
        return new StellarExposure(multiples, index, Optional.of(nearest), nearestRegistry);
    }
}
