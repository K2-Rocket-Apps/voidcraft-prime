package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.DoorControlMode;
import dev.voidcraft.domain.atmosphere.DoorExtension;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * {@code /voidcraftdev ship spawn tempest}, end to end in process (Issue #337): the whole USS Tempest streamed in
 * beside the player while a sandbox runs, discovered, settled and fitted by the sandbox's own steps, and then taken
 * away. {@code ShipSpawnServiceTest} proves the service picks the right steps for the kind; this proves the steps
 * build the ship, which no other test in {@code build} does for a spawned capital hull.
 */
@Tag("capital")
class SpawnTempestCapitalTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000c041");
    private static final WorldPoint ASIDE = new WorldPoint(-600.5, FakeScenarioStage.SURFACE_Y + 1, 0.5);

    @Test
    void aTempestIsSpawnedBesideThePlayerBuiltFittedAndTakenAway() {
        ScenarioHarness harness = new ScenarioHarness();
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
        int liveBefore = stage.liveShips();

        List<String> told = spawns.spawn("tempest", FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.of(PLAYER));
        assertTrue(told.get(0).startsWith("Spawning the "), told.toString());
        int number = Integer.parseInt(told.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
        harness.runUntil(manager, 20_000, () -> spawns.built(number) || spawns.count() == 0);
        String transcript = String.join("\n", stage.announcements());
        assertTrue(spawns.built(number), "the Tempest was built: " + spawns.spawned() + "\n" + transcript);

        ScenarioShip tempest = spawns.ship(number).orElseThrow();
        ScenarioReadouts read = new ScenarioReadouts(harness.systems);
        assertTrue(transcript.contains("USS Tempest spawned as ship#" + tempest.key().value()), transcript);
        assertEquals(4, read.components(tempest.key(), WeaponTypes.BEAM_MOUNT).size(), "her four beam mounts");
        for (StationRole role : List.of(StationRoles.HELM, StationRoles.TACTICAL, StationRoles.ENGINEERING,
                StationRoles.SCIENCE, StationRoles.CAPTAIN, StationRoles.DAMAGE_CONTROL, StationRoles.VIEWSCREEN)) {
            assertTrue(harness.systems.stations().stationsOf(tempest.key(), role).size() >= 2,
                    role + " on both bridges: " + harness.systems.stations().stationsOf(tempest.key(), role));
        }
        List<ComponentRecord> doors = read.components(tempest.key(), AtmosphereTypes.DOOR);
        assertEquals(1_081, doors.size(), "every door she was planned with was discovered");
        long automatic = doors.stream()
                .map(door -> door.extension().map(DoorExtension.class::cast).orElseThrow())
                .filter(state -> !state.open() && state.controlMode() == DoorControlMode.AUTOMATIC).count();
        assertEquals(1_009, automatic, "her interior doors rest shut on their automatic policy");
        assertEquals(ScenarioLifecycle.RUNNING, scenario.lifecycle(), "the sandbox did not notice");

        List<String> lines = spawns.despawn(Integer.toString(number));
        assertTrue(lines.get(0).contains("given back"), lines.toString());
        assertEquals(0, spawns.count());
        assertEquals(liveBefore, stage.liveShips(), "her ship is gone and the sandbox's are not");
    }
}
