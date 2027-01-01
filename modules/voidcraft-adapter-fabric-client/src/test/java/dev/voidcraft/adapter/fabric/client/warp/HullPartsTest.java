package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.SectionPos;
import org.junit.jupiter.api.Test;

/** Which parts of a kept hull are made again when her blocks are read again. No game. */
class HullPartsTest {

    /** A little world: blocks by cell. Anything but glass (2) fills its cell. */
    private static final class Yard {
        private final Map<BlockCell, Integer> blocks = new HashMap<>();

        private Yard put(int x, int y, int z, int block) {
            if (block == 0) {
                blocks.remove(new BlockCell(x, y, z));
            } else {
                blocks.put(new BlockCell(x, y, z), block);
            }
            return this;
        }

        /** A closed room of walls one block thick. */
        private Yard room(int x0, int y0, int z0, int x1, int y1, int z1) {
            for (int x = x0; x <= x1; x++) {
                for (int y = y0; y <= y1; y++) {
                    for (int z = z0; z <= z1; z++) {
                        if (x == x0 || x == x1 || y == y0 || y == y1 || z == z0 || z == z1) {
                            put(x, y, z, 1);
                        }
                    }
                }
            }
            return this;
        }

        private HullParts.Section section(int sx, int sy, int sz) {
            return new HullParts.Section() {
                @Override
                public long at() {
                    return SectionPos.asLong(sx, sy, sz);
                }

                @Override
                public int block(int cell) {
                    return blocks.getOrDefault(new BlockCell((sx << 4) + (cell & 15), (sy << 4) + (cell >> 8),
                            (sz << 4) + (cell >> 4 & 15)), 0);
                }

                @Override
                public boolean solid(int cell) {
                    return block(cell) != 0 && block(cell) != 2;
                }
            };
        }

        /** Every section of a box. */
        private List<HullParts.Section> all(BlockRegion box) {
            List<HullParts.Section> all = new ArrayList<>();
            for (int x = box.min().x() >> 4; x <= box.max().x() >> 4; x++) {
                for (int y = box.min().y() >> 4; y <= box.max().y() >> 4; y++) {
                    for (int z = box.min().z() >> 4; z <= box.max().z() >> 4; z++) {
                        all.add(section(x, y, z));
                    }
                }
            }
            return all;
        }
    }

    private static BlockRegion box(int x0, int y0, int z0, int x1, int y1, int z1) {
        return BlockRegion.between(new BlockCell(x0, y0, z0), new BlockCell(x1, y1, z1));
    }

    private static long part(int x, int y, int z) {
        return SectionPos.asLong(x, y, z);
    }

    /** A hull 200 long, 20 high and 20 wide: four parts in a row. */
    private static final BlockRegion LONG = box(0, 0, 0, 199, 19, 19);

    private static Yard hull() {
        return new Yard().room(0, 0, 0, 199, 19, 19);
    }

    @Test
    void theFirstTimeEveryPartWithBlocksIsMade() {
        assertTrue(new HullParts(64).take(LONG, hull().all(LONG))
                .containsAll(Set.of(part(0, 0, 0), part(1, 0, 0), part(2, 0, 0), part(3, 0, 0))));
    }

    @Test
    void readingHerAgainUnchangedMakesNothing() {
        HullParts parts = new HullParts(64);
        parts.take(LONG, hull().all(LONG));
        assertEquals(Set.of(), parts.take(LONG, hull().all(LONG)));
    }

    @Test
    void aChangedBlockMakesOnlyItsOwnPart() {
        HullParts parts = new HullParts(64);
        parts.take(LONG, hull().all(LONG));
        // The hull's skin at x 90, in the second part (64 to 127), well away from its edges.
        Yard hit = hull().put(90, 19, 10, 3);
        assertEquals(Set.of(part(1, 0, 0)), Set.copyOf(parts.take(LONG, List.of(hit.section(5, 1, 0)))
                .longStream().filter(p -> SectionPos.y(p) == 0 && SectionPos.z(p) == 0).boxed().toList()));
    }

    @Test
    void aChangeBesideTheNextPartMakesBoth() {
        HullParts parts = new HullParts(64);
        parts.take(LONG, hull().all(LONG));
        Yard hit = hull().put(63, 19, 10, 3);
        Set<Long> again = parts.take(LONG, List.of(hit.section(3, 1, 0)));
        assertTrue(again.contains(part(0, 0, 0)) && again.contains(part(1, 0, 0)), again.toString());
        assertFalse(again.contains(part(2, 0, 0)) || again.contains(part(3, 0, 0)), again.toString());
    }

    @Test
    void aHoleThatOpensARoomMakesWhatIsSeenThroughItToo() {
        HullParts parts = new HullParts(64);
        parts.take(LONG, hull().all(LONG));
        assertFalse(parts.shell().seen(150, 10, 10), "closed");
        // Shot through her end: one looks down her whole length at the wall 199 blocks away.
        Yard hit = hull().put(0, 10, 10, 0);
        Set<Long> again = parts.take(LONG, List.of(hit.section(0, 0, 0)));
        assertTrue(parts.shell().shows(199, 10, 10, HullShell.WEST), "her far wall is seen");
        assertTrue(again.contains(part(3, 0, 0)), again.toString());
        // And mended again.
        again = parts.take(LONG, List.of(hull().section(0, 0, 0)));
        assertFalse(parts.shell().seen(150, 10, 10), "closed again");
        assertTrue(again.contains(part(3, 0, 0)));
    }

