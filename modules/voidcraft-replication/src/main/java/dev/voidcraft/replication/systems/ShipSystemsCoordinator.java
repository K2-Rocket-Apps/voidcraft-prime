package dev.voidcraft.replication.systems;

import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.bridge.BridgeReadoutCoordinator;
import dev.voidcraft.replication.tactical.TacticalReadinessCoordinator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongPredicate;

/**
 * Change-only, rate-limited delivery of the whole-ship systems display, one cursor per observer and
 * ship.
 *
 * <p>The same contract {@link TacticalReadinessCoordinator} follows, because the Captain's console
 * reads this beside the bridge readout and the two must behave the same way when a seat changes: the
 * caller supplies the complete entitlement frame each tick; a pair missing from it, or whose seat no
 * longer holds {@code COMMAND}, is actively cleared, so standing up from the Captain's chair cannot
 * leave the ship's interior on a client; a new coordinator and a reconnected observer both receive
 * the current projection on their first eligible tick.
 *
 * <p><b>Two gates keep it off the per-tick path.</b> The interval gate ({@link #INTERVAL_TICKS})
 * runs before anything is projected and measures from the last tick a pair was considered, not
 * sent. It is longer than the Tactical report's because this projection is larger and describes
 * state a crew reads rather than acts on to the tick: a component's health or a compartment's air
 * does not need a fresher picture than two a second. The change gate then compares the projection
 * with what the client holds, and because the projector quantises everything it publishes, a shield
 * recharging a little every tick is not a change until it moves a display step. A settled hull costs
 * nothing on the wire.
 *
 * <p>One hull's projection is the same for every Captain seated on it, so it is projected at most
 * once per hull per publish however many such seats there are, and not at all for a hull with none.
 *
 * <p>Single-threaded by contract: the server game thread owns an instance and calls it in the
 * publish phase.
 */
public final class ShipSystemsCoordinator {

    /** The fewest ticks between two projections for one observer and ship. */
    public static final int INTERVAL_TICKS = 10;

    private final ShipSystemsProjector projector = new ShipSystemsProjector();
    private final Map<ObserverShip, Long> considered = new LinkedHashMap<>();
    private final Map<ObserverShip, ShipSystemsProjection> delivered = new LinkedHashMap<>();

    /**
     * Publishes one complete entitlement frame.
     *
     * @param sources the authoritative state
     * @param entitled every crew observer, per ship; seats without {@code COMMAND} or {@code TRANSPORTER} receive
     *     nothing
     * @param tick the publishing tick
     * @param sink the transport boundary
     * @return how many projections were delivered this tick
     */
    public int publish(
            ShipSystemsSources sources,
            Map<ShipKey, List<BridgeReadoutCoordinator.Observer>> entitled,
            TickStamp tick,
            Sink sink) {
        return publish(sources, entitled, tick, sink, observer -> false);
    }

    /**
     * Publishes one complete entitlement frame, holding back any observer already sent a larger
     * packet this tick — a Science report or a bridge readout — so this channel's 8 KiB never lands on
     * the same tick as either, for ADR-0003's per-observer tick ceiling. A held-back pair is not
     * charged its interval, so it goes out on the next tick the others leave free.
     *
     * @param sources the authoritative state
     * @param entitled every crew observer, per ship; seats without {@code COMMAND} or {@code TRANSPORTER} receive
     *     nothing
     * @param tick the publishing tick
     * @param sink the transport boundary
     * @param deferred observers to hold back this tick
     * @return how many projections were delivered this tick
     */
    public int publish(
            ShipSystemsSources sources,
            Map<ShipKey, List<BridgeReadoutCoordinator.Observer>> entitled,
            TickStamp tick,
            Sink sink,
            LongPredicate deferred) {
        Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(entitled, "entitled");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(sink, "sink");
        Objects.requireNonNull(deferred, "deferred");
        Set<ObserverShip> retained = new LinkedHashSet<>();
        Set<ShipKey> commanded = new LinkedHashSet<>();
        Map<ShipKey, ShipSystemsProjection> projected = new HashMap<>();
        int published = 0;
        for (Map.Entry<ShipKey, List<BridgeReadoutCoordinator.Observer>> entry : entitled.entrySet()) {
            ShipKey ship = Objects.requireNonNull(entry.getKey(), "ship");
            for (BridgeReadoutCoordinator.Observer observer : entry.getValue()) {
                Objects.requireNonNull(observer, "observer");
                // ADR-0061: the Captain's whole-ship display; ADR-0152 Amendment 18: and a transporter operator's own
                // ship, for the hologram's damage and system markers (plan section 6.5).
                if (!observer.commandPermitted() && !observer.transporterPermitted()) {
                    continue;
                }
                commanded.add(ship);
                ObserverShip key = new ObserverShip(observer.id(), ship);
                if (!retained.add(key) || deferred.test(observer.id())) {
                    continue;
                }
                Long last = considered.get(key);
                if (last != null && tick.tick() - last < INTERVAL_TICKS) {
                    continue;
                }
                considered.put(key, tick.tick());
                ShipSystemsProjection projection =
                        projected.computeIfAbsent(ship, hull -> projector.project(sources, hull, tick.tick()));
                if (projection.equals(delivered.get(key))) {
                    continue;
                }
                if (sink.send(observer.id(), ship, projection)) {
                    delivered.put(key, projection);
                    published++;
                }
            }
        }
        for (ObserverShip stale : new ArrayList<>(considered.keySet())) {
            if (retained.contains(stale)) {
                continue;
            }
            if (!delivered.containsKey(stale)) {
                considered.remove(stale);
                continue;
            }
            if (sink.clear(stale.observerId(), stale.ship())) {
                delivered.remove(stale);
                considered.remove(stale);
            }
        }
        projector.retain(commanded);
        return published;
    }

    /**
     * Forgets one disconnected observer so reconnect is a full current-state delivery.
     *
     * @param observerId the observer's actor id
     */
    public void disconnect(long observerId) {
        delivered.keySet().removeIf(key -> key.observerId() == observerId);
        considered.keySet().removeIf(key -> key.observerId() == observerId);
    }

    /**
     * Pairs a client is currently holding a projection for, for bounded diagnostics and tests.
     *
     * @return the delivered pair count
     */
    public int retainedPairs() {
        return delivered.size();
    }

    /**
     * Pairs holding a cadence cursor, delivered or not, for bounded diagnostics and tests.
     *
     * @return the tracked pair count
     */
    public int trackedPairs() {
        return considered.size();
    }

    /**
     * Hulls holding a compartment measurement, for bounded diagnostics and tests.
     *
     * @return the count
     */
    public int measuredHulls() {
        return projector.retainedMeasurements();
    }

    /** Transport boundary; false means the channel could not queue this delivery. */
    public interface Sink {

        /**
         * Queues one projection.
         *
         * @param observerId the addressed observer
         * @param ship the hull the projection describes
         * @param projection the projection
         * @return whether the channel accepted it
         */
        boolean send(long observerId, ShipKey ship, ShipSystemsProjection projection);

        /**
         * Queues one entitlement removal.
         *
         * @param observerId the addressed observer
         * @param ship the hull whose projection the client must drop
         * @return whether the channel accepted it
         */
        boolean clear(long observerId, ShipKey ship);
    }

    private record ObserverShip(long observerId, ShipKey ship) {
    }
}
