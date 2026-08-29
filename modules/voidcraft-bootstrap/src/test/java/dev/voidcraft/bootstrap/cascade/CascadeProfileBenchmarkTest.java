package dev.voidcraft.bootstrap.cascade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.AtmosphereShipView;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The four measurements Issue #31 §9 names and acceptance criterion 8 does not.
 *
 * <p>Criterion 8 names six nouns — tick, queue, allocation, topology, network, and client
 * presentation — and every one is measured by {@link CascadeBudgetBenchmarkTest}, {@link
 * CascadeNetworkBudgetTest}, and {@link CascadeAllocationBenchmarkTest}. §9 asks for more than the
 * criterion does, and four of its items had no measurement anywhere: <b>p50/p95/p99 tick
 * <i>phases</i></b> rather than whole-tick cost, <b>graph work</b>, <b>atmosphere active set</b>,
 * and <b>physics command latency</b>. This suite takes those four.
 *
 * <p><b>These are not ADR-0003 budget claims,</b> for the reason {@link CascadeBudgetBenchmarkTest}
 * states: ADR-0003 D6 reserves absolute budgets for a registered {@code ref-server} and none is
 * registered. Two of the four are nonetheless assertable without reference hardware, and are
 * asserted rather than printed:
 *
 * <ul>
 *   <li><b>Graph work</b> is the architectural invariant "never add an all-block-per-tick scan"
 *       stated as a number. A settled ship must consume <i>zero</i> graph visits per tick, and a
 *       ship that has finished venting must go back to zero. A scan would show up as a per-tick
 *       floor that never reaches it, whatever the wall clock said.
 *   <li><b>Physics command latency</b> is ADR-0002 expectation C5 stated as a number: a frame
 *       published in P10 carries state committed in P8 of the <i>same</i> tick, so a helm command
 *       must reach the physics bridge on the tick it was submitted rather than the next one.
 * </ul>
 *
 * <p>The phase breakdown and the active-set sizes are host-dependent and reported, each with the
 * one structural claim that does not depend on the host: that the phases account for the whole
 * tick they decompose, and that the active set rises with the breach and comes back down.
 */
class CascadeProfileBenchmarkTest {

    /** Ticks profiled on an undamaged, settled ship. */
    private static final int IDLE_SAMPLES = 400;

    /** Trailing ticks of the cascade trace that must be quiet again. */
    private static final int QUIET_TAIL = 100;

    /** Ticks flown before a figure is sampled, so it is not a measurement of JIT compilation. */
    private static final int WARMUP_TICKS = 20;

