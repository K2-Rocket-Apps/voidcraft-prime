package dev.voidcraft.bootstrap.cascade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.thread.TickPhase;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #171's performance evidence: the whole engagement's tick time, and what each crew member's
 * client is sent, against ADR-0003's S-Patrol tier.
 *
 * <p><b>Tick time is instrument mode, not a budget claim.</b> ADR-0003 D1 and D6 reserve absolute
 * tick budgets for a registered {@code ref-server}, none is registered, and ADR-0037 D10 moved the
 * absolute half of the vertical slice to Issue #234. The figures are printed as {@code issue-171}
 * evidence lines beside the S-Patrol budgets they would be judged against, and the verification
 * record reports them — including any deviation — with the host they were taken on.
 *
 * <p><b>Bytes are a verdict.</b> What each seat is sent is deterministic — it does not depend on the
 * host — so the ADR-0003 D5 per-observer figures are asserted: the hard per-tick ceiling on every
 * tick, and the S-Patrol mean and p95 per-second rates over the fight.
 */
class CascadeEngagementBudgetTest {

    /** ADR-0003 D5, S-Patrol. */
    private static final long TICK_CEILING_BYTES = 16 * 1024;
    private static final long MEAN_BYTES_PER_SECOND = 8 * 1024;
    private static final long P95_BYTES_PER_SECOND = 24 * 1024;

    /** ADR-0003 D3, S-Patrol, Voidcraft total, in nanoseconds. */
    private static final long P50_BUDGET_NANOS = 3_000_000L;
    private static final long P95_BUDGET_NANOS = 6_000_000L;
    private static final long P99_BUDGET_NANOS = 12_000_000L;

    private static final List<CascadeTickProfile> PROFILES = new ArrayList<>();
    private static CascadeEngagement fight;
    private static CascadeEngagementWire wire;

    @BeforeAll
    static void fightWhileMeasuring() {
        CascadeEngagementWire[] attached = new CascadeEngagementWire[1];
        fight = CascadeEngagement.fought(PROFILES::add, harness -> attached[0] = new CascadeEngagementWire(harness));
        wire = attached[0];
    }

    @Test
    @DisplayName("the engagement's whole-tick cost, per phase, with percentiles (instrument mode)")
    void tickTime() {
        long[] totals = new long[PROFILES.size()];
        Map<TickPhase, long[]> phases = new EnumMap<>(TickPhase.class);
        for (TickPhase phase : TickPhase.values()) {
            phases.put(phase, new long[PROFILES.size()]);
        }
        for (int i = 0; i < PROFILES.size(); i++) {
            CascadeTickProfile profile = PROFILES.get(i);
            long sum = 0L;
            for (Map.Entry<TickPhase, Long> phase : profile.phaseNanos().entrySet()) {
                phases.get(phase.getKey())[i] = phase.getValue();
                sum += phase.getValue();
            }
            totals[i] = sum;
        }
        CascadePercentiles whole = CascadePercentiles.of(totals);
        System.out.println(String.format(Locale.ROOT,
                "issue-171 engagement-tick ticks=%d p50ns=%d p95ns=%d p99ns=%d maxns=%d "
                        + "budgetP50ns=%d budgetP95ns=%d budgetP99ns=%d withinP50=%b withinP95=%b withinP99=%b "
                        + "host=%s cpus=%d java=%s",
                totals.length, whole.p50(), whole.p95(), whole.p99(), whole.max(),
                P50_BUDGET_NANOS, P95_BUDGET_NANOS, P99_BUDGET_NANOS,
                whole.p50() <= P50_BUDGET_NANOS, whole.p95() <= P95_BUDGET_NANOS, whole.p99() <= P99_BUDGET_NANOS,
                System.getProperty("os.name") + "/" + System.getProperty("os.arch"),
                Runtime.getRuntime().availableProcessors(), System.getProperty("java.version")));
        for (Map.Entry<TickPhase, long[]> phase : phases.entrySet()) {
            CascadePercentiles percentiles = CascadePercentiles.of(phase.getValue());
            System.out.println(String.format(Locale.ROOT,
                    "issue-171 engagement-phase phase=%s p50ns=%d p95ns=%d p99ns=%d maxns=%d",
                    phase.getKey(), percentiles.p50(), percentiles.p95(), percentiles.p99(), percentiles.max()));
        }
        assertTrue(totals.length > 1_000, "the whole fight is measured, not a window of it: " + totals.length);
        assertTrue(whole.p50() < whole.p99() || whole.p50() == whole.p99());
    }

    @Test
    @DisplayName("every seat stays inside ADR-0003's per-tick ceiling and S-Patrol's per-second rates")
    void perObserverBandwidth() {
        assertEquals(5, wire.bytesPerTick().size(), "five seats are measured: four Resolute crew and one raider");
        for (Map.Entry<Long, List<Long>> seat : wire.bytesPerTick().entrySet()) {
            List<Long> perTick = seat.getValue();
            long peak = perTick.stream().mapToLong(Long::longValue).max().orElse(0L);
            long[] perSecond = CascadeEngagementWire.perSecond(perTick);
            long sum = 0L;
            for (long second : perSecond) {
                sum += second;
            }
            long mean = perSecond.length == 0 ? 0L : sum / perSecond.length;
            CascadePercentiles seconds = CascadePercentiles.of(perSecond);
            System.out.println(String.format(Locale.ROOT,
                    "issue-171 engagement-bytes actor=%d ticks=%d peakTickBytes=%d meanBytesPerSecond=%d "
                            + "p50BytesPerSecond=%d p95BytesPerSecond=%d p99BytesPerSecond=%d maxBytesPerSecond=%d "
                            + "channels=%s",
                    seat.getKey(), perTick.size(), peak, mean, seconds.p50(), seconds.p95(), seconds.p99(),
                    seconds.max(), wire.totals().get(seat.getKey())));
            assertTrue(peak <= TICK_CEILING_BYTES,
                    "actor " + seat.getKey() + " was sent " + peak + " bytes in one tick");
            assertTrue(mean <= MEAN_BYTES_PER_SECOND,
                    "actor " + seat.getKey() + " averaged " + mean + " B/s");
            assertTrue(seconds.p95() <= P95_BYTES_PER_SECOND,
                    "actor " + seat.getKey() + " p95 was " + seconds.p95() + " B/s");
        }
    }

    @Test
    @DisplayName("measuring the fight does not change it")
    void measuringChangesNothing() {
        CascadeEngagement unmeasured = CascadeEngagement.fought();
        assertEquals(unmeasured.plans.keySet(), fight.plans.keySet());
        for (var ship : unmeasured.plans.keySet()) {
            assertEquals(
                    unmeasured.plans.get(ship).stream().map(plan -> plan.mutations()).toList(),
                    fight.plans.get(ship).stream().map(plan -> plan.mutations()).toList(),
                    "the same cells must be struck on " + ship);
        }
        assertEquals(unmeasured.torpedoImpactTick, fight.torpedoImpactTick);
        assertEquals(unmeasured.raiderDisabled(), fight.raiderDisabled());
    }
}
