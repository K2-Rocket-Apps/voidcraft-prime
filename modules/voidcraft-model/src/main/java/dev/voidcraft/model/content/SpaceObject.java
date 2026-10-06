package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;

/**
 * One planned or curated object: what the server knows about a thing that is out there.
 *
 * <p>It is computed, never stored: a procedural object is a pure function of the world's pinned seed
 * and generation, so two servers and a restarted one agree on it exactly.
 *
 * @param key the object's identity, which embeds the generation for a procedural one
 * @param type the key of the {@link ContentType} it is an instance of
 * @param contentClass what it is
 * @param position where its centre is, in world metres
 * @param radiusMetres its radius
 * @param seed the object's own seed, from which a later slice derives its shape
 * @param generation the placement generation that produced it, or 0 for a curated object
 */
public record SpaceObject(
        CelestialKey key,
        CelestialKey type,
        ContentClass contentClass,
        WorldPoint position,
        long radiusMetres,
        long seed,
        int generation) {

    public SpaceObject {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(contentClass, "contentClass");
        Objects.requireNonNull(position, "position");
        if (radiusMetres < 1) {
            throw new IllegalArgumentException("radiusMetres must be positive, got " + radiusMetres);
        }
        if (generation < 0) {
            throw new IllegalArgumentException("generation must not be negative, got " + generation);
        }
    }
}
