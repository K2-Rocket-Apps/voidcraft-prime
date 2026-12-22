package dev.voidcraft.model.environment;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Stellar profiles keyed by celestial id.
 *
 * <p>The built-in four match the default space pack's stars. Their luminosities are chosen so a
 * ship at a packed planet orbit sits in the comfortable-to-warm band of
 * {@link EnvironmentTuning#defaults()}. The inverse-square law in {@link StellarFlux} is not
 * scaled. An operator overlay replaces a key; it does not invent a second star position.
 */
public final class StellarCatalog {

    /** Sol's photospheric radius in the default pack, registry metres. */
    public static final long SOL_RADIUS_METRES = 696_000_000L;

    private final Map<CelestialKey, StellarProfile> byKey;

    private StellarCatalog(Map<CelestialKey, StellarProfile> byKey) {
        this.byKey = Map.copyOf(byKey);
    }

    /**
     * Sol, Centauri, Barnard and Vael.
     *
     * @return the built-in catalog
     */
    public static StellarCatalog builtIn() {
        Map<CelestialKey, StellarProfile> profiles = new LinkedHashMap<>();
        add(profiles, "sol", SpectralClass.G, 5_772, 1_000_000, 1_000);
        // 0.093 Lsun puts Tessaly's packed 4e10 m orbit near 1.3 solar constants.
        add(profiles, "centauri", SpectralClass.K, 5_260, 93_000, 800);
        add(profiles, "barnard", SpectralClass.M, 3_134, 12_000, 500);
        add(profiles, "vael", SpectralClass.B, 11_400, 2_400_000, 2_500);
        return new StellarCatalog(profiles);
    }

    /**
     * A catalog from an explicit list. Duplicate keys are refused.
     *
     * @param profiles the profiles, in admission order
     * @return the catalog
     */
    public static StellarCatalog of(StellarProfile... profiles) {
        Objects.requireNonNull(profiles, "profiles");
        Map<CelestialKey, StellarProfile> byKey = new LinkedHashMap<>();
        for (StellarProfile profile : profiles) {
            Objects.requireNonNull(profile, "profile");
            if (byKey.put(profile.body(), profile) != null) {
                throw new IllegalArgumentException("duplicate stellar profile " + profile.body());
            }
        }
        return new StellarCatalog(byKey);
    }

    /**
     * The profile admitted for a key.
     *
     * @param key the celestial key
     * @return the profile, empty when this catalog does not name the key
     */
    public Optional<StellarProfile> find(CelestialKey key) {
        Objects.requireNonNull(key, "key");
        return Optional.ofNullable(byKey.get(key));
    }

    /**
     * The admitted profile, or a G-class star whose luminosity is {@code (radius / Rsol)^2} at
     * Sol's temperature. Same temperature cancels out of Stefan-Boltzmann, so radius alone sets
     * the fallback brightness.
     *
     * @param key the celestial key
     * @param radiusMetres the body's registry radius
     * @return the profile to sample
     */
    public StellarProfile resolve(CelestialKey key, long radiusMetres) {
        Objects.requireNonNull(key, "key");
        StellarProfile found = byKey.get(key);
        if (found != null) {
            return found;
        }
        return unknownStar(key, radiusMetres);
    }

    /**
     * How many profiles this catalog holds.
     *
     * @return the count
     */
    public int size() {
        return byKey.size();
    }

    /**
     * A same-temperature fallback star.
     *
     * @param key the celestial key
     * @param radiusMetres registry radius; zero yields the dimmest legal luminosity
     * @return the profile
     */
    public static StellarProfile unknownStar(CelestialKey key, long radiusMetres) {
        Objects.requireNonNull(key, "key");
        if (radiusMetres < 0) {
            throw new IllegalArgumentException("radiusMetres must not be negative, got " + radiusMetres);
        }
        double ratio = radiusMetres / (double) SOL_RADIUS_METRES;
        double micro = ratio * ratio * StellarProfile.ONE_SOLAR;
        int luminosity = (int) Math.round(Math.min(StellarProfile.MAX_LUMINOSITY_MICRO_SOLAR, Math.max(1.0, micro)));
        return new StellarProfile(key, SpectralClass.G, 5_772, luminosity, 1_000);
    }

    private static void add(
            Map<CelestialKey, StellarProfile> profiles,
            String path,
            SpectralClass spectral,
            int kelvin,
            int luminosityMicroSolar,
            int radiationPermille) {
        CelestialKey key = new CelestialKey("voidcraft", path);
        profiles.put(key, new StellarProfile(key, spectral, kelvin, luminosityMicroSolar, radiationPermille));
    }
}
