package dev.voidcraft.adapter.vs.client.farhull;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.world.level.ChunkPos;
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
    /** An engine-like active set: the columns of a ship's blocks, walked in the engine's order of its own. */
    private static VsClientNearHulls.Walk active(int[]... columns) {
        return visit -> {
            for (int[] column : columns) {
                visit.accept(column[0], column[1]);
            }
        };
    }

    /** A cross five columns wide: its box is 25 columns, of which 9 are hers. */
    private static final int[][] CROSS = {{2, 0}, {2, 1}, {0, 2}, {1, 2}, {2, 2}, {3, 2}, {4, 2}, {2, 3}, {2, 4}};

    @Test
    void aCrossWhoseActiveColumnsAreAllHeldIsWhollyCovered() {
        LongSet held = new LongOpenHashSet();
        for (int[] column : CROSS) {
            held.add(ChunkPos.asLong(column[0], column[1]));
        }
        VsClientNearHulls.Columns has = (x, z) -> held.contains(ChunkPos.asLong(x, z));
        // Red on the box: 9 of her box's 25 columns are held, 0.36, below the handover's 0.9 for ever.
        assertEquals(1.0, VsClientNearHulls.activeShare(CROSS.length, active(CROSS), has));
        assertTrue(VsClientNearHulls.share(0, 4, 0, 4, has) < 0.5, "the box counts her empty corners");
    }

    @Test
    void anLShapeWhoseActiveColumnsAreAllHeldIsWhollyCovered() {
        int[][] ell = {{0, 0}, {0, 1}, {0, 2}, {0, 3}, {1, 3}, {2, 3}, {3, 3}};
        VsClientNearHulls.Columns has = (x, z) -> x == 0 || z == 3;
        assertEquals(1.0, VsClientNearHulls.activeShare(ell.length, active(ell), has));
    }

    @Test
    void oneActiveColumnMissingOfManyLowersTheShare() {
        VsClientNearHulls.Columns has = (x, z) -> !(x == 4 && z == 2);
        assertEquals(8.0 / 9, VsClientNearHulls.activeShare(CROSS.length, active(CROSS), has), 1e-9);
    }

    @Test
    void aBigShipsActiveSetIsABoundedLook() {
        int n = 40_000;
        int[][] columns = new int[n][];
        for (int i = 0; i < n; i++) {
            columns[i] = new int[] {i % 200, i / 200};
        }
        AtomicInteger looks = new AtomicInteger();
        double share = VsClientNearHulls.activeShare(n, active(columns), (x, z) -> {
            looks.incrementAndGet();
            return z < 100;
        });
        assertTrue(looks.get() <= VsClientNearHulls.MAX_COLUMNS, "bounded: " + looks.get());
        assertTrue(looks.get() >= VsClientNearHulls.MAX_COLUMNS / 2, "still a fair sample: " + looks.get());
        assertEquals(0.5, share, 0.02);
    }

    @Test
    void anEmptyActiveSetHasNoShareOfItsOwn() {
        // coverage() then falls back to the box, as before the active set was read.
        assertTrue(Double.isNaN(VsClientNearHulls.activeShare(0, active(), (x, z) -> true)));
    }

    @Test
    void theActiveColumnsAreChunkPositionsTheCallerOwns() {
        int[][] columns = {{-1_792_000, 1_792_000}, {-1_791_999, 1_792_000}, {0, -1}};
        LongSet set = VsClientNearHulls.columnsOf(columns.length, active(columns));
        assertEquals(3, set.size());
        for (int[] column : columns) {
            // Minecraft's packing, not the engine's own (x << 32 | z): red if the engine's were passed through.
            assertTrue(set.contains(ChunkPos.asLong(column[0], column[1])), column[0] + "," + column[1]);
        }
        set.add(42L);
        assertEquals(4, set.size(), "a set of her own, not the engine's");
        assertEquals(0, VsClientNearHulls.columnsOf(0, active()).size());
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
