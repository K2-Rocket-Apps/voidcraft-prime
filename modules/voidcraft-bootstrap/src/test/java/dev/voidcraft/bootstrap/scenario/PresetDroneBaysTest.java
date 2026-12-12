package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PresetDroneBaysTest {
    @Test
    void allThirteenBaysHaveRealFeedsClosedLeavesAndClearSpaceForTheLiftAndExit() {
        verify(EndeavourHull.blueprint(), PresetDroneBays.ENDEAVOUR, 1, 236, 8);
        verify(EndeavourTwoHull.blueprint(), PresetDroneBays.ENDEAVOUR_TWO, 1, 432, 10);
        verify(EndeavourThreeHull.blueprint(), PresetDroneBays.ENDEAVOUR_THREE, 1, 236, 8);
        verify(StrakeHull.blueprint(), PresetDroneBays.STRAKE, 2, 472, 9);
        verify(BastionHull.streamed(), PresetDroneBays.BASTION, 6, 1888, 30);
        verify(HorizonHull.blueprint(), PresetDroneBays.HORIZON, 2, 472, 9);
    }

    private static void verify(Blueprint hull, PresetDroneBays preset, int count, int items, int slots) {
        assertEquals(count, preset.berths.size());
        assertEquals(slots, preset.manifest.stream().mapToInt(m -> (m.count() + 63) / 64).sum());
        assertEquals(items, preset.manifest.stream().mapToInt(m -> m.count()).sum());
        assertTrue(slots <= preset.lockers.size() * 27);
        preset.lockers.forEach(locker -> assertEquals(PresetDroneBays.LOCKER, hull.blocks().get(locker).type()));
        if (preset == PresetDroneBays.BASTION) {
            verifyBastionMaintenanceHall(hull);
        } else if (preset != PresetDroneBays.STRAKE && preset != PresetDroneBays.HORIZON) {
            Set<BlockCell> chamber = sealedRoom(hull.blocks(), new BlockCell(5, 3, -13),
                    BlockRegion.between(new BlockCell(4, 2, -14), new BlockCell(6, 4, -12)));
            assertEquals(27, chamber.size(), "closed Endeavour chamber has no connection to the cabin or exterior");
        }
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

    private static void verifyBastionMaintenanceHall(Blueprint hull) {
        var blocks = hull.blocks();
        BlockCell supply = new BlockCell(0, 33, -91);
        assertEquals(BastionHull.LIFE_SUPPORT, blocks.get(supply).type());
        assertEquals(PowerTypes.CONDUIT_BLOCK, blocks.get(supply.offset(0, 1, 0)).type());
        Set<BlockCell> hall = sealedRoom(blocks, new BlockCell(0, 30, -82),
                BlockRegion.between(new BlockCell(-9, 30, -91), new BlockCell(11, 33, -74)));
        assertEquals(1509, hall.size(), "maintenance hall is sealed from both the crew and all six upper shafts");
        assertTrue(hall.contains(supply.offset(0, -1, 0)));
        // The atmosphere system supplies the lowest numbered adjacent compartment. Only the hall touches this unit.
        for (BlockCell neighbour : neighbours(supply)) {
            assertTrue(blocks.containsKey(neighbour) || hall.contains(neighbour));
        }
        for (var berth : PresetDroneBays.BASTION.berths) {
            assertTrue(hall.contains(berth.dock()));
        }
    }

    private static Set<BlockCell> sealedRoom(Map<BlockCell, Blueprint.Placement> blocks, BlockCell start,
            BlockRegion limits) {
        Set<BlockCell> air = new HashSet<>();
        var queue = new ArrayDeque<BlockCell>();
        queue.add(start);
        while (!queue.isEmpty()) {
            var cell = queue.removeFirst();
            if (blocks.containsKey(cell) || !air.add(cell)) continue;
            assertTrue(limits.contains(cell), () -> "pressure volume leaks through " + cell);
            for (var neighbour : neighbours(cell)) queue.addLast(neighbour);
        }
        return air;
    }

    private static List<BlockCell> neighbours(BlockCell cell) {
        return List.of(cell.offset(1, 0, 0), cell.offset(-1, 0, 0), cell.offset(0, 1, 0),
                cell.offset(0, -1, 0), cell.offset(0, 0, 1), cell.offset(0, 0, -1));
    }
}
