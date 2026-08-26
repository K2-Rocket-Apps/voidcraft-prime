package dev.voidcraft.bootstrap.cascade;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.time.TickStamp;
import java.lang.management.ManagementFactory;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The allocation half of Issue #31 acceptance criterion 8, which names allocations explicitly.
 *
 * <p>Measured with {@code com.sun.management.ThreadMXBean}'s per-thread allocation counter rather
 * than with a profiler, because the figure that matters is what one server tick allocates on the
 * thread that runs it, and that counter answers exactly that without attaching anything. The whole
 * cascade composition is synchronous — both topology schedulers run on inline executors and no
 * persistence is wired in — so the calling thread really is the only one doing work inside the
 * measured window.
 *
 * <p><b>What an allocation rate can and cannot catch.</b> It catches work that grows: a solve that
 * walks an ever-longer list, a projection rebuilt from an index nothing prunes. It does <em>not</em>
 * catch retention. A leak that appends one object per tick to a collection nothing drains allocates
 * a constant number of bytes per tick forever, so its rate is flat while its heap is not. Retained
 * heap is a different measurement and this class does not make it. Saying so matters more than the
 * numbers below, because "allocation is measured" reads like a leak check and is not one.
 *
 * <p><b>These are not ADR-0003 budget claims.</b> ADR-0003 D6 reserves absolute budgets for a
 * registered {@code ref-server} and none is registered.
 */
class CascadeAllocationBenchmarkTest {

    /** Ticks measured in each sampled window. */
    private static final int WINDOW_TICKS = 200;

    /** Ticks run before the first window, so the figures describe compiled code. */
    private static final int WARMUP_TICKS = 200;

    /**
     * Ticks run between the two windows.
     *
     * <p>Load-bearing, and the reason is arithmetic rather than taste. Sampling two
     * <em>adjacent</em> windows cannot detect linear growth at any severity: for a per-tick cost of
     * {@code b + c*n}, the ratio between ticks 400-599 and 200-399 tends to 1.668 as {@code c} grows
     * without bound, so no threshold above that can fail and any threshold below it fails on noise.
     * Separating the windows by two thousand ticks moves the same limit to about 8.3, which a
     * threshold of {@link #MAX_GROWTH_RATIO} sits comfortably under.
     *
     * <p>An earlier version of this test used adjacent windows and claimed to catch accumulation.
     * It could not have.
     */
    private static final int SEPARATION_TICKS = 2_000;

    /**
     * How much more the late window may allocate than the early one.
     *
     * <p>With the separation above, a purely linear growth reaches about 8.3 and anything
     * super-linear exceeds it, so this threshold sits between "flat, with jitter" and "growing".
     */
    private static final double MAX_GROWTH_RATIO = 2.0;

    @Test
    @DisplayName("a settled ship's allocation rate does not grow over thousands of ticks")
    void aSettledSliceDoesNotAccumulate() {
        com.sun.management.ThreadMXBean threads = allocationCounter();
        CascadeHarness harness = settled();
        run(harness, WARMUP_TICKS);

        long early = allocatedWhile(threads, () -> run(harness, WINDOW_TICKS));
        run(harness, SEPARATION_TICKS);
        long late = allocatedWhile(threads, () -> run(harness, WINDOW_TICKS));

        double growth = (double) late / (double) early;
        System.out.println(String.format(
                Locale.ROOT,
                "issue-31 allocation idle-slice windowTicks=%d separationTicks=%d earlyBytes=%d "
                        + "lateBytes=%d perTickBytes=%d growthRatio=%.3f",
                WINDOW_TICKS, SEPARATION_TICKS, early, late, late / WINDOW_TICKS, growth));

        assertTrue(early > 0L, "the counter must actually be counting something");
        assertTrue(growth < MAX_GROWTH_RATIO,
                "a settled ship's allocation rate must not grow with how long it has run; "
                        + SEPARATION_TICKS + " ticks later it allocated " + late
                        + " bytes against the earlier window's " + early);
    }

