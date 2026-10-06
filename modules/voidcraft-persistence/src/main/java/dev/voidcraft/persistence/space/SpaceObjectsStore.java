package dev.voidcraft.persistence.space;

import java.util.Optional;

/** Where {@code space-objects.dat}'s contents live between runs (ADR-0108 D8). */
public interface SpaceObjectsStore {

    /**
     * @return the stored snapshot, or empty for a world that never pinned content
     * @throws CorruptSpaceDataException when a file exists and cannot be read as one
     * @throws UnsupportedSpaceSchemaException when it was written by a newer build
     */
    Optional<SpaceObjectsSnapshot> load();

    /** @param snapshot what to store, replacing any previous snapshot atomically */
    void save(SpaceObjectsSnapshot snapshot);
}
