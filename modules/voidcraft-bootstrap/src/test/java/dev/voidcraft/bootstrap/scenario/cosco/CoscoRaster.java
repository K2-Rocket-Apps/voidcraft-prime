package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.bootstrap.scenario.HullSource;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.HashMap;
import java.util.Map;

/**
 * The Cosco's generated blocks, read back into a dense grid for tests: one byte per cell of the hull's
 * bounds (a {@link CoscoBlocks.Block} code, 0 for nothing) and one for its facing.
 *
 * <p>Everything the static tests check is checked here, against what {@link CoscoHull#fillSection}
 * actually emitted section by section — not against the plan's intentions. The grid for a length is
 * built once per test JVM and shared.
 */
final class CoscoRaster {

    private static final Map<String, CoscoRaster> CACHE = new HashMap<>();

    final CoscoHull hull;
    final int minX;
    final int minY;
    final int minZ;
    final int sizeX;
    final int sizeY;
    final int sizeZ;
    final byte[] blocks;
    final byte[] facings;
    final long emitted;
    final long duplicates;

    private CoscoRaster(CoscoHull hull) {
        this.hull = hull;
        BlockRegion b = hull.bounds();
        this.minX = b.min().x() - 1;
        this.minY = Math.min(0, b.min().y() - 1);
        this.minZ = b.min().z() - 1;
        this.sizeX = b.max().x() - minX + 2;
        this.sizeY = b.max().y() - minY + 2;
        this.sizeZ = b.max().z() - minZ + 2;
        this.blocks = new byte[sizeX * sizeY * sizeZ];
        this.facings = new byte[sizeX * sizeY * sizeZ];
        long[] counts = new long[2];
        for (HullSource.SectionKey key : hull.sections()) {
            hull.fillSection(key, (x, y, z, type, facing) -> {
                int i = index(x, y, z);
                if (blocks[i] != 0) {
                    counts[1]++;
                }
                CoscoBlocks.Block block = CoscoBlocks.of(type);
                if (block == null) {
                    throw new IllegalStateException("the generator placed " + type + ", which is not in its palette");
                }
                blocks[i] = block.code();
                facings[i] = facing.map(f -> (byte) (f.ordinal() + 1)).orElse((byte) 0);
                counts[0]++;
            });
        }
        this.emitted = counts[0];
        this.duplicates = counts[1];
    }

    /**
     * The raster of the Cosco at a length, built once.
     *
     * @param length her length
     * @return the raster
     */
    static synchronized CoscoRaster of(int length) {
        return CACHE.computeIfAbsent("cosco@" + length, k -> new CoscoRaster(new CoscoHull(length)));
    }

    /**
     * The raster of a capital hull at her own design length, built once.
     *
     * @param profile which hull
     * @return the raster
     */
    static synchronized CoscoRaster of(HullProfile profile) {
        return CACHE.computeIfAbsent(profile + "@" + profile.length(), k -> new CoscoRaster(new CoscoHull(profile)));
    }

    int index(int x, int y, int z) {
        return ((x - minX) * sizeY + (y - minY)) * sizeZ + (z - minZ);
    }

    boolean inGrid(int x, int y, int z) {
        return x >= minX && y >= minY && z >= minZ && x < minX + sizeX && y < minY + sizeY && z < minZ + sizeZ;
    }

    /** @return the block at a cell, or null for nothing (air, or outside the grid) */
    CoscoBlocks.Block at(int x, int y, int z) {
        if (!inGrid(x, y, z)) {
            return null;
        }
        byte code = blocks[index(x, y, z)];
        return code == 0 ? null : CoscoBlocks.Block.ofCode(code);
    }

    CoscoBlocks.Block at(BlockCell cell) {
        return at(cell.x(), cell.y(), cell.z());
    }

    BlockFacing facingAt(int x, int y, int z) {
        if (!inGrid(x, y, z)) {
            return null;
        }
        byte code = facings[index(x, y, z)];
        return code == 0 ? null : BlockFacing.values()[code - 1];
    }

    int maxX() {
        return minX + sizeX - 1;
    }

    int maxY() {
        return minY + sizeY - 1;
    }

    int maxZ() {
        return minZ + sizeZ - 1;
    }
}
