package dev.voidcraft.domain.content;

import dev.voidcraft.domain.content.structure.StructureBlueprint;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.SlabBand;
import java.util.Objects;

/**
 * One object to build: its blueprint at a centre block.
 *
 * @param key the object, which identifies the job in the queue
 * @param centreX the centre block's {@code x}
 * @param centreY the centre block's {@code y}
 * @param centreZ the centre block's {@code z}
 * @param blueprint what to build, in offsets from the centre
 * @param mode what to do with it
 * @param band the band of the world's generation, which the job never writes outside
 */
public record PlacementJob(
        CelestialKey key, int centreX, int centreY, int centreZ, StructureBlueprint blueprint, Mode mode,
        SlabBand band) {

    /** What a job does with its blueprint. */
    public enum Mode {

        /** Place every block the blueprint wants into air, chests with their loot. */
        BUILD,

        /**
         * The same without the chests: nothing is placed in a chest's cell and no loot is filled. For an object a
         * player has touched, whose loot is theirs and a chest they broke must not come back, and for an object
         * whose record cannot be kept, whose loot would be new every boot.
         */
        BUILD_WITHOUT_LOOT,

        /**
         * For an object a player has touched, after a restart: refill, air only and without loot, each chunk of
         * the object in which the blueprint wants blocks and none of them is there, which is what a crash that
         * lost the chunk leaves. A chunk with any of its blocks standing is a player's work and is left exactly as
         * it is, however much of it is missing.
         */
        REPAIR_LOST_CHUNKS;

        /** @return whether chests are placed and filled */
        boolean fillsLoot() {
            return this == BUILD;
        }
    }

    public PlacementJob {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(blueprint, "blueprint");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(band, "band");
    }
}