    @Test
    @DisplayName("a ship that has finished venting allocates at a rate near an intact one's")
    void aBreachedShipSettlesBackTowardTheIntactRate() {
        com.sun.management.ThreadMXBean threads = allocationCounter();

        CascadeHarness intact = settled();
        run(intact, WARMUP_TICKS);
        long intactBytes = allocatedWhile(threads, () -> run(intact, WINDOW_TICKS));

        CascadeRun cascade = CascadeRun.armed();
        run(cascade.harness, WARMUP_TICKS);
        long breachedBytes = allocatedWhile(threads, () -> run(cascade.harness, WINDOW_TICKS));

        double ratio = (double) breachedBytes / (double) intactBytes;
        System.out.println(String.format(
                Locale.ROOT,
                "issue-31 allocation breached-vs-intact windowTicks=%d intactBytes=%d "
                        + "breachedBytes=%d intactPerTick=%d breachedPerTick=%d ratio=%.3f "
                        + "breachCells=%d",
                WINDOW_TICKS, intactBytes, breachedBytes,
                intactBytes / WINDOW_TICKS, breachedBytes / WINDOW_TICKS, ratio,
                cascade.harness.atmosphere.breachCells(cascade.harness.ship).size()));

        assertTrue(intactBytes > 0L, "the counter must actually be counting something");
        // Both fixtures are measured in the same run, so this is a comparison rather than two
        // numbers a reader is left to divide. The claim is that a breach costs a bounded premium
        // that does not scale with the damage: forty-five breach cells must not multiply the
        // per-tick allocation rate.
        assertTrue(ratio < 2.0,
                "a breached ship that has finished venting must allocate at a rate near an intact"
                        + " one's, and allocated " + ratio + " times as much");
    }

    @Test
    @DisplayName("decoding one delivery on a client costs allocation on the scale of the packet")
    void clientDeliveryAllocationIsBounded() {
        com.sun.management.ThreadMXBean threads = allocationCounter();

        CascadeClients clients = new CascadeClients();
        CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, clients);
        CascadeClients.Client chief = clients.damageControl();
        int packets = chief.decompressionPacketsReceived();
        assertTrue(packets > 0, "there must be deliveries to decode");

        for (int warmup = 0; warmup < 20; warmup++) {
            chief.decompressionReplay();
        }
        long replays = 20L;
        long total = allocatedWhile(threads, () -> {
            for (int replay = 0; replay < replays; replay++) {
                chief.decompressionReplay();
            }
        });
        long perDelivery = total / (replays * packets);
        long meanPacketBytes = chief.decompressionBytes() / packets;

        System.out.println(String.format(
                Locale.ROOT,
                "issue-31 allocation client-delivery replays=%d packets=%d totalBytes=%d "
                        + "perDeliveryBytes=%d meanPacketBytes=%d largestPacketBytes=%d",
                replays, packets, total, perDelivery, meanPacketBytes,
                chief.largestDecompressionPacketBytes()));

        assertTrue(total > 0L, "the counter must actually be counting something");
        // Against the *mean* packet rather than the largest, because dividing a mean cost by a
        // maximum size flatters the result. A decode allocates the projection it decodes and the
        // lists inside it; sixteen times the bytes it was handed leaves room for that and would
        // still catch a decoder that copies its input repeatedly.
        long ceiling = 16L * meanPacketBytes;
        assertTrue(perDelivery < ceiling,
                "one delivery must allocate on the scale of the packet it decodes; allocated "
                        + perDelivery + " against a ceiling of " + ceiling);
    }

    /**
     * The JVM's per-thread allocation counter.
     *
     * <p>Required rather than assumed. The toolchain is pinned to Java 17 in {@code build.gradle}
     * and CI pins Temurin 17, both of which expose this counter, so skipping when it is absent
     * would only mean this issue's one piece of allocation evidence could evaporate on a runtime
     * the project does not support, with a green build and no signal.
     *
     * @return the counter
     */
    private static com.sun.management.ThreadMXBean allocationCounter() {
        assertTrue(
                ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean,
                "this project's pinned toolchain must expose com.sun.management.ThreadMXBean");
        com.sun.management.ThreadMXBean bean =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        assertTrue(bean.isThreadAllocatedMemorySupported(),
                "this project's pinned toolchain must support per-thread allocation counting");
        assertTrue(bean.isThreadAllocatedMemoryEnabled(),
                "per-thread allocation counting must be on by default rather than switched on"
                        + " here, which would mutate VM state for every other test in this fork");
        return bean;
    }

    /**
     * Bytes allocated on the calling thread while running one body.
     *
     * @param threads the counter
     * @param body the work to measure
     * @return allocated bytes, never negative
     */
    private static long allocatedWhile(com.sun.management.ThreadMXBean threads, Runnable body) {
        long before = threads.getCurrentThreadAllocatedBytes();
        body.run();
        long after = threads.getCurrentThreadAllocatedBytes();
        return Math.max(0L, after - before);
    }

    private static void run(CascadeHarness harness, int ticks) {
        for (int tick = 0; tick < ticks; tick++) {
            TickStamp stamp = harness.tick();
            harness.step(stamp);
        }
    }

    /** The intact settled ship, built the way {@code CascadeBudgetBenchmarkTest} builds its own. */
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
}
