package dev.voidcraft.replication.alert;

import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationSession;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongPredicate;

/**
 * Who receives one ship's Issue #161 alerts, and under which scope.
 *
 * <p>Two ways in, and a seat wins over standing aboard:
 *
 * <ol>
 *   <li><b>Seated</b> — an {@link SessionState#OPEN} station session on this ship whose actor is
 *       online, exactly {@code BridgeReadoutEntitlements}' rule, with the seat's granted domains
 *       read from {@link StationProtocol#permissions()} — the server's own table, never restated.
 *   <li><b>Aboard</b> — an online actor the composition root found on this hull, which
 *       {@code VsShipAdapter.shipCarrying} decides by the same ship-space voxel rule the station
 *       proximity check uses. They receive the HUD scope: only the kinds announced to everyone aboard,
 *       and the ship level the console lights show, never a subject.
 * </ol>
 *
 * <p>"Aboard" is proximity, not allegiance, because nothing in the repository models a crew roster
 * or an owner: ADR-0045 D3 records the same limit for station sessions, which are also granted on
 * proximity. The HUD scope is sized to that rather than to crew: a shield flash, missing hull,
 * point-defense tracers and the console alert lights are what anyone standing on the deck already
 * sees, and nothing a reactor, a lock, a sensor suite or a launch warning says reaches them.
 */
public final class ShipAlertEntitlements {

    private ShipAlertEntitlements() {
    }

    /**
     * The entitled observers of every ship in a frame.
     *
     * @param stations the authoritative station protocol
     * @param ships the ships being published
     * @param aboard which ship each online, unseated actor is standing on
     * @param online whether an actor id has a live connection
     * @return each ship's observers, seated first in session order, then aboard
     */
    public static Map<ShipKey, List<ShipAlertProjector.Observer>> frame(
            StationProtocol stations,
            Iterable<ShipKey> ships,
            Map<Long, ShipKey> aboard,
            LongPredicate online) {
        Objects.requireNonNull(stations, "stations");
        Objects.requireNonNull(ships, "ships");
        Objects.requireNonNull(aboard, "aboard");
        Objects.requireNonNull(online, "online");
        StationPermissions permissions = stations.permissions();
        // Inverted once, so the frame costs one pass over the aboard players rather than one per
        // ship: the whole frame is linear in sessions plus players.
        Map<ShipKey, List<Long>> standingOn = new LinkedHashMap<>();
        for (Map.Entry<Long, ShipKey> standing : aboard.entrySet()) {
            ShipKey ship = Objects.requireNonNull(standing.getValue(), "ship");
            standingOn.computeIfAbsent(ship, ignored -> new ArrayList<>()).add(standing.getKey());
        }
        Map<ShipKey, List<ShipAlertProjector.Observer>> frame = new LinkedHashMap<>();
        for (ShipKey ship : ships) {
            Objects.requireNonNull(ship, "ship");
            // One observer per actor. An actor holding more than one open session on this ship —
            // possible under remote or server access — is shown the union of what each seat grants,
            // which is what that actor can already command.
            Map<Long, Set<CommandDomain>> seated = new LinkedHashMap<>();
            for (StationSession session : stations.sessionsOf(ship)) {
                long actor = session.actor().value();
                if (session.state() != SessionState.OPEN || session.serverSeat() || !online.test(actor)) {
                    continue;
                }
                Set<CommandDomain> granted =
                        seated.computeIfAbsent(actor, ignored -> EnumSet.noneOf(CommandDomain.class));
                for (CommandDomain domain : CommandDomain.values()) {
                    if (permissions.allows(session.role(), domain)) {
                        granted.add(domain);
                    }
                }
            }
            List<ShipAlertProjector.Observer> observers = new ArrayList<>();
            for (Map.Entry<Long, Set<CommandDomain>> seat : seated.entrySet()) {
                observers.add(new ShipAlertProjector.Observer(seat.getKey(), true, seat.getValue()));
            }
            for (long actor : standingOn.getOrDefault(ship, List.of())) {
                if (actor > 0L && online.test(actor) && !seated.containsKey(actor)) {
                    observers.add(new ShipAlertProjector.Observer(actor, false, Set.of()));
                }
            }
            frame.put(ship, List.copyOf(observers));
        }
        return frame;
    }
}
