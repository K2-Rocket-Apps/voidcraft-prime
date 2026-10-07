package dev.voidcraft.domain.content;

import dev.voidcraft.domain.content.structure.StructureBlueprint;
import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Objects;

/**
 * One object to build: its blueprint at a centre block.
 *
 * @param key the object, which identifies the job in the queue
 * @param centreX the centre block's {@code x}
 * @param centreY the centre block's {@code y}
 * @param centreZ the centre block's {@code z}
 * @param blueprint what to build, in offsets from the centre
 * @param fillLoot whether chests are placed and filled; false once a player has touched the object, because
 *     its loot is then theirs and a chest they broke must not come back
 */
public record PlacementJob(
        CelestialKey key, int centreX, int centreY, int centreZ, StructureBlueprint blueprint, boolean fillLoot) {

    public PlacementJob {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(blueprint, "blueprint");
    }
}
