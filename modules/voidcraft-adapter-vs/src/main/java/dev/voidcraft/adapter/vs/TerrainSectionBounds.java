package dev.voidcraft.adapter.vs;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.Arrays;

/** Tight box of the queried columns that can reach a section, using the resident WORLD_SURFACE map.
 * Each axis needs just its row maxima. No shape or solidity is inferred below the map.
 */
final class TerrainSectionBounds {
    private static final int WIDTH = 16;
    private final int[] alongX = new int[WIDTH];
    private final int[] alongZ = new int[WIDTH];
    private int baseX;
    private int baseZ;
    private int top;

    void reset(int chunkMinX, int chunkMinZ) {
        baseX = chunkMinX;
        baseZ = chunkMinZ;
        top = Integer.MIN_VALUE;
        Arrays.fill(alongX, top);
        Arrays.fill(alongZ, top);
    }

    void include(int x, int z, int height) {
        alongX[x - baseX] = Math.max(alongX[x - baseX], height);
        alongZ[z - baseZ] = Math.max(alongZ[z - baseZ], height);
        top = Math.max(top, height);
    }

    /** Null if the section is wholly above all included columns. Both limits are inclusive. */
    BlockRegion clip(int low, int high) {
        if (low > top) { return null; }
        int x0 = 0;
        int x1 = WIDTH - 1;
        int z0 = 0;
        int z1 = WIDTH - 1;
        while (alongX[x0] < low) { x0++; }
        while (alongX[x1] < low) { x1--; }
        while (alongZ[z0] < low) { z0++; }
        while (alongZ[z1] < low) { z1--; }
        return BlockRegion.between(new BlockCell(baseX + x0, low, baseZ + z0),
                new BlockCell(baseX + x1, Math.min(high, top), baseZ + z1));
    }
}