    @Test
    @DisplayName("§9: tick cost breaks down by ADR-0002 phase, and the phases account for the tick")
    void tickPhasesBreakDownToPercentiles() {
        CascadeHarness harness = settled();
        CascadePhaseProfiler profiler = new CascadePhaseProfiler();
        harness.profile(profiler);

        long[] wholeTick = new long[IDLE_SAMPLES];
        for (int sample = 0; sample < IDLE_SAMPLES; sample++) {
            TickStamp tick = harness.tick();
            long start = System.nanoTime();
            harness.step(tick);
            wholeTick[sample] = System.nanoTime() - start;
        }
        harness.profile(null);

        CascadePercentiles whole = CascadePercentiles.of(wholeTick);
        System.out.println(String.format(
                Locale.ROOT,
                "issue-31 tick-phases ticks=%d wholeTickP50ns=%d wholeTickP95ns=%d "
                        + "wholeTickP99ns=%d summedPhaseP50ns=%d",
                IDLE_SAMPLES, whole.p50(), whole.p95(), whole.p99(), profiler.summedP50Nanos()));
        long summed = profiler.summedP50Nanos();
        for (CascadePhase phase : CascadePhase.values()) {
            CascadePercentiles phased = profiler.percentiles(phase);
            System.out.println(String.format(
                    Locale.ROOT,
                    "issue-31 tick-phase phase=%-14s p50ns=%-8d p95ns=%-8d p99ns=%-9d maxns=%-9d "
                            + "shareOfSummedP50=%.3f",
                    phase.name(), phased.p50(), phased.p95(), phased.p99(), phased.max(),
                    profiler.summedP50Nanos() == 0L
                            ? 0.0
                            : (double) phased.p50() / profiler.summedP50Nanos()));
        }

        assertEquals(IDLE_SAMPLES, profiler.ticks(),
                "the profiler must have seen exactly the ticks the loop stepped");

        // Coverage is checked structurally, not from the clock. The spans are contiguous -- each
        // `enter` closes the previous span and opens the next at the same instant -- so deleting an
        // `enter` does not remove its time from the total, it moves that time into the phase
        // before. The summed p50 is unchanged by such a deletion and cannot detect it. Two exact
        // checks can:
        //
        //   1. every phase was opened once per tick, which a deleted `enter` takes to zero;
        //   2. the spans tile the profiled window, which catches the other failure -- work running
        //      inside a tick but outside every span, which no entry count can see.
        //
        // Neither depends on the host's clock granularity, which matters: P9 iterates an empty
        // hook list here and its span is two `nanoTime` calls wide, so a `max() > 0` check on it
        // would be measuring the clock rather than the code.
        for (CascadePhase phase : CascadePhase.values()) {
            assertEquals((long) IDLE_SAMPLES, profiler.entries(phase),
                    phase + " must be opened once per tick; it was opened "
                            + profiler.entries(phase) + " times across " + IDLE_SAMPLES + " ticks, "
                            + "which is what a phase nobody wrapped looks like");
        }
        assertTrue(profiler.chargedNanos() * 100 >= profiler.windowNanos() * 99,
                "the phase spans must tile the window they divide: " + profiler.chargedNanos()
                        + "ns charged against a " + profiler.windowNanos() + "ns profiled window");
        assertTrue(profiler.chargedNanos() <= profiler.windowNanos(),
                "and must not charge more than the window contains: " + profiler.chargedNanos()
                        + "ns against " + profiler.windowNanos() + "ns");

        // Reported, not asserted as coverage. Medians do not add, so this sum sits systematically
        // below the median whole tick and the gap is a property of the distribution rather than of
        // anything being unmeasured. It is printed so the per-phase shares have a denominator.
        assertTrue(summed > 0L, "the breakdown must have measured something");
    }

    @Test
    @DisplayName("§9: graph work is zero on a settled ship and returns to zero after a breach")
    void graphWorkIsBoundedByWhatChanged() {
        CascadeHarness idle = settled();
        CascadeHarness.GraphWork compartmentBefore = idle.compartmentGraphWork();
        CascadeHarness.GraphWork powerBefore = idle.powerGraphWork();
        idle.run(IDLE_SAMPLES);
        CascadeHarness.GraphWork idleCompartment =
                idle.compartmentGraphWork().since(compartmentBefore);
        CascadeHarness.GraphWork idlePower = idle.powerGraphWork().since(powerBefore);

        // Scoped to the flight, not to the whole trace. The trace opens before the torpedo boat is
        // positioned, and creating that ship dirties both graphs -- the harness registers the
        // topology systems as lifecycle listeners for every ship, not just the target. Counting
        // those visits as the breach's would attribute the attacker's own index build to the
        // warhead, and would leave "the breach cost graph work" passing on a run where the warhead
        // did nothing at all.
        CascadeTrace trace = CascadeTrace.acrossOneShot();
        long preShotCompartmentVisits = trace.preFlightTotal(TickSample::compartmentVisits);
        long preShotPowerVisits = trace.preFlightTotal(TickSample::powerVisits);
        long cascadeCompartmentVisits = trace.flightTotal(TickSample::compartmentVisits);
        long cascadePowerVisits = trace.flightTotal(TickSample::powerVisits);
        long tailCompartmentVisits = trace.tailTotal(QUIET_TAIL, TickSample::compartmentVisits);
        long tailPowerVisits = trace.tailTotal(QUIET_TAIL, TickSample::powerVisits);

        System.out.println(String.format(
                Locale.ROOT,
                "issue-31 graph-work breachCells=%d traceTicks=%d flightTicks=%d%n"
                        + "  idle-slice   ticks=%d compartmentVisits=%d powerVisits=%d "
                        + "compartmentPublished=%d powerPublished=%d%n"
                        + "  pre-shot     ticks=%d compartmentVisits=%d powerVisits=%d%n"
                        + "  flight       compartmentVisits=%d powerVisits=%d "
                        + "ticksDoingWork=%d peakFlightTickVisits=%d%n"
                        + "  quiet-tail   ticks=%d compartmentVisits=%d powerVisits=%d",
                trace.breachCells, trace.samples.size(), CascadeRun.FLIGHT_TICKS,
                IDLE_SAMPLES, idleCompartment.syncVisits(), idlePower.syncVisits(),
                idleCompartment.published(), idlePower.published(),
                trace.preFlightTicks(), preShotCompartmentVisits, preShotPowerVisits,
                cascadeCompartmentVisits, cascadePowerVisits,
                trace.flightTicksDoingGraphWork(), trace.peakFlightTickVisits(),
                QUIET_TAIL, tailCompartmentVisits, tailPowerVisits));

        assertEquals(0L, idleCompartment.syncVisits(),
                "a settled, undamaged ship must consume no compartment graph visits at all over "
                        + IDLE_SAMPLES + " ticks; an all-block-per-tick scan would show up here");
        assertEquals(0L, idlePower.syncVisits(), "and none in the power graph either");
        assertEquals(0L, idleCompartment.published(), "and must republish no compartment view");
        assertEquals(0L, idlePower.published(), "and no power view");

        assertTrue(cascadeCompartmentVisits > 0L,
                "the breach must have cost real compartment graph work inside the flight window, "
                        + "or this is not measuring the graph");
        assertTrue(cascadePowerVisits > 0L, "and real power graph work");
        assertTrue(trace.flightTicksDoingGraphWork() < CascadeRun.FLIGHT_TICKS,
                "but not on every tick of the flight; it did work on all "
                        + trace.flightTicksDoingGraphWork() + " of them");

        assertEquals(0L, tailCompartmentVisits,
                "a ship that has finished venting must go back to consuming no compartment graph "
                        + "visits; work that continues in proportion to damage already done is a "
                        + "scan by another name");
        assertEquals(0L, tailPowerVisits, "and no power graph visits");
        assertTrue(trace.breachCells > 0, "and the run must actually have breached the hull");
    }

