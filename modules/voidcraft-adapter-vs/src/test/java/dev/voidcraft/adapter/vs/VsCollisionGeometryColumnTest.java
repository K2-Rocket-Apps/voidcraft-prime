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
}
