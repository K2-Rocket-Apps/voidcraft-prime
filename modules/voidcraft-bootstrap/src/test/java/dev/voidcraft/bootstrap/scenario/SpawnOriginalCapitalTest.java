package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.power.PowerDegradeReason;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * ADR-0174's two original ships spawned through the real service, end to end on the in-process stage: streamed,
 * magazines loaded, let go, every core capped at its coolable line by a setup engineer who then stands down, and the
 * spawn reported. A live dedicated-server run found the original script capping cores with no engineer seated, which
 * failed every spawn after a whole build; nothing ran a spawn to its end before this test. Tagged {@code capital}:
 * run it with {@code ./gradlew capitalScenarioTest}.
 */
@Tag("capital")
class SpawnOriginalCapitalTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-0000000c0c0d");

    static Stream<Arguments> ships() {
        return Stream.of(Arguments.of("thessaly", ThessalyHull.SHIP_NAME, 2, 18, 6, 18),
                Arguments.of("concordance", ConcordanceHull.SHIP_NAME, 1, 24, 6, 30));
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("ships")
    void sheIsSpawnedBuiltCappedAndFree(String kind, String name, int spinals, int phasers, int tubes, int emitters) {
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

        WorldPoint aside = new WorldPoint(-1_000.5, FakeScenarioStage.SURFACE_Y + 1, 0.5);
        List<String> told = spawns.spawn(kind, FakeShipWorld.OVERWORLD, aside, 0f, Optional.of(PLAYER));
        int number = Integer.parseInt(told.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
        harness.runUntil(manager, 30_000, () -> spawns.built(number) || spawns.count() == 0);
        String transcript = String.join("\n", stage.announcements());
        assertTrue(spawns.built(number), name + " was built: " + spawns.spawned() + "\n" + transcript);
        assertTrue(transcript.contains(name + " spawned as ship#"), transcript);
        assertTrue(transcript.contains(name + ": the setup engineer stood down; every console is free"), transcript);

        ScenarioShip ship = spawns.ship(number).orElseThrow();
        assertFalse(stage.heldStill().contains(ship.key()), name + " is still held static after her build");
        ScenarioReadouts read = new ScenarioReadouts(harness.systems);
        assertEquals(spinals, read.components(ship.key(), WeaponTypes.SPINAL_MOUNT).size(), "spinals");
        assertEquals(phasers, read.components(ship.key(), WeaponTypes.PHASER_ARRAY).size(), "phasers");
        assertEquals(tubes, read.components(ship.key(), LauncherTypes.LAUNCHER_MOUNT).size(), "tubes");
        assertEquals(12, read.components(ship.key(), LauncherTypes.MAGAZINE).size(), "magazines, loaded after tubes");
        assertEquals(emitters, read.components(ship.key(), ShieldEmitterTypes.EMITTER).size(), "shield emitters");
        assertTrue(!read.reactors(ship.key()).isEmpty(), name + " reports her reactors");
        read.reactors(ship.key()).forEach((node, status) -> assertEquals(ReactorMode.RUNNING, status.state().mode(),
                name + "'s core " + node + " runs at its coolable line"));
        // Her grid as the engine sees it once she stands: every load on a conducting network with a plant on it.
        harness.runUntil(manager, 200, () -> false);
        var view = harness.systems.allocation().last(ship.key()).orElseThrow();
        long isolated = view.attached().values().stream()
                .filter(share -> share.reason() == PowerShedReason.ISOLATED).count()
                + view.consumers().values().stream().filter(share -> share.reason() == PowerShedReason.ISOLATED)
                        .count();
        System.out.printf("ORIGINALGRID %s networks=%d attached=%d consumers=%d isolatedLoads=%d isolatedDemand=%d"
                + " degrade=%s%n", name, view.flows().size(), view.attached().size(), view.consumers().size(),
                isolated, view.isolatedDemand(), view.degrade());
        long generating = view.flows().values().stream().filter(flow -> flow.generation() > 0).count();
        long consuming = view.flows().values().stream().filter(flow -> flow.consumption() > 0).count();
        long unserved = view.attached().values().stream().filter(share -> share.served() < share.demand()).count();
        java.util.Map<PowerShedReason, Long> reasons = new java.util.TreeMap<>();
        view.attached().values().forEach(share -> reasons.merge(share.reason(), 1L, Long::sum));
        int demand = view.attached().values().stream().mapToInt(share -> share.demand()).sum();
        int served = view.attached().values().stream().mapToInt(share -> share.served()).sum();
        System.out.printf("ORIGINALFLOW %s generating=%d consuming=%d unserved=%d reasons=%s demand=%d served=%d%n",
                name, generating, consuming, unserved, reasons, demand, served);
        assertEquals(PowerDegradeReason.NONE, view.degrade(), name + "'s power solve was refused");
        assertEquals(0, view.isolatedDemand(), name + " has loads on no conducting network");
        assertEquals(0L, isolated, name + " has loads shed as isolated");
        spawns.despawn("all");
    }
}
