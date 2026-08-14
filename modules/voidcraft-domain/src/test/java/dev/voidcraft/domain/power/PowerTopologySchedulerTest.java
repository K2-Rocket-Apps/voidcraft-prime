package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.power.PowerAllocationContract;
import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerJobStalenessKey;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerTopologyFault;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipEpoch;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PowerTopologySchedulerTest {

    @Test
    @DisplayName("P4 publishes after a localized edit and idle ticks examine nothing")
    void publishThenIdle() {
        PowerTopologyScheduler scheduler = scheduler();
        ShipHandle handle = new ShipHandle(PowerTestSupport.SHIP, ShipEpoch.INITIAL);
        assertTrue(scheduler.register(handle));
        scheduler.apply(handle, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(1, 0)));
        scheduler.apply(handle, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(2, 1)));
        scheduler.apply(handle, new PowerGraphMutation.AddEdge(PowerTestSupport.edge(1, 1, 2)));
        PowerTickResult first = scheduler.pumpP4(null);
        assertTrue(first.published() >= 1);
        assertFalse(scheduler.dirty(PowerTestSupport.SHIP));
        PowerPublishedView view = scheduler.published(PowerTestSupport.SHIP).orElseThrow();
        assertEquals(2, view.networkOf().size());
        PowerTickResult idle = scheduler.pumpP4(null);
        assertEquals(0, idle.examinedDirty());
        assertEquals(0, idle.syncVisits());
        assertEquals(0, idle.returnedObligations());
    }

    @Test
    @DisplayName("a stale handle is refused and unload cancels work")
    void epochAndUnload() {
        PowerTopologyScheduler scheduler = scheduler();
        ShipHandle handle = new ShipHandle(PowerTestSupport.SHIP, ShipEpoch.INITIAL);
        scheduler.register(handle);
        ShipHandle stale = new ShipHandle(PowerTestSupport.SHIP, handle.epoch().next());
        assertEquals(
                Optional.of(PowerTopologyFault.EPOCH_MISMATCH),
                scheduler.apply(stale, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(1, 0))));
        scheduler.apply(handle, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(1, 0)));
        scheduler.unregister(PowerTestSupport.SHIP);
        assertEquals(
                Optional.of(PowerTopologyFault.SHIP_UNLOADED),
                scheduler.apply(handle, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(2, 1))));
    }

    @Test
    @DisplayName("split migration drops crossing edges and rebuilds both ships")
    void migrateDropsCrossingEdges() {
        PowerTopologyScheduler scheduler = scheduler();
        ShipHandle source = new ShipHandle(PowerTestSupport.SHIP, ShipEpoch.INITIAL);
        ShipHandle successor = new ShipHandle(new ShipKey(2L), ShipEpoch.INITIAL);
        scheduler.register(source);
        scheduler.register(successor);
        scheduler.apply(source, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(1, 0)));
        scheduler.apply(source, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(2, 1)));
        scheduler.apply(source, new PowerGraphMutation.AddEdge(PowerTestSupport.edge(1, 1, 2)));
        scheduler.pumpP4(null);
        scheduler.markOwnershipInvalid(source);
        scheduler.migrate(source, successor, List.of(new PowerNodeId(2L)));
        scheduler.markOwnershipValid(source);
        scheduler.markOwnershipValid(successor);
        scheduler.pumpP4(null);
        assertEquals(1, scheduler.graph(source.ship()).orElseThrow().nodeCount());
        assertEquals(1, scheduler.graph(successor.ship()).orElseThrow().nodeCount());
        assertEquals(0, scheduler.graph(source.ship()).orElseThrow().edgeCount());
        assertEquals(0, scheduler.graph(successor.ship()).orElseThrow().edgeCount());
        assertTrue(scheduler.published(source.ship()).orElseThrow().ownershipValid());
        assertTrue(scheduler.published(successor.ship()).orElseThrow().ownershipValid());
    }

    @Test
    @DisplayName("queue overload refuses a ship beyond dirtyRegions plus workers")
    void queueOverloadRefusesExtraShip() {
        PowerTopologyBudgets tiny = new PowerTopologyBudgets(
                "test-overload", 1, 50_000_000L, 128, 128, 1, 128);
        PowerTopologyScheduler scheduler =
                new PowerTopologyScheduler(tiny, SpanningForestEngine::new);
        assertTrue(scheduler.register(new ShipHandle(new ShipKey(1L), ShipEpoch.INITIAL)));
        assertTrue(scheduler.register(new ShipHandle(new ShipKey(2L), ShipEpoch.INITIAL)));
        assertFalse(scheduler.register(new ShipHandle(new ShipKey(3L), ShipEpoch.INITIAL)));
    }

    @Test
    @DisplayName("declared generation and demand are topology aggregates, not allocated flow")
    void allocationContractExposesDeclaredAggregates() {
        PowerTopologyScheduler scheduler = scheduler();
        ShipHandle handle = new ShipHandle(PowerTestSupport.SHIP, ShipEpoch.INITIAL);
        scheduler.register(handle);
        scheduler.apply(
                handle,
                new PowerGraphMutation.AddNode(
                        PowerTestSupport.node(1, 0, PowerNodeRole.GENERATOR, 50)));
        scheduler.apply(
                handle,
                new PowerGraphMutation.AddNode(
                        PowerTestSupport.node(2, 1, PowerNodeRole.CONSUMER, 20)));
        scheduler.apply(handle, new PowerGraphMutation.AddEdge(PowerTestSupport.edge(1, 1, 2)));
        scheduler.pumpP4(null);
        var network = scheduler.published(handle.ship()).orElseThrow()
                .networkOf(new PowerNodeId(1L))
                .orElseThrow();
        assertEquals(Optional.of(50), scheduler.declaredGeneration(handle.ship(), network));
        assertEquals(Optional.of(20), scheduler.declaredDemand(handle.ship(), network));
        assertEquals(Optional.of(0), scheduler.declaredStorage(handle.ship(), network));
        assertTrue(scheduler.conservationIdentity().contains("generation"));
        assertTrue(PowerAllocationContract.solvable(scheduler.published(handle.ship()).orElseThrow()));
    }

    @Test
    @DisplayName("ownership-invalid views stay unsolvable even if a worker result arrives")
    void ownershipInvalidIsNotSolvableAfterP4() {
        PowerTopologyScheduler scheduler = scheduler();
        ShipHandle handle = new ShipHandle(PowerTestSupport.SHIP, ShipEpoch.INITIAL);
        scheduler.register(handle);
        scheduler.apply(handle, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(1, 0)));
        scheduler.apply(handle, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(2, 1)));
        scheduler.apply(handle, new PowerGraphMutation.AddEdge(PowerTestSupport.edge(1, 1, 2)));
        scheduler.pumpP4(null);
        assertTrue(PowerAllocationContract.solvable(scheduler.published(handle.ship()).orElseThrow()));
        int publishedMembers = scheduler.published(handle.ship()).orElseThrow().networkOf().size();
        scheduler.markOwnershipInvalid(handle);
        assertFalse(PowerAllocationContract.solvable(scheduler.published(handle.ship()).orElseThrow()));
        PowerGraph foreign = PowerTestSupport.graph();
        ConnectivityEngine foreignEngine = new SpanningForestEngine();
        foreignEngine.attach(foreign);
        PowerTestSupport.ring(foreign, foreignEngine, 8);
        PowerTopologyJob job = new PowerTopologyJob(
                new PowerJobStalenessKey(
                        handle.ship(),
                        handle.epoch(),
                        scheduler.graph(handle.ship()).orElseThrow().version()),
                foreign.snapshot(),
                "spanning-forest",
                8_192,
                4_096,
                50_000_000L);
        InlineJobExecutor executor = new InlineJobExecutor();
        executor.submit(job);
        scheduler.pumpP4(executor);
        assertFalse(PowerAllocationContract.solvable(scheduler.published(handle.ship()).orElseThrow()));
        assertEquals(
                publishedMembers,
                scheduler.published(handle.ship()).orElseThrow().networkOf().size());
        PowerTickResult idle = scheduler.pumpP4(null);
        assertEquals(0, idle.examinedDirty());
        scheduler.markOwnershipValid(handle);
        scheduler.pumpP4(null);
        assertTrue(PowerAllocationContract.solvable(scheduler.published(handle.ship()).orElseThrow()));
    }

    @Test
    @DisplayName("ADR-0003 topology job bounds are wired per tier")
    void tierBudgetsMatchAdr0003() {
        assertEquals(1, PowerTopologyBudgets.tierS().workers());
        assertEquals(32, PowerTopologyBudgets.tierS().dirtyRegionsPerTick());
        assertEquals(2, PowerTopologyBudgets.tierL().workers());
        assertEquals(3, PowerTopologyBudgets.tierM().workers());
        assertEquals(3, PowerTopologyBudgets.tierFleet().workers());
        assertEquals(8_192, PowerTopologyBudgets.tierS().maxInput());
        assertEquals(262_144, PowerTopologyBudgets.tierM().maxInput());
    }

    @Test
    @DisplayName("a dirty published view is not solvable until P4 catches up")
    void dirtyViewIsNotSolvable() {
        PowerTopologyScheduler scheduler = scheduler();
        ShipHandle handle = new ShipHandle(PowerTestSupport.SHIP, ShipEpoch.INITIAL);
        scheduler.register(handle);
        scheduler.apply(handle, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(1, 0)));
        assertTrue(scheduler.dirty(handle.ship()));
        assertFalse(PowerAllocationContract.solvable(scheduler.published(handle.ship()).orElseThrow()));
        scheduler.pumpP4(null);
        assertTrue(PowerAllocationContract.solvable(scheduler.published(handle.ship()).orElseThrow()));
    }

    @Test
    @DisplayName("declared aggregates are scoped to a ship so network id 1 is not global")
    void allocationLooksUpByShip() {
        PowerTopologyScheduler scheduler = scheduler();
        ShipHandle left = new ShipHandle(new ShipKey(1L), ShipEpoch.INITIAL);
        ShipHandle right = new ShipHandle(new ShipKey(2L), ShipEpoch.INITIAL);
        scheduler.register(left);
        scheduler.register(right);
        scheduler.apply(
                left,
                new PowerGraphMutation.AddNode(
                        PowerTestSupport.node(1, 0, PowerNodeRole.GENERATOR, 10).withShip(left.ship())));
        scheduler.apply(
                right,
                new PowerGraphMutation.AddNode(
                        PowerTestSupport.node(1, 0, PowerNodeRole.GENERATOR, 50).withShip(right.ship())));
        scheduler.pumpP4(null);
        var leftNetwork = scheduler.published(left.ship()).orElseThrow()
                .networkOf(new PowerNodeId(1L))
                .orElseThrow();
        var rightNetwork = scheduler.published(right.ship()).orElseThrow()
                .networkOf(new PowerNodeId(1L))
                .orElseThrow();
        assertEquals(leftNetwork, rightNetwork);
        assertEquals(Optional.of(10), scheduler.declaredGeneration(left.ship(), leftNetwork));
        assertEquals(Optional.of(50), scheduler.declaredGeneration(right.ship(), rightNetwork));
    }

    @Test
    @DisplayName("a damaged node records isolation provenance instead of a fake path")
    void isolationCauseForDamagedNode() {
        PowerTopologyScheduler scheduler = scheduler();
        ShipHandle handle = new ShipHandle(PowerTestSupport.SHIP, ShipEpoch.INITIAL);
        scheduler.register(handle);
        scheduler.apply(handle, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(1, 0)));
        scheduler.apply(handle, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(2, 1)));
        scheduler.apply(handle, new PowerGraphMutation.AddEdge(PowerTestSupport.edge(1, 1, 2)));
        scheduler.pumpP4(null);
        scheduler.apply(handle, new PowerGraphMutation.SetNodeDamaged(new PowerNodeId(1L), true));
        scheduler.pumpP4(null);
        assertEquals(
                Optional.of(dev.voidcraft.model.power.PowerIsolationCause.DAMAGED_NODE),
                scheduler.isolationCause(handle.ship(), new PowerNodeId(1L)));
        assertTrue(scheduler.isolationCause(handle.ship(), new PowerNodeId(2L)).isEmpty());
    }

    @Test
    @DisplayName("a faulted async job clears in-flight so the ship can converge")
    void faultedJobDoesNotStickInFlight() {
        PowerTopologyBudgets tiny = new PowerTopologyBudgets(
                "test-output", 1, 50_000_000L, 8_192, 1, 32, 1);
        PowerTopologyScheduler scheduler =
                new PowerTopologyScheduler(tiny, SpanningForestEngine::new);
        ShipHandle handle = new ShipHandle(PowerTestSupport.SHIP, ShipEpoch.INITIAL);
        scheduler.register(handle);
        for (int i = 1; i <= 8; i++) {
            scheduler.apply(handle, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(i, i)));
            if (i > 1) {
                scheduler.apply(handle, new PowerGraphMutation.AddEdge(PowerTestSupport.edge(i - 1, i - 1, i)));
            }
        }
        scheduler.apply(handle, new PowerGraphMutation.RemoveEdge(
                new dev.voidcraft.model.power.PowerEdgeId(4L)));
        InlineJobExecutor executor = new InlineJobExecutor();
        int guard = 0;
        while ((scheduler.dirty(handle.ship()) || scheduler.hasInFlight(handle.ship()))
                && guard++ < 64) {
            scheduler.pumpP4(executor);
        }
        assertTrue(guard < 64, "faulted async job prevented convergence");
        assertFalse(scheduler.hasInFlight(handle.ship()));
        assertFalse(scheduler.dirty(handle.ship()));
    }

    @Test
    @DisplayName("P4 defers an oversized graph without copying it into a snapshot job")
    void oversizedLiveGraphStaysDirty() {
        PowerTopologyBudgets tiny = new PowerTopologyBudgets(
                "test-input", 1, 50_000_000L, 4, 4, 32, 8_192);
        PowerTopologyScheduler scheduler =
                new PowerTopologyScheduler(tiny, SpanningForestEngine::new);
        ShipHandle handle = new ShipHandle(PowerTestSupport.SHIP, ShipEpoch.INITIAL);
        scheduler.register(handle);
        for (int i = 1; i <= 6; i++) {
            scheduler.apply(handle, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(i, i)));
        }
        PowerTickResult result = scheduler.pumpP4(null);
        assertEquals(0, result.jobsSubmitted());
        assertTrue(scheduler.dirty(handle.ship()));
        assertTrue(scheduler.graph(handle.ship()).orElseThrow().size() > 4);
    }

    private static PowerTopologyScheduler scheduler() {
        PowerTopologyBudgets budgets = new PowerTopologyBudgets(
                "test-s", 1, 50_000_000L, 8_192, 4_096, 32, 8_192);
        return new PowerTopologyScheduler(budgets, SpanningForestEngine::new);
    }
}
