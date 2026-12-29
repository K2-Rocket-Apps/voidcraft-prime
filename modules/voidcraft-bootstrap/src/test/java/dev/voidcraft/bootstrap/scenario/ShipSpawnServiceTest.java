package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.devcommand.DevCommandException;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerBlockRatings;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorState;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * {@code /voidcraftdev ship spawn}: a whole Endeavour, or a target drone, built beside the player
 * while a scenario runs, without touching that scenario or any ship it holds, and taken away again
 * with everything its build held.
 */
class ShipSpawnServiceTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000c041");
    /** Where the player stands to spawn: well clear of the sandbox's arena, which lies beside the origin. */
    private static final WorldPoint ASIDE = new WorldPoint(-600.5, FakeScenarioStage.SURFACE_Y + 1, 0.5);

    /** The in-process server with the sandbox's Endeavour and drone up and a spawn service beside it. */
    private static final class Rig {
        final ScenarioHarness harness = new ScenarioHarness();
        final FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        final ShipSpawnService spawns = new ShipSpawnService(harness.systems, stage);
        final ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new SandboxScenario()),
                harness.systems, stage);
        final ScenarioRun scenario;

        Rig() {
            harness.spawns = spawns;
            harness.step(null);
            manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                    new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER))
                    .withShip(CommandShips.ENDEAVOUR.id()));
            scenario = manager.active().orElseThrow();
            harness.runUntil(manager, 6_000,
                    () -> scenario.lifecycle() == ScenarioLifecycle.RUNNING || scenario.lifecycle().ended());
            assertEquals(ScenarioLifecycle.RUNNING, scenario.lifecycle(), scenario.failure() + "\n" + transcript());
        }

        int spawn(String kind) {
            List<String> lines = spawns.spawn(kind, FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.of(PLAYER));
            assertTrue(lines.get(0).startsWith("Spawning the "), lines.toString());
            return Integer.parseInt(lines.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
        }

        void runUntilBuilt(int number) {
            harness.runUntil(manager, 6_000, () -> spawns.built(number) || spawns.count() == 0);
            assertTrue(spawns.built(number), "spawned ship " + number + " was built: " + spawns.spawned() + "\n"
                    + transcript());
        }

        String transcript() {
            return String.join("\n", stage.announcements());
        }
    }

    @Test
    void anEndeavourIsSpawnedBesideThePlayerWhileTheSandboxRunsAndTheSandboxIsNotTouched() {
        Rig rig = new Rig();
        List<ScenarioShip> before = rig.scenario.context().ships();
        int ships = rig.stage.liveShips();

        int number = rig.spawn("endeavour");
        rig.runUntilBuilt(number);

        // Hers is the sandbox's Endeavour, built by the sandbox's own steps: every console bound and
        // free, her four capital cores running at their own target, never the standard 450 W cap.
        ScenarioShip spawned = rig.spawns.ship(number).orElseThrow();
        ScenarioReadouts read = new ScenarioReadouts(rig.harness.systems);
        for (StationRole role : List.of(StationRoles.HELM, StationRoles.TACTICAL, StationRoles.ENGINEERING,
                StationRoles.SCIENCE, StationRoles.CAPTAIN, StationRoles.DAMAGE_CONTROL, StationRoles.VIEWSCREEN)) {
            assertFalse(rig.harness.systems.stations().stationsOf(spawned.key(), role).isEmpty(), role + " bound");
        }
        assertFalse(read.reactors(spawned.key()).isEmpty(), "her warp cores were discovered");
        assertCapitalCoresUncapped(read, spawned);
        assertEquals(1, read.components(spawned.key(), WeaponTypes.BEAM_MOUNT).size());
        assertTrue(rig.transcript().contains("[SPAWN] Endeavour spawned as ship#" + spawned.key().value()),
                rig.transcript());
        assertTrue(rig.transcript().contains("/voidcraftdev ship despawn " + number), rig.transcript());

        // The sandbox did not notice: the same run, still running, with the same two ships.
        assertSame(rig.scenario, rig.manager.active().orElseThrow());
        assertEquals(ScenarioLifecycle.RUNNING, rig.scenario.lifecycle());
        assertEquals(before, rig.scenario.context().ships());
        assertEquals(ships + 1, rig.stage.liveShips());
        assertTrue(rig.spawns.spawned().get(0).contains("built"), rig.spawns.spawned().toString());

        // It stays standing while the sandbox runs on...
        rig.harness.runUntil(rig.manager, ShipSpawnService.HOLD_TICKS + 40, () -> false);
        assertTrue(rig.spawns.built(number), "a spawned ship holds past its step's renewal: " + rig.spawns.spawned());

        // ...and despawn takes away her ship, her pad and her force-loads, and nothing of the sandbox's.
        int pads = rig.stage.padsStanding();
        int forced = rig.stage.forcedChunks();
        List<String> lines = rig.spawns.despawn(Integer.toString(number));
        assertTrue(lines.get(0).contains("given back"), lines.toString());
        assertEquals(0, rig.spawns.count());
        assertEquals(ships, rig.stage.liveShips());
        assertEquals(pads - 1, rig.stage.padsStanding(), "her one pad is lifted");
        assertTrue(rig.stage.forcedChunks() < forced, "her site's and shipyard's chunks are released");
        rig.harness.step(rig.manager);
        var state = rig.harness.systems.directory().stateOf(spawned.key());
        assertTrue(!state.isAvailable() || state.orElseThrow() == ShipLifecycleState.RETIRED,
                "her ship is retired or pruned: " + state);
        assertEquals(ScenarioLifecycle.RUNNING, rig.scenario.lifecycle());
        assertEquals(before, rig.scenario.context().ships());
    }

    @Test
    void aHalcyonIsSpawnedWithHerOneConnSeatAndNothingElseToCrew() {
        Rig rig = new Rig();
        int number = rig.spawn("halcyon");
        rig.runUntilBuilt(number);
        ScenarioShip halcyon = rig.spawns.ship(number).orElseThrow();
        assertEquals(1, rig.harness.systems.stations().stationsOf(halcyon.key(), StationRoles.CONN).size());
        assertTrue(rig.harness.systems.stations().stationsOf(halcyon.key(), StationRoles.HELM).isEmpty());
        ScenarioReadouts read = new ScenarioReadouts(rig.harness.systems);
        assertEquals(HalcyonHull.REACTORS.size(), read.reactors(halcyon.key()).size());
        read.reactors(halcyon.key()).values().forEach(status ->
                assertEquals(ReactorMode.RUNNING, status.state().mode(), "light cores run uncapped"));
        assertTrue(rig.transcript().contains("[SPAWN] Halcyon spawned as ship#" + halcyon.key().value()),
                rig.transcript());
        List<String> lines = rig.spawns.despawn(Integer.toString(number));
        assertTrue(lines.get(0).contains("given back"), lines.toString());
    }

    /**
     * Endeavour 2's warp cores are all CAPITAL (her refit), coolable at their whole rating (Issue #271), so her setup
     * engineer has no standard core to cap. The cap step used to wait for one until its 1,200-tick watchdog fired and
     * rolled the whole ship back about a minute after she was spawned.
     */
    @Test
    void anEndeavourTwoIsSpawnedAndStandsWithHerCapitalCoresRunningUncapped() {
        Rig rig = new Rig();
        int number = rig.spawn("endeavour2");
        rig.runUntilBuilt(number);
        ScenarioShip spawned = rig.spawns.ship(number).orElseThrow();
        ScenarioReadouts read = new ScenarioReadouts(rig.harness.systems);
        assertFalse(read.generators(spawned.key()).isEmpty(), "her warp cores were discovered");
        read.generators(spawned.key()).forEach(core -> assertEquals(ComponentGrade.CAPITAL, core.grade(),
                "every core on her is capital: " + core));
        assertFalse(read.reactors(spawned.key()).isEmpty(), "her reactors report");
        read.reactors(spawned.key()).values().forEach(status ->
                assertEquals(ReactorMode.RUNNING, status.state().mode(), "capital cores run uncapped"));
        assertTrue(rig.transcript().contains("Endeavour 2 spawned as ship#" + spawned.key().value()),
                rig.transcript());
        assertFalse(rig.transcript().contains("timed out"), rig.transcript());

        // She stays standing past the minute the cap step's watchdog used to take her away in.
        rig.harness.runUntil(rig.manager, ShipSpawnService.HOLD_TICKS + 40, () -> false);
        assertTrue(rig.spawns.built(number), "she stays standing: " + rig.spawns.spawned());
        List<String> lines = rig.spawns.despawn(Integer.toString(number));
        assertTrue(lines.get(0).contains("given back"), lines.toString());
    }

    /** Endeavour 3's equipment is STANDARD, but her four cores stay CAPITAL and uncapped (PR #1065). */
    @Test
    void anEndeavourThreeSpawnsWithStandardEquipmentAndCapitalCoresUncapped() {
        Rig rig = new Rig();
        int number = rig.spawn("endeavour3");
        rig.runUntilBuilt(number);
        ScenarioShip spawned = rig.spawns.ship(number).orElseThrow();
        ScenarioReadouts read = new ScenarioReadouts(rig.harness.systems);
        assertFalse(read.reactors(spawned.key()).isEmpty(), "her reactors report");
        assertCapitalCoresUncapped(read, spawned);
        assertEquals(ComponentGrade.STANDARD, read.components(spawned.key(), WeaponTypes.BEAM_MOUNT).get(0).grade(),
                "her equipment is STANDARD");
        assertTrue(rig.transcript().contains("Endeavour 3 spawned as ship#" + spawned.key().value()),
                rig.transcript());
        assertFalse(rig.transcript().contains("timed out"), rig.transcript());
        assertTrue(rig.spawns.despawn(Integer.toString(number)).get(0).contains("given back"));
    }

    /** Every Endeavour core is CAPITAL, RUNNING, left at its automatic target and coolable at 4,096 W. */
    static void assertCapitalCoresUncapped(ScenarioReadouts read, ScenarioShip ship) {
        List<ComponentRecord> cores = read.generators(ship.key());
        assertEquals(4, cores.size(), "her four warp cores: " + cores);
        cores.forEach(core -> assertEquals(ComponentGrade.CAPITAL, core.grade(), "a capital core: " + core));
        assertEquals(4, read.reactors(ship.key()).size(), "each core reports");
        read.reactors(ship.key()).values().forEach(status -> {
            assertEquals(ReactorMode.RUNNING, status.state().mode());
            assertEquals(ReactorState.TARGET_AUTO, status.state().targetWatts(),
                    "a capital core follows load, never the standard 450 W cap: " + status.state());
            assertEquals(PowerBlockRatings.reactorCoreWatts(ComponentGrade.CAPITAL), status.declaredCapacityWatts());
            assertTrue(status.profile().coolableWatts() >= status.declaredCapacityWatts(),
                    "she can run at all 4,096 W without gaining heat: " + status.profile());
        });
    }

    @Test
    void aDroneIsSpawnedAndALostOneGivesBackWhatItHeld() {
        Rig rig = new Rig();
        int pads = rig.stage.padsStanding();
        int number = rig.spawn("drone");
        rig.runUntilBuilt(number);
        ScenarioShip drone = rig.spawns.ship(number).orElseThrow();
        ScenarioReadouts read = new ScenarioReadouts(rig.harness.systems);
        assertEquals(1, read.components(drone.key(), WeaponTypes.BEAM_MOUNT).size(), "the drone's one turret");
        assertEquals(pads + 1, rig.stage.padsStanding());

        // Deleted by an operator with the engine's own command: the service notices and lifts its pad.
        rig.stage.deleteShip(drone.ticket().orElseThrow());
        rig.harness.runUntil(rig.manager, ShipSpawnService.SUPERVISE_PERIOD * 3, () -> rig.spawns.count() == 0);
        assertEquals(0, rig.spawns.count(), rig.spawns.spawned().toString());
        assertEquals(pads, rig.stage.padsStanding(), "the lost drone's pad was lifted");
        assertTrue(rig.transcript().contains("lost: ship#" + drone.key().value() + " is gone"), rig.transcript());
        assertEquals(ScenarioLifecycle.RUNNING, rig.scenario.lifecycle());
    }

    /**
     * Every kind the service can spawn is built by its own steps, and by no other kind's. The map is
     * exhaustive over {@link ShipSpawnService.Kind}: a kind added without an entry fails here, as it would
     * fail to compile in the service's switch, instead of quietly being built as a drone.
     */
    @Test
    void everyKindIsBuiltByItsOwnSteps() {
        java.util.Map<ShipSpawnService.Kind, String> marker = new java.util.EnumMap<>(ShipSpawnService.Kind.class);
        marker.put(ShipSpawnService.Kind.ENDEAVOUR, "endeavour-pad");
        marker.put(ShipSpawnService.Kind.ENDEAVOUR_2, "e2--endeavour-pad");
        marker.put(ShipSpawnService.Kind.ENDEAVOUR_3, "e3--endeavour-pad");
        marker.put(ShipSpawnService.Kind.ENDEAVOUR_4, "e4--endeavour-pad");
        marker.put(ShipSpawnService.Kind.ENDEAVOUR_5, "e5--endeavour-pad");
        marker.put(ShipSpawnService.Kind.RESOLUTION, "resolution-pad");
        marker.put(ShipSpawnService.Kind.RESOLUTION_2, "resolution2-pad");
        marker.put(ShipSpawnService.Kind.RESOLUTION_3, "resolution3-pad");
        marker.put(ShipSpawnService.Kind.RESOLUTION_4, "resolution4-pad");
        marker.put(ShipSpawnService.Kind.RESOLUTION_5, "resolution5-pad");
        marker.put(ShipSpawnService.Kind.DRONE, "drone-pad");
        marker.put(ShipSpawnService.Kind.STRAKE, "strake-pad");
        marker.put(ShipSpawnService.Kind.HALCYON, "halcyon-pad");
        marker.put(ShipSpawnService.Kind.TEMPEST, "uss-tempest-assemble");
        marker.put(ShipSpawnService.Kind.COSCO, "uss-cosco-assemble");
        marker.put(ShipSpawnService.Kind.BASTION, "bastion-pad");
        marker.put(ShipSpawnService.Kind.HORIZON, "horizon-pad");
        marker.put(ShipSpawnService.Kind.THESSALY, "thessaly-pad-0");
        marker.put(ShipSpawnService.Kind.CONCORDANCE, "concordance-pad-0");
        marker.put(ShipSpawnService.Kind.AETERNUM, "aeternum-pad-0");
        assertEquals(java.util.EnumSet.allOf(ShipSpawnService.Kind.class), marker.keySet(),
                "a build marker for every kind the service spawns");
        assertEquals(java.util.Set.copyOf(marker.values()).size(), marker.size(), "the markers tell kinds apart");

        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ShipSpawnService spawns = new ShipSpawnService(harness.systems, stage);
        harness.spawns = spawns;
        harness.step(null);
        assertEquals(
                List.of("endeavour", "endeavour2", "endeavour3", "endeavour4", "endeavour5", "resolution",
                        "resolution2", "resolution3", "resolution4", "resolution5", "drone", "strake", "halcyon",
                        "tempest", "cosco", "bastion", "horizon", "thessaly", "concordance", "aeternum"),
                spawns.kinds());
        for (ShipSpawnService.Kind kind : ShipSpawnService.Kind.values()) {
            List<String> told = spawns.spawn(kind.id, FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.of(PLAYER));
            int number = Integer.parseInt(told.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
            List<String> labels = spawns.labels(number);
            assertTrue(labels.contains("survey") && labels.contains("spawned") && labels.contains("stands"),
                    kind + " surveys, reports and stands: " + labels);
            for (java.util.Map.Entry<ShipSpawnService.Kind, String> each : marker.entrySet()) {
                assertEquals(each.getKey() == kind, labels.contains(each.getValue()),
                        kind + " is built by the " + each.getKey() + " steps only: " + labels);
            }
            spawns.despawn("all");
        }
        // The Tempest's steps are the Tempest's, not the Cosco's under another name: the steps both capital hulls
        // share are labelled for the hull they build.
        List<String> told = spawns.spawn("tempest", FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.of(PLAYER));
        int number = Integer.parseInt(told.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
        List<String> labels = spawns.labels(number);
        assertTrue(labels.contains("uss-tempest-fit")
                && labels.stream().noneMatch(each -> each.contains("cosco-assemble")),
                "the Tempest is assembled and fitted as the Tempest: " + labels);
        spawns.despawn("all");
    }

    /**
     * Issue #999's gallery: a Cosco let go freely on the ground beside four other ships, on a server that kept falling
     * behind, left her drydock upwards at hundreds of metres a second (2026-12-28). A spawned Cosco is held on the
     * Tempest's drydock clamps instead, over pylons that stop short of her plating, until the first thrust is published
     * for her. The sandbox's Cosco, whose free rest is the measured one, is not changed.
     */
    @Test
    void aSpawnedCoscoIsHeldOnHerDrydockClampsAsTheTempestIs() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ShipSpawnService spawns = new ShipSpawnService(harness.systems, stage);
        harness.spawns = spawns;
        harness.step(null);
        for (String kind : List.of("cosco", "tempest")) {
            List<String> told = spawns.spawn(kind, FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.of(PLAYER));
            int number = Integer.parseInt(told.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
            List<String> descriptions = spawns.descriptions(number);
            assertTrue(descriptions.contains("hold her on her drydock clamps, whole"),
                    kind + " is held on her clamps: " + descriptions);
            assertFalse(descriptions.contains("let her settle on her drydock, whole"),
                    kind + " is never let go to settle freely: " + descriptions);
            spawns.despawn("all");
        }
    }

    @Test
    void theTempestIsSpawnedInAnArenaThatHoldsHerAndNothingElse() {
        ArenaPlan arena = ShipSpawnService.Kind.TEMPEST.arena;
        dev.voidcraft.model.space.BlockRegion hull = new dev.voidcraft.bootstrap.scenario.cosco.CoscoShape(
                dev.voidcraft.bootstrap.scenario.cosco.HullProfile.TEMPEST.length(),
                dev.voidcraft.bootstrap.scenario.cosco.HullProfile.TEMPEST.tuning()).bounds();
        assertTrue(arena.minDx() <= hull.min().x() - CoscoSandbox.ARENA_MARGIN
                && arena.maxDx() >= hull.max().x() + CoscoSandbox.ARENA_MARGIN, "her beam and a margin: " + arena);
        assertTrue(arena.minDz() <= hull.min().z() - CoscoSandbox.ARENA_MARGIN
                && arena.maxDz() >= hull.max().z() + CoscoSandbox.ARENA_MARGIN, "her length and a margin: " + arena);
        assertTrue(arena.maxDz()
                < CoscoSandbox.arena(dev.voidcraft.bootstrap.scenario.cosco.HullProfile.TEMPEST).maxDz(),
                "no drone line off her bow when she is spawned alone");
    }

    @Test
    void refusalsSayWhy() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ShipSpawnService spawns = new ShipSpawnService(harness.systems, stage);
        harness.spawns = spawns;
        harness.step(null);

        DevCommandException unknown = assertThrows(DevCommandException.class,
                () -> spawns.spawn("enterprise", FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.of(PLAYER)));
        assertTrue(
                unknown.getMessage().contains("endeavour, endeavour2, endeavour3, endeavour4, endeavour5, resolution,"
                        + " resolution2, resolution3, resolution4, resolution5, drone, strake, halcyon, tempest,"
                        + " cosco, bastion, horizon, thessaly, concordance"),
                unknown.getMessage());

        spawns.spawn("drone", FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.of(PLAYER));
        DevCommandException busy = assertThrows(DevCommandException.class,
                () -> spawns.spawn("drone", FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.of(PLAYER)));
        assertTrue(busy.getMessage().contains("still being built"), busy.getMessage());

        assertThrows(DevCommandException.class, () -> spawns.despawn("7"));
        assertThrows(DevCommandException.class, () -> spawns.despawn("seven"));
        assertEquals(List.of("spawned ship 1 (Target Drone) despawned; everything its build held was given back"),
                spawns.despawn("all"));
        assertEquals(0, stage.liveShips() + stage.padsStanding(), "a build stopped halfway leaves nothing behind");
        assertEquals(List.of("no spawned ships to take away"), spawns.despawn("all"));
    }

    @Test
    void aFailedBuildGivesBackWhatItTookAndSaysWhy() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ShipSpawnService spawns = new ShipSpawnService(harness.systems, stage);
        harness.spawns = spawns;
        harness.step(null);
        // Somebody stands on every candidate site.
        stage.occupy(dev.voidcraft.model.space.BlockRegion.between(
                new dev.voidcraft.model.space.BlockCell(-2_000, 0, -2_000),
                new dev.voidcraft.model.space.BlockCell(2_000, 300, 2_000)), "a villager");
        spawns.spawn("endeavour", FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.of(PLAYER));
        harness.runUntil(null, ScenarioBuild.SURVEY_TIMEOUT + 20, () -> spawns.count() == 0);
        assertEquals(0, spawns.count());
        String transcript = String.join("\n", stage.announcements());
        assertTrue(transcript.contains(
                "[SPAWN] spawned ship 1 (Endeavour) failed: step survey: no safe arena near you"), transcript);
        assertEquals(0, stage.forcedChunks(), "every candidate's chunks were released");
        assertEquals(0, stage.liveShips());
        int farthest = ShipSpawnService.RINGS[ShipSpawnService.RINGS.length - 1];
        assertTrue(farthest >= 300, "the farthest ring clears a capital hull the player stands aboard");
    }
}
