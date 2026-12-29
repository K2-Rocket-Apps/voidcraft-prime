package dev.voidcraft.adapter.vs.client.farhull;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Issue #999: how much of a ship the client has, which decides when the engine takes her over from the far hull.
 *
 * <p>Red without {@link VsClientNearHulls#share}: the handover would happen at the first chunk, and a capital hull
 * would be drawn with holes; red without the stride a Cosco's box would be walked column by column every tick.
 */
class VsClientNearHullsTest {

    @Test
    void theShareCountsHeldColumns() {
        assertEquals(1.0, VsClientNearHulls.share(0, 3, 0, 3, (x, z) -> true));
        assertEquals(0.0, VsClientNearHulls.share(0, 3, 0, 3, (x, z) -> false));
        assertEquals(0.5, VsClientNearHulls.share(0, 3, 0, 3, (x, z) -> x < 2));
    }

    @Test
    void aLargeBoxIsSampledWithinItsBound() {
        AtomicInteger looks = new AtomicInteger();
        double share = VsClientNearHulls.share(-200, 200, -200, 200, (x, z) -> {
            looks.incrementAndGet();
            return z < 0;
        });
        assertTrue(looks.get() <= VsClientNearHulls.MAX_COLUMNS * 1.1, "bounded: " + looks.get());
        assertEquals(0.5, share, 0.02);
    }
    @Test
    void aShipBoxCoversTheChunkColumnsItsBlocksAreIn() {
        // The engine's ship box is in blocks with its maximum exclusive: 0 to 16 is the sixteen blocks of chunk 0.
        assertArrayEquals(new int[] {0, 0, 0, 0}, VsClientNearHulls.columns(0, 16, 0, 16));
        // Red if the maximum were taken as inclusive: one block more reaches into the next chunk, and only then.
        assertArrayEquals(new int[] {0, 1, 0, 0}, VsClientNearHulls.columns(0, 17, 0, 16));
        assertArrayEquals(new int[] {0, 0, 0, 0}, VsClientNearHulls.columns(15, 16, 15, 16), "one block");
        // Negative coordinates round down, as chunk positions do: block -1 is in chunk -1, not 0.
        assertArrayEquals(new int[] {-1, -1, -1, 0}, VsClientNearHulls.columns(-1, 0, -16, 16));
        // A shipyard is millions of blocks out: no overflow.
        assertArrayEquals(new int[] {-1_792_000, -1_791_993, 1_792_000, 1_792_000},
                VsClientNearHulls.columns(-28_672_000, -28_671_872, 28_672_000, 28_672_010));
    }

    @Test
    void anEmptyBoxCoversNothing() {
        assertNull(VsClientNearHulls.columns(5, 5, 0, 16), "no width");
        assertNull(VsClientNearHulls.columns(0, 16, 9, 3), "inverted");
    }
}
