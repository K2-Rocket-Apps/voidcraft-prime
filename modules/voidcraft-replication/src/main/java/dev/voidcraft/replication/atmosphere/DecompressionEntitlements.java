package dev.voidcraft.replication.atmosphere;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationSession;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.LongPredicate;

/**
 * The P9 rule deciding which of a ship's seated crew may be told that it is venting.
 *
 * <p>Three conditions, all of which must hold: the session is {@link SessionState#OPEN}, the seat's
 * role is granted {@link CommandDomain#DAMAGE_CONTROL} by the server's own permission table, and
 * the actor is currently online. The last is not redundant with the first — a session survives
 * briefly past the connection that opened it, and delivering to it would queue privileged topology
 * for a player who is no longer there to receive it.
 *
 * <p>This lives here rather than in the composition root because the rule is a pure function of
 * authoritative state, and the root's version of it could only be exercised with a running
 * {@code MinecraftServer}. A disclosure rule that can only be reached through a live server is a
 * disclosure rule nothing tests directly; every caller now shares this one rather than restating
 * it.
 */
public final class DecompressionEntitlements {

    private DecompressionEntitlements() {
    }

    /**
     * The entitled observers for one ship, in station-session order.
     *
     * @param stations the authoritative station protocol
     * @param ship the ship being projected
     * @param online whether an actor id currently has a live connection
     * @return one observer per entitled seat, empty when none is
     */
    public static List<DecompressionReplicationCoordinator.Observer> observersOf(
            StationProtocol stations, ShipKey ship, LongPredicate online) {
        Objects.requireNonNull(stations, "stations");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(online, "online");
        List<DecompressionReplicationCoordinator.Observer> observers = new ArrayList<>();
        for (StationSession session : stations.sessionsOf(ship)) {
            if (session.state() != SessionState.OPEN || session.serverSeat()
                    || !stations.permissions().allows(session.role(), CommandDomain.DAMAGE_CONTROL)
                    || !online.test(session.actor().value())) {
                continue;
            }
            // A seated crew member is crew: the relation the projector gates on is about whether
            // this observer belongs to the ship at all, and sitting at one of its stations is the
            // strongest possible answer. The narrower question — which of them may see the
            // interior — is the permission check above, not this field.
            observers.add(new DecompressionReplicationCoordinator.Observer(
                    session.actor().value(), ObserverRelation.OWNER, true));
        }
        return List.copyOf(observers);
    }
}
