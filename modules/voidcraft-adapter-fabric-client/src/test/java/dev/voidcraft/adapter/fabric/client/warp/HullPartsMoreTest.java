package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.SectionPos;
import org.junit.jupiter.api.Test;

/** What a part of a hull is made again for, where parts meet and where nothing was read yet. No game. */
class HullPartsMoreTest {

    private static HullParts.Section section(int sx, int sy, int sz, java.util.function.IntBinaryOperator at) {
        return new HullParts.Section() {
            @Override
            public long at() {
                return SectionPos.asLong(sx, sy, sz);
            }

            @Override
            public int block(int cell) {
                return at.applyAsInt(0, cell);
            }

            @Override
            public boolean solid(int cell) {
                int block = block(cell);
                return block != 0 && block != 2;
            }
        };
    }

    /** A box of 48 x 16 x 16: a closed hull, and a wall across her where her first part of 16 ends. */
    private static int hull(int x, int y, int z, int holeX) {
        boolean skin = x == 0 || x == 47 || y == 0 || y == 15 || z == 0 || z == 15;
        if (x == holeX && y == 8 && z == 8) {
            return 0;
        }
        return skin || x == 15 ? 1 : 0;
    }

    private static List<HullParts.Section> all(int holeX) {
        return List.of(0, 1, 2).stream().map(sx -> section(sx, 0, 0,
                (unused, cell) -> hull((sx << 4) + (cell & 15), cell >> 8, cell >> 4 & 15, holeX))).toList();
    }

    private static final BlockRegion BOX = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(47, 15, 15));

    @Test
    void aWallSeenAcrossAPartBorderIsMadeAgain() {
        HullParts parts = new HullParts(16);
        parts.take(BOX, all(-1));
        assertFalse(parts.shell().shows(15, 8, 8, HullShell.EAST), "the wall's face, shut in");
        // A hole at her far end, 32 blocks off: one looks down the room at the wall, whose block is in the first part.
        Set<Long> again = parts.take(BOX, List.of(all(47).get(2)));
        assertTrue(parts.shell().shows(15, 8, 8, HullShell.EAST), "the wall's face, seen through the hole");
        assertTrue(again.contains(SectionPos.asLong(0, 0, 0)), "its part: " + again);
    }

    @Test
    void aBlockOutsideHerBoxChangesNothing() {
        BlockRegion box = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(9, 9, 9));
        HullParts parts = new HullParts(16);
        parts.take(box, List.of(section(0, 0, 0, (u, cell) -> (cell & 15) < 10 && cell >> 8 < 10
                && (cell >> 4 & 15) < 10 ? 1 : 0)));
        // The same section, with a block at (12, 3, 3), beyond her box's end at x 9.
        Set<Long> again = parts.take(box, List.of(section(0, 0, 0, (u, cell) -> (cell & 15) < 10 && cell >> 8 < 10
                && (cell >> 4 & 15) < 10 || cell == (3 << 8 | 3 << 4 | 12) ? 1 : 0)));
        assertEquals(Set.of(), again);
    }

    @Test
    void aSectionReadAsAirAndThenAsItWasIsMadeAgainBothTimes() {
        // What a chunk that went between start() and its copy is read as today: air. Both reads make her part again.
        HullParts parts = new HullParts(16);
        List<HullParts.Section> whole = all(-1);
        parts.take(BOX, whole);
        Set<Long> gone = parts.take(BOX, List.of(section(1, 0, 0, (u, cell) -> 0)));
        assertTrue(gone.contains(SectionPos.asLong(1, 0, 0)), gone.toString());
        assertTrue(parts.shell().seen(20, 8, 8), "and her room is open to space where it was read as air");
        Set<Long> back = parts.take(BOX, List.of(whole.get(1)));
        assertTrue(back.contains(SectionPos.asLong(1, 0, 0)), back.toString());
        assertFalse(parts.shell().seen(20, 8, 8));
    }

    @Test
    void aSectionNotReadYetHidesWhatIsBehindIt() {
        // Her middle's chunk is not here yet: only her ends are read. It is no hole in her.
        HullParts parts = new HullParts(16);
        List<HullParts.Section> whole = all(-1);
        parts.take(BOX, List.of(whole.get(0), whole.get(2)));
        assertFalse(parts.shell().seen(20, 8, 8), "her middle is not open to space");
        assertFalse(parts.shell().seen(5, 8, 8), "nor her first room through it");
        assertTrue(parts.shell().shows(47, 8, 8, HullShell.EAST), "her end's skin is seen");
        // It comes: what it holds is read, and nothing of her is seen that was not.
        parts.take(BOX, List.of(whole.get(1)));
        assertFalse(parts.shell().seen(20, 8, 8));
        assertTrue(parts.holds(SectionPos.asLong(1, 0, 0)));
    }

    @Test
    void anAirSectionReadOnceIsKnownToBeAir() {
        // A section of nothing but air, read, is air to the shell; never read, it is not.
        BlockRegion box = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(31, 15, 15));
        HullParts parts = new HullParts(16);
        parts.take(box, List.of(section(0, 0, 0, (u, cell) -> 1)));
        assertFalse(parts.shell().seen(20, 8, 8), "unread");
        parts.take(box, List.of(section(1, 0, 0, (u, cell) -> 0)));
        assertTrue(parts.shell().seen(20, 8, 8), "read, and empty");
        assertTrue(parts.shell().shows(15, 8, 8, HullShell.EAST), "so the face beside it shows");
    }

    @Test
    void aSectionIsInThePartThatHoldsIt() {
        assertEquals(SectionPos.asLong(1, 0, -1), new HullParts(32).part(SectionPos.asLong(3, 1, -1)));
        assertEquals(SectionPos.asLong(-1, 0, 0), new HullParts(64).part(SectionPos.asLong(-1, 3, 3)));
    }

    @Test
    void aChunkSheHasNoBlocksInIsKnownToBeAirThoughItNeverComes() {
        LongOpenHashSet columns = new LongOpenHashSet(new long[] {7});
        assertTrue(HullParts.told(true, columns, 7), "here");
        assertFalse(HullParts.told(false, columns, 7), "hers, and still to come");
        assertTrue(HullParts.told(false, columns, 8), "none of hers: it never comes");
        assertFalse(HullParts.told(false, new LongOpenHashSet(), 8), "nothing is known of which are hers");
    }
}