    @Test
    @DisplayName("§9: the atmosphere active set rises with the breach and subsides again")
    void theAtmosphereActiveSetTracksTheBreach() {
        CascadeHarness idle = settled();
        List<AtmosphereShipView> idleViews = new ArrayList<>(IDLE_SAMPLES);
        for (int sample = 0; sample < IDLE_SAMPLES; sample++) {
            idle.step(idle.tick());
            idle.lastAtmosphereView().ifPresent(idleViews::add);
        }
        int idlePeakCompartments = peak(idleViews, AtmosphereShipView::activeCompartments);
        int idlePeakConnections = peak(idleViews, AtmosphereShipView::activeConnections);

        // Checked before the zeros below mean anything. A solve that refuses -- topology dirty,
        // ownership invalid, ship not live -- comes back as a degraded view reporting zero active
        // compartments and zero active connections, which is indistinguishable from a calm ship on
        // those two fields. Without this, a fixture whose topology never settled would report the
        // identical evidence line and pass.
        assertEquals(IDLE_SAMPLES, idleViews.size(),
                "every idle tick must have produced an atmosphere solve to read");
        assertTrue(idleViews.stream().allMatch(AtmosphereShipView::solvable),
                "and every one of them must have actually solved rather than degraded; a refused "
                        + "solve reports the same zeros a quiet ship does");

        CascadeTrace trace = CascadeTrace.acrossOneShot();
        int peakCompartments = trace.peak(TickSample::activeCompartments);
        int peakConnections = trace.peak(TickSample::activeConnections);
        int settledConnections = trace.samples.get(0).activeConnections();
        int ticksAtPeak = trace.ticksWhere(sample -> sample.activeConnections() == peakConnections);
        int floorLow = trace.tailMin(QUIET_TAIL, TickSample::activeConnections);
        int floorHigh = trace.tailMax(QUIET_TAIL, TickSample::activeConnections);

        System.out.println(String.format(
                Locale.ROOT,
                "issue-31 atmosphere-active-set compartments=%d breachCells=%d%n"
                        + "  intact-settled ticks=%d peakCompartments=%d peakConnections=%d%n"
                        + "  cascade        traceTicks=%d peakCompartments=%d peakConnections=%d "
                        + "peakTick=%d%n"
                        + "  cascade        settledConnections=%d tailFloorLow=%d tailFloorHigh=%d "
                        + "ticksAtPeak=%d degradedSolves=%d",
                idle.driver.published(idle.ship).orElseThrow().compartments().size(),
                trace.breachCells,
                IDLE_SAMPLES, idlePeakCompartments, idlePeakConnections,
                trace.samples.size(), peakCompartments, peakConnections,
                trace.peakTick(TickSample::activeConnections),
                settledConnections, floorLow, floorHigh, ticksAtPeak, trace.degradedSolves()));

        assertEquals(0, idlePeakConnections,
                "an intact, settled ship must solve no connection at all; anything else is the "
                        + "solver running against a ship whose gas is not moving");
        assertEquals(0, idlePeakCompartments, "and must visit no compartment either");
        assertTrue(peakConnections > settledConnections,
                "the breach must wake connections the settled ship was not solving: peak "
                        + peakConnections + " against a settled " + settledConnections);
        assertTrue(ticksAtPeak > 0, "and must reach that peak on at least one tick");

        // The set does NOT return to the intact ship's zero, and asserting that it did would be
        // asserting a bug. `CompartmentAtmosphereSystem.movedGas` keeps a vacuum connection awake
        // for as long as its room still holds gas, and the breached room never empties: life
        // support keeps pushing gas into a compartment that is open to space, so the connection is
        // awake because it is genuinely still venting.
        //
        // What §9 wants to know is the shape of the floor, not its exact value. The value is 1 on
        // this fixture, but 1 is not derived from anything the test knows -- a second aperture, a
        // different aim cell, or a change to CascadeShip's geometry would move it, and pinning it
        // would report a fixture change as a regression in the atmosphere solver. So: it must be a
        // constant rather than a drift, it must be below the peak the breach woke, and it must be
        // bounded by the ship's apertures rather than by the 45 cells the warhead removed. The
        // exact value is printed instead.
        assertEquals(floorLow, floorHigh,
                "the active set must settle on a constant floor rather than drifting: it ranged "
                        + floorLow + " to " + floorHigh + " over the last " + QUIET_TAIL + " ticks");
        assertTrue(floorLow >= 1,
                "a breached room open to space must keep venting, so the floor cannot be zero");
        assertTrue(floorLow < peakConnections,
                "and must be below the peak the breach woke: floor " + floorLow + " against peak "
                        + peakConnections);
        assertTrue(floorLow * 10 < trace.breachCells,
                "and must be bounded by the ship's apertures rather than by the "
                        + trace.breachCells + " cells the warhead removed; the floor was "
                        + floorLow);
    }

