package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.power.PowerAllocationContract;
import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerNetworkAggregates;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerTopologyFault;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipEpoch;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The Cosco hang (2026-12-29): a warp move fences her (a new incarnation) and resumes her where she is put, and none of
 * her blocks changes; her power networks were all built again from nothing in the tick she resumed (39% of the turn at
 * ENGAGE). What is derived from her graph alone is carried over a fence that changed nothing of it, and equals what a
 * rebuild would make; a fence across which her graph did change, or that cut a rebuild short, still rebuilds.
 */
class PowerFenceCarryTest {

    /** Two networks, one with a generator, a breaker open between them, and a damaged conduit off on its own. */
    private static void build(PowerGraph graph, ConnectivityEngine engine) {
        PowerTestSupport.addNode(graph, engine, PowerTestSupport.node(1, 1, PowerNodeRole.GENERATOR, 400));
        for (int i = 2; i <= 6; i++) {
            PowerTestSupport.addNode(graph, engine, PowerTestSupport.conduit(i, i));
        }
        PowerTestSupport.addNode(graph, engine, PowerTestSupport.node(7, 7, PowerNodeRole.CONSUMER, 100));
        PowerTestSupport.addNode(graph, engine, PowerTestSupport.conduit(8, 8));
        for (int i = 1; i <= 6; i++) {
            PowerTestSupport.addEdge(graph, engine, PowerTestSupport.edge(i, i, i + 1));
        }
        PowerTestSupport.setEnabled(graph, engine, 3, false);
        PowerTestSupport.setDamaged(graph, engine, 8, true);
        PowerTestSupport.drain(engine);
    }

    private static PowerPublishedView fresh(Supplier<ConnectivityEngine> kind, PowerGraph graph) {
        ConnectivityEngine engine = kind.get();
        engine.attach(graph);
        PowerTestSupport.drain(engine);
        return engine.view();
    }

    private static void sameAsRebuild(PowerPublishedView carried, PowerPublishedView rebuilt, String engine) {
        assertEquals(rebuilt.checksum(), carried.checksum(), engine + ": the same networks");
        assertEquals(rebuilt.isolated(), carried.isolated(), engine + ": the same isolation");
        assertEquals(rebuilt.contributions(), carried.contributions(), engine + ": the same contributions");
        assertEquals(rebuilt.members().size(), carried.members().size(), engine);
        for (var network : carried.members().entrySet()) {
            var same = rebuilt.networkOf(network.getValue().get(0)).orElseThrow();
            assertEquals(Set.copyOf(rebuilt.members().get(same)), Set.copyOf(network.getValue()), engine + ": members");
            // A fresh engine numbers its networks afresh; everything but the id must agree.
            var r = rebuilt.aggregates().get(same);
            var expected = new PowerNetworkAggregates(network.getKey(), r.generationCapacity(),
                    r.storageCapacity(), r.consumerDemand(), r.conduitCount(), r.breakerCount(), r.nodeCount(),
                    r.trunkBonusWatts());
            assertEquals(expected, carried.aggregates().get(network.getKey()),
                    engine + ": the same aggregates for the network of " + network.getValue());
        }
    }

    @Test
    @DisplayName("a fence over an unchanged graph carries the index, the same as a rebuild, with no work queued")
    void anUnchangedGraphIsCarried() {
        for (Supplier<ConnectivityEngine> kind : PowerTestSupport.engines()) {
            PowerGraph graph = PowerTestSupport.graph();
            ConnectivityEngine engine = kind.get();
            engine.attach(graph);
            build(graph, engine);
            PowerPublishedView before = engine.view();
            engine.markOwnershipInvalid();
            assertFalse(engine.ownershipValid());
            engine.markOwnershipValid();
            String name = engine.name();
            assertFalse(engine.hasPendingWork(), name + ": nothing is built again");
            PowerPublishedView carried = engine.view();
            assertTrue(carried.ownershipValid(), name);
            assertEquals(before.networkOf(), carried.networkOf(), name + ": even the network ids are kept");
            sameAsRebuild(carried, fresh(kind, graph), name);
        }
    }

    @Test
    @DisplayName("a graph changed across the fence is rebuilt, and the rebuild is right")
    void aGraphChangedWhileFencedIsRebuilt() {
        for (Supplier<ConnectivityEngine> kind : PowerTestSupport.engines()) {
            PowerGraph graph = PowerTestSupport.graph();
            ConnectivityEngine engine = kind.get();
            engine.attach(graph);
            build(graph, engine);
            engine.markOwnershipInvalid();
            PowerTestSupport.setEnabled(graph, engine, 3, true);
            engine.markOwnershipValid();
            assertTrue(engine.hasPendingWork(), engine.name() + ": a changed graph is not carried");
            PowerTestSupport.drain(engine);
            sameAsRebuild(engine.view(), fresh(kind, graph), engine.name());
        }
    }

