package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.model.power.PowerDegradeReason;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * ADR-0174's two refits, spawned through the real service, read through the power engine's own allocation once they
 * stand: no refused solve, no isolated demand and no load shed as isolated, and a plant on the network that serves her
 * loads. The original hulls' first grids passed every count and router check and still shed nearly every load; this
 * is the same reading for the refits, whose trunk is the Endeavour's conduit tree in a graded conduit.
 */
class SpawnRefitPowerTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000e45e");

    @ParameterizedTest
    @ValueSource(strings = {"endeavour4", "endeavour5"})
    void herLoadsAreOnAPoweredNetwork(String kind) {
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

        WorldPoint aside = new WorldPoint(-400.5, FakeScenarioStage.SURFACE_Y + 1, 0.5);
        List<String> told = spawns.spawn(kind, FakeShipWorld.OVERWORLD, aside, 0f, Optional.of(PLAYER));
        int number = Integer.parseInt(told.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
        harness.runUntil(manager, 6_000, () -> spawns.built(number) || spawns.count() == 0);
        assertTrue(spawns.built(number), kind + " was built: " + String.join("\n", stage.announcements()));
        ScenarioShip ship = spawns.ship(number).orElseThrow();

        harness.runUntil(manager, 200, () -> false);
        var view = harness.systems.allocation().last(ship.key()).orElseThrow();
        long isolated = view.attached().values().stream()
                .filter(share -> share.reason() == PowerShedReason.ISOLATED).count();
        long generating = view.flows().values().stream().filter(flow -> flow.generation() > 0).count();
        int demand = view.attached().values().stream().mapToInt(share -> share.demand()).sum();
        int served = view.attached().values().stream().mapToInt(share -> share.served()).sum();
        System.out.printf("REFITGRID %s networks=%d generating=%d attached=%d isolated=%d demand=%d served=%d%n", kind,
                view.flows().size(), generating, view.attached().size(), isolated, demand, served);
        assertEquals(PowerDegradeReason.NONE, view.degrade(), kind + "'s power solve was refused");
        assertEquals(0, view.isolatedDemand(), kind + " has loads on no conducting network");
        assertEquals(0L, isolated, kind + " has loads shed as isolated");
        assertTrue(generating >= 1, kind + " has no network with a plant generating on it");
        assertEquals(demand, served, kind + " sheds load while standing: served " + served + " of " + demand + " W");
        spawns.despawn("all");
    }
}
