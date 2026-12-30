package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.IntBinaryOperator;
import java.util.function.IntPredicate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What a collision's terrain query asks of one chunk column ({@link VsCollisionGeometry#columnRegions}). A hull in open
 * space has hundreds of columns of nothing but air under her bound, and each was clipped to its heightmap, 256 reads,
 * every physics step, before its sections were looked at.
 */
class VsCollisionGeometryColumnTest {

    @Test
    @DisplayName("a column of nothing but air reads no heightmap and has no regions")
    void anEmptyColumnReadsNoHeightmap() {
        int[] reads = {0};
        List<BlockRegion> out = new ArrayList<>();

        VsCollisionGeometry.columnRegions(0, 15, 0, 15, 0, 63, -64, 1_000, y -> false, (x, z) -> {
            reads[0]++;
            return 70;
        }, out);

        assertEquals(0, reads[0]);
        assertEquals(List.of(), out);
    }

    @Test
    @DisplayName("a column with blocks reads its heightmap once a cell, and gives what it always gave")
    void aColumnWithBlocksIsClippedAsBefore() {
        Random random = new Random(651);
        for (int i = 0; i < 2_000; i++) {
            int minX = random.nextInt(16);
            int maxX = minX + random.nextInt(16 - minX);
            int minZ = random.nextInt(16);
            int maxZ = minZ + random.nextInt(16 - minZ);
            int lowY = random.nextInt(8) - 4;
            int highY = lowY + random.nextInt(8);
            int loY = (lowY << 4) + random.nextInt(16);
            int hiY = Math.max(loY, (highY << 4) + random.nextInt(16));
            boolean[] blocks = new boolean[32];
            for (int s = 0; s < blocks.length; s++) {
                blocks[s] = random.nextInt(4) == 0;
            }
            int[] heights = new int[256];
            for (int c = 0; c < heights.length; c++) {
                heights[c] = random.nextInt(200) - 100;
            }
            IntPredicate hasBlocks = y -> blocks[y + 8];
            IntBinaryOperator height = (x, z) -> heights[x * 16 + z];
            int[] reads = {0};
            List<BlockRegion> out = new ArrayList<>();

            VsCollisionGeometry.columnRegions(minX, maxX, minZ, maxZ, lowY, highY, loY, hiY, hasBlocks, (x, z) -> {
                reads[0]++;
                return height.applyAsInt(x, z);
            }, out);

            List<BlockRegion> before = eager(minX, maxX, minZ, maxZ, lowY, highY, loY, hiY, hasBlocks, height);
            assertEquals(before, out);
            boolean any = false;
            for (int y = lowY; y <= highY; y++) {
                any |= hasBlocks.test(y);
            }
            assertEquals(any ? (maxX - minX + 1) * (maxZ - minZ + 1) : 0, reads[0]);
        }
    }

    /** The column as it was clipped before: its heightmap first, then its sections. */
    private static List<BlockRegion> eager(int minX, int maxX, int minZ, int maxZ, int lowY, int highY, int loY,
            int hiY, IntPredicate hasBlocks, IntBinaryOperator height) {
        int top = Integer.MIN_VALUE;
        for (int cx = minX; cx <= maxX; cx++) {
            for (int cz = minZ; cz <= maxZ; cz++) {
                top = Math.max(top, height.applyAsInt(cx, cz));
            }
        }
        List<BlockRegion> result = new ArrayList<>();
        for (int y = lowY; y <= highY; y++) {
            int minY = Math.max(loY, y << 4);
            int maxY = Math.min(Math.min(hiY, (y << 4) + 15), top);
            if (minY <= maxY && hasBlocks.test(y)) {
                result.add(BlockRegion.between(new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ)));
            }
        }
        return result;
    }

    @Test
    @DisplayName("an area's column tops ask for each chunk once and answer what each column alone would")
    void anAreasTopsAskForEachChunkOnce() {
        Random random = new Random(720);
        for (int run = 0; run < 500; run++) {
            int minX = random.nextInt(200) - 100;
            int minZ = random.nextInt(200) - 100;
            BlockRegion area = BlockRegion.between(new BlockCell(minX, -5, minZ),
                    new BlockCell(minX + random.nextInt(40), 7, minZ + random.nextInt(40)));
            // A chunk is missing (unloaded or in the shipyard) one time in five; a column's top is a function of it.
            IntBinaryOperator top = (x, z) -> (x * 31 + z * 17) % 90 - 64;
            java.util.Map<Long, Integer> asked = new java.util.HashMap<>();
            int width = area.max().z() - area.min().z() + 1;
            int[] tops = new int[(area.max().x() - area.min().x() + 1) * width];
            VsCollisionGeometry.fillColumnTops(area, (chunkX, chunkZ) -> {
                asked.merge(((long) chunkX << 32) ^ (chunkZ & 0xffffffffL), 1, Integer::sum);
                return Math.floorMod(chunkX * 7 + chunkZ * 3, 5) == 0 ? null
                        : (localX, localZ) -> top.applyAsInt((chunkX << 4) + localX, (chunkZ << 4) + localZ);
            }, tops);

            int chunks = ((area.max().x() >> 4) - (area.min().x() >> 4) + 1)
                    * ((area.max().z() >> 4) - (area.min().z() >> 4) + 1);
            assertEquals(chunks, asked.size(), "every chunk of " + area);
            asked.values().forEach(count -> assertEquals(1, count, "each chunk once"));
            for (int x = area.min().x(); x <= area.max().x(); x++) {
                for (int z = area.min().z(); z <= area.max().z(); z++) {
                    boolean missing = Math.floorMod((x >> 4) * 7 + (z >> 4) * 3, 5) == 0;
                    assertEquals(missing ? Integer.MAX_VALUE : top.applyAsInt(x, z),
                            tops[(x - area.min().x()) * width + z - area.min().z()], "column " + x + ", " + z);
                }
            }
        }
    }
}
