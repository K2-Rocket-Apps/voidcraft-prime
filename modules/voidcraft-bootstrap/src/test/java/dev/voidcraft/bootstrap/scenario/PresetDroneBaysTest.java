package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import org.junit.jupiter.api.Test;

class PresetDroneBaysTest {
    @Test
    void allElevenBaysHaveRealFeedsClosedLeavesAndClearSpaceForTheLiftAndExit() {
        verify(EndeavourHull.blueprint(), PresetDroneBays.ENDEAVOUR, 1, 236, 8);
        verify(EndeavourTwoHull.blueprint(), PresetDroneBays.ENDEAVOUR_TWO, 1, 432, 10);
        verify(EndeavourThreeHull.blueprint(), PresetDroneBays.ENDEAVOUR_THREE, 1, 236, 8);
        verify(StrakeHull.blueprint(), PresetDroneBays.STRAKE, 2, 472, 9);
        verify(BastionHull.streamed(), PresetDroneBays.BASTION, 6, 1888, 30);
    }

    private static void verify(Blueprint hull, PresetDroneBays preset, int count, int items, int slots) {
        assertEquals(count, preset.berths.size());
        assertEquals(slots, preset.manifest.stream().mapToInt(m -> (m.count() + 63) / 64).sum());
        assertEquals(items, preset.manifest.stream().mapToInt(m -> m.count()).sum());
        assertTrue(slots <= preset.lockers.size() * 27);
        preset.lockers.forEach(locker -> assertEquals(PresetDroneBays.LOCKER, hull.blocks().get(locker).type()));
        for (var berth : preset.berths) {
            BlockCell dock = berth.dock();
            assertEquals(PresetDroneBays.CONTROLLER,
                    hull.blocks().get(new BlockCell(dock.x(), dock.y() - 1, dock.z())).type());
            assertEquals(PresetDroneBays.FEED, hull.blocks().get(berth.consumer()).type());
            boolean fed = false;
            BlockCell feed = berth.consumer();
            for (int d : List.of(-1, 1)) {
                for (BlockCell at : List.of(new BlockCell(feed.x() + d, feed.y(), feed.z()),
                        new BlockCell(feed.x(), feed.y() + d, feed.z()),
                        new BlockCell(feed.x(), feed.y(), feed.z() + d))) {
                    var neighbour = hull.blocks().get(at);
                    fed |= neighbour != null && PowerTypes.CONDUIT_BLOCK.equals(neighbour.type());
                }
            }
            assertTrue(fed, preset + " feed " + feed);
            int hi = preset == PresetDroneBays.BASTION ? 2 : 1;
            for (int dx = -1; dx <= hi; dx++) {
                for (int dz = -1; dz <= hi; dz++) {
                    for (int y = dock.y(); y <= berth.mouth().y() + 4; y++) {
                        BlockCell at = new BlockCell(dock.x() + dx, y, dock.z() + dz);
                        if (y == berth.hatchY() || (preset == PresetDroneBays.BASTION && y == 34)) {
                            assertEquals(PresetDroneBays.LEAF, hull.blocks().get(at).type());
                        } else {
                            assertFalse(hull.blocks().containsKey(at), preset + " obstructed at " + at);
                        }
                    }
                }
            }
        }
    }
}
