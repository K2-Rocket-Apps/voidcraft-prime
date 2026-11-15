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
        return observersOf(stations, ship, online, session -> false, (session, on) -> java.util.Set.of());
    }

    /**
     * The entitled observers for one ship, the ship computers' own seats among them (ADR-0141 D5).
     *
     * <p>A ship computer's seat is a server seat with no screen, so nothing is sent to it; its readouts go only to the
     * computer's tap, which is what her computer reads. It is entitled to the detail of every domain its role grants or
     * a console claim it holds lends it: a seat that can command a console is told what that console shows, which is
     * the rule this channel already applies to every seat (see below), and no more.
     *
     * @param stations the authoritative station protocol
     * @param ship the ship being projected
     * @param online whether an actor id currently has a live connection
     * @param computerSeat true for a ship computer's own seat
     * @param claimed the domains a session holds on a ship by console claim
     * @return one observer per entitled seat, empty when none is
     */
    public static List<BridgeReadoutCoordinator.Observer> observersOf(StationProtocol stations, ShipKey ship,
            LongPredicate online, java.util.function.Predicate<StationSession> computerSeat,
            java.util.function.BiFunction<dev.voidcraft.model.station.SessionKey, ShipKey,
                    java.util.Set<CommandDomain>> claimed) {
        Objects.requireNonNull(stations, "stations");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(online, "online");
        Objects.requireNonNull(computerSeat, "computerSeat");
        Objects.requireNonNull(claimed, "claimed");
        StationPermissions permissions = stations.permissions();
        List<BridgeReadoutCoordinator.Observer> observers = new ArrayList<>();
        for (StationSession session : stations.sessionsOf(ship)) {
            if (session.state() == SessionState.OPEN && computerSeat.test(session)) {
                java.util.Set<CommandDomain> lent = claimed.apply(session.key(), ship);
                observers.add(observer(session, permissions, lent));
                continue;
            }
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
            observers.add(observer(session, permissions, java.util.Set.of()));
        }
        return List.copyOf(observers);
    }

    private static BridgeReadoutCoordinator.Observer observer(StationSession session, StationPermissions permissions,
            java.util.Set<CommandDomain> lent) {
        java.util.function.Predicate<CommandDomain> allows = domain -> permissions.allows(session.role(), domain)
                || lent.contains(domain);
        return new BridgeReadoutCoordinator.Observer(
                session.actor().value(),
                session.station(),
                ObserverRelation.OWNER,
                allows.test(CommandDomain.FLIGHT),
                allows.test(CommandDomain.POWER),
                allows.test(CommandDomain.DAMAGE_CONTROL),
                allows.test(CommandDomain.SHIELDS),
                allows.test(CommandDomain.WEAPONS),
                allows.test(CommandDomain.SENSORS),
                allows.test(CommandDomain.COMMAND),
                allows.test(CommandDomain.TRACTOR),
                allows.test(CommandDomain.TRANSPORTER));
    }
}
