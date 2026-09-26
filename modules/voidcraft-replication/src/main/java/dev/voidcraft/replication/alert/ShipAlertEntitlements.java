package dev.voidcraft.replication.alert;

import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationSession;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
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
 *   <li><b>Aboard</b> — an online actor the composition root found standing on this hull. They
 *       receive the HUD scope: the ship's level and its alert kinds and counts, never a subject.
 * </ol>
 *
 * <p>"Aboard" is proximity, not allegiance, because nothing in the repository models a crew roster
 * or an owner: ADR-0045 D3 records the same limit for station sessions, which are also granted on
 * proximity. The HUD scope is sized to that: what it discloses — that the ship is at red alert and
 * that its shields were hit six times — is what its console alert lights and a shield flash
 * already tell anyone standing on the deck, and every subject (which reactor, which component,
 * which cell) stays behind a seat.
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
            List<ShipAlertProjector.Observer> observers = new ArrayList<>();
            Set<Long> seated = new HashSet<>();
            for (StationSession session : stations.sessionsOf(ship)) {
                long actor = session.actor().value();
                if (session.state() != SessionState.OPEN || !online.test(actor) || !seated.add(actor)) {
                    continue;
                }
                Set<CommandDomain> granted = EnumSet.noneOf(CommandDomain.class);
                for (CommandDomain domain : CommandDomain.values()) {
                    if (permissions.allows(session.role(), domain)) {
                        granted.add(domain);
                    }
                }
                observers.add(new ShipAlertProjector.Observer(actor, true, granted));
            }
            for (long actor : standingOn.getOrDefault(ship, List.of())) {
                if (actor > 0L && online.test(actor) && !seated.contains(actor)) {
                    observers.add(new ShipAlertProjector.Observer(actor, false, Set.of()));
                }
            }
            frame.put(ship, List.copyOf(observers));
        }
        return frame;
    }
}
