package dev.voidcraft.replication.bridge;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationSession;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.LongPredicate;

/**
 * The rule deciding which of a ship's crew receives a bridge readout, and with which domains.
 *
 * <p>Three conditions admit a seat, exactly as {@code DecompressionEntitlements} states them: the
 * session is {@link SessionState#OPEN}, the actor is currently online, and — here — the seat is on
 * the ship being published. Online is not redundant with open: a session survives briefly past the
 * connection that opened it, and delivering to it would queue a crew roster for a player who is no
 * longer there to receive it. What an open session is and is not evidence of is stated at the
 * relation below, because the word "crew" flatters it.
 *
 * <p>Unlike the decompression rule, no domain is required to receive a readout <i>at all</i>. A
 * bridge readout's outer gate is holding a seat, because the ambient alert level and the crew
 * roster are crew information every station shares; what each domain grant decides is which
 * <i>members</i> of the readout arrive filled in. A seat granted nothing still receives the
 * ambient level and the roster and nothing else, which is what a role with no permitted surface
 * should see.
 *
 * <p>The permission table is the server's own ({@link StationProtocol#permissions()}), read here
 * rather than restated: an add-on that mints a role and grants it {@code POWER} gets Engineering's
 * detail on this channel without touching this class.
 */
public final class BridgeReadoutEntitlements {

    private BridgeReadoutEntitlements() {
    }

    /**
     * The entitled observers for one ship, in station-session order.
     *
     * @param stations the authoritative station protocol
     * @param ship the ship being projected
     * @param online whether an actor id currently has a live connection
     * @return one observer per entitled seat, empty when none is
     */
    public static List<BridgeReadoutCoordinator.Observer> observersOf(
            StationProtocol stations, ShipKey ship, LongPredicate online) {
        Objects.requireNonNull(stations, "stations");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(online, "online");
        StationPermissions permissions = stations.permissions();
        List<BridgeReadoutCoordinator.Observer> observers = new ArrayList<>();
        for (StationSession session : stations.sessionsOf(ship)) {
            // A server seat has no screen (task #53): a seat in an online player's name would otherwise be a
            // second observer for that player at the same station, and their console would show both.
            if (session.state() != SessionState.OPEN || session.serverSeat() || !online.test(session.actor().value())) {
                continue;
            }
            // Holding an open station session is what this channel means by "crew", and it is
            // worth saying what the station protocol actually grants that on, because it is less
            // than the word suggests: openSession checks replay, ship-loaded,
            // descriptor-belongs-to-ship, and then proximity — or the remote-access policy. It
            // checks no ownership and no allegiance. So a boarder who reaches a console is crew
            // here. That is the same answer DecompressionEntitlements gives and the same answer
            // the command surface already gives, because that session can scram this ship's
            // reactor: disclosing a readout to someone who can already command the ship is not an
            // escalation, and narrowing it here would make this channel disagree with the
            // protocol. Tightening station admission is Issue #18's to reopen; ADR-0045 D3 records
            // it rather than leaving it to be rediscovered.
            //
            // The relation is therefore always OWNER on this path, which means the projectors'
            // own relation gate never refuses in production. What refuses a non-crew observer is
            // this method: they are not in the frame at all.
            observers.add(new BridgeReadoutCoordinator.Observer(
                    session.actor().value(),
                    session.station(),
                    ObserverRelation.OWNER,
                    permissions.allows(session.role(), CommandDomain.FLIGHT),
                    permissions.allows(session.role(), CommandDomain.POWER),
                    permissions.allows(session.role(), CommandDomain.DAMAGE_CONTROL),
                    permissions.allows(session.role(), CommandDomain.SHIELDS),
                    permissions.allows(session.role(), CommandDomain.WEAPONS),
                    permissions.allows(session.role(), CommandDomain.SENSORS),
                    permissions.allows(session.role(), CommandDomain.COMMAND),
                    permissions.allows(session.role(), CommandDomain.TRACTOR)));
        }
        return List.copyOf(observers);
    }
}
