package dev.voidcraft.adapter.fabric.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.terrain.TerrainPageWire;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Issue #1002: which served pages a change to a surface makes stale. Before this, changes past 4,096 chunks were
 * dropped, so their pages were served stale for as long as the cache held them.
 */
class TerrainDirtyBookTest {

    private static long chunk(int x, int z) {
        return ((long) z << 32) | (x & 0xFFFFFFFFL);
    }

    @Test
    void changesUnderTheCapAreNamedExactly() {
        TerrainDirtyBook book = new TerrainDirtyBook(4);
        book.changed("minecraft:overworld", chunk(1, 2));
        book.changed("minecraft:overworld", chunk(1, 2));
        book.changed("minecraft:overworld", chunk(3, 4));
        Map<String, TerrainDirtyBook.Changes> drained = book.drain();
        assertEquals(Set.of(chunk(1, 2), chunk(3, 4)), drained.get("minecraft:overworld").chunks());
        assertFalse(drained.get("minecraft:overworld").everything());
        assertTrue(book.drain().isEmpty(), "drained once");
    }

    @Test
    void oneChangeMoreThanTheCapStalesTheWholeDimension() {
        TerrainDirtyBook book = new TerrainDirtyBook(4);
        for (int x = 0; x < 5; x++) {
            book.changed("minecraft:overworld", chunk(x, 0));
        }
        book.changed("minecraft:the_nether", chunk(0, 0));
        Map<String, TerrainDirtyBook.Changes> drained = book.drain();
        // Red with the old book: the fifth change was dropped and its pages kept being served.
        assertTrue(drained.get("minecraft:overworld").everything());
        assertTrue(drained.get("minecraft:overworld").chunks().isEmpty(), "the list is let go: memory stays bounded");
        assertFalse(drained.get("minecraft:the_nether").everything(), "another dimension is not touched");
        assertEquals(Set.of(chunk(0, 0)), drained.get("minecraft:the_nether").chunks());
    }

    @Test
    void anOverflowedDimensionStaysOverflowedUntilDrained() {
        TerrainDirtyBook book = new TerrainDirtyBook(1);
        book.changed("d", chunk(0, 0));
        book.changed("d", chunk(1, 0));
        book.changed("d", chunk(2, 0));
        assertTrue(book.drain().get("d").everything());
        book.changed("d", chunk(9, 9));
        assertEquals(Set.of(chunk(9, 9)), book.drain().get("d").chunks(), "exact again after a drain");
    }

    @Test
    void aChangedChunkStalesItsPageAtEveryLevelAndTheOnesWhoseEdgeItIs() {
        // Chunk (32, 0) is block x 512: page 1's west column, which is also the last sample of page 0.
        Set<TerrainPageWire.PageKey> stale = TerrainDirtyBook.stalePages(Set.of(chunk(32, 5)));
        for (int level = 0; level < 3; level++) {
            assertTrue(stale.contains(new TerrainPageWire.PageKey(1, 0, level)), "its own page, level " + level);
            assertTrue(stale.contains(new TerrainPageWire.PageKey(0, 0, level)), "the page before, level " + level);
        }
        Set<TerrainPageWire.PageKey> middle = TerrainDirtyBook.stalePages(Set.of(chunk(40, 8)));
        assertEquals(Set.of(new TerrainPageWire.PageKey(1, 0, 0), new TerrainPageWire.PageKey(1, 0, 1),
                new TerrainPageWire.PageKey(1, 0, 2)), middle, "a chunk inside a page stales only that page");
    }
}
