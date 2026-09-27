package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Every console maneuver keeps carrying the Endeavour's weight on her measured mass (independent review). */
class EndeavourHelmSupportTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000a1f8");
    private static final double MEASURED_KG_PER_BLOCK = 2_499_300.0 / 2_368;

    @Test
    void everyManeuverKeepsCarryingHerWeight() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000,
                () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure());
        ScenarioContext ctx = run.context();
        ScenarioShip endeavour = ctx.ship(SandboxScenario.ENDEAVOUR);
        harness.world.recentreOnBlocks(endeavour.key(), MEASURED_KG_PER_BLOCK);
        harness.runUntil(manager, 3, () -> false);
        CrewSeat helm = ctx.crew().seat("player at Helm", endeavour, StationRoles.HELM, true);
        double weight = -1;
        List<String> failures = new ArrayList<>();
        StringBuilder log = new StringBuilder();
        for (HelmManeuvers.Key key : List.of(HelmManeuvers.ALL_STOP, HelmManeuvers.FORWARD,
                HelmManeuvers.BACK, HelmManeuvers.PORT, HelmManeuvers.STARBOARD, HelmManeuvers.YAW_LEFT,
                HelmManeuvers.YAW_RIGHT, HelmManeuvers.PITCH_UP, HelmManeuvers.PITCH_DOWN,
                HelmManeuvers.ROLL_LEFT, HelmManeuvers.ROLL_RIGHT)) {
            ctx.crew().helm(helm, key);
            harness.runUntil(manager, 3, () -> false);
            PropulsionSolution s = ctx.systems().propulsion().solutionOf(endeavour.key()).orElseThrow();
            if (weight < 0) {
                weight = s.demand().forceNewtons().y();
            }
            double y = s.allocation().achieved().forceNewtons().y();
            log.append(String.format("%-28s outcome=%s achievedY/W=%.3f demand=%s achF=%s achT=%s%n",
                    key.translationKey(), s.allocation().outcome(), y / weight, s.demand(),
                    s.allocation().achieved().forceNewtons(), s.allocation().achieved().torqueNewtonMetres()));
            if (y < 0.95 * weight) {
                failures.add(key.translationKey() + " carried " + (y / weight) + " of her weight");
            }
        }
        System.out.println(log);
        manager.stop();
        assertTrue(failures.isEmpty(), failures + "\n" + log);
    }
}
