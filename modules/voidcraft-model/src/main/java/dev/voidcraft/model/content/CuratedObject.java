package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Objects;

/**
 * A hand-placed object: an author's key, at an author's position (ADR-0109 D4).
 *
 * <p>This is the hook for a landmark. Its identity is the author's, so it is independent of the
 * placement generation and survives any change to the planner.
 *
 * @param key the object's identity
 * @param type the type it is an instance of
 * @param x its {@code x}, in world metres
 * @param y its {@code y}, in world metres, which must keep it inside the slab
 * @param z its {@code z}, in world metres
 * @param radiusMetres its radius, from one metre to {@link ContentType#MAX_RADIUS_METRES}
 */
public record CuratedObject(CelestialKey key, CelestialKey type, long x, long y, long z, long radiusMetres) {

    public CuratedObject {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(type, "type");
        if (radiusMetres < 1 || radiusMetres > ContentType.MAX_RADIUS_METRES) {
            throw new IllegalArgumentException("radiusMetres must be in [1, " + ContentType.MAX_RADIUS_METRES
                    + "], got " + radiusMetres);
        }
    }
}
