package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.automation.EngagementPhase;
import dev.voidcraft.model.automation.EngagementRules;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The owner's question (task #53, ADR-0096): "can I click out and it will still destroy, fly, do it all, when I
 * press ENGAGE ALL?" On the Endeavour, as the live run had it: a player sits at her Tactical console, lets her
 * survey array analyse the sandbox drone, presses ENGAGE ALL (weapons free, as the key orders), and closes the
 * console. Live, the automation's seat held a copy of the player's analysis that nobody refreshed once they left;
 * it went stale while her own sensors still saw the drone, and she stood off for seven seconds.
 */
class EngageAllClickOutTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000c1c0");
    private static final ActorKey ACTOR = new ActorKey(9_301L);

    @Test
    void shePursuesTheFightEveryTickAfterThePlayerClicksOut() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER))
                .withShip(CommandShips.ENDEAVOUR.id()));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000, () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n" + stage.announcements());
        ScenarioShip endeavour = run.context().ship(SandboxScenario.ENDEAVOUR);

        // A player at her Tactical console, with its controls, long enough for her survey array to analyse the
        // drone off her bow.
        SessionKey seat = PlayerSeats.sit(harness, endeavour.key(), StationRoles.TACTICAL, ACTOR, 9_301L);
        harness.stationGateway.acquire(seat, harness.tick()).orElseThrow();
        for (int tick = 0; tick < 600; tick++) {
            harness.stationGateway.touch(seat, harness.tick());
            harness.step(manager);
        }

        // ENGAGE ALL, as the console's key sends it.
        var key = harness.stations.stationsOf(endeavour.key(), StationRoles.TACTICAL).get(0);
        var ack = harness.stationGateway.submit(new CommandEnvelope(seat, 1L, StationCommandKinds.WEAPON_SET_ENGAGE_ALL,
                harness.world.handleOf(endeavour.key()), key.id(), new CommandTarget.OnShip(endeavour.key()),
                new CommandPayload.EngageAllPayload(true, EngagementRules.WEAPONS_FREE)), harness.tick());
        assertEquals(CommandStatus.ACCEPTED, ack.status(), ack.toString());
        for (int tick = 0; tick < 600 && harness.engageAll.view(endeavour.key()).phase() != EngagementPhase.ENGAGING;
                tick++) {
            harness.stationGateway.touch(seat, harness.tick());
            harness.step(manager);
        }
        assertEquals(EngagementPhase.ENGAGING, harness.engageAll.view(endeavour.key()).phase(),
                String.join("\n", harness.engageAll.inspect(endeavour.key(), harness.tick())));
        for (int tick = 0; tick < 200; tick++) {
            harness.stationGateway.touch(seat, harness.tick());
            harness.step(manager);
        }

        // The player clicks out: their seat closes. ENGAGE ALL fights on, every tick, for the next half minute.
        harness.stationGateway.closeSession(seat, harness.tick());
        for (int tick = 0; tick < 600; tick++) {
            harness.step(manager);
            assertEquals(EngagementPhase.ENGAGING, harness.engageAll.view(endeavour.key()).phase(),
                    tick + " ticks after clicking out:\n"
                            + String.join("\n", harness.engageAll.inspect(endeavour.key(), harness.tick())));
        }
        assertEquals(0, harness.engageAll.view(endeavour.key()).targetsEngaged(),
                String.join("\n", harness.engageAll.inspect(endeavour.key(), harness.tick())));
        assertTrue(harness.engageAll.view(endeavour.key()).phase().active());
        manager.stop();
    }
}
