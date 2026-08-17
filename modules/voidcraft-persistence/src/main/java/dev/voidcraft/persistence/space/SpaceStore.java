package dev.voidcraft.persistence.space;

import java.util.Optional;

/**
 * Durable store for the celestial registry and in-flight transitions.
 *
 * <p>There is one of these per world, not one per ship: the registry describes the world, and a
 * transition belongs to the world's topology rather than to the hull moving through it.
 */
public interface SpaceStore {

    /**
     * Loads the world's space file if it exists.
     *
     * @return the snapshot, or empty when no file exists
     */
    Optional<SpaceSnapshot> load();

    /**
     * Writes the world's space file.
     *
     * @param snapshot the registry and in-flight transitions
     */
    void save(SpaceSnapshot snapshot);
}
