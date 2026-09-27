package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.cascade.CascadeWire;
import dev.voidcraft.adapter.fabric.shield.ShieldImpactPacket;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.shield.ShieldImpactBroadcastHook;
import dev.voidcraft.client.shield.ShieldImpactAnchors;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldPresentationTransition;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.replication.bridge.TacticalStationProjector;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * ADR-0063 D13 in-process, on the sandbox's Endeavour: her shields start blue; a player at her
 * Tactical console, seated with a server-origin seat exactly as {@code FleetScenarioIntegrationTest}
 * seats one, commands green through the production station pipeline; her Tactical readout reports
 * green; and the next corvette shot her shields take is published carrying green, and reaches a
 * client's effect store as green through the shipped wire format. A Science seat's attempt to
 * recolour her changes nothing.
 *
 * <p>{@code scenario fleet 1} is used rather than {@code scenario sandbox} because it is the sandbox
 * Endeavour ({@code SandboxScenario.endeavour}, shared) with something shooting at her; in the
 * sandbox only the player can fire.
 */
class ShieldColourScenarioIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-0000000c0102");

    @Test
    void aColourChosenAtHerTacticalConsoleRidesTheNextHitOnHerShields() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new FleetScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("fleet", new ScenarioStartRequest(
                FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.of(1)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000, () -> run.lifecycle() == ScenarioLifecycle.STAGED || run.lifecycle().ended());
        manager.startStaged("fleet");
        harness.runUntil(manager, 40, () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(),
                run.failure() + "\n" + String.join("\n", stage.announcements()));
        ScenarioContext ctx = run.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ScenarioShip endeavour = ctx.ship(FleetScenario.ENDEAVOUR);

        // Blue by default: her bank, what her Tactical seat is told, and the corvette's first hit.
        assertEquals(ShieldColour.BLUE, read.shields(endeavour.key()).orElseThrow().colour());
        assertEquals(Optional.of(ShieldColour.BLUE), tacticalReadout(ctx, endeavour).colour());
        harness.runUntil(manager, 1_200, () -> read.shieldTally(endeavour.key()).hits() >= 1);
        assertEquals(ShieldColour.BLUE, lastHit(read, endeavour).colour(),
                "the corvette's beam reached her shields before anyone chose: " + read.shieldSummary(endeavour.key()));

        // A Science seat may not recolour her: the SHIELDS domain is Tactical's.
        CrewSeat science = ctx.crew().seat("player at Science", endeavour, StationRoles.SCIENCE, true);
        assertEquals(CommandStatus.ACCEPTED, submitColour(harness, ctx, endeavour, science.session(),
                science.station(), 1L, ShieldColour.AMBER).status(), "queued; refused at drain by role");
        harness.runUntil(manager, 4, () -> false);
        assertEquals(ShieldColour.BLUE, read.shields(endeavour.key()).orElseThrow().colour(),
                "a Science seat's colour command changes nothing");

        // The player takes her Tactical console and chooses green.
        SessionKey tactical = playerAtTactical(harness, ctx, endeavour);
        StationDescriptor station = ctx.systems().stations().stationsOf(endeavour.key(), StationRoles.TACTICAL).get(0);
        assertEquals(CommandStatus.ACCEPTED,
                submitColour(harness, ctx, endeavour, tactical, station, 1L, ShieldColour.GREEN).status());
        harness.runUntil(manager, 20,
                () -> read.shields(endeavour.key()).orElseThrow().colour() == ShieldColour.GREEN);
        assertEquals(ShieldColour.GREEN, read.shields(endeavour.key()).orElseThrow().colour());
        assertEquals(Optional.of(ShieldColour.GREEN), tacticalReadout(ctx, endeavour).colour(),
                "her Tactical seat is told the colour it chose");

        // The next hit on her shields is published green.
        int before = read.shieldTally(endeavour.key()).hits();
        harness.runUntil(manager, 1_200, () -> read.shieldTally(endeavour.key()).hits() > before);
        assertTrue(read.shieldTally(endeavour.key()).hits() > before,
                "the corvette kept firing on her: " + read.shieldSummary(endeavour.key()));
        ShieldImpactEvent hit = lastHit(read, endeavour);
        assertEquals(ShieldColour.GREEN, hit.colour(), "the published impact carries the colour her crew chose");

        // And what a nearby client is sent for it decodes green: the shipped mapping and codec.
        ShieldImpactPacket.Payload received = CascadeWire.decodeImpact(CascadeWire.encodeImpact(
                ShieldImpactBroadcastHook.payloadFor(
                        4_242L, hit.anchor(), hit.severity(), hit.collapsed(),
                        ShieldPresentationTransition.IMPACT, hit.colour())));
        assertEquals(ShieldColour.GREEN, ShieldImpactAnchors.colour(received.colourWireId()));

        manager.stop();
        assertFalse(harness.stationGateway.sessionInContext(tactical), "the player's seat is closed");
        assertEquals(0, stage.liveShips(), "ships");
    }

    private static ShieldImpactEvent lastHit(ScenarioReadouts read, ScenarioShip ship) {
        return read.shieldTally(ship.key()).last().orElseThrow();
    }

    private static TacticalStationProjection tacticalReadout(ScenarioContext ctx, ScenarioShip ship) {
        return new TacticalStationProjector().project(ctx.systems().shields(), Optional.empty(), ship.key(), true);
    }

    private static CommandAcknowledgement submitColour(ScenarioHarness harness, ScenarioContext ctx, ScenarioShip ship,
            SessionKey session, StationDescriptor station, long sequence, ShieldColour colour) {
        return harness.stationGateway.submit(new CommandEnvelope(session, sequence,
                StationCommandKinds.SHIELD_SET_COLOUR, ship.handle(ctx.systems().directory()).orElseThrow(),
                station.id(), CommandTarget.NONE, new CommandPayload.ShieldColourPayload(colour)), ctx.now());
    }

    private static SessionKey playerAtTactical(ScenarioHarness harness, ScenarioContext ctx, ScenarioShip ship) {
        SessionKey session = new SessionKey(9_081L, 1);
        StationDescriptor station = ctx.systems().stations().stationsOf(ship.key(), StationRoles.TACTICAL).get(0);
        harness.stationGateway.openSession(session, ActorKeys.fromUuid(PLAYER),
                ship.handle(ctx.systems().directory()).orElseThrow(), station.id(),
                StationAccessMode.SERVER, ctx.now()).orElseThrow();
        harness.stationGateway.acquire(session, ctx.now()).orElseThrow();
        return session;
    }
}
