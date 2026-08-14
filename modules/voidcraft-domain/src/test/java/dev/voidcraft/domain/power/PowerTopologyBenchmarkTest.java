package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PowerTopologyBenchmarkTest {

    private static final long CEILING_NS = TimeUnit.SECONDS.toNanos(8);

    @Test
    @DisplayName("localized bridge cut is cheaper on spanning forest than full rebuild")
    void localizedEditBeatsFullRebuild() {
        int size = 16;
        Harness forest = prepareSplitWithSpare(new SpanningForestEngine(), size);
        Harness affected = prepareSplitWithSpare(new AffectedNetworkEngine(), size);
        Harness oracle = prepareSplitWithSpare(new FullRebuildOracle(), size);
        long bridge = forest.bridgeId;

        forest.engine.resetVisitCount();
        affected.engine.resetVisitCount();
        oracle.engine.resetVisitCount();

        long forestNs = cutAndMeasure(forest, bridge);
        long affectedNs = cutAndMeasure(affected, bridge);
        long oracleNs = cutAndMeasure(oracle, bridge);

        int forestVisits = forest.engine.visitCount();
        int affectedVisits = affected.engine.visitCount();
        int oracleVisits = oracle.engine.visitCount();

        System.out.println("issue-14 localized-bridge-plus-spare size=" + size
                + " forestVisits=" + forestVisits
                + " affectedVisits=" + affectedVisits
                + " oracleVisits=" + oracleVisits
                + " forestNs=" + forestNs
                + " affectedNs=" + affectedNs
                + " oracleNs=" + oracleNs);

        assertTrue(forestVisits < oracleVisits,
                "forest visits " + forestVisits + " oracle " + oracleVisits);
        assertTrue(affectedVisits <= oracleVisits,
                "affected visits " + affectedVisits + " oracle " + oracleVisits);
        assertTrue(forestNs < CEILING_NS, "forest " + forestNs);
        assertTrue(affectedNs < CEILING_NS, "affected " + affectedNs);
        assertTrue(oracleNs < CEILING_NS, "oracle " + oracleNs);
        assertEquals(forest.engine.checksum(), oracle.engine.checksum());
        assertEquals(affected.engine.checksum(), oracle.engine.checksum());
    }

    @Test
    @DisplayName("steady-state idle cost is zero visits on a capital-sized ring")
    void idleCapitalRing() {
        PowerGraph graph = PowerTestSupport.graph();
        ConnectivityEngine engine = new SpanningForestEngine();
        engine.attach(graph);
        PowerTestSupport.ring(graph, engine, 1_500);
        engine.resetVisitCount();
        long start = System.nanoTime();
        for (int i = 0; i < 10_000; i++) {
            engine.pump(65_536);
        }
        long elapsed = System.nanoTime() - start;
        assertEquals(0, engine.visitCount());
        assertTrue(elapsed < CEILING_NS, "idle 10k pumps " + elapsed + " ns");
        System.out.println("issue-14 idle-capital-ring pumps=10000 ns=" + elapsed);
    }

    @Test
    @DisplayName("nearest-rank percentiles of a localized cut stay inside the visit bound")
    void localizedCutPercentiles() {
        int size = 12;
        PowerGraph graph = PowerTestSupport.graph();
        ConnectivityEngine engine = new SpanningForestEngine();
        engine.attach(graph);
        long bridge = PowerTestSupport.bridge(graph, engine, size);
        int start = size * 2 + 1;
        for (int i = 0; i < 48; i++) {
            PowerTestSupport.addNode(graph, engine, PowerTestSupport.conduit(start + i, start + i));
        }
        for (int i = 0; i < 47; i++) {
            PowerTestSupport.addEdge(
                    graph, engine, PowerTestSupport.edge(20_000L + i, start + i, start + i + 1));
        }
        PowerTestSupport.drain(engine);
        long[] samples = new long[31];
        int[] visits = new int[31];
        for (int i = 0; i < samples.length; i++) {
            engine.resetVisitCount();
            long begin = System.nanoTime();
            PowerTestSupport.removeEdge(graph, engine, bridge);
            PowerTestSupport.drain(engine);
            samples[i] = System.nanoTime() - begin;
            visits[i] = engine.visitCount();
            PowerTestSupport.addEdge(
                    graph, engine, PowerTestSupport.edge(bridge, 1, size + 1));
            PowerTestSupport.drain(engine);
        }
        java.util.Arrays.sort(samples);
        java.util.Arrays.sort(visits);
        long p50 = nearestRank(samples, 50);
        long p95 = nearestRank(samples, 95);
        long p99 = nearestRank(samples, 99);
        System.out.println("issue-14 localized-cut-percentiles n=31"
                + " visitP50=" + nearestRank(toLong(visits), 50)
                + " visitP95=" + nearestRank(toLong(visits), 95)
                + " visitP99=" + nearestRank(toLong(visits), 99)
                + " nsP50=" + p50
                + " nsP95=" + p95
                + " nsP99=" + p99);
        assertTrue(p99 < CEILING_NS, "p99 " + p99);
        assertTrue(nearestRank(toLong(visits), 99) < 1_000);
    }

    @Test
    @DisplayName("persisted graph bytes stay proportional to nodes and edges, not to a block scan")
    void persistedBytesScaleWithGraph() {
        int[] sizes = {150, 1_500};
        for (int n : sizes) {
            PowerGraph graph = PowerTestSupport.graph();
            ConnectivityEngine engine = new SpanningForestEngine();
            engine.attach(graph);
            PowerTestSupport.ring(graph, engine, n);
            byte[] encoded = PowerGraphCodec.encode(graph);
            double bytesPerElement = encoded.length / (double) (graph.nodeCount() + graph.edgeCount());
            System.out.println("issue-14 persist-bytes n=" + n
                    + " nodes=" + graph.nodeCount()
                    + " edges=" + graph.edgeCount()
                    + " bytes=" + encoded.length
                    + " bytesPerElement=" + String.format(java.util.Locale.ROOT, "%.1f", bytesPerElement));
            assertTrue(encoded.length > n);
            assertTrue(bytesPerElement < 80.0, "bytes/element " + bytesPerElement);
        }
    }

    @Test
    @DisplayName("async job elapsed time is recorded as CPU including worker work")
    void asyncElapsedIsMeasured() {
        PowerGraph graph = PowerTestSupport.graph();
        ConnectivityEngine engine = new SpanningForestEngine();
        engine.attach(graph);
        PowerTestSupport.ring(graph, engine, 64);
        PowerTopologyJob job = new PowerTopologyJob(
                new dev.voidcraft.model.power.PowerJobStalenessKey(
                        PowerTestSupport.SHIP,
                        dev.voidcraft.model.ship.ShipEpoch.INITIAL,
                        graph.snapshot().topologyVersion()),
                graph.snapshot(),
                "spanning-forest",
                8_192,
                4_096,
                java.util.concurrent.TimeUnit.SECONDS.toNanos(2));
        job.run();
        assertTrue(job.result().isPresent());
        assertTrue(job.elapsedNanos() > 0L);
        System.out.println("issue-14 async-cpu ns=" + job.elapsedNanos());
    }

    @Test
    @DisplayName("a worst-case tree-edge split costs the damaged network, not the whole ship")
    void worstCaseSplitStaysInsideTheDamagedNetwork() {
        int clique = 20;
        Harness forest = prepareSplitWithSpare(new SpanningForestEngine(), clique);
        Harness oracle = prepareSplitWithSpare(new FullRebuildOracle(), clique);
        forest.engine.resetVisitCount();
        oracle.engine.resetVisitCount();
        PowerTestSupport.removeEdge(forest.graph, forest.engine, forest.bridgeId);
        PowerTestSupport.removeEdge(oracle.graph, oracle.engine, oracle.bridgeId);
        PowerTestSupport.drain(forest.engine);
        PowerTestSupport.drain(oracle.engine);
        int forestVisits = forest.engine.visitCount();
        int oracleVisits = oracle.engine.visitCount();
        int damagedNetwork = clique * 2;
        System.out.println("issue-14 worst-case-split clique=" + clique
                + " damagedNetwork=" + damagedNetwork
                + " forestVisits=" + forestVisits
                + " oracleVisits=" + oracleVisits);
        assertTrue(forestVisits <= damagedNetwork + 4,
                "forest visits " + forestVisits + " damaged " + damagedNetwork);
        assertTrue(oracleVisits >= forestVisits, "oracle " + oracleVisits + " forest " + forestVisits);
        assertEquals(forest.engine.checksum(), oracle.engine.checksum());
    }

    private static long[] toLong(int[] values) {
        long[] copy = new long[values.length];
        for (int i = 0; i < values.length; i++) {
            copy[i] = values[i];
        }
        return copy;
    }

    private static long nearestRank(long[] sorted, int percentile) {
        int rank = (int) Math.ceil(percentile / 100.0 * sorted.length);
        if (rank < 1) {
            rank = 1;
        }
        if (rank > sorted.length) {
            rank = sorted.length;
        }
        return sorted[rank - 1];
    }

    private static Harness prepareSplitWithSpare(ConnectivityEngine engine, int size) {
        PowerGraph graph = PowerTestSupport.graph();
        engine.attach(graph);
        long bridge = PowerTestSupport.bridge(graph, engine, size);
        int start = size * 2 + 1;
        for (int i = 0; i < 64; i++) {
            PowerTestSupport.addNode(graph, engine, PowerTestSupport.conduit(start + i, start + i));
        }
        for (int i = 0; i < 63; i++) {
            PowerTestSupport.addEdge(
                    graph,
                    engine,
                    PowerTestSupport.edge(10_000L + i, start + i, start + i + 1));
        }
        PowerTestSupport.drain(engine);
        return new Harness(graph, engine, bridge);
    }

    private static long cutAndMeasure(Harness harness, long bridge) {
        long start = System.nanoTime();
        PowerTestSupport.removeEdge(harness.graph, harness.engine, bridge);
        PowerTestSupport.drain(harness.engine);
        return System.nanoTime() - start;
    }

    private static final class Harness {
        private final PowerGraph graph;
        private final ConnectivityEngine engine;
        private final long bridgeId;

        private Harness(PowerGraph graph, ConnectivityEngine engine, long bridgeId) {
            this.graph = graph;
            this.engine = engine;
            this.bridgeId = bridgeId;
        }
    }
}
