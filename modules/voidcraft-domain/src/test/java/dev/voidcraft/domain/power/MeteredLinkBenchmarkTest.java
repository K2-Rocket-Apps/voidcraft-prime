package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerAllocator;
import dev.voidcraft.model.power.PowerDeliveryLimits;
import dev.voidcraft.model.power.PowerEdge;
import dev.voidcraft.model.power.PowerEdgeId;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerRating;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #33 section 9: the rated-link work is proportional to rated links, not to the ship.
 *
 * <p>Two different things are bounded by two different quantities, and conflating them would
 * overstate this. <b>Publishing</b> the decomposition is one bridge search and one segment walk
 * over each affected network: proportional to that network, the same order as building the view
 * that carries it, and measured at two chain lengths below so the reader can see it grow. What is
 * bounded by the number of rated links is the number of <b>segments</b> — one cable in a
 * 1,500-link chain yields two, though every link in a chain is a bridge — and that is what bounds
 * the allocator's per-demand walk, whatever the run's length. A ship with no under-rated link is
 * not decomposed at all: the edge scan finds nothing metered and returns
 * {@link PowerDeliveryLimits#none()} without walking connectivity.
 *
 * <p>Wall-clock here is instrument mode on whatever host runs the suite and is reported, not
 * asserted against an ADR-0003 budget; the ceiling is only a stall guard. Every timing is a
 * nearest-rank percentile over {@value #SAMPLES} measured repeats after {@value #WARMUP} warm-up
 * repeats, and the metered and unmetered runs are measured in the same method against the same
 * warmed code, because a first-run comparison between two fixtures measures JIT rather than work
 * — the mistake ADR-0012 already calls out.
 */
class MeteredLinkBenchmarkTest {

    private static final long CEILING_NS = TimeUnit.SECONDS.toNanos(8);
    private static final int RUN = 1_500;

    /** Repeats measured for each percentile. */
    private static final int SAMPLES = 31;

    /** Repeats run before measuring, so the comparison is not of JIT states. */
    private static final int WARMUP = 20;

    @Test
    @DisplayName("publishing the decomposition grows with the network it decomposes")
    void publishingTheDecompositionGrowsWithTheNetwork() {
        Harness small = chain(RUN / 4, RUN / 8);
        Harness large = chain(RUN, RUN / 2);
        for (int repeat = 0; repeat < WARMUP; repeat++) {
            small.engine.view();
            large.engine.view();
        }
        long[] smallNs = new long[SAMPLES];
        long[] largeNs = new long[SAMPLES];
        for (int repeat = 0; repeat < SAMPLES; repeat++) {
            smallNs[repeat] = measure(small);
            largeNs[repeat] = measure(large);
        }

        System.out.println("issue-33 publish-scaling"
                + " nodes=" + (RUN / 4) + " p50Ns=" + percentile(smallNs, 50)
                + " nodes=" + RUN + " p50Ns=" + percentile(largeNs, 50));

        assertEquals(1, small.engine.view().delivery().links().size());
        assertEquals(1, large.engine.view().delivery().links().size(),
                "the same single rated link at both sizes; what differs is the network walked");
        assertEquals(
                2L,
                large.engine.view().delivery().segmentOf().values().stream().distinct().count(),
                "the segment count is what the rated-link budget bounds, and it does not grow");
    }

    @Test
    @DisplayName("a 1,500-node run with one cable costs more to publish than one without")
    void theDecompositionIsProportionalToRatedLinksNotToTheShip() {
        Harness unmetered = chain(RUN, -1);
        Harness metered = chain(RUN, RUN / 2);
        for (int repeat = 0; repeat < WARMUP; repeat++) {
            unmetered.engine.view();
            metered.engine.view();
        }
        long[] withoutCable = new long[SAMPLES];
        long[] withCable = new long[SAMPLES];
        for (int repeat = 0; repeat < SAMPLES; repeat++) {
            withoutCable[repeat] = measure(unmetered);
            withCable[repeat] = measure(metered);
        }

        PowerPublishedView plain = unmetered.engine.view();
        PowerPublishedView cabled = metered.engine.view();
        long segments = cabled.delivery().segmentOf().values().stream().distinct().count();
        System.out.println("issue-33 publish-decomposition nodes=" + RUN
                + " unmeteredCutLinks=" + plain.delivery().links().size()
                + " meteredCutLinks=" + cabled.delivery().links().size()
                + " segments=" + segments
                + " unmeteredP50Ns=" + percentile(withoutCable, 50)
                + " unmeteredP95Ns=" + percentile(withoutCable, 95)
                + " meteredP50Ns=" + percentile(withCable, 50)
                + " meteredP95Ns=" + percentile(withCable, 95));

        assertEquals(PowerDeliveryLimits.none(), plain.delivery(),
                "a ship with no under-rated link must not be decomposed at all");
        assertEquals(1, cabled.delivery().links().size(),
                "only the under-rated link is published, though every link in a chain is a bridge");
        assertEquals(2L, segments, "1,500 bridges, one of them metered, is two segments");
        assertTrue(percentile(withCable, 50) < CEILING_NS, "metered publish stalled");
    }

    @Test
    @DisplayName("solving a segmented run stays bounded with a consumer on every other cell")
    void solvingASegmentedRunIsBounded() {
        PowerPublishedView segmented = chain(RUN, RUN / 2).engine.view();
        PowerPublishedView plain = chain(RUN, -1).engine.view();
        assertEquals(1, segmented.delivery().links().size());
        for (int repeat = 0; repeat < WARMUP; repeat++) {
            PowerAllocator.allocate(segmented, Map.of(), Map.of(), Map.of(), List.of());
            PowerAllocator.allocate(plain, Map.of(), Map.of(), Map.of(), List.of());
        }
        long[] segmentedNs = new long[SAMPLES];
        long[] pooledNs = new long[SAMPLES];
        for (int repeat = 0; repeat < SAMPLES; repeat++) {
            segmentedNs[repeat] = solve(segmented);
            pooledNs[repeat] = solve(plain);
        }

        PowerAllocationView allocated =
                PowerAllocator.allocate(segmented, Map.of(), Map.of(), Map.of(), List.of());
        System.out.println("issue-33 segmented-solve nodes=" + RUN
                + " consumers=" + allocated.consumers().size()
                + " segments=2"
                + " pooledP50Ns=" + percentile(pooledNs, 50)
                + " segmentedP50Ns=" + percentile(segmentedNs, 50)
                + " segmentedP95Ns=" + percentile(segmentedNs, 95));

        assertTrue(allocated.conserves());
        assertTrue(percentile(segmentedNs, 50) < CEILING_NS, "segmented solve stalled");
    }

    private static long measure(Harness harness) {
        long start = System.nanoTime();
        PowerPublishedView view = harness.engine.view();
        long ns = System.nanoTime() - start;
        if (view == null) {
            throw new IllegalStateException("a published view is never null");
        }
        return ns;
    }

    private static long solve(PowerPublishedView view) {
        long start = System.nanoTime();
        PowerAllocationView allocated =
                PowerAllocator.allocate(view, Map.of(), Map.of(), Map.of(), List.of());
        long ns = System.nanoTime() - start;
        if (!allocated.conserves()) {
            throw new IllegalStateException("a benchmarked solve must still conserve");
        }
        return ns;
    }

    /** Nearest-rank percentile, the same convention ADR-0012's measurements use. */
    private static long percentile(long[] samples, int rank) {
        long[] sorted = samples.clone();
        java.util.Arrays.sort(sorted);
        int at = (int) Math.ceil(rank / 100.0 * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(sorted.length - 1, at))];
    }

    /**
     * A generator, then a straight run of conduits with a consumer every other cell.
     *
     * @param nodes total nodes in the run
     * @param cableAt index of the link rated below standard, or negative for none
     */
    private static Harness chain(int nodes, int cableAt) {
        PowerGraph graph = PowerTestSupport.graph();
        SpanningForestEngine engine = new SpanningForestEngine();
        engine.attach(graph);
        PowerTestSupport.addNode(graph, engine, PowerTestSupport.node(1L, 0, PowerNodeRole.GENERATOR, 4_096));
        for (int index = 2; index <= nodes; index++) {
            PowerNodeRole role = index % 2 == 0 ? PowerNodeRole.CONDUIT : PowerNodeRole.CONSUMER;
            int declared = role == PowerNodeRole.CONSUMER ? 8 : 0;
            PowerTestSupport.addNode(graph, engine, PowerTestSupport.node(index, index, role, declared));
        }
        for (int index = 1; index < nodes; index++) {
            int capacity = index == cableAt ? 4 : PowerRating.STANDARD_LINK_CAPACITY;
            PowerTestSupport.addEdge(graph, engine, new PowerEdge(
                    new PowerEdgeId(index),
                    new PowerNodeId(index),
                    new PowerNodeId(index + 1),
                    capacity,
                    true,
                    false));
        }
        PowerTestSupport.drain(engine);
        return new Harness(graph, engine);
    }

    private record Harness(PowerGraph graph, SpanningForestEngine engine) {
    }
}
