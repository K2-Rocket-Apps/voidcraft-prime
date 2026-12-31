package dev.voidcraft.contract.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Issue #1002's distant-terrain wire.
 *
 * <p>Red without {@link TerrainPageWire}: a server has no way to send its surface, so a client on a server draws no
 * distant ground. Red without the strict reads a hostile server could make a client allocate any size or read a
 * material it has no colour for.
 */
class TerrainPageWireTest {

    static TerrainPageWire.Page page(int level) {
        int side = TerrainPageWire.side(level);
        short[] heights = new short[side * side];
        byte[] materials = new byte[side * side];
        byte[] biomes = new byte[side * side];
        for (int i = 0; i < heights.length; i++) {
            heights[i] = (short) (60 + i % 40);
            materials[i] = (byte) (i % 8);
            biomes[i] = (byte) (i % 2);
        }
        materials[3] = (byte) TerrainPageWire.UNKNOWN;
        return new TerrainPageWire.Page(new TerrainPageWire.PageKey(-3, 7, level),
                List.of("minecraft:plains", "minecraft:ocean"), heights, materials, biomes);
    }

    @Test
    void levelsSampleEvery16_32And64Blocks() {
        assertEquals(33, TerrainPageWire.side(0));
        assertEquals(17, TerrainPageWire.side(1));
        assertEquals(9, TerrainPageWire.side(2));
        assertThrows(IllegalArgumentException.class, () -> TerrainPageWire.spacing(3));
        assertEquals(new TerrainPageWire.PageKey(-1, 0, 1), TerrainPageWire.PageKey.containing(-1, 511, 1));
    }

    @Test
    void aPageRoundTripsWithinItsCeiling() {
        for (int level = 0; level < 3; level++) {
            TerrainPageWire.Page page = page(level);
            byte[] bytes = TerrainPageWire.encodePage(page);
            assertEquals(page, TerrainPageWire.decodePage(bytes));
            assertEquals(1, TerrainPageWire.decodePage(bytes).unknown());
            assertEquals(true, bytes.length <= TerrainPageWire.PAGE_BYTES);
        }
    }

    @Test
    void aMaterialOrBiomeOutsideTheTablesIsRefused() {
        byte[] bytes = TerrainPageWire.encodePage(page(2));
        // The first sample's material byte follows the header, palette and its height.
        int first = 1 + 4 + 4 + 1 + 1 + (1 + "minecraft:plains".length()) + (1 + "minecraft:ocean".length()) + 2;
        byte[] material = bytes.clone();
        material[first] = 9;
        assertThrows(TerrainPageWire.MalformedTerrainPayloadException.class,
                () -> TerrainPageWire.decodePage(material));
        byte[] biome = bytes.clone();
        biome[first + 1] = 5;
        assertThrows(TerrainPageWire.MalformedTerrainPayloadException.class, () -> TerrainPageWire.decodePage(biome));
        byte[] trailing = Arrays.copyOf(bytes, bytes.length + 1);
        assertThrows(TerrainPageWire.MalformedTerrainPayloadException.class,
                () -> TerrainPageWire.decodePage(trailing));
        byte[] version = bytes.clone();
        version[0] = 2;
        assertThrows(TerrainPageWire.MalformedTerrainPayloadException.class, () -> TerrainPageWire.decodePage(version));
    }

    @Test
    void helloInfoRequestAndInvalidateRoundTrip() {
        assertEquals(192, TerrainPageWire.decodeHello(TerrainPageWire.encodeHello(192)));
        var info = new TerrainPageWire.Info(TerrainPageWire.Refusal.NO_GROUND, 63, -64, 384, 256);
        assertEquals(info, TerrainPageWire.decodeInfo(TerrainPageWire.encodeInfo(info)));
        var pages = List.of(new TerrainPageWire.PageKey(1, -2, 0), new TerrainPageWire.PageKey(5, 5, 2));
        assertEquals(pages, TerrainPageWire.decodeRequest(TerrainPageWire.encodeRequest(pages)));
        assertThrows(IllegalArgumentException.class, () -> TerrainPageWire.encodeRequest(
                java.util.Collections.nCopies(TerrainPageWire.MAX_REQUESTS + 1, pages.get(0))));
        var chunks = TerrainPageWire.decodeInvalidate(TerrainPageWire.encodeInvalidate(List.of(new int[] {4, -9})));
        assertArrayEquals(new int[] {4, -9}, chunks.get(0));
    }

    @Test
    void aPageWhoseEdgeWouldOverflowIsRefused() {
        // 8,388,608 pages of 512 blocks is 2^32 blocks: its edge wrapped to 0, so a page beyond the world passed the
        // server's distance check as one at the origin, and each such alias was built again. Red without the bound.
        byte[] request = TerrainPageWire.encodeRequest(List.of(new TerrainPageWire.PageKey(0, 0, 0)));
        java.nio.ByteBuffer.wrap(request).putInt(2, 8_388_608);
        assertThrows(TerrainPageWire.MalformedTerrainPayloadException.class,
                () -> TerrainPageWire.decodeRequest(request));
        assertThrows(IllegalArgumentException.class,
                () -> new TerrainPageWire.PageKey(TerrainPageWire.MAX_PAGE + 1, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new TerrainPageWire.PageKey(0, -TerrainPageWire.MAX_PAGE - 1, 0));
        var edge = new TerrainPageWire.PageKey(-TerrainPageWire.MAX_PAGE, TerrainPageWire.MAX_PAGE, 2);
        assertEquals(-(long) TerrainPageWire.MAX_PAGE * TerrainPageWire.PAGE_BLOCKS, edge.minX(), "exact at the bound");
        assertEquals((long) TerrainPageWire.MAX_PAGE * TerrainPageWire.PAGE_BLOCKS, edge.minZ());
        // Every block of the world is on a page inside the bound.
        assertEquals(-58_594, TerrainPageWire.PageKey.containing(-30_000_000, 0, 0).pageX());
    }

    @Test
    void theMaterialRuleMatchesTheSingleplayerTerrain() {
        assertEquals(3, TerrainPageWire.materialOf("minecraft:water"));
        assertEquals(2, TerrainPageWire.materialOf("minecraft:spruce_leaves"));
        assertEquals(1, TerrainPageWire.materialOf("minecraft:oak_leaves"));
        assertEquals(6, TerrainPageWire.materialOf("minecraft:snow_block"));
        assertEquals(4, TerrainPageWire.materialOf("minecraft:sand"));
        assertEquals(5, TerrainPageWire.materialOf("minecraft:sandstone"));
        assertEquals(7, TerrainPageWire.materialOf("minecraft:dirt"));
        assertEquals(0, TerrainPageWire.materialOf("minecraft:grass_block"));
        assertEquals(5, TerrainPageWire.materialOf("minecraft:deepslate"));
        assertEquals("WATER", TerrainPageWire.MATERIALS.get(3));
    }
}
