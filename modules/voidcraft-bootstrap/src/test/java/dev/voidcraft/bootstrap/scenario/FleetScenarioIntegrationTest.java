package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.firecontrol.ArmamentSlots;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * {@code scenario fleet 3} in-process: the Endeavour, free of crew, against three corvettes laid on
 * her from ahead and both beams. It stages first — built, crewed, the player on her bridge, nobody
 * firing — until {@code fleet start}; then they open fire in turn and her shields take it; the player, at her
 * Tactical console, fights the corvette dead ahead until its turret has no power; the battle is
 * scored from committed state; and stopping gives everything back.
 */
class FleetScenarioIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000f1ee");

    @Test
    void youAgainstThreeCorvettes() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new FleetScenario()), harness.systems, stage);
        harness.step(null);
        java.util.List<String> started = manager.start("fleet", new ScenarioStartRequest(
                FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.of(3)));
        assertEquals("Starting scenario: FLEET ACTION (3 enemy ships)", started.get(0));
        ScenarioRun run = manager.active().orElseThrow();
        ScenarioException early = assertThrows(ScenarioException.class, () -> manager.startStaged("fleet"));
        assertTrue(early.getMessage().contains("still being built"), early.getMessage());

        // Staged: everything is built, powered, shielded and crewed, the player is on her bridge,
        // and nothing fires however long they look round.
        harness.runUntil(manager, 6_000, () -> run.lifecycle() == ScenarioLifecycle.STAGED || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.STAGED, run.lifecycle(), run.failure() + "\n"
                + String.join("\n", stage.announcements()));
        ScenarioContext staged = run.context();
        ScenarioReadouts stagedRead = new ScenarioReadouts(staged.systems());
        ScenarioShip stagedEndeavour = staged.ship(FleetScenario.ENDEAVOUR);
        assertEquals(6, staged.crew().seats().size(), "the corvettes' crews are seated before the start");
        assertTrue(staged.crew().seats().stream().allMatch(staged.crew()::seated), "and in their seats");
        WorldPoint aboard = stage.boardedAt(PLAYER)
                .orElseThrow(() -> new AssertionError("the player was not put aboard"));
        var local = stagedRead.frame(stagedEndeavour).orElseThrow().toModel(aboard);
        BlockCell bridge = stagedEndeavour.local(EndeavourHull.BRIDGE_STANDING);
        assertTrue(Math.abs(local.x() - (bridge.x() + 0.5)) < 1e-6 && Math.abs(local.y() - bridge.y()) < 1e-6
                && Math.abs(local.z() - (bridge.z() + 0.5)) < 1e-6, "the player stands on her bridge: " + local);
        assertEquals("creative", stage.gameModeOf(PLAYER));
        assertTrue(manager.status("fleet").stream().anyMatch(line -> line.startsWith("State: STAGED")),
                String.join("\n", manager.status("fleet")));
        // Task #54: once built, the run holds loaded only the ground its ships stand on, not the open arena,
        // and every pad it laid is still under a forced chunk.
        BlockRegion arena = staged.requireSite().volume();
        int arenaChunks = ((arena.max().x() >> 4) - (arena.min().x() >> 4) + 1)
                * ((arena.max().z() >> 4) - (arena.min().z() >> 4) + 1);
        int held = staged.arenaChunks().stream().mapToInt(forced -> forced.chunks().size()).sum();
        assertTrue(held > 0 && held < arenaChunks, "the arena was narrowed: " + held + " of " + arenaChunks);
        for (BlockRegion ground : staged.ground()) {
            for (int x = ground.min().x() >> 4; x <= ground.max().x() >> 4; x++) {
                for (int z = ground.min().z() >> 4; z <= ground.max().z() >> 4; z++) {
                    assertTrue(stage.operatorChunkStillForced(x, z), "the chunk under " + ground + " is kept");
                }
            }
        }
        long quiet = harness.runUntil(manager, 1_000, () -> stagedRead.shieldTally(stagedEndeavour.key()).hits() > 0
                || run.lifecycle() != ScenarioLifecycle.STAGED);
        assertEquals(ScenarioLifecycle.STAGED, run.lifecycle(), "a staged fleet stays staged");
        assertEquals(0, stagedRead.shieldTally(stagedEndeavour.key()).hits(), "nobody fired at her in " + quiet
                + " staged ticks");
        assertFalse(announced(stage, "OPEN FIRE"), "no fire before the start");

        List<String> go = manager.startStaged("fleet");
        assertTrue(go.get(0).contains("STAGED -> ACTIVE"), go.toString());
        ScenarioException twice = assertThrows(ScenarioException.class, () -> manager.startStaged("fleet"));
        assertTrue(twice.getMessage().contains("nothing was started twice"), twice.getMessage());
        harness.runUntil(manager, 40, () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        String transcript = String.join("\n", stage.announcements());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n" + transcript);
        assertTrue(manager.status("fleet").stream().anyMatch(line -> line.startsWith("State: ACTIVE")));
        ScenarioException again = assertThrows(ScenarioException.class, () -> manager.startStaged("fleet"));
        assertTrue(again.getMessage().contains("already ACTIVE"), again.getMessage());
        DogfightScenarioIntegrationTest.assertBeats(stage, "Endeavour built:", "Corvette 1 on station dead ahead",
                "Corvette 2 on station off her starboard bow", "Corvette 3 on station off her port beam",
                "3 corvettes stand round her",
                "OPEN FIRE: 3 corvettes");
        assertFalse(stage.observerGuarded(PLAYER), "the player's hands are free");

        ScenarioContext ctx = run.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ScenarioShip endeavour = ctx.ship(FleetScenario.ENDEAVOUR);
        assertEquals(6, ctx.crew().seats().size(), "a gunner and an engineer on each corvette, nobody on her: "
                + ctx.crew().seats());
        assertEquals(1, stage.announcements().stream().filter(line -> line.contains("OPEN FIRE")).count(),
                "one start, one fire loop");
        for (int i = 0; i < 3; i++) {
            ScenarioShip corvette = ctx.ship(FleetScenario.name(i));
            assertEquals(1, read.components(corvette.key(), WeaponTypes.BEAM_MOUNT).size(), corvette + " turret");
            // Issue #271: a corvette is a light hull. Its turret, both cores and its emitter were
            // discovered from light-class blocks, and the registry holds them as light components.
            for (ComponentTypeId type : List.of(WeaponTypes.BEAM_MOUNT, PowerTypes.GENERATOR,
                    ShieldEmitterTypes.EMITTER)) {
                assertTrue(read.components(corvette.key(), type).stream()
                        .allMatch(record -> record.grade() == ComponentGrade.LIGHT), corvette + " " + type);
            }
        }

        // They fire in turn, and her shields take it.
        harness.runUntil(manager, 1_200, () -> read.shieldTally(endeavour.key()).hits() >= 3);
        assertTrue(read.shieldTally(endeavour.key()).hits() >= 3,
                "the corvettes' beams reached her shields: " + read.shieldSummary(endeavour.key()) + "\n"
                        + String.join("\n", stage.announcements()));

        // Corvette 2 is a torpedo boat, 150 m out on her bow: its gunner designates her from its own
        // array and launches, and a torpedo it owns is in flight in the authoritative registry.
        ScenarioShip torpedoBoat = ctx.ship(FleetScenario.name(1));
        assertEquals(1, read.components(torpedoBoat.key(), LauncherTypes.LAUNCHER_MOUNT).size(),
                torpedoBoat + " tube");
        // Its tube and magazine stay standard: a light launcher is a missile rack, and it launches torpedoes.
        assertEquals(ComponentGrade.STANDARD,
                read.components(torpedoBoat.key(), LauncherTypes.LAUNCHER_MOUNT).get(0).grade());
        assertEquals(ComponentGrade.STANDARD,
                read.components(torpedoBoat.key(), LauncherTypes.MAGAZINE).get(0).grade());
        harness.runUntil(manager, 1_600, () -> !ctx.systems().projectiles().ownedByShip(torpedoBoat.key()).isEmpty());
        assertFalse(ctx.systems().projectiles().ownedByShip(torpedoBoat.key()).isEmpty(),
                "the torpedo boat launched at her\n" + String.join("\n", stage.announcements()));

        // The player takes her Tactical console and fights Corvette 1, dead ahead on her turret's line.
        // W1 is no longer necessarily the nose beam once she also carries LIGHT phaser banks (slot order
        // is by component key); fire the beam's own slot, the mount that bears on Corvette 1.
        dev.voidcraft.model.station.SessionKey tactical = playerAtTactical(harness, ctx, endeavour);
        ComponentKey beam = read.components(endeavour.key(), WeaponTypes.BEAM_MOUNT).get(0).key();
        int beamSlot = ArmamentSlots.slotOf(ctx.systems().registry(), endeavour.key(), FireMount.WEAPON, beam);
        assertTrue(beamSlot > 0, "the nose beam is a numbered weapon slot");
        CrewedShip first = new CrewedShip(FleetScenario.name(0));
        int shots = 0;
        long sequence = 1;
        while (!announced(stage, "Corvette 1 is OUT") && shots < 60 && !run.lifecycle().ended()) {
            harness.runUntil(manager, 200, () -> read.weaponReady(endeavour.key(), beam) || run.lifecycle().ended());
            if (run.lifecycle().ended()) {
                break;
            }
            fireWeaponSlot(harness, ctx, endeavour, tactical, sequence++, beamSlot);
            shots++;
            harness.runUntil(manager, 10, () -> false);
        }
        harness.runUntil(manager, 400, () -> announced(stage, "Corvette 1 is OUT"));
        String after = String.join("\n", stage.announcements());
        System.out.println(after);
        ScenarioShip target = ctx.ship(FleetScenario.name(0));
        assertTrue(announced(stage, "Corvette 1 is OUT"), "Corvette 1 still fights after " + shots
                + " shots: " + read.shieldSummary(target.key()) + "; hull " + read.damage(target.key())
                + "; its turret " + first.weapon(ctx).map(t -> read.weaponState(target.key(), t)).orElse("gone")
                + "\n" + after);
        assertFalse(announced(stage, "Corvette 2 is OUT"), "the corvettes the player never fired at still fight\n"
                + after);
        assertTrue(after.contains("Corvette 1 is OUT of the fight") && after.contains("(1 of 3)"), after);

        manager.stop("fleet");
        assertEquals(Optional.of(new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5)), stage.returnedTo(PLAYER),
                "stopping puts the player back where they stood, not in the sky where she was");
        assertTrue(stage.boardedAt(PLAYER).isEmpty());
        assertEquals(0, stage.forcedChunks(), "force-loads");
        assertEquals(0, stage.padsStanding(), "pads");
        assertEquals(0, stage.liveShips(), "ships");
        assertEquals(0, harness.roster.size(), "enlisted crew");
        assertEquals(0, harness.protection.scoped().size(), "scoped damage claims");
        assertEquals(0, harness.scenarioDamage.size(), "damage watches");
        assertFalse(harness.stationGateway.sessionInContext(tactical), "the player's seat is closed");
    }

    @Test
    void theCountIsCheckedAndOnlyAFleetTakesOne() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new FleetScenario()).register(new SandboxScenario()), harness.systems,
                stage);
        WorldPoint here = new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5);
        ScenarioException tooMany = assertThrows(ScenarioException.class, () -> manager.start("fleet",
                new ScenarioStartRequest(FakeShipWorld.OVERWORLD, here, 0f, Optional.of(PLAYER), OptionalInt.of(9))));
        assertTrue(tooMany.getMessage().contains("1 to 8 enemy ships"), tooMany.getMessage());
        ScenarioException none = assertThrows(ScenarioException.class, () -> manager.start("sandbox",
                new ScenarioStartRequest(FakeShipWorld.OVERWORLD, here, 0f, Optional.of(PLAYER), OptionalInt.of(2))));
        assertTrue(none.getMessage().contains("takes no number"), none.getMessage());
        assertTrue(manager.active().isEmpty(), "a refused start starts nothing");
        ScenarioException nothingStaged = assertThrows(ScenarioException.class, () -> manager.startStaged("fleet"));
        assertTrue(nothingStaged.getMessage().contains("no fleet is staged"), nothingStaged.getMessage());
        ScenarioException notStaged = assertThrows(ScenarioException.class, () -> manager.startStaged("sandbox"));
        assertTrue(notStaged.getMessage().contains("nothing to start by hand"), notStaged.getMessage());
        assertTrue(manager.status("fleet").get(0).startsWith("no fleet is running"));
    }

    // ------------------------------------------------------------------ Issue #312: the outcome

    /**
     * Issue #312: the battle is won on the server's own combat status. The corvette's turret is
     * destroyed in committed component state; the status calls it MISSION_KILLED, and with no corvette
     * left in the fight the battle is a VICTORY, naming what took it out.
     */
    @Test
    void victoryWhenNoCorvetteIsLeftInTheFight() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new FleetScenario()), harness.systems, stage);
        ScenarioRun run = fighting(harness, manager, stage, 1);
        ScenarioContext ctx = run.context();
        ShipKey corvette = ctx.ship(FleetScenario.name(0)).key();
        assertEquals(ShipCombatStatus.OPERATIONAL, harness.combatStatus.status(corvette),
                "a corvette whose turret has power is in the fight");

        for (ComponentRecord turret : harness.registry.byCapability(corvette, WeaponTypes.WEAPON_MOUNT)) {
            destroy(harness, turret);
        }
        harness.runUntil(manager, 400, () -> run.lifecycle().ended());
        String transcript = String.join("\n", stage.announcements());
        assertEquals(ShipCombatStatus.MISSION_KILLED, harness.combatStatus.status(corvette), transcript);
        assertTrue(run.lifecycle().ended(), transcript);
        assertTrue(run.outcome().startsWith("VICTORY"), run.outcome() + "\n" + transcript);
        assertTrue(transcript.contains(
                        "Corvette 1 is OUT of the fight: MISSION_KILLED, weapons lost: weapon/beam_mount"),
                transcript);
    }

    /** Issue #312: every one of her generators gone is DESTROYED, and DESTROYED is a DEFEAT at once. */
    @Test
    void defeatWhenTheEndeavourIsDestroyed() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new FleetScenario()), harness.systems, stage);
        ScenarioRun run = fighting(harness, manager, stage, 1);
        ShipKey endeavour = run.context().ship(FleetScenario.ENDEAVOUR).key();

        for (ComponentRecord record : harness.registry.recordsOf(endeavour)) {
            if (record.typeId().equals(PowerTypes.GENERATOR)) {
                destroy(harness, record);
            }
        }
        harness.runUntil(manager, 400, () -> run.lifecycle().ended());
        assertEquals(ShipCombatStatus.DESTROYED, harness.combatStatus.status(endeavour));
        assertTrue(run.outcome().startsWith("DEFEAT: the Endeavour is destroyed"),
                run.outcome() + "\n" + String.join("\n", stage.announcements()));
        assertTrue(run.outcome().contains("every generator lost"), run.outcome());
    }

    /**
     * Issue #312 with ADR-0120 D4's repair window: mission-killed, she may be repaired back into the fight
     * inside 60 s; left out of it for 60 s, the battle is lost.
     */
    @Test
    void defeatWhenTheEndeavourStaysOutOfTheFightForTheRepairWindow() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new FleetScenario()), harness.systems, stage);
        ScenarioRun run = fighting(harness, manager, stage, 1);
        ShipKey endeavour = run.context().ship(FleetScenario.ENDEAVOUR).key();
        // This drill measures how long an unrepaired ship stays out. Its newly fitted drone waits for a crew order.
        assertTrue(harness.drones.command(endeavour, new DroneCommand.SetAuto(false)).isEmpty());
        List<ComponentRecord> armament = new java.util.ArrayList<>(
                harness.registry.byCapability(endeavour, WeaponTypes.WEAPON_MOUNT));
        armament.addAll(harness.registry.byCapability(endeavour, LauncherTypes.LAUNCHER_CAPABILITY));
        assertFalse(armament.isEmpty());

        armament.forEach(record -> destroy(harness, record));
        harness.runUntil(manager, 40, () -> announced(stage, "Endeavour is OUT of the fight"));
        assertEquals(ShipCombatStatus.MISSION_KILLED, harness.combatStatus.status(endeavour));
        assertTrue(announced(stage, "Repair her within 60 s"), String.join("\n", stage.announcements()));

        // Halfway through the window her crew bring one mount back: she is back in the fight.
        harness.runUntil(manager, FleetScenario.REPAIR_WINDOW_TICKS / 2, () -> run.lifecycle().ended());
        assertFalse(run.lifecycle().ended(), run.outcome());
        repair(harness, armament.get(0));
        harness.runUntil(manager, 40, () -> announced(stage, "Endeavour is BACK in the fight"));
        assertEquals(ShipCombatStatus.OPERATIONAL, harness.combatStatus.status(endeavour));
        assertTrue(announced(stage, "Endeavour is BACK in the fight"), String.join("\n", stage.announcements()));

        // Out again, and this time nobody repairs her: the window runs out and the battle is lost.
        destroy(harness, armament.get(0));
        harness.runUntil(manager, FleetScenario.REPAIR_WINDOW_TICKS + 100, () -> run.lifecycle().ended());
        assertTrue(run.outcome().startsWith("DEFEAT: the Endeavour was out of the fight for 60 s"),
                run.outcome() + "\n" + String.join("\n", stage.announcements()));
    }

    /** Starts a fleet of {@code count} corvettes and runs it past staging to the open-fire beat. */
    private static ScenarioRun fighting(ScenarioHarness harness, ScenarioManager manager, FakeScenarioStage stage,
            int count) {
        harness.step(null);
        manager.start("fleet", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.of(count)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000, () -> run.lifecycle() == ScenarioLifecycle.STAGED || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.STAGED, run.lifecycle(), run.failure() + "\n"
                + String.join("\n", stage.announcements()));
        manager.startStaged("fleet");
        harness.runUntil(manager, 40, () -> announced(stage, "OPEN FIRE"));
        assertTrue(announced(stage, "OPEN FIRE"), String.join("\n", stage.announcements()));
        harness.runUntil(manager, 40, () -> false);
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.outcome());
        return run;
    }

    /** One component destroyed in committed state, as a damage commit leaves it. */
    private static void destroy(ScenarioHarness harness, ComponentRecord record) {
        ComponentRecord live = harness.registry.get(record.key(), record.ship()).orElseThrow();
        harness.registry.update(live.key(), live.ship(), live.revision(),
                new ComponentHealth(0, live.health().maximum()), ComponentOperatingState.DESTROYED, live.extension(),
                ComponentCause.DAMAGE, harness.tick()).orElseThrow();
    }

    /** One component repaired in committed state, as a repair commit leaves it. */
    private static void repair(ScenarioHarness harness, ComponentRecord record) {
        ComponentRecord live = harness.registry.get(record.key(), record.ship()).orElseThrow();
        harness.registry.update(live.key(), live.ship(), live.revision(),
                new ComponentHealth(live.health().maximum(), live.health().maximum()),
                ComponentOperatingState.OPERATIONAL, live.extension(), ComponentCause.REPAIR, harness.tick())
                .orElseThrow();
    }

    private static boolean announced(FakeScenarioStage stage, String fragment) {
        return stage.announcements().stream().anyMatch(line -> line.contains(fragment));
    }

    private static dev.voidcraft.model.station.SessionKey playerAtTactical(
            ScenarioHarness harness, ScenarioContext ctx, ScenarioShip ship) {
        dev.voidcraft.model.station.SessionKey session = new dev.voidcraft.model.station.SessionKey(9_071L, 1);
        var station = ctx.systems().stations().stationsOf(ship.key(), StationRoles.TACTICAL).get(0);
        harness.stationGateway.openSession(session, dev.voidcraft.model.actor.ActorKeys.fromUuid(PLAYER),
                ship.handle(ctx.systems().directory()).orElseThrow(), station.id(),
                dev.voidcraft.model.station.StationAccessMode.SERVER, ctx.now()).orElseThrow();
        harness.stationGateway.acquire(session, ctx.now()).orElseThrow();
        return session;
    }

    private static void fireWeaponSlot(ScenarioHarness harness, ScenarioContext ctx, ScenarioShip ship,
            dev.voidcraft.model.station.SessionKey session, long sequence, int slot) {
        var press = (dev.voidcraft.adapter.fabric.bridge.TacticalFirePresets.Submit)
                dev.voidcraft.adapter.fabric.bridge.TacticalFirePresets.weaponFire(
                        ctx.systems().bridge(), ship.key(), slot);
        var station = ctx.systems().stations().stationsOf(ship.key(), StationRoles.TACTICAL).get(0);
        var ack = harness.stationGateway.submit(new dev.voidcraft.model.station.CommandEnvelope(session, sequence,
                press.kind(), ship.handle(ctx.systems().directory()).orElseThrow(), station.id(), press.target(),
                press.payload()), ctx.now());
        assertEquals(dev.voidcraft.model.station.CommandStatus.ACCEPTED, ack.status(), ack.toString());
    }
}
