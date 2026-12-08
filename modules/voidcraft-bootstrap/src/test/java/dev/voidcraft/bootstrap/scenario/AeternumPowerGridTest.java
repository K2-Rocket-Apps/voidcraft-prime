package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AeternumPowerGridTest {

    @Test
    void physicallyOpenTiesLeaveFourIndependentGeneratedNetworks() {
        var assembled = AeternumHull.build();
        ShipworksBuild b = assembled.hull();
        AeternumPowerGrid.Result grid = assembled.power();
        assertTrue(grid.unassigned().isEmpty(), "unassigned fittings: " + grid.unassigned());
        for (var entry : grid.networks().entrySet()) {
            assertTrue(entry.getValue().unreached().isEmpty(),
                    entry.getKey() + " unreached: " + entry.getValue().unreached());
        }
        assertTrue(grid.ties().size() >= 200 && grid.ties().size() <= 300, "ties: " + grid.ties().size());
        assertTrue(b.ship.size() <= AeternumFrame.MAX_BLOCKS, "blocks: " + b.ship.size());
        BlockTypeId reactor = ShipworksFit.v(PowerTypes.REACTOR_CORE_BLOCK, AeternumFrame.GRADE);
        BlockTypeId storage = ShipworksFit.v(PowerTypes.STORAGE_BLOCK, AeternumFrame.GRADE);
        Set<BlockCell> nodes = new HashSet<>();
        b.ship.blocks().forEach((cell, placement) -> {
            BlockTypeId type = placement.type();
            if (type.equals(AeternumPowerGrid.TRUNK) || type.equals(reactor) || type.equals(storage)) {
                nodes.add(cell);
            }
        });
        Map<BlockCell, Integer> groups = new HashMap<>();
        List<Integer> generation = new ArrayList<>();
        for (BlockCell start : nodes) {
            if (groups.containsKey(start)) {
                continue;
            }
            int group = generation.size();
            int cores = 0;
            ArrayDeque<BlockCell> queue = new ArrayDeque<>();
            groups.put(start, group);
            queue.add(start);
            while (!queue.isEmpty()) {
                BlockCell cell = queue.remove();
                if (b.ship.blocks().get(cell).type().equals(reactor)) {
                    cores++;
                }
                for (int[] face : ShipworksBuild.FACES) {
                    BlockCell next = offset(cell, face);
                    if (nodes.contains(next) && groups.putIfAbsent(next, group) == null) {
                        queue.add(next);
                    }
                }
            }
            generation.add(cores);
        }
        assertEquals(List.of(6, 6, 6, 6), generation, "physical network generator counts");
        // Removing all reactor cells must not partition the trunk/storage backbone of any bus.
        // Each generator is a source attached to that backbone, not a required conducting bridge.
        Set<BlockCell> backbone = new HashSet<>(nodes);
        backbone.removeIf(cell -> b.ship.blocks().get(cell).type().equals(reactor));
        Set<BlockCell> visited = new HashSet<>();
        Set<Integer> connectedBuses = new HashSet<>();
        for (BlockCell start : backbone) {
            if (!visited.add(start)) {
                continue;
            }
            assertTrue(connectedBuses.add(groups.get(start)), "reactor-dependent backbone at " + start);
            ArrayDeque<BlockCell> queue = new ArrayDeque<>();
            queue.add(start);
            while (!queue.isEmpty()) {
                BlockCell cell = queue.remove();
                for (int[] face : ShipworksBuild.FACES) {
                    BlockCell next = offset(cell, face);
                    if (backbone.contains(next) && visited.add(next)) {
                        queue.add(next);
                    }
                }
            }
        }
        assertEquals(4, connectedBuses.size(), "independent backbones without reactor cells");
        for (BlockCell cell : nodes) {
            if (!backbone.contains(cell)) {
                assertTrue(java.util.Arrays.stream(ShipworksBuild.FACES)
                        .map(face -> offset(cell, face)).anyMatch(backbone::contains),
                        "reactor not attached to a surviving backbone: " + cell);
            }
        }
        Set<Set<AeternumFrame.Bus>> pairs = new HashSet<>();
        for (var tie : grid.ties()) {
            Set<Integer> connected = new HashSet<>();
            for (int[] face : ShipworksBuild.FACES) {
                Integer group = groups.get(offset(tie.cell(), face));
                if (group != null) {
                    connected.add(group);
                }
            }
            assertEquals(2, connected.size(), "cross-tie at " + tie.cell());
            pairs.add(Set.of(tie.a(), tie.b()));
        }
        assertEquals(6, pairs.size(), "all six bus pairs have surviving physical tie sites");
        for (BlockCell cell : b.powered) {
            assertTrue(nodes.contains(cell) || java.util.Arrays.stream(ShipworksBuild.FACES)
                    .map(face -> offset(cell, face)).anyMatch(nodes::contains), "unfed fitting " + cell);
        }
    }

    private static BlockCell offset(BlockCell cell, int[] face) {
        return new BlockCell(cell.x() + face[0], cell.y() + face[1], cell.z() + face[2]);
    }
}
