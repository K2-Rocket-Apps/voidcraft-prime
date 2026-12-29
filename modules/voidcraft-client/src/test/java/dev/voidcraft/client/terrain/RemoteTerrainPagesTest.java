package dev.voidcraft.client.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.terrain.TerrainPageWire;
import dev.voidcraft.contract.terrain.TerrainPageWire.Page;
import dev.voidcraft.contract.terrain.TerrainPageWire.PageKey;
import java.util.List;
import java.util.function.IntBinaryOperator;
import org.junit.jupiter.api.Test;

/**
 * Issue #1002: the client's copy of the server's distant-terrain pages.
 *
 * <p>Each test is red without {@link RemoteTerrainPages}: the class does not exist without this change, and each
 * names the one rule it would catch being broken.
 */
class RemoteTerrainPagesTest {
    private static final long S = 1_000_000_000L;

    /** A page whose sample (i, j) has the height {@code height.applyAsInt(i, j)}, all grass in "minecraft:plains". */
    private static Page page(PageKey key, IntBinaryOperator height) {
        int side = TerrainPageWire.side(key.level());
        short[] heights = new short[side * side];
        byte[] materials = new byte[side * side];
        byte[] biomes = new byte[side * side];
        for (int j = 0; j < side; j++) {
            for (int i = 0; i < side; i++) {
                heights[j * side + i] = (short) height.applyAsInt(i, j);
            }
        }
        return new Page(key, List.of("minecraft:plains"), heights, materials, biomes);
    }

    /** Asks for and accepts each page, as the client does. */
    private static void deliver(RemoteTerrainPages store, Page... pages) {
        for (Page page : pages) {
            store.ready(page.key().minX(), page.key().minZ(), tileFor(page.key().level()), 0);
        }
        store.takeRequests(0, 1024);
        for (Page page : pages) {
            assertTrue(store.accept(page), "asked-for page is taken");
        }
    }

    private static int tileFor(int level) {
        return level == 0 ? 128 : level == 1 ? 256 : 512;
    }

    @Test
    void aTileIsBuiltFromTheLevelWhoseSpacingFitsItsCells() {
        // Red if a 512 m tile waited for 16 m pages: 16 times the bytes for nothing.
        assertEquals(0, RemoteTerrainPages.levelFor(16));
        assertEquals(0, RemoteTerrainPages.levelFor(128));
        assertEquals(1, RemoteTerrainPages.levelFor(256));
        assertEquals(2, RemoteTerrainPages.levelFor(512));
        assertEquals(2, RemoteTerrainPages.levelFor(1024));
    }

    @Test
    void aTileNeedsOnlyThePagesItsColumnsAreIn() {
        // Red if the far edge pulled in the next row of pages: every aligned tile would cost four pages, not one.
        assertEquals(List.of(new PageKey(0, 0, 2)), RemoteTerrainPages.covering(0, 0, 512, 2));
        assertEquals(List.of(new PageKey(-1, -1, 2), new PageKey(0, -1, 2), new PageKey(-1, 0, 2),
                new PageKey(0, 0, 2)), RemoteTerrainPages.covering(-256, -256, 512, 2));
        assertEquals(4, RemoteTerrainPages.covering(0, 0, 1024, 2).size());
    }

    @Test
    void readyAsksOnceAndRetriesOnlyAfterTheTimeout() {
        RemoteTerrainPages store = new RemoteTerrainPages();
        assertFalse(store.ready(0, 0, 512, 0));
        assertEquals(List.of(new PageKey(0, 0, 2)), store.takeRequests(0, 32));
        // Red if every frame's ready() asked again: the server would be flooded with the same page.
        assertFalse(store.ready(0, 0, 512, S));
        assertEquals(List.of(), store.takeRequests(S, 32));
        assertFalse(store.ready(0, 0, 512, 11 * S));
        assertEquals(List.of(new PageKey(0, 0, 2)), store.takeRequests(11 * S, 32));
    }

