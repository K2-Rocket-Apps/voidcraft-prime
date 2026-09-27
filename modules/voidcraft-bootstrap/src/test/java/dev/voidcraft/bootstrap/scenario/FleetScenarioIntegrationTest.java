package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * {@code scenario fleet 3} in-process: the Endeavour, free of crew, against three corvettes laid on
 * her from ahead and both beams. They open fire in turn and her shields take it; the player, at her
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
        harness.runUntil(manager, 6_000, () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        String transcript = String.join("\n", stage.announcements());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n" + transcript);
        DogfightScenarioIntegrationTest.assertBeats(stage, "Endeavour built:", "Corvette 1 on station dead ahead",
                "Corvette 2 on station off her port beam", "Corvette 3 on station off her starboard beam",
                "3 corvettes stand round her",
                "OPEN FIRE: 3 corvettes");
        assertFalse(stage.observerGuarded(PLAYER), "the player's hands are free");

        ScenarioContext ctx = run.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ScenarioShip endeavour = ctx.ship(FleetScenario.ENDEAVOUR);
        assertEquals(6, ctx.crew().seats().size(), "a gunner and an engineer on each corvette, nobody on her: "
                + ctx.crew().seats());
        for (int i = 0; i < 3; i++) {
            ScenarioShip corvette = ctx.ship(FleetScenario.name(i));
            assertEquals(1, read.components(corvette.key(), WeaponTypes.BEAM_MOUNT).size(), corvette + " turret");
        }

        // They fire in turn, and her shields take it.
        harness.runUntil(manager, 1_200, () -> read.shieldTally(endeavour.key()).hits() >= 3);
        assertTrue(read.shieldTally(endeavour.key()).hits() >= 3,
                "the corvettes' beams reached her shields: " + read.shieldSummary(endeavour.key()) + "\n"
                        + String.join("\n", stage.announcements()));

        // The player takes her Tactical console and fights Corvette 1, dead ahead on her turret's line.
        dev.voidcraft.model.station.SessionKey tactical = playerAtTactical(harness, ctx, endeavour);
        ComponentKey beam = read.components(endeavour.key(), WeaponTypes.BEAM_MOUNT).get(0).key();
        CrewedShip first = new CrewedShip(FleetScenario.name(0));
        int shots = 0;
        long sequence = 1;
        while (!announced(stage, "Corvette 1 is OUT") && shots < 60 && !run.lifecycle().ended()) {
            harness.runUntil(manager, 200, () -> read.weaponReady(endeavour.key(), beam) || run.lifecycle().ended());
            if (run.lifecycle().ended()) {
                break;
            }
            firePrimary(harness, ctx, endeavour, tactical, sequence++);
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

        manager.stop();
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

    private static void firePrimary(ScenarioHarness harness, ScenarioContext ctx, ScenarioShip ship,
            dev.voidcraft.model.station.SessionKey session, long sequence) {
        var press = (dev.voidcraft.adapter.fabric.bridge.TacticalFirePresets.Submit)
                dev.voidcraft.adapter.fabric.bridge.TacticalFirePresets.weaponFire(ctx.systems().bridge(), ship.key());
        var station = ctx.systems().stations().stationsOf(ship.key(), StationRoles.TACTICAL).get(0);
        var ack = harness.stationGateway.submit(new dev.voidcraft.model.station.CommandEnvelope(session, sequence,
                press.kind(), ship.handle(ctx.systems().directory()).orElseThrow(), station.id(), press.target(),
                press.payload()), ctx.now());
        assertEquals(dev.voidcraft.model.station.CommandStatus.ACCEPTED, ack.status(), ack.toString());
    }
}
