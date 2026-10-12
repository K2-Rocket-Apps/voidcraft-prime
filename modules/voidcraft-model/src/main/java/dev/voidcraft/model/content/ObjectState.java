package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Objects;

/**
 * What the server remembers about one object it has begun to build (ADR-0109 D7, D8): durable, keyed by
 * the whole key (which embeds the generation), and written to {@code space-objects.dat}.
 *
 * <p>A record is made when realization <b>begins</b> and carries the geometry it began with, because the
 * object's blocks are what the world holds and a later edit to a type's radius range must not move or resize
 * them: a procedural object's height is drawn over a range that depends on its radius, so the centre block is
 * recorded as well as the radius and seed. {@link #realized} is set only on <b>completion</b>; a record that
 * is not realized is an interrupted realization, and it resumes from this geometry, filling air only.
 * {@link #modified} is set when a player touches the object, so that a later issue may de-realize the ones
 * nobody has touched and no others.
 *
 * @param key the object's identity
 * @param realized whether its blocks were all placed
 * @param modified whether a player changed it, took its loot or discovered it
 * @param radiusMetres the radius it is built at
 * @param seed the seed it is built from
 * @param centreX the centre block's {@code x}
 * @param centreY the centre block's {@code y}, inside the slab
 * @param centreZ the centre block's {@code z}
 */
public record ObjectState(
        CelestialKey key,
        boolean realized,
        boolean modified,
        long radiusMetres,
        long seed,
        int centreX,
        int centreY,
        int centreZ) {

    public ObjectState {
        Objects.requireNonNull(key, "key");
        if (!key.isReplicable()) {
            throw new IllegalArgumentException("an object's key must be one a client can be told about: " + key);
        }
        if (radiusMetres < 1 || radiusMetres > ContentType.MAX_RADIUS_METRES) {
            throw new IllegalArgumentException("radiusMetres must be in [1, " + ContentType.MAX_RADIUS_METRES
                    + "], got " + radiusMetres);
        }
        SlabBand widest = SlabBand.widest();
        if (centreY < widest.minY() || centreY >= widest.maxYExclusive()) {
            throw new IllegalArgumentException("centreY must be inside the widest band [" + widest.minY() + ", "
                    + (widest.maxYExclusive() - 1) + "], got " + centreY);
        }
    }

    /** @return this record with its realization complete; this one when it already is */
    public ObjectState asRealized() {
        return realized ? this
                : new ObjectState(key, true, modified, radiusMetres, seed, centreX, centreY, centreZ);
    }

    /** @return this record marked as touched by a player; this one when it already is */
    public ObjectState asModified() {
        return modified ? this
                : new ObjectState(key, realized, true, radiusMetres, seed, centreX, centreY, centreZ);
    }
}