    @Test
    @DisplayName("a rebuild cut short by the fence is done whole after it")
    void aRebuildInFlightIsNotCarried() {
        for (Supplier<ConnectivityEngine> kind : PowerTestSupport.engines()) {
            PowerGraph graph = PowerTestSupport.graph();
            ConnectivityEngine engine = kind.get();
            engine.attach(graph);
            build(graph, engine);
            // A whole rebuild started and not yet pumped when the fence comes.
            engine.attach(graph);
            assertTrue(engine.hasPendingWork(), engine.name());
            engine.markOwnershipInvalid();
            engine.markOwnershipValid();
            assertTrue(engine.hasPendingWork(), engine.name() + ": half-built is not carried");
            PowerTestSupport.drain(engine);
            sameAsRebuild(engine.view(), fresh(kind, graph), engine.name());
        }
    }

    @Test
    @DisplayName("an attach during the fence is not carried")
    void anAttachIsNotCarried() {
        for (Supplier<ConnectivityEngine> kind : PowerTestSupport.engines()) {
            PowerGraph graph = PowerTestSupport.graph();
            ConnectivityEngine engine = kind.get();
            engine.attach(graph);
            build(graph, engine);
            engine.markOwnershipInvalid();
            engine.attach(graph);
            engine.markOwnershipValid();
            assertTrue(engine.hasPendingWork(), engine.name() + ": a cleared index is not carried");
            PowerTestSupport.drain(engine);
            sameAsRebuild(engine.view(), fresh(kind, graph), engine.name());
        }
    }

    private static PowerTopologyScheduler scheduler() {
        PowerTopologyBudgets budgets = new PowerTopologyBudgets(
                "test-s", 1, 50_000_000L, 8_192, 4_096, 32, 8_192);
        return new PowerTopologyScheduler(budgets, SpanningForestEngine::new);
    }

    @Test
    @DisplayName("P4 does no work for her after a fence that changed nothing; her old handle is still refused")
    void theSchedulerRepublishesNothingAndRefusesTheOldHandle() {
        PowerTopologyScheduler scheduler = scheduler();
        ShipHandle old = new ShipHandle(PowerTestSupport.SHIP, ShipEpoch.INITIAL);
        assertTrue(scheduler.register(old));
        for (int i = 1; i <= 4; i++) {
            scheduler.apply(old, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(i, i)));
        }
        for (int i = 1; i < 4; i++) {
            scheduler.apply(old, new PowerGraphMutation.AddEdge(PowerTestSupport.edge(i, i, i + 1)));
        }
        scheduler.pumpP4(null);
        PowerPublishedView before = scheduler.published(old.ship()).orElseThrow();
        // What PowerNetworkSystem does as a warp move fences her and resumes her.
        scheduler.bumpEpoch(old.ship());
        ShipHandle fenced = new ShipHandle(old.ship(), old.epoch().next());
        scheduler.markOwnershipInvalid(fenced);
        assertFalse(PowerAllocationContract.solvable(scheduler.published(old.ship()).orElseThrow()),
                "nothing is solved for her while she is fenced");
        scheduler.markOwnershipValid(fenced);
        assertFalse(scheduler.dirty(old.ship()), "nothing to do: her graph is what it was");
        PowerTickResult tick = scheduler.pumpP4(null);
        assertEquals(0, tick.syncVisits(), "no node visited");
        assertEquals(0, tick.examinedDirty());
        PowerPublishedView after = scheduler.published(old.ship()).orElseThrow();
        assertTrue(PowerAllocationContract.solvable(after));
        assertEquals(before.networkOf(), after.networkOf());
        assertEquals(before.topologyVersion(), after.topologyVersion());
        assertEquals(Optional.of(PowerTopologyFault.EPOCH_MISMATCH),
                scheduler.apply(old, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(9, 9))),
                "the incarnation before the move is refused, as ever");
        assertEquals(Optional.empty(),
                scheduler.apply(fenced, new PowerGraphMutation.AddNode(PowerTestSupport.conduit(9, 9))));
        assertTrue(scheduler.dirty(old.ship()), "a real change after it is solved as ever");
    }
}
