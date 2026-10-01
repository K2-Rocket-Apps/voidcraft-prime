package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.helm.AssistGains;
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
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER))
                .withShip(CommandShips.ENDEAVOUR.id()));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000,
                () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure());
        ScenarioContext ctx = run.context();
        ScenarioShip endeavour = ctx.ship(SandboxScenario.ENDEAVOUR);
        harness.world.recentreOnBlocks(endeavour.key(), MEASURED_KG_PER_BLOCK);
        harness.world.gravity(AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED);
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
            // Under gravity she hangs where hover holds her. What must hold on every key is that her
            // whole weight is asked for as support and that the vertical demand is delivered.
            double mass = harness.world.state().kinematicsOf(harness.world.handleOf(endeavour.key()))
                    .orElseThrow().mass().massKg();
            weight = mass * AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED;
            double supportAsked = s.request().supportMetresPerSecondSquared().length() * mass;
            if (supportAsked < 0.99 * weight) {
                failures.add(key.translationKey() + " asked for " + (supportAsked / weight) + " of her weight");
            }
            double y = s.allocation().achieved().forceNewtons().y() / Math.max(1e-9, s.demand().forceNewtons().y())
                    * weight;
            log.append(String.format("%-28s outcome=%s achievedY/W=%.3f demand=%s achF=%s achT=%s%n",
                    key.translationKey(), s.allocation().outcome(), y / weight, s.demand(),
                    s.allocation().achieved().forceNewtons(), s.allocation().achieved().torqueNewtonMetres()));
            if (y < 0.95 * weight) {
                failures.add(key.translationKey() + " delivered " + (y / weight) + " of the vertical force asked");
            }
        }
        System.out.println(log);
        manager.stop();
        assertTrue(failures.isEmpty(), failures + "\n" + log);
    }
}