    @Test
    void glassIsABlockThatHidesNothing() {
        HullParts parts = new HullParts(64);
        parts.take(LONG, hull().all(LONG));
        parts.take(LONG, List.of(hull().put(20, 19, 10, 2).section(1, 1, 0)));
        assertTrue(parts.shell().seen(20, 10, 10), "seen through the window");
    }

    @Test
    void aBiggerBoxKeepsWhatWasMade() {
        HullParts parts = new HullParts(64);
        parts.take(LONG, hull().all(LONG));
        BlockRegion grown = box(-3, 0, 0, 199, 19, 19);
        Yard with = hull();
        for (int x = -3; x < 0; x++) {
            with.put(x, 10, 10, 1);
        }
        Set<Long> again = parts.take(grown, List.of(with.section(-1, 0, 0)));
        assertTrue(again.contains(part(-1, 0, 0)), again.toString());
        assertFalse(again.contains(part(1, 0, 0)) || again.contains(part(2, 0, 0)) || again.contains(part(3, 0, 0)),
                again.toString());
        assertFalse(parts.shell().seen(150 + 3, 10, 10), "her rooms stay closed in the new box");
    }

    @Test
    void aSmallerBoxClearsThePartsThatWereLeft() {
        HullParts parts = new HullParts(64);
        parts.take(LONG, hull().all(LONG));
        Yard cut = new Yard().room(0, 0, 0, 99, 19, 19);
        BlockRegion half = box(0, 0, 0, 99, 19, 19);
        Set<Long> again = parts.take(half, cut.all(half));
        assertTrue(again.contains(part(3, 0, 0)) && again.contains(part(2, 0, 0)), again.toString());
        assertEquals(Set.of(), parts.take(half, cut.all(half)));
    }

    @Test
    void aBlockReadBeforeHerBoxGrewToItIsNotLost() {
        HullParts parts = new HullParts(64);
        BlockRegion small = box(0, 0, 0, 99, 19, 19);
        Yard yard = new Yard().room(0, 0, 0, 99, 19, 19).put(100, 5, 5, 1);
        parts.take(small, yard.all(small));
        BlockRegion grown = box(0, 0, 0, 100, 19, 19);
        Set<Long> ask = HullParts.beyond(small, grown);
        assertEquals(Set.of(part(6, 0, 0), part(6, 1, 0), part(6, 0, 1), part(6, 1, 1)), ask, "her end's sections");
        assertTrue(parts.take(grown, List.of(yard.section(6, 0, 0))).contains(part(1, 0, 0)));
        assertFalse(parts.shell().seen(100, 5, 5), "the new block fills its cell");
        assertEquals(Set.of(), HullParts.beyond(grown, grown));
        assertEquals(Set.of(), HullParts.beyond(grown, small));
        assertEquals(7 * 2 * 2, HullParts.beyond(null, small).size());
    }

    @Test
    void aPartIsAsLongAsAsked() {
        for (int blocks : new int[] {16, 32, 64, 128}) {
            HullParts parts = new HullParts(blocks);
            assertEquals(blocks, parts.size());
            assertEquals(blocks * blocks * blocks / 4096, parts.sections(part(0, 0, 0)).length);
            parts.take(LONG, hull().all(LONG));
            // One block, away from the edge of any of them, makes one part along her again.
            Set<Long> again = parts.take(LONG, List.of(hull().put(24, 8, 0, 3).section(1, 0, 0)));
            assertTrue(again.contains(part(24 / blocks, 0, 0)), blocks + ": " + again);
        }
        assertEquals(16, new HullParts(0).size());
        assertEquals(64, new HullParts(100).size());
        assertEquals(128, new HullParts(4096).size());
    }

    @Test
    void whatIsKeptIsWhatAFreshBuildWouldFind() {
        HullParts kept = new HullParts(64);
        kept.take(LONG, hull().all(LONG));
        Yard now = hull().room(-6, 4, 4, 0, 12, 12).put(0, 8, 8, 0).put(100, 0, 10, 0).put(3, 3, 3, 2);
        BlockRegion grown = box(-6, 0, 0, 199, 19, 19);
        kept.take(grown, now.all(grown));
        HullParts fresh = new HullParts(64);
        fresh.take(grown, now.all(grown));
        for (int x = -1; x <= 206; x++) {
            for (int y = -1; y <= 20; y++) {
                for (int z = -1; z <= 20; z++) {
                    for (int side = 0; side < 6; side++) {
                        assertEquals(fresh.shell().seen(x, y, z, side), kept.shell().seen(x, y, z, side),
                                x + "," + y + "," + z + " from " + side);
                    }
                }
            }
        }
    }
}
