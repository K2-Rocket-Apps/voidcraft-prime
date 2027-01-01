package dev.voidcraft.replication.tactical;

import dev.voidcraft.contract.tactical.FireResultProjection;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationSession;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.LongPredicate;

/**
 * Change-only delivery of each Tactical seat's fire results to the player at that seat (ADR-0067).
 *
 * <p>The same contract {@link TacticalReadinessCoordinator} keeps, narrowed to one seat: the caller
 * supplies the complete frame of weapons-permitted, online seats each tick; a pair that leaves the
 * frame — the player stood up, or the role lost {@code WEAPONS} — is actively cleared, so a result
 * can never outlive the seat it answered; a reconnected observer is sent its current results at
 * once.
 *
 * <p><b>Why no interval gate.</b> The readiness report changes by itself, as heat and charge move;
 * a result changes only when the seat's own press is answered, and presses are already bounded by
 * the station pipeline's rate limit. A seat therefore receives at most one small delivery per
 * answered press, and the gunner sees each answer on the tick it was decided — which is the point
 * of the channel. A tick in which nothing changed costs one comparison per seated gunner.
 *
 * <p>Single-threaded by contract: the server game thread owns an instance.
 */
public final class FireResultCoordinator {

    private final Map<ObserverShip, FireResultProjection> delivered = new LinkedHashMap<>();

    /**
     * The seats owed results for one ship: every open, online session whose role holds
     * {@code WEAPONS}. The same admission {@code BridgeReadoutEntitlements} applies, plus the one
     * domain every fire and launch command requires.
     *
     * @param stations the authoritative station protocol
     * @param ship the ship
     * @param online whether an actor id currently has a live connection
     * @return the seats, in session order
     */
    public static List<Seat> seatsOf(StationProtocol stations, ShipKey ship, LongPredicate online) {
        Objects.requireNonNull(stations, "stations");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(online, "online");
        StationPermissions permissions = stations.permissions();
        List<Seat> seats = new ArrayList<>();
        for (StationSession session : stations.sessionsOf(ship)) {
            // A server seat's presses are answered to nobody (task #53): ENGAGE ALL's Tactical seat acts in a
            // player's name, and its answers replaced theirs on the console's firing line.
            if (session.state() == SessionState.OPEN && !session.serverSeat() && online.test(session.actor().value())
                    && permissions.allows(session.role(), CommandDomain.WEAPONS)) {
                seats.add(new Seat(session.actor().value(), session.key()));
            }
        }
        return List.copyOf(seats);
    }

    /**
     * Publishes one complete frame.
     *
     * @param frame every weapons-permitted, online seat, per ship
     * @param results each seat's latest results, newest last
     * @param sink the transport boundary
     * @return how many deliveries were queued
     */
    public int publish(Map<ShipKey, List<Seat>> frame, Function<SessionKey, List<FireResult>> results, Sink sink) {
        return publish(frame, results, seat -> java.util.Optional.empty(), sink);
    }

    /**
     * Publishes one complete frame, with each seat's last bank fire (Issue #272, ADR-0071).
     *
     * @param frame every weapons-permitted, online seat, per ship
     * @param results each seat's latest results, newest last
     * @param salvos each seat's last bank fire
     * @param sink the transport boundary
     * @return how many deliveries were queued
     */
    public int publish(Map<ShipKey, List<Seat>> frame, Function<SessionKey, List<FireResult>> results,
            Function<SessionKey, java.util.Optional<dev.voidcraft.model.firecontrol.SalvoResult>> salvos, Sink sink) {
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(results, "results");
        return publish(frame, results, salvos, seat -> java.util.Optional.empty(), sink);
    }

    /** Keep a late bank strike scoped to the same seat as the command and its single-shot history. */
    public int publish(Map<ShipKey, List<Seat>> frame, Function<SessionKey, List<FireResult>> results,
            Function<SessionKey, java.util.Optional<dev.voidcraft.model.firecontrol.SalvoResult>> salvos,
            Function<SessionKey, java.util.Optional<FireResult>> impacts, Sink sink) {
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(results, "results");
        Objects.requireNonNull(salvos, "salvos");
        Objects.requireNonNull(impacts, "impacts");
        Objects.requireNonNull(sink, "sink");
        Set<ObserverShip> retained = new LinkedHashSet<>();
        int published = 0;
        for (Map.Entry<ShipKey, List<Seat>> entry : frame.entrySet()) {
            ShipKey ship = Objects.requireNonNull(entry.getKey(), "ship");
            for (Seat seat : entry.getValue()) {
                ObserverShip key = new ObserverShip(seat.observerId(), ship);
                if (!retained.add(key)) {
                    // One player holding two weapons seats on one ship is sent the first seat's.
                    continue;
                }
                List<FireResult> held = results.apply(seat.session());
                var salvo = salvos.apply(seat.session());
                var impact = impacts.apply(seat.session()).filter(hit ->
                        FireResultProjection.fitsImpact(held.size(), salvo));
                FireResultProjection projection = new FireResultProjection(
                        held.size() > FireResultProjection.MAXIMUM_RESULTS
                                ? held.subList(held.size() - FireResultProjection.MAXIMUM_RESULTS, held.size())
                                : held,
                        salvo, impact);
                FireResultProjection before = delivered.get(key);
                if (projection.equals(before)
                        || (before == null && projection.results().isEmpty() && projection.salvo().isEmpty())) {
                    continue;
                }
                if (sink.send(seat.observerId(), ship, projection)) {
                    delivered.put(key, projection);
                    published++;
                }
            }
        }
        for (ObserverShip stale : new ArrayList<>(delivered.keySet())) {
            if (!retained.contains(stale) && sink.clear(stale.observerId(), stale.ship())) {
                delivered.remove(stale);
            }
        }
        return published;
    }

    /**
     * Forgets one disconnected observer, so a reconnect is a full current-state delivery.
     *
     * @param observerId the observer's actor id
     */
    public void disconnect(long observerId) {
        delivered.keySet().removeIf(key -> key.observerId() == observerId);
    }

    /** @return pairs a client currently holds results for, for bounded diagnostics and tests */
    public int retainedPairs() {
        return delivered.size();
    }

    /**
     * One seat owed results.
     *
     * @param observerId the seated actor's id, which the transport addresses
     * @param session the seat's session, which the results are kept by
     */
    public record Seat(long observerId, SessionKey session) {

        public Seat {
            Objects.requireNonNull(session, "session");
        }
    }

    /** Transport boundary; false means the channel could not queue this delivery. */
    public interface Sink {

        /**
         * Queues one projection.
         *
         * @param observerId the addressed observer
         * @param ship the ship the seat stands on
         * @param projection the seat's results
         * @return whether the channel accepted it
         */
        boolean send(long observerId, ShipKey ship, FireResultProjection projection);

        /**
         * Queues one removal.
         *
         * @param observerId the addressed observer
         * @param ship the ship whose results the client must drop
         * @return whether the channel accepted it
         */
        boolean clear(long observerId, ShipKey ship);
    }

    private record ObserverShip(long observerId, ShipKey ship) {
    }
}
