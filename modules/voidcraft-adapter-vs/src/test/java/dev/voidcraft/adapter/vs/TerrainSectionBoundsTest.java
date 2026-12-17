package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.Random;
import org.junit.jupiter.api.Test;

class TerrainSectionBoundsTest {
    @Test
    void steepRidgeDoesNotChargeTheWholeChunkForOneOutcrop() {
        var bounds = new TerrainSectionBounds();
        bounds.reset(-2224, -2640);
        for (int x = -2224; x < -2208; x++) {
            for (int z = -2640; z < -2624; z++) {
                bounds.include(x, z, x == -2209 && z == -2625 ? 151 : 143);
            }
        }
        assertEquals(BlockRegion.between(new BlockCell(-2209, 144, -2625), new BlockCell(-2209, 151, -2625)),
                bounds.clip(144, 159));
        assertEquals(4096, bounds.clip(128, 143).cellCount());
        assertNull(bounds.clip(152, 159));
    }

    @Test
    void exactEnvelopeOfEveryPossibleSolidIsPreservedAcrossReuse() {
        var rng = new Random(1008);
        var bounds = new TerrainSectionBounds();
        for (int j = 0; j < 128; j++) {
            int bx = (j % 9 - 5) * 16;
            int bz = (j % 7 - 3) * 16;
            bounds.reset(bx, bz);
            int[][] height = new int[16][16];
            int start = rng.nextInt(8);
            int end = 8 + rng.nextInt(8);
            for (int x = start; x <= end; x++) {
                for (int z = start; z <= end; z++) {
                    height[x][z] = rng.nextInt(66) - 33;
                    bounds.include(bx + x, bz + z, height[x][z]);
                }
            }
            for (int y = -32; y < 48; y += 16) {
                int low = y + j % 3;
                int high = y + 15 - j % 4;
                var region = bounds.clip(low, high);
                long cells = 0;
                for (int x = start; x <= end; x++) {
                    for (int z = start; z <= end; z++) {
                        int top = Math.min(height[x][z], high);
                        if (top < low) { continue; }
                        assertTrue(region.contains(new BlockCell(bx + x, low, bz + z)));
                        assertTrue(region.contains(new BlockCell(bx + x, top, bz + z)));
                        cells += top - low + 1;
                    }
                }
                assertEquals(cells == 0, region == null);
                if (region != null) {
                    assertTrue(region.cellCount() >= cells);
                    assertTrue(region.cellCount() <= (end - start + 1) * (end - start + 1) * (high - low + 1));
                }
            }
        }
    }
}
