package dev.voidcraft.bootstrap.cascade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.time.TickStamp;
import java.util.Arrays;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Instrument-mode measurements for Issue #31's vertical slice.
 *
 * <p><b>These are not ADR-0003 budget claims.</b> ADR-0003 D6 reserves absolute tick, memory,
 * network, and save budgets for a registered {@code ref-server}, and no {@code ref-server} is
 * registered. What is measured here is this host's whole-tick cost for the composed slice, the
 * convergence the cascade actually took, and the bounded-work claims that <em>are</em> checkable
 * without reference hardware — that the ship's cost is proportional to what changed rather than to
 * how big it is, and that nothing in the chain grows without bound after the hit.
 *
 * <p>Each scenario prints an {@code issue-31} evidence line, in the shape Issues #27, #28, and #30
 * established, so the figures sit beside their prerequisites' rather than beside nothing.
 */
class CascadeBudgetBenchmarkTest {

    /** Ticks measured on an undamaged, settled ship. */
    private static final int IDLE_SAMPLES = 400;

    @Test
    @DisplayName("an idle, settled ship costs the same tick after tick and queues no work")
    void anIdleSliceIsFlatAndQueuesNothing() {
        CascadeHarness harness = settled();
        long[] nanos = new long[IDLE_SAMPLES];
        for (int sample = 0; sample < IDLE_SAMPLES; sample++) {
            TickStamp tick = harness.tick();
            long start = System.nanoTime();
            harness.step(tick);
            nanos[sample] = System.nanoTime() - start;
        }

        Percentiles idle = Percentiles.of(nanos);
        System.out.println(String.format(
                Locale.ROOT,
                "issue-31 idle-slice ticks=%d p50ns=%d p95ns=%d p99ns=%d maxns=%d "
                        + "pendingCells=%d compartments=%d activeConnections=%d",
                IDLE_SAMPLES, idle.p50, idle.p95, idle.p99, idle.max,
                harness.atmosphere.pendingCells(harness.ship),
                harness.driver.published(harness.ship).orElseThrow().compartments().size(),
                harness.gas.statuses(harness.ship).size()));

        assertEquals(0L, harness.atmosphere.pendingCells(harness.ship),
                "a settled ship must have no classification backlog at all");
        assertTrue(idle.p99 < idle.p50 * 50 + 1_000_000L,
                "an idle tick must not have a pathological tail: p50=" + idle.p50
                        + " p99=" + idle.p99);
    }

    @Test
    @DisplayName("the cascade converges in a bounded number of ticks and then goes quiet again")
    void theCascadeConvergesAndSettles() {
        CascadeRun run = CascadeRun.armed();
        int convergenceTicks = run.convergenceTicks();

        long[] nanos = new long[100];
        for (int sample = 0; sample < nanos.length; sample++) {
            TickStamp tick = run.harness.tick();
            long start = System.nanoTime();
            run.harness.step(tick);
            nanos[sample] = System.nanoTime() - start;
        }
        Percentiles after = Percentiles.of(nanos);

        System.out.println(String.format(
                Locale.ROOT,
                "issue-31 cascade detonationTick=%d convergenceTicks=%d peakPendingCells=%d "
                        + "breachCells=%d topologyVersions=%d powerVersions=%d afterP50ns=%d "
                        + "afterP95ns=%d afterP99ns=%d",
                run.detonationTick(), convergenceTicks, run.peakPendingCells(),
                run.harness.atmosphere.breachCells(run.harness.ship).size(),
                run.topologyVersionAfter() - run.topologyVersionBefore(),
                run.powerVersionAfter() - run.powerVersionBefore(),
                after.p50, after.p95, after.p99));

        assertTrue(convergenceTicks >= 0,
                "the breach must stop producing classification work within the run");
        assertTrue(convergenceTicks < 64,
                "and must do it promptly, not over hundreds of ticks; took " + convergenceTicks);
        assertEquals(0L, run.harness.atmosphere.pendingCells(run.harness.ship),
                "and the ship must be quiet again afterwards");
    }

    @Test
    @DisplayName("a breach republishes a bounded number of versions, not one per tick forever")
    void versionsDoNotGrowWithoutBound() {
        CascadeRun run = CascadeRun.armed();
        long topologyAfterCascade = run.harness.driver.published(run.harness.ship)
                .orElseThrow().topologyVersion();
        long powerAfterCascade = run.harness.power.published(run.harness.ship)
                .orElseThrow().topologyVersion();

        run.harness.run(200);

        long topologyDrift = run.harness.driver.published(run.harness.ship)
                .orElseThrow().topologyVersion() - topologyAfterCascade;
        long powerDrift = run.harness.power.published(run.harness.ship)
                .orElseThrow().topologyVersion() - powerAfterCascade;
        System.out.println(String.format(
                Locale.ROOT,
                "issue-31 quiescence idleTicks=200 topologyVersionDrift=%d powerVersionDrift=%d",
                topologyDrift, powerDrift));

        assertEquals(0L, topologyDrift,
                "a settled breach must stop republishing the compartment topology");
        assertEquals(0L, powerDrift,
                "and must stop republishing the power graph");
    }

    private static CascadeHarness settled() {
        CascadeHarness harness = new CascadeHarness();
        harness.settle();
        harness.widenDiscoveredConduits();
        harness.installMounts();
        harness.settle();
        harness.flyForward();
        harness.run(20);
        return harness;
    }

    /** Sorted percentile view of a sample set, in the shape Issue #27's benchmarks print. */
    private record Percentiles(long p50, long p95, long p99, long max) {

        static Percentiles of(long[] samples) {
            long[] sorted = Arrays.copyOf(samples, samples.length);
            Arrays.sort(sorted);
            return new Percentiles(
                    at(sorted, 0.50), at(sorted, 0.95), at(sorted, 0.99), sorted[sorted.length - 1]);
        }

        private static long at(long[] sorted, double quantile) {
            int index = (int) Math.min(sorted.length - 1L, Math.round(quantile * (sorted.length - 1)));
            return sorted[index];
        }
    }
}