    @Test
    void requestsInFlightAreCapped() {
        RemoteTerrainPages store = new RemoteTerrainPages();
        for (int i = 0; i < 200; i++) {
            store.ready(i * 512, 0, 512, 0);
        }
        // Red without the cap: the server refuses past its own queue of 96 and the rest wait ten seconds.
        assertEquals(32, store.takeRequests(0, 32).size());
        assertEquals(RemoteTerrainPages.MAX_OUTSTANDING - 32, store.takeRequests(0, 1000).size());
        assertEquals(0, store.takeRequests(0, 1000).size());
        assertEquals(RemoteTerrainPages.MAX_OUTSTANDING, store.outstanding());
    }

    @Test
    void aPageNobodyAskedForIsDropped() {
        RemoteTerrainPages store = new RemoteTerrainPages();
        Page stray = page(new PageKey(0, 0, 2), (i, j) -> 70);
        // Red if a page still in flight from the last dimension were drawn in this one.
        assertFalse(store.accept(stray));
        assertEquals(0, store.size());
        store.ready(0, 0, 512, 0);
        store.takeRequests(0, 32);
        store.clear();
        assertFalse(store.accept(stray), "cleared by a new info, so no longer outstanding");
    }

    @Test
    void heightsAreInterpolatedBetweenSamples() {
        RemoteTerrainPages store = new RemoteTerrainPages();
        PageKey key = new PageKey(0, 0, 2);
        deliver(store, page(key, (i, j) -> 64 + i * 8));
        // Samples are 64 m apart: half way between the first two is half way between 64 and 72.
        assertEquals(64f, store.column(0, 0, 2).height(), 1e-4);
        assertEquals(68f, store.column(32, 100, 2).height(), 1e-4);
        assertEquals(72f, store.column(64, 0, 2).height(), 1e-4);
        assertEquals(0, store.column(32, 100, 2).material());
        assertEquals("minecraft:plains", store.column(32, 100, 2).biome());
    }

    @Test
    void thePageEdgeIsReadFromThePageBefore() {
        RemoteTerrainPages store = new RemoteTerrainPages();
        deliver(store, page(new PageKey(0, 0, 2), (i, j) -> 64 + i));
        // x = 512 belongs to page 1, which is not held; its sample is page 0's last column.
        // Red if the tile's far edge read as nothing: a crack along every page edge.
        RemoteTerrainPages.Column edge = store.column(512, 0, 2);
        assertNotNull(edge);
        assertEquals(64f + 8, edge.height(), 1e-4);
        assertNull(store.column(513, 0, 2));
    }

    @Test
    void anotherLevelStandsInWhenTheTilesOwnIsMissing() {
        RemoteTerrainPages store = new RemoteTerrainPages();
        deliver(store, page(new PageKey(0, 0, 2), (i, j) -> 90));
        // Red if a seam sample on a neighbour of another size read as nothing.
        assertEquals(90f, store.column(100, 100, 0).height(), 1e-4);
        deliver(store, page(new PageKey(0, 0, 0), (i, j) -> 80));
        assertEquals(80f, store.column(100, 100, 0).height(), 1e-4, "its own level first");
        assertEquals(90f, store.column(100, 100, 2).height(), 1e-4);
    }

