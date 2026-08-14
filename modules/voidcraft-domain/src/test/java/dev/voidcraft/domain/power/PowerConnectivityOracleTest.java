package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.power.PowerChecksum;
import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PowerConnectivityOracleTest {

    @Test
    @DisplayName("incremental engines match the full-rebuild oracle on a randomized edit stream")
    void randomizedEditsMatchOracle() {
        Random random = new Random(14L);
        List<Harness> harnesses = new ArrayList<>();
        for (Supplier<ConnectivityEngine> factory : PowerTestSupport.engines()) {
            harnesses.add(Harness.create(factory));
        }
        for (int step = 0; step < 400; step++) {
            PowerGraphMutation mutation = randomMutation(random, harnesses.get(0).graph, step);
            for (Harness harness : harnesses) {
                PowerMutationPreview.apply(harness.graph, harness.engine, copy(mutation, harness.graph));
            }
            if (step % 7 == 0) {
                PowerChecksum expected = null;
                for (Harness harness : harnesses) {
                    harness.engine.drain(13);
                    if (expected == null) {
                        expected = harness.engine.checksum();
                    } else {
                        assertEquals(expected, harness.engine.checksum(), harness.engine.name() + " at " + step);
                    }
                }
            }
        }
        PowerChecksum oracle = null;
        for (Harness harness : harnesses) {
            PowerTestSupport.drain(harness.engine);
            if (oracle == null) {
                oracle = harness.engine.checksum();
            } else {
                assertEquals(oracle, harness.engine.checksum(), harness.engine.name());
            }
        }
        assertTrue(oracle.fingerprint().length() > 0);
    }

    @Test
    @DisplayName("a tiny visit budget still converges to the oracle")
    void tinyBudgetConverges() {
        Harness forest = Harness.create(SpanningForestEngine::new);
        Harness oracle = Harness.create(FullRebuildOracle::new);
        PowerTestSupport.ring(forest.graph, forest.engine, 40);
        PowerTestSupport.ring(oracle.graph, oracle.engine, 40);
        forest.engine.resetVisitCount();
        oracle.engine.resetVisitCount();
        PowerTestSupport.removeEdge(forest.graph, forest.engine, 1);
        PowerTestSupport.removeEdge(oracle.graph, oracle.engine, 1);
        int guard = 0;
        while (forest.engine.hasPendingWork() || oracle.engine.hasPendingWork()) {
            forest.engine.pump(3);
            oracle.engine.pump(3);
            assertTrue(++guard < 10_000);
        }
        assertEquals(oracle.engine.checksum(), forest.engine.checksum());
    }

    @Test
    @DisplayName("a mutation arriving during a bounded rebuild still converges to the oracle")
    void mutationDuringRebuildKeepsOracleMatch() {
        Harness forest = Harness.create(SpanningForestEngine::new);
        Harness affected = Harness.create(AffectedNetworkEngine::new);
        Harness oracle = Harness.create(FullRebuildOracle::new);
        long bridge = PowerTestSupport.bridge(forest.graph, forest.engine, 10);
        PowerTestSupport.bridge(affected.graph, affected.engine, 10);
        PowerTestSupport.bridge(oracle.graph, oracle.engine, 10);
        PowerTestSupport.removeEdge(forest.graph, forest.engine, bridge);
        PowerTestSupport.removeEdge(affected.graph, affected.engine, bridge);
        PowerTestSupport.removeEdge(oracle.graph, oracle.engine, bridge);
        forest.engine.pump(2);
        affected.engine.pump(2);
        oracle.engine.pump(2);
        assertTrue(forest.engine.hasPendingWork());
        PowerTestSupport.addNode(forest.graph, forest.engine, PowerTestSupport.conduit(100, 100));
        PowerTestSupport.addNode(affected.graph, affected.engine, PowerTestSupport.conduit(100, 100));
        PowerTestSupport.addNode(oracle.graph, oracle.engine, PowerTestSupport.conduit(100, 100));
        PowerTestSupport.drain(forest.engine);
        PowerTestSupport.drain(affected.engine);
        PowerTestSupport.drain(oracle.engine);
        assertEquals(oracle.engine.checksum(), forest.engine.checksum());
        assertEquals(oracle.engine.checksum(), affected.engine.checksum());
    }

    @Test
    @DisplayName("starting a rebuild only enqueues seeds; visits happen inside pump")
    void rebuildDoesNotWalkOnMutation() {
        SpanningForestEngine engine = new SpanningForestEngine();
        PowerGraph graph = PowerTestSupport.graph();
        engine.attach(graph);
        long bridge = PowerTestSupport.bridge(graph, engine, 12);
        engine.resetVisitCount();
        PowerTestSupport.removeEdge(graph, engine, bridge);
        assertTrue(engine.hasPendingWork());
        assertEquals(0, engine.pendingScopeSize());
        assertEquals(0, engine.visitCount());
        int first = engine.pump(1);
        assertEquals(1, first);
        assertEquals(1, engine.visitCount());
        assertTrue(engine.pendingScopeSize() >= 1);
        int guard = 0;
        while (engine.hasPendingWork()) {
            int used = engine.pump(1);
            assertTrue(used <= 1, "pump(1) used " + used);
            assertTrue(++guard < 10_000);
        }
        assertEquals(2, engine.view().members().size());
    }

    @Test
    @DisplayName("splitting a bridge keeps the majority network id")
    void majorityKeepsNetworkId() {
        Harness harness = Harness.create(SpanningForestEngine::new);
        int large = 8;
        int small = 3;
        for (int i = 1; i <= large + small; i++) {
            PowerTestSupport.addNode(harness.graph, harness.engine, PowerTestSupport.conduit(i, i));
        }
        long edgeId = 1L;
        for (int i = 1; i <= large; i++) {
            for (int j = i + 1; j <= large; j++) {
                PowerTestSupport.addEdge(harness.graph, harness.engine, PowerTestSupport.edge(edgeId++, i, j));
            }
        }
        for (int i = large + 1; i <= large + small; i++) {
            for (int j = i + 1; j <= large + small; j++) {
                PowerTestSupport.addEdge(harness.graph, harness.engine, PowerTestSupport.edge(edgeId++, i, j));
            }
        }
        long bridge = edgeId;
        PowerTestSupport.addEdge(harness.graph, harness.engine, PowerTestSupport.edge(bridge, 1, large + 1));
        PowerTestSupport.drain(harness.engine);
        Optional<PowerNetworkId> before =
                harness.engine.view().networkOf(new PowerNodeId(1L));
        PowerTestSupport.removeEdge(harness.graph, harness.engine, bridge);
        PowerTestSupport.drain(harness.engine);
        Optional<PowerNetworkId> left = harness.engine.view().networkOf(new PowerNodeId(1L));
        Optional<PowerNetworkId> right = harness.engine.view().networkOf(new PowerNodeId(large + 1L));
        assertTrue(left.isPresent());
        assertTrue(right.isPresent());
        assertNotEquals(left, right);
        assertEquals(before, left);
        assertEquals(2, harness.engine.view().members().size());
        assertEquals(large, harness.engine.view().members().get(left.orElseThrow()).size());
        assertEquals(small, harness.engine.view().members().get(right.orElseThrow()).size());
    }

    private static PowerGraphMutation randomMutation(Random random, PowerGraph graph, int step) {
        int roll = random.nextInt(12);
        int n = Math.max(1, graph.nodeCount());
        if (graph.nodeCount() < 48 && (roll < 3 || graph.nodeCount() < 4)) {
            long id = graph.peekNextNodeId().value();
            return new PowerGraphMutation.AddNode(PowerTestSupport.conduit(id, (int) id));
        }
        if (roll == 3 && graph.edgeCount() < 80 && graph.nodeCount() >= 2) {
            long a = 1L + random.nextInt(n);
            long b = 1L + random.nextInt(n);
            if (a == b) {
                b = a == n ? 1 : a + 1;
            }
            if (graph.node(new PowerNodeId(a)).isEmpty() || graph.node(new PowerNodeId(b)).isEmpty()) {
                return new PowerGraphMutation.AddNode(
                        PowerTestSupport.conduit(graph.peekNextNodeId().value(), step));
            }
            return new PowerGraphMutation.AddEdge(
                    PowerTestSupport.edge(graph.peekNextEdgeId().value(), a, b));
        }
        if (roll == 4 && graph.edgeCount() > 0) {
            var edge = graph.edges().get(random.nextInt(graph.edgeCount()));
            return new PowerGraphMutation.SetEdgeEnabled(edge.id(), !edge.enabled());
        }
        if (roll == 5 && graph.nodeCount() > 0) {
            var node = graph.nodes().get(random.nextInt(graph.nodeCount()));
            return new PowerGraphMutation.SetNodeDamaged(node.id(), !node.damaged());
        }
        if (roll == 6 && graph.edgeCount() > 0) {
            var edge = graph.edges().get(random.nextInt(graph.edgeCount()));
            return new PowerGraphMutation.RemoveEdge(edge.id());
        }
        if (roll == 7 && graph.edgeCount() > 0) {
            var edge = graph.edges().get(random.nextInt(graph.edgeCount()));
            return new PowerGraphMutation.SetEdgeDamaged(edge.id(), !edge.damaged());
        }
        if (roll == 8 && graph.edgeCount() > 0) {
            var edge = graph.edges().get(random.nextInt(graph.edgeCount()));
            return new PowerGraphMutation.SetEdgeCapacity(
                    edge.id(), edge.capacity() == 0 ? 10 : 0);
        }
        if (roll == 9 && graph.nodeCount() > 8) {
            var node = graph.nodes().get(random.nextInt(graph.nodeCount()));
            return new PowerGraphMutation.RemoveNode(node.id());
        }
        long id = graph.peekNextNodeId().value();
        return new PowerGraphMutation.AddNode(PowerTestSupport.conduit(id, (int) id));
    }

    private static PowerGraphMutation copy(PowerGraphMutation mutation, PowerGraph target) {
        if (mutation instanceof PowerGraphMutation.AddNode addNode) {
            return new PowerGraphMutation.AddNode(addNode.node().withShip(target.ship()));
        }
        return mutation;
    }

    private static final class Harness {
        private final PowerGraph graph;
        private final ConnectivityEngine engine;

        private Harness(PowerGraph graph, ConnectivityEngine engine) {
            this.graph = graph;
            this.engine = engine;
        }

        private static Harness create(Supplier<ConnectivityEngine> factory) {
            PowerGraph graph = PowerTestSupport.graph();
            ConnectivityEngine engine = factory.get();
            engine.attach(graph);
            return new Harness(graph, engine);
        }
    }
}
