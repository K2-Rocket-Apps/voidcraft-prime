package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.ThreadPoolJobExecutor;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Final review 2, finding 4 (2026-12-28): how long after a warp move's lifecycle fence a capital hull's power is known
 * again. A player her field holds on the move is kept through an unknown power for
 * {@code CrewHoldDecision.UNKNOWN_GRACE_EVALUATIONS} (10) evaluations, one every 2 ticks: 20 ticks. The USS Tempest is
 * the largest hull a warp could carry (only coils are missing), and her graph goes to P4's asynchronous job, so this is
 * where a publication could come later than that. It runs on the production executor (one worker,
 * {@code VoidcraftBootstrap}), not the harness's inline one.
 */
@Tag("capital")
class TempestPowerAfterFenceTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000c513");
    private static final WorldPoint ASIDE = new WorldPoint(-600.5, FakeScenarioStage.SURFACE_Y + 1, 0.5);
    /** The grace in ticks: ten evaluations, one every two ticks. */
    private static final int GRACE_TICKS = 20;
    private static final int FENCES = 5;

    @Test
    void herPowerIsKnownAgainWellWithinTheGraceAfterEveryFence() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ShipSpawnService spawns = new ShipSpawnService(harness.systems, stage);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new SandboxScenario()),
                harness.systems, stage);
        harness.spawns = spawns;
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER))
                .withShip(CommandShips.ENDEAVOUR.id()));
        ScenarioRun scenario = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000,
                () -> scenario.lifecycle() == ScenarioLifecycle.RUNNING || scenario.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, scenario.lifecycle(), String.valueOf(scenario.failure()));
        List<String> told = spawns.spawn("tempest", FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.of(PLAYER));
        int number = Integer.parseInt(told.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
        harness.runUntil(manager, 20_000, () -> spawns.built(number) || spawns.count() == 0);
        assertTrue(spawns.built(number), "the Tempest was built: " + spawns.spawned());
        ShipKey tempest = spawns.ship(number).orElseThrow().key();
        harness.runUntil(manager, 400, () -> harness.allocation.knows(tempest));
        assertTrue(harness.allocation.knows(tempest), harness.allocation.unknownBecause(tempest));

        try (ThreadPoolJobExecutor production = new ThreadPoolJobExecutor(PowerTopologyBudgets.tierS().workers())) {
            harness.power.scheduler().setExecutor(production);
            List<Integer> ticks = new ArrayList<>();
            List<String> states = new ArrayList<>();
            for (int fence = 0; fence < FENCES; fence++) {
                harness.world.suspend(tempest);
                harness.world.reload(tempest);
                assertFalse(harness.allocation.knows(tempest), "her allocation is forgotten at the fence");
                int tick = 0;
                while (!harness.allocation.knows(tempest) && tick < 400) {
                    states.add(fence + "/" + tick + ": " + harness.allocation.unknownBecause(tempest));
                    harness.step(manager);
                    tick++;
                }
                ticks.add(tick);
                // Her loads settle between moves, as they would between two jumps.
                for (int i = 0; i < 40; i++) {
                    harness.step(manager);
                }
            }
            System.out.println("TEMPEST-P4 ticks to known after each fence " + ticks);
            states.stream().filter(line -> !line.contains(": known")).limit(40)
                    .forEach(line -> System.out.println("TEMPEST-P4 " + line));
            for (int tick : ticks) {
                assertTrue(tick < GRACE_TICKS / 2, "her power is known again within half the grace: " + ticks + "\n"
                        + String.join("\n", states));
            }
            manager.stop();
        }
    }
}