    @Test
    void unknownSamplesDoNotPullTheHeightDown() {
        RemoteTerrainPages store = new RemoteTerrainPages();
        PageKey key = new PageKey(0, 0, 2);
        int side = TerrainPageWire.side(2);
        short[] heights = new short[side * side];
        byte[] materials = new byte[side * side];
        java.util.Arrays.fill(heights, (short) 100);
        materials[1] = (byte) TerrainPageWire.UNKNOWN;
        heights[1] = 0;
        deliver(store, new Page(key, List.of("minecraft:plains"), heights, materials, new byte[side * side]));
        // Red if an ungenerated neighbour's 0 were averaged in: a pit beside every unknown column.
        assertEquals(100f, store.column(32, 0, 2).height(), 1e-4);
        assertEquals(0, store.column(60, 0, 2).material(), "the nearest known sample names it");
        java.util.Arrays.fill(materials, (byte) TerrainPageWire.UNKNOWN);
        RemoteTerrainPages blank = new RemoteTerrainPages();
        deliver(blank, new Page(key, List.of("minecraft:plains"), heights, materials, new byte[side * side]));
        assertTrue(blank.column(32, 32, 2).unknown());
        assertTrue(Float.isNaN(blank.column(32, 32, 2).height()));
    }

    @Test
    void aChangedChunkForgetsItsPagesAtEveryLevelAndTheEdgeNeighbour() {
        RemoteTerrainPages store = new RemoteTerrainPages();
        deliver(store, page(new PageKey(0, 0, 0), (i, j) -> 70), page(new PageKey(0, 0, 1), (i, j) -> 70),
                page(new PageKey(0, 0, 2), (i, j) -> 70), page(new PageKey(-1, 0, 2), (i, j) -> 70),
                page(new PageKey(5, 5, 2), (i, j) -> 70));
        long before = store.sequence();
        store.invalidate(0, 3);
        // Red if a placed block left the old surface drawn at any level, or on the neighbour whose last column it is.
        assertFalse(store.holds(new PageKey(0, 0, 0)));
        assertFalse(store.holds(new PageKey(0, 0, 1)));
        assertFalse(store.holds(new PageKey(0, 0, 2)));
        assertFalse(store.holds(new PageKey(-1, 0, 2)));
        assertTrue(store.holds(new PageKey(5, 5, 2)));
        var changes = store.changesAfter(before);
        assertFalse(changes.overflow());
        assertEquals(1, changes.chunks().size());
        assertEquals(0, changes.chunks().get(0)[0]);
        assertEquals(3, changes.chunks().get(0)[1]);
    }

    @Test
    void anArrivalMovesTheSequenceWithoutNamingChunks() {
        RemoteTerrainPages store = new RemoteTerrainPages();
        long before = store.sequence();
        deliver(store, page(new PageKey(0, 0, 2), (i, j) -> 70));
        // Red if an arrival did not move the sequence: the pass would never retry the tile that was waiting for it.
        var changes = store.changesAfter(before);
        assertTrue(changes.sequence() > before);
        assertEquals(List.of(), changes.chunks());
        assertFalse(changes.overflow());
    }

    @Test
    void aClearOrALongHistoryReadsAsOverflow() {
        RemoteTerrainPages store = new RemoteTerrainPages();
        long start = store.sequence();
        store.clear();
        // Red if a dimension change looked like nothing changed: the old world's tiles would stay drawn.
        assertTrue(store.changesAfter(start).overflow());
        long cleared = store.sequence();
        for (int i = 0; i <= RemoteTerrainPages.HISTORY_CHUNKS; i++) {
            store.invalidate(i, 0);
        }
        assertTrue(store.changesAfter(cleared).overflow(), "more changed than is remembered");
        assertFalse(store.changesAfter(store.sequence() - 1).overflow());
    }

    @Test
    void theOldestUsedPageGoesFirst() {
        RemoteTerrainPages store = new RemoteTerrainPages(2);
        Page a = page(new PageKey(0, 0, 2), (i, j) -> 1);
        Page b = page(new PageKey(1, 0, 2), (i, j) -> 2);
        Page c = page(new PageKey(2, 0, 2), (i, j) -> 3);
        deliver(store, a, b);
        store.column(10, 10, 2);
        deliver(store, c);
        // Red without the bound: a long flight would hold every page it ever passed.
        assertEquals(2, store.size());
        assertTrue(store.holds(a.key()), "read just now");
        assertFalse(store.holds(b.key()));
        assertTrue(store.holds(c.key()));
    }
}
