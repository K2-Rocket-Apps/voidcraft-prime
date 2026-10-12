package dev.voidcraft.domain.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.crew.CrewAttempt;
import dev.voidcraft.model.crew.CrewOutcome;
import dev.voidcraft.model.crew.CrewPolicy;
import dev.voidcraft.model.crew.CrewPriority;
import dev.voidcraft.model.crew.CrewReachability;
import dev.voidcraft.model.crew.CrewView;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #44's actors × tasks × stations benchmark.
 *
 * <p>Each tier runs a steady state: every ship's board is kept full, every action is answered a few ticks after
 * it is dispatched, and every completion is replaced by a fresh task, so the scheduler is always choosing. It
 * asserts the structural bound — per tick, no more planning turns than {@link CrewPolicy#actorsPlannedPerTick}
 * on the whole server, whatever the crews or boards hold — and a generous wall-clock ceiling so CI stays stable;
 * the printed percentiles, cost per planning turn and selection latency are the evidence. Absolute ADR-0003
 * budgets remain unqualified on reference hardware.
 */
class CrewSchedulerBenchmarkTest {

    private static final StationRole[] ROLES = {
        StationRoles.HELM, StationRoles.TACTICAL, StationRoles.ENGINEERING, StationRoles.SCIENCE,
    };

    private record Tier(String name, int ships, int actorsPerShip, int tasksPerShip, int stationsPerShip) {
    }

    @Test
    @DisplayName("scheduler tick cost stays bounded across actor, task and station tiers")
    void tiers() {
        List<String> report = new ArrayList<>();
        for (Tier tier : List.of(
                new Tier("small", 1, 4, 32, 4),
                new Tier("corvette", 1, 16, 128, 8),
                new Tier("capital", 1, 32, 256, 16),
                new Tier("fleet", 16, 16, 128, 8))) {
            Result result = run(tier, 300, 1_500);
            report.add(String.format(Locale.ROOT,
                    "%-8s ships=%d actors=%d tasks=%d stations=%d | tick p50=%.1fus p95=%.1fus p99=%.1fus "
                            + "max=%.1fus | %.2fus/turn | plans/tick max=%d | latency mean=%dt max=%dt "
                            + "| completed=%d",
                    tier.name(), tier.ships(), tier.ships() * tier.actorsPerShip(),
                    tier.ships() * tier.tasksPerShip(), tier.ships() * tier.stationsPerShip(), result.p50,
                    result.p95, result.p99, result.max, result.perTurn, result.maxPlansPerTick,
                    result.meanLatency, result.maxLatency, result.completed));
            assertTrue(result.maxPlansPerTick <= CrewPolicy.standard().actorsPlannedPerTick(),
                    tier.name() + ": planning turns are bounded by the budget, not by the crew or board size");
            assertTrue(result.completed > 0, tier.name() + ": the crew actually did work");
            assertTrue(result.p99 < 20_000.0, tier.name() + ": p99 tick under a generous 20 ms CI ceiling");
        }
        report.forEach(line -> System.out.println("CREW_BENCH " + line));
    }

    @Test
    @DisplayName("a board sixteen times larger costs a planning turn far less than sixteen times more")
    void boardSizeDoesNotDominate() {
        double small = run(new Tier("16 tasks", 1, 16, 16, 8), 300, 3_000).perTurn;
        double large = run(new Tier("256 tasks", 1, 16, 256, 8), 300, 3_000).perTurn;
        System.out.println(String.format(Locale.ROOT,
                "CREW_BENCH board 16 tasks %.2fus/turn, 256 tasks %.2fus/turn", small, large));
        assertTrue(large < Math.max(small, 1.0) * 8.0,
                "indexed candidates: 16x the tasks must not cost anywhere near 16x per tick");
    }

    private static final class Result {
        double p50;
        double p95;
        double p99;
        double max;
        double perTurn;
        int maxPlansPerTick;
        long meanLatency;
        long maxLatency;
        long completed;
    }

    private static Result run(Tier tier, int warmup, int measured) {
        Map<ShipKey, List<StationDescriptor>> stations = new HashMap<>();
        List<ShipKey> ships = new ArrayList<>();
        long stationId = 1L;
        for (int index = 0; index < tier.ships(); index++) {
            ShipKey ship = new ShipKey(1_000L + index);
            ships.add(ship);
            List<StationDescriptor> consoles = new ArrayList<>();
            for (int console = 0; console < tier.stationsPerShip(); console++) {
                consoles.add(new StationDescriptor(new StationId(stationId++), ship, ROLES[console % ROLES.length],
                        new BlockCell(console, 64, 0), ControlSharing.EXCLUSIVE));
            }
            stations.put(ship, consoles);
        }
        int[] plans = {0};
        List<CrewAttempt> inFlight = new ArrayList<>();
        CrewActionPort port = new CrewActionPort() {
            @Override
            public CrewOutcome dispatch(CrewAttempt attempt, TickStamp tick) {
                inFlight.add(attempt);
                return CrewOutcome.inProgress(tick.tick());
            }

            @Override
            public void standDown(ActorKey actor, TickStamp tick) {
            }
        };
        CrewViewPort views = (actor, tick) -> {
            plans[0]++;
            return new CrewView(actor.actor(), actor.ship(), true, stations.get(actor.ship()).stream()
                    .filter(station -> actor.holds(station.role())).toList(), List.of(), tick.tick());
        };
        CrewSystem crew = new CrewSystem(CrewPolicy.standard(), CrewRolePolicies.standard(), port, views);
        long now = 0L;
        int[] serial = {0};
        for (ShipKey ship : ships) {
            crew.shipActive(ship, new TickStamp(now));
            for (int actor = 0; actor < tier.actorsPerShip(); actor++) {
                crew.enlist(ship, Set.of(ROLES[actor % ROLES.length], ROLES[(actor + 1) % ROLES.length]), Set.of(),
                        new TickStamp(now));
            }
            for (int task = 0; task < tier.tasksPerShip(); task++) {
                post(crew, ship, serial, now);
            }
        }
        long[] samples = new long[measured];
        long turns = 0L;
        long total = 0L;
        Result result = new Result();
        for (int index = 0; index < warmup + measured; index++) {
            now++;
            TickStamp tick = new TickStamp(now);
            List<CrewAttempt> answering = new ArrayList<>();
            for (CrewAttempt attempt : inFlight) {
                if (now - attempt.issuedTick() >= 3L) {
                    answering.add(attempt);
                }
            }
            inFlight.removeAll(answering);
            plans[0] = 0;
            long started = System.nanoTime();
            for (CrewAttempt attempt : answering) {
                if (crew.report(attempt.actor(), attempt.sequence(), CrewOutcome.applied(now), tick)) {
                    post(crew, attempt.ship(), serial, now);
                }
            }
            crew.tick(tick);
            long elapsed = System.nanoTime() - started;
            if (index >= warmup) {
                samples[index - warmup] = elapsed;
                result.maxPlansPerTick = Math.max(result.maxPlansPerTick, plans[0]);
                turns += plans[0];
                total += elapsed;
            }
        }
        result.perTurn = turns == 0L ? 0.0 : total / 1_000.0 / turns;
        for (ShipKey ship : ships) {
            var metrics = crew.metrics(ship, new TickStamp(now));
            result.completed += metrics.applied();
            result.meanLatency = Math.max(result.meanLatency, metrics.meanSelectionLatencyTicks());
            result.maxLatency = Math.max(result.maxLatency, metrics.maxSelectionLatencyTicks());
            assertEquals(tier.tasksPerShip(), crew.tasksOf(ship).size(), "the board was kept full");
        }
        Arrays.sort(samples);
        result.p50 = samples[measured / 2] / 1_000.0;
        result.p95 = samples[(int) (measured * 0.95)] / 1_000.0;
        result.p99 = samples[(int) (measured * 0.99)] / 1_000.0;
        result.max = samples[measured - 1] / 1_000.0;
        return result;
    }

    private static void post(CrewSystem crew, ShipKey ship, int[] serial, long now) {
        int index = serial[0]++;
        StationRole role = ROLES[index % ROLES.length];
        crew.post(ship, new dev.voidcraft.domain.crew.CrewTaskReport("bench:" + index, role,
                new CrewWork.StationOrder(StationCommandKinds.HELM_SET_THROTTLE, CommandTarget.NONE,
                        new CommandPayload.HelmThrottlePayload(index % 1000, false)),
                CrewPriority.of((index * 131) % 1000, (index * 71) % 1000), Optional.empty(),
                CrewReachability.REACHABLE, 1L), new TickStamp(now));
    }
}
