package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorDesignations;
import dev.voidcraft.domain.tractor.TractorGroupEvent;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorBehaviour;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorTuning;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tractor v2's budget (plan section 9.2, test 16): ten emitters on one ship working three hulls at once, at Auto
 * group, for 9,000 ticks. The line walks stay inside the server's budget every tick, no ship holds more beams than
 * its cap nor a hull more than six, nothing the system tracks grows, and the tractor phases' own time per tick is
 * measured over three rounds of 2,000 ticks after the warm-up and printed (p50, p95, p99, worst), with the best
 * round's p99 against a 2 ms ceiling on this fake world printed as MET or NOT MET.
 *
 * <p>Wall time is the host's, and a shared CI runner's is not this code's, so the ceiling is asserted only when
 * {@value #BUDGET_SWITCH}{@code =1} is set (as {@code ProfileAttributionTest}'s {@code VOIDCRAFT_TPS_BENCH}). The line
 * walks, the beam caps and nothing growing are asserted on every build.
 */
class TractorGroupBudgetTest {

    /**
     * Ticks before any is timed: enough for the JIT to settle. With 200 the slowest ticks all fell in the first few
     * hundred measured ones, scattered over the 20-tick group call rather than on it: warm-up, not the tractors.
     */
    private static final int WARMUP_TICKS = 3_000;
    /** Timed ticks a round. */
    private static final int ROUND_TICKS = 2_000;
    /**
     * Rounds timed; the ceiling is put to the best round's p99, so that a garbage collection or the scheduler on a
     * busy machine (these runs share it at the lowest priority) does not decide it. Every round is printed.
     */
    private static final int ROUNDS = 3;
    private static final int MEASURED_TICKS = ROUND_TICKS * ROUNDS;
    private static final long P99_CEILING_NANOS = 2_000_000L;
    /** The environment variable that makes the p99 ceiling fail the test rather than only be printed. */
    private static final String BUDGET_SWITCH = "VOIDCRAFT_TRACTOR_BUDGET";

    @Test
    @DisplayName("ten emitters on three targets: inside the line budget and the caps, nothing grows, p99 printed")
    void tenEmittersThreeTargets() {
        TractorWorld rig = new TractorWorld(ship -> Optional.empty(), false);
        List<ComponentKey> emitters = new ArrayList<>();
        for (int y = 0; y <= 1; y++) {
            for (int z = 0; z <= 4; z++) {
                emitters.add(rig.installEmitter(rig.source, new BlockCell(4, y, z), TractorWorld.PLUS_X));
            }
        }
        assertEquals(10, emitters.size());
        ShipKey port = rig.addShipAt(new WorldPoint(40, 100, 22), TractorWorld.box(4, 2, 4), 30_000.0);
        ShipKey starboard = rig.addShipAt(new WorldPoint(40, 100, -22), TractorWorld.box(4, 2, 4), 30_000.0);
        List<ShipKey> targets = List.of(rig.target, port, starboard);
        Map<ObserverId, ShipKey> seats = new HashMap<>();
        List<ObserverId> order = new ArrayList<>();
        for (int index = 0; index < targets.size(); index++) {
            order.add(new ObserverId(20L + index));
            seats.put(order.get(index), targets.get(index));
        }
        // Each seat designates one hull, aimed at her middle where she was placed.
        Map<ShipKey, WorldPoint> aims = Map.of(rig.target, new WorldPoint(32.5, 101.0, 2.5),
                port, new WorldPoint(42.0, 101.0, 24.0), starboard, new WorldPoint(42.0, 101.0, -20.0));
        rig.useDesignations((observer, source, tick) -> TractorDesignations.Resolution.of(seats.get(observer),
                aims.get(seats.get(observer))));
        List<TractorGroupEvent> groupEvents = new ArrayList<>();
        rig.tractors.addGroupHook(groupEvents::add);
        assertTrue(rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source, TractorAutoLevel.AUTO_GROUP)
                .isApplied());
        TractorMode[] modes = {TractorMode.HOLD, TractorMode.PULL, TractorMode.TOW};
        for (int index = 0; index < order.size(); index++) {
            assertTrue(rig.tractors.requestGroup(TractorCommandOrigin.SERVER, rig.handle(rig.source),
                    modes[index], Optional.of(order.get(index)), Optional.empty(), rig.world.tick()).isApplied(),
                    "engage " + targets.get(index));
        }

        TractorBehaviour behaviour = TractorBehaviour.DEFAULT;
        int tracked = -1;
        int peakLinks = 0;
        int peakWalks = 0;
        Set<ShipKey> everHeld = new HashSet<>();
        long[] nanos = new long[MEASURED_TICKS];
        int[] walks = new int[MEASURED_TICKS];
        for (int tick = 0; tick < WARMUP_TICKS + MEASURED_TICKS; tick++) {
            long spent = timedTick(rig);
            if (tick >= WARMUP_TICKS) {
                nanos[tick - WARMUP_TICKS] = spent;
                walks[tick - WARMUP_TICKS] = rig.tractors.lineChecksLastTick();
            }
            assertTrue(rig.tractors.lineChecksLastTick() <= behaviour.lineChecksPerTick(),
                    "tick " + tick + " walked " + rig.tractors.lineChecksLastTick());
            List<TractorViews.Emitter> aboard = rig.tractors.emittersOf(rig.source);
            int links = (int) aboard.stream().filter(e -> e.link().isPresent()).count();
            assertTrue(links <= behaviour.maxLinksPerShip(), "tick " + tick + ": " + links + " beams");
            for (ShipKey target : targets) {
                long onHer = aboard.stream().filter(e -> e.link().map(l -> l.target().equals(target)).orElse(false))
                        .count();
                assertTrue(onHer <= TractorTuning.MAX_LINKS_PER_TARGET, "tick " + tick + ": " + onHer + " on "
                        + target);
                if (onHer > 0) {
                    everHeld.add(target);
                }
            }
            peakLinks = Math.max(peakLinks, links);
            peakWalks = Math.max(peakWalks, rig.tractors.lineChecksLastTick());
            if (tick == WARMUP_TICKS) {
                tracked = rig.tractors.trackedEmitters();
            } else if (tick > WARMUP_TICKS) {
                assertEquals(tracked, rig.tractors.trackedEmitters(), "tracked state grew at tick " + tick);
            }
        }
        assertEquals(Set.copyOf(targets), everHeld, "all three hulls were held");
        Set<Integer> groups = new HashSet<>();
        for (TractorEmitterSample sample : rig.tractors.emitterSamples(rig.source, rig.world.tick())) {
            if (sample.groupId() != 0) {
                groups.add(sample.groupId());
            }
        }
        assertTrue(groups.size() <= 3, "one group a hull: " + groups);

        long bestP99 = Long.MAX_VALUE;
        for (int round = 0; round < ROUNDS; round++) {
            long[] sorted = Arrays.copyOfRange(nanos, round * ROUND_TICKS, (round + 1) * ROUND_TICKS);
            Arrays.sort(sorted);
            long p50 = sorted[ROUND_TICKS / 2];
            long p95 = sorted[(int) (ROUND_TICKS * 0.95)];
            long p99 = sorted[(int) (ROUND_TICKS * 0.99)];
            long worst = sorted[ROUND_TICKS - 1];
            bestP99 = Math.min(bestP99, p99);
            System.out.printf("TRACTOR-BUDGET round %d, 10 emitters, 3 targets, %d ticks: p50 %.3f ms, p95 %.3f ms,"
                    + " p99 %.3f ms, worst %.3f ms%n", round + 1, ROUND_TICKS, p50 / 1e6, p95 / 1e6, p99 / 1e6,
                    worst / 1e6);
        }
        System.out.printf("TRACTOR-BUDGET peak beams %d, peak line walks %d/tick, group events %d, tracked emitters"
                + " %d%n", peakLinks, peakWalks, groupEvents.size(), tracked);
        Integer[] slow = new Integer[MEASURED_TICKS];
        for (int index = 0; index < MEASURED_TICKS; index++) {
            slow[index] = index;
        }
        Arrays.sort(slow, (a, b) -> Long.compare(nanos[b], nanos[a]));
        StringBuilder slowest = new StringBuilder("TRACTOR-BUDGET slowest:");
        for (int index = 0; index < 12; index++) {
            int at = slow[index];
            slowest.append(String.format(" [t%d mod20=%d walks=%d %.3fms]", at, (at + WARMUP_TICKS) % 20,
                    walks[at], nanos[at] / 1e6));
        }
        System.out.println(slowest);
        boolean enforced = "1".equals(System.getenv(BUDGET_SWITCH));
        System.out.printf("TRACTOR-BUDGET best round's p99 %.3f ms against the %.3f ms ceiling: %s (%s)%n",
                bestP99 / 1e6, P99_CEILING_NANOS / 1e6, bestP99 <= P99_CEILING_NANOS ? "MET" : "NOT MET",
                enforced ? "asserted" : "printed only; " + BUDGET_SWITCH + "=1 asserts it");
        if (enforced) {
            assertTrue(bestP99 <= P99_CEILING_NANOS, "best round's p99 " + bestP99 / 1e6 + " ms over the "
                    + P99_CEILING_NANOS / 1e6 + " ms ceiling");
        }
    }

    /** One tick in the rig's phase order, timing only the tractor system's own phases. */
    private static long timedTick(TractorWorld rig) {
        rig.world.advanceTick();
        var tick = rig.world.tick();
        rig.propulsion.bindActiveShips(rig.world.directory(), rig.world.state());
        long spent = 0;
        long start = System.nanoTime();
        rig.tractors.declareDemand(tick);
        rig.tractors.bind(rig.world.directory(), rig.pinned);
        spent += System.nanoTime() - start;
        rig.power.allocate();
        start = System.nanoTime();
        rig.tractors.solve(tick);
        spent += System.nanoTime() - start;
        rig.propulsion.solve(rig.world.directory(), tick);
        start = System.nanoTime();
        rig.tractors.resolve(rig.world.directory(), tick);
        rig.tractors.commit(tick);
        spent += System.nanoTime() - start;
        rig.propulsion.publish(rig.physics, rig.world.directory(), tick);
        rig.stepPhysics();
        return spent;
    }
}
