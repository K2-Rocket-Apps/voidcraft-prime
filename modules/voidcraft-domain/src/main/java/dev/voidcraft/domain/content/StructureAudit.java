package dev.voidcraft.domain.content;

import dev.voidcraft.domain.content.structure.BlockBox;
import dev.voidcraft.domain.content.structure.StructureBlueprint;
import dev.voidcraft.model.content.RealizationWorld;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.content.SpaceMaterial;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * A read-only comparison of a blueprint with the world (ADR-0109 D7): how much of an object is there.
 *
 * <p>It is the check behind {@code /voidcraftdev space objects verify}, so that "its blocks appear" and "a
 * restart keeps a realized object exactly" are decided from the world and not from a flag. It writes
 * nothing and loads nothing: a cell in a chunk that is not resident is counted as unloaded, not as missing.
 */
public final class StructureAudit {

    /**
     * What an audit found.
     *
     * @param expected the cells the blueprint places inside the slab
     * @param present the cells where the world has the block the blueprint wants
     * @param missing the cells in a loaded chunk where it does not: air, or something else
     * @param unloaded the cells in a chunk that is not resident, which could not be judged
     * @param refused whether the blueprint's box was over the cell limit, so nothing was counted
     */
    public record Audit(long expected, long present, long missing, long unloaded, boolean refused) {
    }

    private StructureAudit() {
    }

    /**
     * @param blueprint what the object should be
     * @param centreX the centre block's {@code x}
     * @param centreY the centre block's {@code y}
     * @param centreZ the centre block's {@code z}
     * @param world the world to compare with
     * @param maxCells refuse a blueprint whose box holds more cells than this, because a synchronous scan is
     *     work on the server thread
     * @param band the band of the world's generation: cells outside it are not expected
     * @return the counts
     */
    public static Audit audit(StructureBlueprint blueprint, int centreX, int centreY, int centreZ,
            RealizationWorld world, long maxCells, SlabBand band) {
        Objects.requireNonNull(blueprint, "blueprint");
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(band, "band");
        BlockBox box = blueprint.bounds();
        if (box.volume() > maxCells) {
            return new Audit(0, 0, 0, 0, true);
        }
        long expected = 0;
        long present = 0;
        long missing = 0;
        long unloaded = 0;
        Map<Long, Boolean> resident = new HashMap<>();
        for (int dx = box.minX(); dx <= box.maxX(); dx++) {
            for (int dz = box.minZ(); dz <= box.maxZ(); dz++) {
                int x = centreX + dx;
                int z = centreZ + dz;
                int chunkX = Math.floorDiv(x, 16);
                int chunkZ = Math.floorDiv(z, 16);
                boolean loaded = resident.computeIfAbsent(((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL),
                        unused -> world.isResident(chunkX, chunkZ));
                for (int dy = box.minY(); dy <= box.maxY(); dy++) {
                    int y = centreY + dy;
                    if (y < band.minY() || y >= band.maxYExclusive()) {
                        continue;
                    }
                    Optional<SpaceMaterial> material = blueprint.materialAt(dx, dy, dz);
                    if (material.isEmpty()) {
                        continue;
                    }
                    expected++;
                    if (!loaded) {
                        unloaded++;
                    } else if (world.isMaterial(x, y, z, material.get())) {
                        present++;
                    } else {
                        missing++;
                    }
                }
            }
        }
        return new Audit(expected, present, missing, unloaded, false);
    }
}