    @Test
    @DisplayName("§9: a helm command reaches the physics bridge on the tick it was submitted")
    void physicsCommandLatencyIsWithinTheTickThatCommandedIt() {
        CascadeHarness harness = new CascadeHarness();
        harness.settle();
        harness.widenDiscoveredConduits();
        harness.installMounts();
        harness.settle();

        // The tick count is taken at the transition, which is the only place it exists: a stick
        // held for twenty ticks cannot show whether the first one was late. Counted by stepping
        // until thrust appears rather than by testing the first tick and calling the answer zero,
        // so a bridge that took three ticks would report three instead of failing a boolean.
        double forceBeforeFlight = publishedForce(harness);
        harness.flyForward();
        int ticksToFirstThrust = -1;
        for (int sample = 0; sample < WARMUP_TICKS && ticksToFirstThrust < 0; sample++) {
            harness.step(harness.tick());
            if (publishedForce(harness) > forceBeforeFlight) {
                ticksToFirstThrust = sample;
            }
        }
        assertEquals(0, ticksToFirstThrust,
                "a held stick must reach the physics bridge on the tick it was submitted, not a "
                        + "later one; thrust first appeared on tick " + ticksToFirstThrust
                        + " of the flight (-1 meaning it never did)");

        // The nanosecond figure is taken warm. Measured straight off the transition it would be a
        // figure about JIT rather than about the bridge, and one not comparable with the whole-tick
        // figure printed beside it.
        harness.run(WARMUP_TICKS);

        long[] latencies = new long[IDLE_SAMPLES];
        long[] wholeTicks = new long[IDLE_SAMPLES];
        int recorded = 0;
        long previousVersion = harness.lastPublishedFrame().orElseThrow().frameVersion();
        for (int sample = 0; sample < IDLE_SAMPLES; sample++) {
            TickStamp tick = harness.tick();
            long start = System.nanoTime();
            harness.step(tick);
            long elapsed = System.nanoTime() - start;

            // ADR-0002 C5 asserted against P10's *payload*, not its stamp. `sourceTick` is the
            // argument `PropulsionSystem.publish` was handed, so comparing it with the tick this
            // loop passed to `step` would be comparing a value with itself and would pass even if
            // P10 published `Wrench.ZERO` for a ship P6 had solved. What cannot be re-derived is
            // that the frame carries the wrench P6 solved and P8 committed for this tick.
            ActuatorFrame frame = harness.lastPublishedFrame().orElseThrow();
            PropulsionSolution committed = harness.solution().orElseThrow();
            assertEquals(tick, committed.tick(),
                    "P6 must have solved this tick before P10 published anything for it");
            assertEquals(committed.allocation().achieved(), frame.wrench(),
                    "ADR-0002 C5: the frame P10 published on tick " + tick + " must carry the "
                            + "wrench P8 committed, but it carried " + frame.wrench()
                            + " against a committed " + committed.allocation().achieved());
            assertEquals(previousVersion + 1L, frame.frameVersion(),
                    "and must advance the bridge's frame version by exactly one per tick");
            previousVersion = frame.frameVersion();

            OptionalLong latency = harness.lastCommandToFrameNanos();
            if (latency.isPresent()) {
                wholeTicks[recorded] = elapsed;
                latencies[recorded++] = latency.getAsLong();
            }
        }

        assertEquals(IDLE_SAMPLES, recorded,
                "every tick under a held stick must have its intent accepted and sampled; "
                        + recorded + " of " + IDLE_SAMPLES + " were");

        CascadePercentiles latency = CascadePercentiles.of(Arrays.copyOf(latencies, recorded));
        CascadePercentiles tick = CascadePercentiles.of(Arrays.copyOf(wholeTicks, recorded));
        System.out.println(String.format(
                Locale.ROOT,
                "issue-31 physics-command-latency ticks=%d sampled=%d warmupTicks=%d "
                        + "ticksToFirstThrust=%d p50ns=%d p95ns=%d p99ns=%d maxns=%d%n"
                        + "  same ticks    wholeTickP50ns=%d wholeTickP95ns=%d wholeTickP99ns=%d "
                        + "shareOfTickP50=%.3f",
                IDLE_SAMPLES, recorded, WARMUP_TICKS, ticksToFirstThrust,
                latency.p50(), latency.p95(), latency.p99(), latency.max(),
                tick.p50(), tick.p95(), tick.p99(),
                tick.p50() == 0L ? 0.0 : (double) latency.p50() / tick.p50()));
    }

