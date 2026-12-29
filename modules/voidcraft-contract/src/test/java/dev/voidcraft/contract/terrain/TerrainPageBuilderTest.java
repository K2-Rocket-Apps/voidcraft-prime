package dev.voidcraft.contract.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Issue #1002's page builder: what the server knows of each sample's column, made into one page.
 *
 * <p>Red without it the server has nothing to send. Red if the edge sample were not the neighbour's first column the
 * pages would not meet, and distant ground would show a seam every 512 blocks.
 */
class TerrainPageBuilderTest {

    @Test
    void samplesSitEverySpacingAndTheLastIsTheNextPagesFirst() throws InterruptedException {
        List<int[]> asked = new ArrayList<>();
        TerrainPageWire.Page page = TerrainPageBuilder.build(new TerrainPageWire.PageKey(1, -1, 2), (x, z) -> {
            asked.add(new int[] {x, z});
            return new TerrainPageBuilder.Column(64 + x / 64, "minecraft:grass_block", "minecraft:plains");
        });
        assertEquals(81, asked.size());
        assertEquals(512, asked.get(0)[0]);
        assertEquals(-512, asked.get(0)[1]);
        assertEquals(1024, asked.get(8)[0], "the last column is the next page's first");
        assertEquals(0, asked.get(80)[1]);
        assertEquals(64 + 8, page.heights()[0]);
        assertEquals(0, page.materials()[0]);
        assertEquals(List.of("minecraft:plains"), page.palette());
    }

    @Test
    void anUnknownColumnIsMarkedAndBiomesShareAPalette() throws InterruptedException {
        TerrainPageWire.Page page = TerrainPageBuilder.build(new TerrainPageWire.PageKey(0, 0, 2), (x, z) ->
                x == 0 && z == 0 ? null : new TerrainPageBuilder.Column(70, "minecraft:water",
                        x < 256 ? "minecraft:ocean" : "minecraft:beach"));
        assertEquals(1, page.unknown());
        assertEquals(3, page.materials()[1]);
        assertEquals(3, page.palette().size(), "plains for the unknown column, ocean and beach: " + page.palette());
        assertTrue(TerrainPageWire.encodePage(page).length <= TerrainPageWire.PAGE_BYTES);
    }

    @Test
    void moreThanSixtyFourBiomesStayWithinThePalette() throws InterruptedException {
        // A biome a sample, counted by sample: by block, x + 513 z over samples 16 blocks apart named only 25.
        int spacing = TerrainPageWire.spacing(0);
        java.util.Set<String> asked = new java.util.HashSet<>();
        TerrainPageWire.Page page = TerrainPageBuilder.build(new TerrainPageWire.PageKey(0, 0, 0), (x, z) -> {
            String biome = "test:biome_" + (x / spacing + 17 * (z / spacing)) % 200;
            asked.add(biome);
            return new TerrainPageBuilder.Column(70, "minecraft:stone", biome);
        });
        assertTrue(asked.size() > TerrainPageWire.MAX_PALETTE, "the page is asked for more biomes than fit: "
                + asked.size());
        assertEquals(TerrainPageWire.MAX_PALETTE, page.palette().size());
        assertEquals(page, TerrainPageWire.decodePage(TerrainPageWire.encodePage(page)));
    }
}
