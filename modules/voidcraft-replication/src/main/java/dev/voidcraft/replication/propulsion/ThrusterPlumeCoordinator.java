package dev.voidcraft.replication.propulsion;

import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.ThrusterPlumeCadence;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Decides which ships' exhaust is worth a packet this tick.
 *
 * <p>The publish-phase delivery state for Issue #157's presentation channel, and the reason it is
 * not a per-tick stream. The caller hands in the complete frame of active ships every tick; this
 * class applies {@link ThrusterPlumeCadence}'s three rules — a minimum interval, a material
 * change, a keep-alive heartbeat — and calls the sink only for the ships that pass. A ship that
 * holds a steady burn therefore costs one packet every two seconds rather than one every tick, and
 * a ship trimming its attitude every tick costs at most one every four.
 *
 * <p>Delivery state is per ship rather than per observer, which is what keeps this affordable: the
 * payload is identical for everyone entitled to it — the interest radius decides <i>who</i> hears
 * it, and {@link ThrusterPlumeProjector} has already decided <i>what</i> may be heard — so there
 * is one change cursor per ship instead of one per pair. A player who arrives mid-burn waits at
 * most one heartbeat for the ship to light up, which is the price of not keeping per-observer
 * state for an effect nobody's gameplay depends on.
 *
 * <p>A ship missing from a frame is forgotten entirely: it has unloaded, gone inactive, or left
 * the simulation, and its clients expire it on their own
 * {@link ThrusterPlumeCadence#CLIENT_STALE_TICKS} clock. Should it come back, it is published in
 * full on the first tick it burns again.
 *
 * <p>Single-threaded by contract: the server game thread owns an instance and calls it in the
 * publish phase.
 */
public final class ThrusterPlumeCoordinator {

    private final Map<ShipKey, Delivered> delivered = new LinkedHashMap<>();

    /** Where a due publication goes. */
    public interface Sink {

        /**
         * Sends one ship's current plume set to everyone entitled to see it.
         *
         * @param ship the burning ship
         * @param plumes the set, empty when the ship has just stopped burning
         * @return true when the send happened; false leaves the coordinator's cursor untouched so
         *     the next tick tries again
         */
        boolean send(ShipKey ship, List<ActuatorPlumeSample> plumes);
    }

    /**
     * Publishes one complete frame.
     *
     * @param frame every active ship and its current plume set, which may be empty
     * @param tick the current server tick
     * @param sink where a due publication goes
     * @return how many ships were published this tick
     */
    public int publish(Map<ShipKey, List<ActuatorPlumeSample>> frame, long tick, Sink sink) {
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(sink, "sink");
        int published = 0;
        for (Map.Entry<ShipKey, List<ActuatorPlumeSample>> entry : frame.entrySet()) {
            ShipKey ship = Objects.requireNonNull(entry.getKey(), "ship");
            List<ActuatorPlumeSample> plumes =
                    List.copyOf(Objects.requireNonNull(entry.getValue(), "plumes"));
            Delivered previous = delivered.get(ship);
            if (!due(previous, plumes, tick)) {
                continue;
            }
            if (sink.send(ship, plumes)) {
                delivered.put(ship, new Delivered(tick, plumes));
                published++;
            }
        }
        delivered.keySet().retainAll(new ArrayList<>(frame.keySet()));
        return published;
    }

    /**
     * Drops one ship's delivery cursor, so the next burn is published in full.
     *
     * @param ship the ship to forget
     */
    public void forget(ShipKey ship) {
        delivered.remove(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * How many ships currently hold a delivery cursor, for bounded diagnostics and tests.
     *
     * @return the tracked ship count
     */
    public int trackedShips() {
        return delivered.size();
    }

    private static boolean due(
            Delivered previous, List<ActuatorPlumeSample> plumes, long tick) {
        if (previous == null) {
            // A ship nobody has been told about is only worth announcing once it is visibly
            // burning: announcing an empty set would be a packet that says "this ship exists and
            // is dark", which is both pointless and a disclosure this channel does not make.
            return !plumes.isEmpty();
        }
        long since = tick - previous.tick();
        if (since < ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS) {
            return false;
        }
        if (ThrusterPlumeCadence.differsMaterially(previous.plumes(), plumes)) {
            return true;
        }
        // The heartbeat keeps a live burn alive on a client that missed an update. A ship that is
        // already dark needs no keep-alive: its clients have nothing left to expire.
        return !plumes.isEmpty() && ThrusterPlumeCadence.dueForHeartbeat(since);
    }

    /** The last set delivered for one ship, and when. */
    private record Delivered(long tick, List<ActuatorPlumeSample> plumes) {
    }
}
