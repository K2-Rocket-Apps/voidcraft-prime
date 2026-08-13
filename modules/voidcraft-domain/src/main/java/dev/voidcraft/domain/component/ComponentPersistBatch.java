package dev.voidcraft.domain.component;

import java.util.List;
import java.util.Objects;

/**
 * An immutable snapshot of catalog and per-ship state that needs persisting, taken on the game
 * thread so a later writer never touches live maps.
 *
 * @param catalogGeneration the registry's catalog generation at snapshot time
 * @param catalogDirty whether the minting counter changed since the last acknowledged persist
 * @param nextKeyValue the minting counter to write
 * @param ships dirty ships and the records to write for each
 */
public record ComponentPersistBatch(
        long catalogGeneration,
        boolean catalogDirty,
        long nextKeyValue,
        List<ComponentShipPersist> ships) {

    public ComponentPersistBatch {
        if (catalogGeneration < 0L) {
            throw new IllegalArgumentException(
                    "catalog generation must be non-negative, got " + catalogGeneration);
        }
        if (nextKeyValue <= 0L) {
            throw new IllegalArgumentException("next key value must be positive, got " + nextKeyValue);
        }
        ships = List.copyOf(Objects.requireNonNull(ships, "ships"));
    }
}
