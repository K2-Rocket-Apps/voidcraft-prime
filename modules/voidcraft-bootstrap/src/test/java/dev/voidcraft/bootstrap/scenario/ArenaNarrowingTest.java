package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Narrowing an arena to its ground keeps a chunk round each pad, but never a chunk the arena did not hold: on
 * 2026-12-30 the USS Aeternum's three pads, which cover most of her 197 by 257 block arena, came out at 247 chunks of
 * its 221, the margins reaching past its edges.
 */
class ArenaNarrowingTest {

    @Test
    @DisplayName("three pads over most of a 197 x 257 arena are held in no more chunks than the arena")
    void theGroundIsNeverMoreThanTheArena() {
        BlockRegion arena = BlockRegion.between(new BlockCell(20_902, 64, 40_024), new BlockCell(21_098, 96, 40_280));
        List<BlockRegion> pads = List.of(
                BlockRegion.between(new BlockCell(20_910, 64, 40_030), new BlockCell(21_090, 64, 40_110)),
                BlockRegion.between(new BlockCell(20_910, 64, 40_112), new BlockCell(21_090, 64, 40_192)),
                BlockRegion.between(new BlockCell(20_910, 64, 40_194), new BlockCell(21_090, 64, 40_274)));
        Set<Long> held = new HashSet<>();
        for (BlockRegion pad : pads) {
            held.addAll(chunks(ScenarioBuild.groundHold(pad, Optional.of(arena))));
        }
        Set<Long> unclipped = new HashSet<>();
        for (BlockRegion pad : pads) {
            unclipped.addAll(chunks(ScenarioBuild.groundHold(pad, Optional.empty())));
        }
        int arenaChunks = chunks(arena).size();
        assertTrue(unclipped.size() > arenaChunks, "the case must reach past the arena: " + unclipped.size());
        assertTrue(chunks(arena).containsAll(held), "a held chunk outside the arena");
        assertTrue(held.size() <= arenaChunks, held.size() + " of " + arenaChunks);
    }

    @Test
    @DisplayName("a pad keeps its margin inside the arena, and the pad itself is held whole even past its edge")
    void thePadAndItsMarginInsideTheArenaAreKept() {
        BlockRegion arena = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(255, 32, 255));
        BlockRegion inside = BlockRegion.between(new BlockCell(100, 4, 100), new BlockCell(120, 4, 130));
        assertEquals(BlockRegion.between(new BlockCell(84, 4, 84), new BlockCell(136, 4, 146)),
                ScenarioBuild.groundHold(inside, Optional.of(arena)));
        BlockRegion straddling = BlockRegion.between(new BlockCell(-10, 4, 250), new BlockCell(10, 4, 270));
        assertEquals(BlockRegion.between(new BlockCell(-10, 4, 234), new BlockCell(26, 4, 270)),
                ScenarioBuild.groundHold(straddling, Optional.of(arena)));
        assertEquals(BlockRegion.between(new BlockCell(-26, 4, 234), new BlockCell(26, 4, 286)),
                ScenarioBuild.groundHold(straddling, Optional.empty()));
    }

    private static Set<Long> chunks(BlockRegion region) {
        Set<Long> chunks = new HashSet<>();
        for (int cx = Math.floorDiv(region.min().x(), 16); cx <= Math.floorDiv(region.max().x(), 16); cx++) {
            for (int cz = Math.floorDiv(region.min().z(), 16); cz <= Math.floorDiv(region.max().z(), 16); cz++) {
                chunks.add(((long) cx << 32) ^ (cz & 0xFFFFFFFFL));
            }
        }
        return chunks;
    }
}
