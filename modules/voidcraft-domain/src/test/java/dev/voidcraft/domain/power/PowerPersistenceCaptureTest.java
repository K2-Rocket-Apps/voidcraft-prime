package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;

class PowerPersistenceCaptureTest {
    private static final ShipKey SHIP = PowerTestSupport.SHIP;
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, new ShipEpoch(2));

    @Test
    void graphPagesShareOneBudgetAcrossNodesAndEdgesAndOwnTheirValues() {
        var graph = graph(200);
        var capture = graph.captureForPersist();
        assertEquals(399, capture.size());
        var pages = new ArrayList<PowerGraph.PersistencePage>();
        var counts = new ArrayList<Integer>();
        do {
            var page = capture.next(128);
            pages.add(page);
            counts.add(page.examined());
        } while (!capture.exhausted());
        assertEquals(List.of(128, 128, 128, 15), counts);
        assertEquals(72, pages.get(1).nodes().size());
        assertEquals(56, pages.get(1).edges().size());
        assertEquals(200, pages.stream().mapToInt(page -> page.nodes().size()).sum());
        assertEquals(199, pages.stream().mapToInt(page -> page.edges().size()).sum());
        assertThrows(UnsupportedOperationException.class, () -> pages.get(0).nodes().clear());
        graph.apply(new PowerGraphMutation.SetNodeDamaged(new PowerNodeId(1), true));
        assertFalse(pages.get(0).nodes().get(0).damaged());
        assertFalse(capture.valid());
        assertThrows(IllegalStateException.class, () -> capture.next(1));
    }

    @Test
    void graphCaptureRejectsMintChangesEvenWhenTopologyVersionIsUnchanged() {
        var graph = graph(2);
        var capture = graph.captureForPersist();
        capture.next(1);
        long version = graph.version();
        graph.restoreMintCounters(100, 200);
        assertEquals(version, graph.version());
        assertFalse(capture.valid());
        assertThrows(IllegalStateException.class, () -> capture.next(1));
    }

    @Test
    void graphCaptureRejectsReplacementWithAnIdenticalGraph() {
        var fixture = new Fixture();
        var graph = fixture.topology.graph(SHIP).orElseThrow();
        var capture = fixture.topology.captureForPersist(SHIP).orElseThrow();
        fixture.topology.scheduler().unregister(SHIP);
        assertTrue(fixture.topology.scheduler().register(HANDLE));
        assertEquals(graph.version(), fixture.topology.graph(SHIP).orElseThrow().version());
        assertFalse(capture.valid());
        assertThrows(IllegalStateException.class, () -> capture.next(1));
    }

    @Test
    void graphCaptureRejectsLifecycleEpochChangeWithoutAGraphMutation() {
        var fixture = new Fixture();
        var graph = fixture.topology.graph(SHIP).orElseThrow();
        var capture = fixture.topology.captureForPersist(SHIP).orElseThrow();
        fixture.topology.onLifecycleTransition(new ShipLifecycleTransition(HANDLE,
                new ShipHandle(SHIP, HANDLE.epoch().next()), ShipLifecycleState.DISCOVERED,
                ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED, new TickStamp(2)));
        assertTrue(graph == fixture.topology.graph(SHIP).orElseThrow());
        assertFalse(capture.valid());
        assertThrows(IllegalStateException.class, () -> capture.next(1));
    }

    @Test
    void allocationPagesRetainCleanEnergyAndPrioritiesWithOneSharedBudget() {
        var fixture = new Fixture();
        var energy = new LinkedHashMap<PowerNodeId, Integer>();
        var ranks = new LinkedHashMap<PowerNodeId, PowerPriority>();
        for (long n = 1; n <= 200; n++) {
            energy.put(new PowerNodeId(n), (int) n);
            ranks.put(new PowerNodeId(n), PowerPriority.HIGH);
        }
        fixture.allocation.install(new PowerAllocationPersistState(SHIP, energy, ranks));
        fixture.allocation.acknowledge(fixture.allocation.snapshotDirty());
        var capture = fixture.allocation.captureForPersist(SHIP).orElseThrow();
        assertEquals(400, capture.size());
        var savedEnergy = new LinkedHashMap<PowerNodeId, Integer>();
        var savedRanks = new LinkedHashMap<PowerNodeId, PowerPriority>();
        var counts = new ArrayList<Integer>();
        do {
            var page = capture.next(128);
            assertThrows(UnsupportedOperationException.class, () -> page.storedEnergy().clear());
            savedEnergy.putAll(page.storedEnergy());
            savedRanks.putAll(page.priorities());
            counts.add(page.examined());
        } while (!capture.exhausted());
        assertEquals(List.of(128, 128, 128, 16), counts);
        assertEquals(energy, savedEnergy);
        assertEquals(ranks, savedRanks);
        assertTrue(capture.valid());
    }

    @Test
    void allocationCaptureRejectsDropAndRestoreEvenWithIdenticalState() {
        var fixture = new Fixture();
        var original = new PowerAllocationPersistState(SHIP, Map.of(new PowerNodeId(1), 39), Map.of());
        fixture.allocation.install(original);
        var capture = fixture.allocation.captureForPersist(SHIP).orElseThrow();
        var page = capture.next(1);
        fixture.allocation.uninstall(SHIP);
        fixture.allocation.install(original);
        assertFalse(capture.valid());
        assertThrows(IllegalStateException.class, () -> capture.next(1));
        assertEquals(39, page.storedEnergy().get(new PowerNodeId(1)));
    }

    @Test
    void liveCursorsCannotBeReadByAWorkerOrExceedThePageCap() {
        var fixture = new Fixture();
        var graph = graph(2).captureForPersist();
        var allocation = fixture.allocation.captureForPersist(SHIP).orElseThrow();
        assertThrows(IllegalArgumentException.class, () -> graph.next(129));
        assertThrows(IllegalArgumentException.class, () -> allocation.next(129));
        assertThrows(CompletionException.class,
                () -> CompletableFuture.runAsync(() -> graph.next(1)).join());
        assertThrows(CompletionException.class,
                () -> CompletableFuture.runAsync(() -> allocation.next(1)).join());
        assertEquals(0, graph.next(0).examined());
        assertEquals(0, allocation.next(0).examined());
    }

    private static PowerGraph graph(int nodes) {
        var graph = PowerTestSupport.graph();
        for (int n = 1; n <= nodes; n++) {
            graph.apply(new PowerGraphMutation.AddNode(PowerTestSupport.conduit(n, n)));
            if (n > 1) {
                graph.apply(new PowerGraphMutation.AddEdge(PowerTestSupport.edge(n - 1, n - 1, n)));
            }
        }
        return graph;
    }

    private static final class Fixture {
        final ComponentRegistry components = new ComponentRegistry(new ComponentTypeCatalog());
        final PowerNetworkSystem topology = new PowerNetworkSystem(components,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        final PowerAllocationSystem allocation = new PowerAllocationSystem(components, topology);
        Fixture() {
            var transition = new ShipLifecycleTransition(new ShipHandle(SHIP, ShipEpoch.INITIAL), HANDLE,
                    ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                    LifecycleReason.APPEARED_IN_LOADED_SET, new TickStamp(1));
            topology.onLifecycleTransition(transition);
            allocation.onLifecycleTransition(transition);
        }
    }
}
