package dev.voidcraft.adapter.fabric.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Issue #1002: one player's share of the service's reads and page builds. Before this, the first player in the list
 * started up to 256 page builds and held all 192 reads, and every other player waited behind them.
 */
class TerrainShareTest {

    @Test
    void aPlayerAtTheirReadLimitReadsNoMoreUntilOneEnds() {
        TerrainShare first = new TerrainShare(3, 8, 16);
        TerrainShare second = new TerrainShare(3, 8, 16);
        for (int i = 0; i < 3; i++) {
            assertTrue(first.mayRead());
            first.reading();
        }
        // Red without the share: the service's only limit was its own 192.
        assertFalse(first.mayRead());
        assertTrue(second.mayRead(), "another player's reads go on");
        first.read();
        assertTrue(first.mayRead());
        assertEquals(2, first.reads());
    }

    @Test
    void pageBuildsArePacedASecond() {
        TerrainShare share = new TerrainShare(48, 8, 64);
        for (int i = 0; i < 8; i++) {
            assertTrue(share.mayStart(0), "build " + i);
            share.started(0);
        }
        assertFalse(share.mayStart(0), "the ninth this second waits");
        assertFalse(share.mayStart(1));
        // Half a second earns four.
        int started = 0;
        while (share.mayStart(10)) {
            share.started(10);
            started++;
        }
        assertEquals(4, started);
        // A long quiet earns no more than a second's worth.
        started = 0;
        while (share.mayStart(10_000)) {
            share.started(10_000);
            started++;
        }
        assertEquals(8, started);
    }

    @Test
    void aPlayerHoldsAtMostTheirJobsAtOnce() {
        TerrainShare share = new TerrainShare(48, 64, 2);
        share.started(0);
        share.started(0);
        assertFalse(share.mayStart(0), "two pages being built");
        share.finished();
        assertTrue(share.mayStart(0));
        assertEquals(1, share.jobs());
    }
}
