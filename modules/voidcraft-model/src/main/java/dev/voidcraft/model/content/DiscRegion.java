package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Objects;

/**
 * A horizontal disc of space in which a distribution places objects (ADR-0108 D4).
 *
 * <p>The disc lies in the build slab's plane, which is why a client can draw a whole region as dust
 * from nothing but a direction and an angular radius: every point in it is
 * {@code normalize(u + tan(a) * r * (cos t, 0, sin t))}.
 *
 * @param key the region's identity
 * @param centreX the centre's {@code x}, in world metres
 * @param centreZ the centre's {@code z}, in world metres
 * @param radiusMetres the disc's radius, from one metre to {@link #MAX_RADIUS_METRES}
 */
public record DiscRegion(CelestialKey key, long centreX, long centreZ, long radiusMetres) {

    /** The largest radius a region may have: 200 km, well inside one 1,000 km sector. */
    public static final long MAX_RADIUS_METRES = 200_000;

    public DiscRegion {
        Objects.requireNonNull(key, "key");
        if (radiusMetres < 1 || radiusMetres > MAX_RADIUS_METRES) {
            throw new IllegalArgumentException(
                    "radiusMetres must be in [1, " + MAX_RADIUS_METRES + "], got " + radiusMetres);
        }
    }
}
