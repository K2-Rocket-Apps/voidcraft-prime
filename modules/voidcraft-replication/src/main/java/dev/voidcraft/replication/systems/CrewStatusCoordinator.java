package dev.voidcraft.replication.systems;

import dev.voidcraft.contract.systems.CrewStatusProjection;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Change-only, rate-limited delivery of ADR-0127 Amendment 3's crew status, one cursor per reader.
 *
 * <p>Readers are actors, not seats: a crew member standing beside an occupied chair holds no station. The caller names
 * every reader each tick ({@link #entitled}); one who is no longer named, or now reads another ship, is actively
 * cleared, so stepping away from the chair leaves nothing on the client. A ship's status is built at most once per
 * {@link #INTERVAL_TICKS} however many read it and however their gates fall, and not at all for a ship nobody reads.
 * The change gate compares the display-quantised status with what the client holds, so a settled hull costs nothing on
 * the wire. A reader held back for a tick (a larger packet went to them) keeps their place: held back is not gone.
 *
 * <p>Single-threaded by contract: the server game thread owns an instance and calls it in the publish phase.
 */
public final class CrewStatusCoordinator {

    /** The fewest ticks between two deliveries to one reader, as the systems display's. */
    public static final int INTERVAL_TICKS = ShipSystemsCoordinator.INTERVAL_TICKS;

    private final Map<Long, ShipKey> reading = new LinkedHashMap<>();
    private final Map<Long, CrewStatusProjection> delivered = new LinkedHashMap<>();
    private final Map<Long, Long> considered = new LinkedHashMap<>();
    private final Map<ShipKey, Built> built = new LinkedHashMap<>();

    /** A ship's status as last built, and when. */
    private record Built(long tick, Optional<CrewStatusProjection> status) {
    }

    /**
     * Who may read a ship's crew status (ADR-0127 Amendment 3): the chair's readers, except that on a ship in a match
     * only her own crew may (ADR-0123). Outside a match, a reader is anyone aboard the chair's picture already reaches.
     *
     * @param chairReaders who reads each ship's picture through an occupied chair
     * @param inMatch whether a ship is on a side of the running match
     * @param crewOf whether an actor crews a ship in the running match
     * @return the readers, in {@code chairReaders} order
     */
    public static Map<Long, ShipKey> entitled(Map<Long, ShipKey> chairReaders, Predicate<ShipKey> inMatch,
            BiPredicate<Long, ShipKey> crewOf) {
        Objects.requireNonNull(chairReaders, "chairReaders");
        Objects.requireNonNull(inMatch, "inMatch");
        Objects.requireNonNull(crewOf, "crewOf");
        Map<Long, ShipKey> out = new LinkedHashMap<>();
        chairReaders.forEach((actor, ship) -> {
            if (!inMatch.test(ship) || crewOf.test(actor, ship)) {
                out.put(actor, ship);
            }
        });
        return out;
    }

    /**
     * Publishes one complete entitlement frame.
     *
     * @param readers every entitled reader and the ship they read
     * @param statusOf a ship's current crew status, empty when it has none to report
     * @param tick the publishing tick
     * @param sink the transport boundary
     * @return how many statuses and clears were queued
     */
    public int publish(Map<Long, ShipKey> readers, Function<ShipKey, Optional<CrewStatusProjection>> statusOf,
            long tick, Sink sink) {
        return publish(readers, statusOf, tick, sink, actor -> false);
    }

    /**
     * Publishes one complete entitlement frame, holding back the readers {@code deferred} names this tick: they are
     * neither sent nor cleared, and keep their place, so they are served on the next tick they are free.
     *
     * @param readers every entitled reader and the ship they read
     * @param statusOf a ship's current crew status, empty when it has none to report
     * @param tick the publishing tick
     * @param sink the transport boundary
     * @param deferred readers to hold back this tick
     * @return how many statuses and clears were queued
     */
    public int publish(Map<Long, ShipKey> readers, Function<ShipKey, Optional<CrewStatusProjection>> statusOf,
            long tick, Sink sink, Predicate<Long> deferred) {
        Objects.requireNonNull(readers, "readers");
        Objects.requireNonNull(deferred, "deferred");
        Objects.requireNonNull(statusOf, "statusOf");
        Objects.requireNonNull(sink, "sink");
        int queued = 0;
        List<Long> stale = new ArrayList<>();
        reading.forEach((actor, ship) -> {
            if (!ship.equals(readers.get(actor))) {
                stale.add(actor);
            }
        });
        for (long actor : stale) {
            if (sink.clear(actor, reading.get(actor))) {
                queued++;
            }
            reading.remove(actor);
            delivered.remove(actor);
            considered.remove(actor);
        }
        built.keySet().retainAll(readers.values());
        for (Map.Entry<Long, ShipKey> reader : readers.entrySet()) {
            long actor = reader.getKey();
            ShipKey ship = reader.getValue();
            Long last = considered.get(actor);
            if ((last != null && tick - last < INTERVAL_TICKS) || deferred.test(actor)) {
                continue;
            }
            considered.put(actor, tick);
            Built status = built.get(ship);
            if (status == null || tick - status.tick() >= INTERVAL_TICKS) {
                status = new Built(tick, statusOf.apply(ship));
                built.put(ship, status);
            }
            if (status.status().isEmpty()) {
                // The ship has nothing to report now: whatever the reader holds for her is withdrawn.
                if (reading.containsKey(actor) && sink.clear(actor, ship)) {
                    queued++;
                }
                reading.remove(actor);
                delivered.remove(actor);
                continue;
            }
            if (status.status().get().equals(delivered.get(actor))) {
                continue;
            }
            if (sink.send(actor, ship, status.status().get())) {
                reading.put(actor, ship);
                delivered.put(actor, status.status().get());
                queued++;
            }
        }
        return queued;
    }

    /**
     * Forgets a reader whose connection closed; the client clears its own copy on disconnect.
     *
     * @param actor the reader
     */
    public void disconnect(long actor) {
        reading.remove(actor);
        delivered.remove(actor);
        considered.remove(actor);
    }

    /** The transport boundary. */
    public interface Sink {

        /**
         * Queues one status.
         *
         * @param actor the reader
         * @param ship the ship it describes
         * @param status the status
         * @return whether it was queued
         */
        boolean send(long actor, ShipKey ship, CrewStatusProjection status);

        /**
         * Queues one removal.
         *
         * @param actor the reader
         * @param ship the ship whose status is withdrawn
         * @return whether it was queued
         */
        boolean clear(long actor, ShipKey ship);
    }
}
