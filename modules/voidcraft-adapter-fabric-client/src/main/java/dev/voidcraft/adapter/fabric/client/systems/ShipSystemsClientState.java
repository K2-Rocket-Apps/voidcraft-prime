package dev.voidcraft.adapter.fabric.client.systems;

import dev.voidcraft.contract.systems.ShipSystemsProjection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Client-thread store of the whole-ship systems display this client's own Captain seat has been
 * sent, per rendered ship.
 *
 * <p>It computes nothing: every field it holds was decided by the server's projector, and the
 * projection itself is an immutable record, so a renderer may keep the reference it reads for as long
 * as it draws. A display that finds nothing here draws its panels as not reporting, never as an
 * empty hull — absence of a projection is absence of knowledge, not a report of absence. The time a
 * projection arrived is kept beside it so a display can animate a value toward its new reading
 * rather than snapping to it.
 */
public final class ShipSystemsClientState {

    private static final Map<Long, Received> SHIPS = new LinkedHashMap<>();

    private ShipSystemsClientState() {
    }

    /**
     * Holds the newest projection for one ship.
     *
     * @param shipId the rendered ship id
     * @param projection the arriving projection
     */
    public static void accept(long shipId, ShipSystemsProjection projection) {
        Objects.requireNonNull(projection, "projection");
        Received previous = SHIPS.get(shipId);
        SHIPS.put(shipId, new Received(
                projection, previous == null ? Optional.empty() : Optional.of(previous.projection()),
                System.nanoTime()));
    }

    /**
     * Forgets one ship's projection, on an entitlement removal.
     *
     * @param shipId the rendered ship id
     */
    public static void clear(long shipId) {
        SHIPS.remove(shipId);
    }

    /**
     * What this client currently holds for one ship.
     *
     * @param shipId the rendered ship id
     * @return the projection, empty when none has been received
     */
    public static Optional<ShipSystemsProjection> projection(long shipId) {
        return Optional.ofNullable(SHIPS.get(shipId)).map(Received::projection);
    }

    /**
     * What this client currently holds for one ship, with the projection it replaced and when it
     * arrived.
     *
     * @param shipId the rendered ship id
     * @return the delivery, empty when none has been received
     */
    public static Optional<Received> received(long shipId) {
        return Optional.ofNullable(SHIPS.get(shipId));
    }

    /**
     * The ship whose projection arrived last: the ship this client's Captain seat is at. The server
     * sends a whole-ship display only to that seat, so this names the console's own ship even when the
     * player stands inside another, larger hull's volume.
     *
     * @return the ship's rendered id, empty when nothing is held
     */
    public static Optional<Long> latestShip() {
        Long latest = null;
        long newest = Long.MIN_VALUE;
        for (Map.Entry<Long, Received> entry : SHIPS.entrySet()) {
            if (latest == null || entry.getValue().arrivedNanos() - newest > 0) {
                latest = entry.getKey();
                newest = entry.getValue().arrivedNanos();
            }
        }
        return Optional.ofNullable(latest);
    }

    /** Forgets every ship, on connect and on disconnect. */
    public static void reset() {
        SHIPS.clear();
    }

    /**
     * One delivery.
     *
     * @param projection the projection now held
     * @param previous the projection it replaced, if any
     * @param arrivedNanos when it arrived, on {@link System#nanoTime()}'s clock
     */
    public record Received(
            ShipSystemsProjection projection, Optional<ShipSystemsProjection> previous, long arrivedNanos) {

        public Received {
            Objects.requireNonNull(projection, "projection");
            Objects.requireNonNull(previous, "previous");
        }
    }
}
