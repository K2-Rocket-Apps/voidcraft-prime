package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationRole;
import java.util.Comparator;

/**
 * A player sitting down at a console, as a right-click seats one: the player stands at it, and the seat is
 * {@link StationAccessMode#PHYSICAL}.
 *
 * <p>A scripted crew's seat is a server seat ({@code ScriptedCrew}). It has no screen, and since ADR-0096 D3 no
 * per-seat channel delivers to a player from one, so a test asking what a player at a console is shown seats a
 * player this way.
 */
final class PlayerSeats {

    private PlayerSeats() {
    }

    /**
     * Seats a player at the ship's lowest-numbered console of a role.
     *
     * @param harness the harness
     * @param ship the ship
     * @param role the console's role
     * @param actor the player
     * @param session the transport session id to open, unique in the test
     * @return the open session
     */
    static SessionKey sit(ScenarioHarness harness, ShipKey ship, StationRole role, ActorKey actor, long session) {
        StationDescriptor station = harness.stations.stationsOf(ship, role).stream()
                .min(Comparator.comparingLong(candidate -> candidate.id().value()))
                .orElseThrow(() -> new AssertionError(ship + " has no " + role.path() + " console"));
        harness.world.placeActor(ship, actor, station.cell());
        SessionKey key = new SessionKey(session, 1L);
        harness.stationGateway.openSession(key, actor, harness.world.handleOf(ship), station.id(),
                StationAccessMode.PHYSICAL, harness.tick()).orElseThrow();
        return key;
    }
}
