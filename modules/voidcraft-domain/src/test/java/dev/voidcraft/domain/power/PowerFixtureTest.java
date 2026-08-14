package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.power.PowerChecksum;
import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerNodeId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PowerFixtureTest {

    @Test
    @DisplayName("a long loop stays one network until a second cut splits it")
    void longLoopSplit() {
        for (Supplier<ConnectivityEngine> factory : PowerTestSupport.engines()) {
            PowerGraph graph = PowerTestSupport.graph();
            ConnectivityEngine engine = factory.get();
            engine.attach(graph);
            PowerTestSupport.ring(graph, engine, 128);
            assertEquals(1, engine.view().members().size());
            PowerTestSupport.removeEdge(graph, engine, 128);
            PowerTestSupport.drain(engine);
            assertEquals(1, engine.view().members().size());
            PowerTestSupport.removeEdge(graph, engine, 64);
            PowerTestSupport.drain(engine);
            assertEquals(2, engine.view().members().size(), engine.name());
        }
    }

    @Test
    @DisplayName("checkerboard edge toggles match across algorithms")
    void checkerboardToggles() {
        List<PowerChecksum> checksums = new ArrayList<>();
        for (Supplier<ConnectivityEngine> factory : PowerTestSupport.engines()) {
            PowerGraph graph = PowerTestSupport.graph();
            ConnectivityEngine engine = factory.get();
            engine.attach(graph);
            int n = 8;
            for (int i = 1; i <= n * n; i++) {
                PowerTestSupport.addNode(graph, engine, PowerTestSupport.conduit(i, i));
            }
            long edge = 1L;
            List<Long> toggled = new ArrayList<>();
            for (int z = 0; z < n; z++) {
                for (int x = 0; x < n; x++) {
                    int id = z * n + x + 1;
                    if (x + 1 < n) {
                        PowerTestSupport.addEdge(graph, engine, PowerTestSupport.edge(edge, id, id + 1));
                        if (((x + z) & 1) == 0) {
                            toggled.add(edge);
                        }
                        edge++;
                    }
                    if (z + 1 < n) {
                        PowerTestSupport.addEdge(
                                graph, engine, PowerTestSupport.edge(edge, id, id + n));
                        if (((x + z) & 1) == 0) {
                            toggled.add(edge);
                        }
                        edge++;
                    }
                }
            }
            PowerTestSupport.drain(engine);
            for (Long id : toggled) {
                PowerTestSupport.setEnabled(graph, engine, id, false);
            }
            PowerTestSupport.drain(engine);
            checksums.add(engine.checksum());
        }
        assertEquals(checksums.get(0), checksums.get(1));
        assertEquals(checksums.get(0), checksums.get(2));
    }

    @Test
    @DisplayName("burst damage of one clique isolates it without touching the other")
    void burstDamage() {
        PowerGraph graph = PowerTestSupport.graph();
        ConnectivityEngine engine = new SpanningForestEngine();
        engine.attach(graph);
        long bridge = PowerTestSupport.bridge(graph, engine, 8);
        engine.resetVisitCount();
        PowerTestSupport.removeEdge(graph, engine, bridge);
        for (int i = 1; i <= 8; i++) {
            PowerTestSupport.setDamaged(graph, engine, i, true);
        }
        PowerTestSupport.drain(engine);
        assertTrue(engine.view().networkOf(new PowerNodeId(1L)).isEmpty());
        assertTrue(engine.view().networkOf(new PowerNodeId(9L)).isPresent());
        assertEquals(1, engine.view().members().size());
    }

    @Test
    @DisplayName("idle pump after convergence does no visits")
    void idleDoesNoWork() {
        PowerGraph graph = PowerTestSupport.graph();
        ConnectivityEngine engine = new SpanningForestEngine();
        engine.attach(graph);
        PowerTestSupport.ring(graph, engine, 32);
        engine.resetVisitCount();
        assertEquals(0, engine.pump(1024));
        assertEquals(0, engine.visitCount());
        graph.apply(new PowerGraphMutation.SetEdgeCapacity(
                graph.edges().get(0).id(), graph.edges().get(0).capacity()));
        engine.onMutations(List.of(new PowerGraphMutation.SetEdgeCapacity(
                graph.edges().get(0).id(), graph.edges().get(0).capacity())));
        engine.drain(1024);
        assertEquals(0, engine.visitCount());
    }

    @Test
    @DisplayName("repairing a damaged node restores the oracle partition")
    void repairMatchesOracle() {
        PowerGraph graph = PowerTestSupport.graph();
        ConnectivityEngine engine = new SpanningForestEngine();
        ConnectivityEngine oracle = new FullRebuildOracle();
        engine.attach(graph);
        PowerGraph oracleGraph = PowerTestSupport.graph();
        oracle.attach(oracleGraph);
        PowerTestSupport.ring(graph, engine, 16);
        PowerTestSupport.ring(oracleGraph, oracle, 16);
        PowerTestSupport.setDamaged(graph, engine, 4, true);
        PowerTestSupport.setDamaged(oracleGraph, oracle, 4, true);
        PowerTestSupport.drain(engine);
        PowerTestSupport.drain(oracle);
        assertEquals(oracle.checksum(), engine.checksum());
        PowerTestSupport.setDamaged(graph, engine, 4, false);
        PowerTestSupport.setDamaged(oracleGraph, oracle, 4, false);
        PowerTestSupport.drain(engine);
        PowerTestSupport.drain(oracle);
        assertEquals(oracle.checksum(), engine.checksum());
        assertEquals(1, engine.view().members().size());
    }
}