    private static double publishedForce(CascadeHarness harness) {
        return harness.lastPublishedFrame()
                .map(frame -> frame.wrench().forceNewtons().length())
                .orElse(0.0);
    }

    private static int peak(
            List<AtmosphereShipView> views, java.util.function.ToIntFunction<AtmosphereShipView> of) {
        int peak = 0;
        for (AtmosphereShipView view : views) {
            peak = Math.max(peak, of.applyAsInt(view));
        }
        return peak;
    }

    /** One tick's readings, taken from the harness at the end of the tick that produced them. */
    private record TickSample(
            long compartmentVisits,
            long powerVisits,
            int activeCompartments,
            int activeConnections,
            boolean solved) {}

    /**
     * One armed cascade, sampled on every tick from just before the shot to the end of the flight.
     *
     * <p>Built through {@link CascadeRun#armed} rather than by repeating its fixture setup, so the
     * ship, the bearing, the shot, and the phase order are the ones every other cascade case runs
     * against. The observer is attached in {@code prepare}, the last hook before the boat is
     * positioned, so the trace opens on a settled ship and closes on a converged one.
     *
     * <p>The samples before the flight are kept separate rather than discarded. They cover the
     * torpedo boat's own arrival, which dirties both graphs, and a figure that folded them into the
     * breach's would be attributing the attacker's index build to the warhead.
     */
    private static final class CascadeTrace {

        private final List<TickSample> samples = new ArrayList<>();
        private final int breachCells;

        private CascadeTrace(CascadeHarness harness) {
            this.breachCells = harness.atmosphere.breachCells(harness.ship).size();
        }

