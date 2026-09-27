package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Power's paths out from the live sources: depth by depth, cut where the server says it is cut. */
class PowerFlowNetworkTest {

    @Test
    @DisplayName("a straight trunk is walked outward from its source, one step at a time")
    void trunkIsWalkedOutward() {
        Set<BlockCell> trunk = line(0, 10);
        PowerFlowNetwork network = PowerFlowNetwork.of(trunk, List.of(new BlockCell(0, 0, 0)), List.of());
        assertEquals(10, network.links().size());
        for (PowerFlowNetwork.Link link : network.links()) {
            assertEquals(link.to().x(), link.depth(), "depth is distance from the source");
            assertEquals(link.from().x() + 1, link.to().x(), "power runs away from the source");
        }
        assertEquals(10, network.deepest());
        assertTrue(network.dark().isEmpty());
        assertFalse(network.truncated());
    }

    @Test
    @DisplayName("a scrammed core feeds nothing: its run goes dark, the other source's run does not")
    void deadSourceDarkensItsRun() {
        Set<BlockCell> conductors = new HashSet<>(line(0, 4));
        conductors.addAll(line(20, 24));
        PowerFlowNetwork live = PowerFlowNetwork.of(conductors, List.of(new BlockCell(20, 0, 0)), List.of());
        assertEquals(4, live.links().size(), "only the live source's run carries power");
        assertEquals(5, live.dark().size(), "the dead core's run is dark, the core included");
    }

    @Test
    @DisplayName("a destroyed conduit cuts the flow beyond it")
    void brokenConduitCutsTheRun() {
        PowerFlowNetwork network = PowerFlowNetwork.of(line(0, 10), List.of(new BlockCell(0, 0, 0)),
                List.of(new BlockCell(4, 0, 0)));
        assertEquals(3, network.links().size(), "power reaches the block before the break and stops");
        assertEquals(7, network.dark().size(), "the broken block and everything past it");
    }

    @Test
    @DisplayName("two sources meeting in the middle each feed their own half, each block once")
    void twoSourcesSplitTheLine() {
        Set<BlockCell> trunk = line(0, 10);
        PowerFlowNetwork network = PowerFlowNetwork.of(trunk,
                List.of(new BlockCell(0, 0, 0), new BlockCell(10, 0, 0)), List.of());
        Map<BlockCell, Integer> fedBy = new HashMap<>();
        for (PowerFlowNetwork.Link link : network.links()) {
            assertEquals(null, fedBy.put(link.to(), link.source()), "each block is reached once");
        }
        assertEquals(9, network.links().size());
        assertEquals(0, fedBy.get(new BlockCell(3, 0, 0)));
        assertEquals(1, fedBy.get(new BlockCell(7, 0, 0)));
        assertEquals(5, network.deepest());
    }

    @Test
    @DisplayName("a source that is not a power block, or is broken itself, feeds nothing")
    void strayOrBrokenSources() {
        PowerFlowNetwork stray = PowerFlowNetwork.of(line(0, 3), List.of(new BlockCell(50, 0, 0)), List.of());
        assertTrue(stray.links().isEmpty());
        PowerFlowNetwork broken = PowerFlowNetwork.of(line(0, 3), List.of(new BlockCell(0, 0, 0)),
                List.of(new BlockCell(0, 0, 0)));
        assertTrue(broken.links().isEmpty());
        assertEquals(4, broken.dark().size());
    }

    @Test
    @DisplayName("the walk stops at its link budget however large the network")
    void walkIsBounded() {
        Set<BlockCell> slab = new HashSet<>();
        for (int x = 0; x < 100; x++) {
            for (int z = 0; z < 100; z++) {
                slab.add(new BlockCell(x, 0, z));
            }
        }
        PowerFlowNetwork network = PowerFlowNetwork.of(slab, List.of(new BlockCell(0, 0, 0)), List.of());
        assertEquals(PowerFlowNetwork.MAX_LINKS, network.links().size());
        assertTrue(network.truncated());
        assertTrue(network.dark().isEmpty(), "a block the capped walk never reached is unknown, not unpowered");
    }

    @Test
    @DisplayName("power beyond a block whose condition the server did not say is drawn in doubt")
    void unknownBlocksMakeTheirRunsDoubtful() {
        PowerFlowNetwork network = PowerFlowNetwork.of(line(0, 6), List.of(new BlockCell(0, 0, 0)), List.of(),
                Set.of(new BlockCell(3, 0, 0)));
        assertEquals(6, network.links().size(), "the walk still follows the blocks");
        for (PowerFlowNetwork.Link link : network.links()) {
            assertEquals(link.to().x() >= 3, link.doubtful(), link.toString());
        }
        assertTrue(network.dark().isEmpty());
    }

    private static Set<BlockCell> line(int from, int to) {
        Set<BlockCell> cells = new HashSet<>();
        for (int x = from; x <= to; x++) {
            cells.add(new BlockCell(x, 0, 0));
        }
        return cells;
    }
}
