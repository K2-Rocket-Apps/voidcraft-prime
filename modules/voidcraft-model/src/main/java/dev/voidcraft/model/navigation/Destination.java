package dev.voidcraft.model.navigation;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.planet.PlanetRegion;
import java.util.Objects;
import java.util.Optional;

/**
 * One place in the Helm's hierarchy (Issue #42, ADR-0169 D1).
 *
 * <p>Identity is the stable namespaced {@link #key}: a route, a saved chart and a confirmed plan name a destination
 * by it and nothing else. A system's or a body's key is the celestial registry key of that system or body, so the
 * registry and the charts can never disagree about which star "voidcraft:sol" is; galaxies, regions, orbits and
 * surface targets have keys of their own.
 *
 * <p>What each tier carries is checked here, once, so nothing downstream has to ask:
 *
 * <ul>
 *   <li>{@link DestinationTier#GALAXY} and {@link DestinationTier#REGION}: a map {@link #centre} in registry metres,
 *       no body;
 *   <li>{@link DestinationTier#SYSTEM}: the system's root body as {@link #body}, which is its key;
 *   <li>{@link DestinationTier#BODY}: the body as {@link #body}, which is its key, and the world-metre radius at
 *       which an approach to it ends ({@link #arrivalRadiusMetres}), and its drawn surface radius;
 *   <li>{@link DestinationTier#ORBIT}: the body it circles, its band (upper or low orbit) and the band's altitude
 *       above the body's drawn surface in world metres;
 *   <li>{@link DestinationTier#SURFACE_TARGET}: the body and its {@link SurfaceSite}.
 * </ul>
 *
 * @param key the stable identity
 * @param tier where it sits in the hierarchy
 * @param parent the destination it is under; empty only for a galaxy
 * @param name what the Helm calls it; printable ASCII, at most {@link #MAX_NAME_CHARS}
 * @param body the celestial registry body it is, or is of; empty for a galaxy or region
 * @param centre a galaxy's or region's map centre, in registry metres
 * @param band an orbit's band
 * @param altitudeMetres an orbit's altitude above the body's drawn surface, in world metres; zero otherwise
 * @param arrivalRadiusMetres a body's approach radius from its centre, in world metres; zero otherwise
 * @param surfaceRadiusMetres a body's drawn surface radius (its cube's half-extent, ADR-0126), in world metres;
 *     zero otherwise, and never more than its arrival radius
 * @param site a surface target's chart position
 * @param details the charted truth about it
 * @param publicLevel what every ship's charts know of it from the start
 */
public record Destination(
        CelestialKey key,
        DestinationTier tier,
        Optional<CelestialKey> parent,
        String name,
        Optional<CelestialKey> body,
        Optional<CelestialPoint> centre,
        Optional<PlanetRegion> band,
        double altitudeMetres,
        double arrivalRadiusMetres,
        double surfaceRadiusMetres,
        Optional<SurfaceSite> site,
        NavDetails details,
        ChartLevel publicLevel) {

    /** The longest name. */
    public static final int MAX_NAME_CHARS = 40;

    /** The highest orbit or widest approach the charts may declare, in world metres. */
    public static final double MAX_WORLD_METRES = 10_000_000.0;

    public Destination {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(parent, "parent");
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(centre, "centre");
        Objects.requireNonNull(band, "band");
        Objects.requireNonNull(site, "site");
        Objects.requireNonNull(details, "details");
        Objects.requireNonNull(publicLevel, "publicLevel");
        name = NavText.requireLabel(name, MAX_NAME_CHARS, "name");
        if (!key.isReplicable()) {
            throw new IllegalArgumentException("destination key is not replicable: " + key);
        }
        if (parent.isEmpty() != (tier == DestinationTier.GALAXY)) {
            throw new IllegalArgumentException("exactly a galaxy has no parent: " + key + " is a " + tier);
        }
        if (parent.isPresent() && parent.get().equals(key)) {
            throw new IllegalArgumentException("a destination cannot be its own parent: " + key);
        }
        boolean container = tier == DestinationTier.GALAXY || tier == DestinationTier.REGION;
        if (container != body.isEmpty() || container != centre.isPresent()) {
            throw new IllegalArgumentException(key + ": a galaxy or region has a centre and no body; "
                    + "every other tier has a body and no centre");
        }
        if ((tier == DestinationTier.SYSTEM || tier == DestinationTier.BODY) && !body.get().equals(key)) {
            throw new IllegalArgumentException(key + ": a system's or body's key is its registry key, got body "
                    + body.get());
        }
        if ((tier == DestinationTier.ORBIT) != band.isPresent()) {
            throw new IllegalArgumentException(key + ": exactly an orbit has a band");
        }
        band.ifPresent(region -> {
            if (region != PlanetRegion.UPPER_ORBIT && region != PlanetRegion.LOW_ORBIT) {
                throw new IllegalArgumentException(key + ": an orbit's band is upper or low orbit, got " + region);
            }
        });
        if ((tier == DestinationTier.SURFACE_TARGET) != site.isPresent()) {
            throw new IllegalArgumentException(key + ": exactly a surface target has a site");
        }
        requireWorldMetres(key, "altitude", altitudeMetres, tier == DestinationTier.ORBIT);
        requireWorldMetres(key, "arrival radius", arrivalRadiusMetres, tier == DestinationTier.BODY);
        requireWorldMetres(key, "surface radius", surfaceRadiusMetres, tier == DestinationTier.BODY);
        if (surfaceRadiusMetres > arrivalRadiusMetres) {
            throw new IllegalArgumentException(key + ": a body's arrival radius is outside its surface");
        }
    }

    private static void requireWorldMetres(CelestialKey key, String what, double value, boolean mayBeNonZero) {
        if (!Double.isFinite(value) || value < 0 || value > MAX_WORLD_METRES || (!mayBeNonZero && value != 0)) {
            throw new IllegalArgumentException(key + ": " + what + " must be in [0, " + MAX_WORLD_METRES
                    + "] and only on the tier that has one, got " + value);
        }
    }

    /**
     * This destination with another body, as the catalog resolves an orbit's or surface target's body from its
     * parent's.
     *
     * @param resolved the body
     * @return the destination
     */
    public Destination withBody(CelestialKey resolved) {
        return new Destination(key, tier, parent, name, Optional.of(resolved), centre, band, altitudeMetres,
                arrivalRadiusMetres, surfaceRadiusMetres, site, details, publicLevel);
    }

    /** @return the body this destination is or is of; present for every routable tier */
    public CelestialKey celestialBody() {
        return body.orElseThrow(() -> new IllegalStateException(key + " is a " + tier + " and has no body"));
    }
}