        static CascadeTrace acrossOneShot() {
            List<TickSample> collected = new ArrayList<>();
            CascadeRun run = CascadeRun.armed(
                    CascadeShip.IMPACT_ARMOUR_CELL,
                    harness -> harness.observeEachTick(tick -> {
                        AtmosphereShipView view = harness.lastAtmosphereView().orElse(null);
                        boolean solved = view != null && view.solvable();
                        collected.add(new TickSample(
                                harness.lastCompartmentSyncVisits(),
                                harness.lastPowerSyncVisits(),
                                solved ? view.activeCompartments() : 0,
                                solved ? view.activeConnections() : 0,
                                solved));
                    }));
            CascadeTrace trace = new CascadeTrace(run.harness);
            trace.samples.addAll(collected);
            run.harness.observeEachTick(null);
            return trace;
        }

        /** Samples taken before the shot, which cover the torpedo boat's arrival. */
        int preFlightTicks() {
            return Math.max(0, samples.size() - CascadeRun.FLIGHT_TICKS);
        }

        /** Ticks whose atmosphere solve refused to run, which read as zeros and are not calm. */
        long degradedSolves() {
            return ticksWhere(sample -> !sample.solved());
        }

        long preFlightTotal(java.util.function.ToLongFunction<TickSample> of) {
            long total = 0L;
            for (int index = 0; index < preFlightTicks(); index++) {
                total += of.applyAsLong(samples.get(index));
            }
            return total;
        }

        long flightTotal(java.util.function.ToLongFunction<TickSample> of) {
            long total = 0L;
            for (int index = preFlightTicks(); index < samples.size(); index++) {
                total += of.applyAsLong(samples.get(index));
            }
            return total;
        }

        long tailTotal(int ticks, java.util.function.ToLongFunction<TickSample> of) {
            long total = 0L;
            for (int index = Math.max(0, samples.size() - ticks); index < samples.size(); index++) {
                total += of.applyAsLong(samples.get(index));
            }
            return total;
        }

        int tailMin(int ticks, java.util.function.ToIntFunction<TickSample> of) {
            int min = Integer.MAX_VALUE;
            for (int index = Math.max(0, samples.size() - ticks); index < samples.size(); index++) {
                min = Math.min(min, of.applyAsInt(samples.get(index)));
            }
            return min;
        }

        int tailMax(int ticks, java.util.function.ToIntFunction<TickSample> of) {
            int max = 0;
            for (int index = Math.max(0, samples.size() - ticks); index < samples.size(); index++) {
                max = Math.max(max, of.applyAsInt(samples.get(index)));
            }
            return max;
        }

        int peak(java.util.function.ToIntFunction<TickSample> of) {
            int peak = 0;
            for (TickSample sample : samples) {
                peak = Math.max(peak, of.applyAsInt(sample));
            }
            return peak;
        }

        int peakTick(java.util.function.ToIntFunction<TickSample> of) {
            int peak = -1;
            int at = -1;
            for (int index = 0; index < samples.size(); index++) {
                int value = of.applyAsInt(samples.get(index));
                if (value > peak) {
                    peak = value;
                    at = index;
                }
            }
            return at;
        }

        int ticksWhere(java.util.function.Predicate<TickSample> predicate) {
            int count = 0;
            for (TickSample sample : samples) {
                if (predicate.test(sample)) {
                    count++;
                }
            }
            return count;
        }

        int flightTicksDoingGraphWork() {
            int count = 0;
            for (int index = preFlightTicks(); index < samples.size(); index++) {
                TickSample sample = samples.get(index);
                if (sample.compartmentVisits() > 0L || sample.powerVisits() > 0L) {
                    count++;
                }
            }
            return count;
        }

        /**
         * The busiest single flight tick's graph visits.
         *
         * <p>Flight-scoped like {@link #flightTotal}: the busiest tick of the whole trace is the
         * one that builds the torpedo boat's index, which is a bigger number and not the breach's.
         */
        long peakFlightTickVisits() {
            long peak = 0L;
            for (int index = preFlightTicks(); index < samples.size(); index++) {
                TickSample sample = samples.get(index);
                peak = Math.max(peak, sample.compartmentVisits() + sample.powerVisits());
            }
            return peak;
        }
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
}
