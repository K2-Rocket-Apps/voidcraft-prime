package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.combat.ShipCombatStatusSystem;
import dev.voidcraft.model.space.WorldPoint;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * What Issue #312's combat status costs a tick on the fixture the issue names: the Endeavour against
 * eight corvettes ({@code scenario fleet 8}), in-process, with the corvettes firing on her. After a
 * warm-up, {@value #TIMED} ticks of the battle are timed stage by stage; the combat status stage's
 * per-tick milliseconds are printed beside the whole tick's and written to
 * {@code build/reports/combat-status/tick-cost.csv}.
 *
 * <p>Wall time is the host's and is reported, not asserted. What is asserted is the bound the cost
 * rests on: no tick derives more ships than {@link ShipCombatStatusSystem#DERIVATIONS_PER_TICK}, and a
 * battle in which nothing is being knocked out derives far fewer ships than it has ticks, because a ship
 * is derived only when something that can change her answer changed.
 */
class CombatStatusTickCostTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-0000000c0517");

    /** Ticks of battle run before timing. */
    static final int WARMUP = 200;

    /** Ticks of battle timed. */
    static final int TIMED = 600;

    @Test
    void theEndeavourAgainstEightCorvettes() throws IOException {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new FleetScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("fleet", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.of(8)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 12_000, () -> run.lifecycle() == ScenarioLifecycle.STAGED || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.STAGED, run.lifecycle(), run.failure());
        manager.startStaged("fleet");
        harness.runUntil(manager, WARMUP, () -> false);
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.outcome());

        harness.timeStages(TIMED);
        long[] whole = new long[TIMED];
        long derivationsBefore = harness.combatStatus.derivations();
        long most = 0;
        for (int i = 0; i < TIMED; i++) {
            long derivedBefore = harness.combatStatus.derivations();
            long started = System.nanoTime();
            harness.step(manager);
            whole[i] = System.nanoTime() - started;
            most = Math.max(most, harness.combatStatus.derivations() - derivedBefore);
        }
        long derivations = harness.combatStatus.derivations() - derivationsBefore;
        int ships = harness.world.directory().activeShips().size();
        long[] status = harness.stageTimes().get("P9 combatStatus.tick");

        List<String> rows = new ArrayList<>();
        rows.add("stage,p50_ms,p95_ms,max_ms,mean_ms");
        rows.add(String.join(",", row("P9 combatStatus.tick", status)));
        rows.add(String.join(",", row("WHOLE TICK", whole)));
        for (String line : rows.subList(1, rows.size())) {
            System.out.println("COMBATSTATUS " + line);
        }
        System.out.printf(Locale.ROOT, "COMBATSTATUS %d ships, %d ticks, %d derivations (%.2f a tick, at most %d)%n",
                ships, TIMED, derivations, derivations / (double) TIMED, most);
        Path report = Path.of("build", "reports", "combat-status", "tick-cost.csv");
        Files.createDirectories(report.getParent());
        rows.add("# " + ships + " ships, " + TIMED + " ticks, " + derivations + " derivations, at most " + most
                + " in a tick");
        Files.write(report, rows);

        assertEquals(9, ships, "the Endeavour and eight corvettes");
        assertTrue(most <= ShipCombatStatusSystem.DERIVATIONS_PER_TICK, "a tick derives at most the budget: " + most);
        assertTrue(derivations < (long) TIMED * ships / 4,
                "change-driven: " + derivations + " derivations over " + TIMED + " ticks of " + ships + " ships");
        manager.stop("fleet");
    }

    private static String[] row(String stage, long[] nanos) {
        long[] sorted = nanos.clone();
        Arrays.sort(sorted);
        double mean = Arrays.stream(sorted).average().orElse(0) / 1e6;
        return new String[] {stage, ms(sorted[sorted.length / 2]), ms(sorted[(int) (sorted.length * 0.95)]),
            ms(sorted[sorted.length - 1]), String.format(Locale.ROOT, "%.3f", mean)};
    }

    private static String ms(long nanos) {
        return String.format(Locale.ROOT, "%.3f", nanos / 1e6);
    }
}
