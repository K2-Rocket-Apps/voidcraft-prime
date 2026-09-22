package dev.voidcraft.replication.tactical;

import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.bridge.BridgeReadoutCadence;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.bridge.BridgeReadoutCoordinator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.LongPredicate;

/**
 * Change-only, rate-limited delivery of tactical readiness, one cursor per observer and ship.
 *
 * <p>The same contract {@link BridgeReadoutCoordinator} established, because the two channels are
 * read by the same console and must behave the same way when a seat changes: the caller supplies
 * the complete entitlement frame each tick; a pair missing from it, or one whose seat no longer
 * holds {@code WEAPONS}, is actively cleared, so standing up from Tactical cannot leave a weapon
 * picture on a client; a new coordinator and a reconnected observer both receive the current
 * report immediately.
 *
 * <p><b>Two gates keep it off the per-tick path.</b> The interval gate
 * ({@link BridgeReadoutCadence#MIN_PUBLISH_INTERVAL_TICKS}) runs before anything is projected and
 * measures from the last tick a pair was considered, not sent, for the reason the bridge
 * coordinator records. The change gate then compares the report with what the client holds, and
 * because the projector publishes heat and charge in display steps and countdowns in whole seconds,
 * a mount cooling one heat unit a tick is not a change. A settled hull costs nothing on the wire.
 *
 * <p>One hull's report is the same for every weapons-permitted seat on it, so it is projected at
 * most once per hull per tick however many such seats there are.
 *
 * <p>Single-threaded by contract: the server game thread owns an instance and calls it in the
 * publish phase.
 */
public final class TacticalReadinessCoordinator {

    private final TacticalReadinessProjector projector = new TacticalReadinessProjector();
    private final Map<ObserverShip, Long> considered = new LinkedHashMap<>();
    private final Map<ObserverShip, TacticalReadinessProjection> delivered = new LinkedHashMap<>();

    /**
     * Publishes one complete entitlement frame.
     *
     * @param components the component registry mounts are read from
     * @param allocation each hull's committed power allocation for the publishing tick
     * @param entitled every crew observer, per ship; seats without {@code WEAPONS} receive nothing
     * @param tick the publishing tick
     * @param sink the transport boundary
     * @return how many reports were delivered this tick
     */
    public int publish(
            ComponentRegistry components,
            Function<ShipKey, Optional<PowerAllocationView>> allocation,
            Map<ShipKey, List<BridgeReadoutCoordinator.Observer>> entitled,
            TickStamp tick,
            Sink sink) {
        return publish(components, allocation, entitled, tick, sink, observer -> false);
    }

    /**
     * Publishes one complete entitlement frame, holding back any observer already sent a Science
     * report this tick, for the reason {@link BridgeReadoutCoordinator}'s deferred overload gives.
     *
     * @param components the component registry mounts are read from
     * @param allocation each hull's committed power allocation for the publishing tick
     * @param entitled every crew observer, per ship; seats without {@code WEAPONS} receive nothing
     * @param tick the publishing tick
     * @param sink the transport boundary
     * @param deferred observers to hold back this tick
     * @return how many reports were delivered this tick
     */
    public int publish(
            ComponentRegistry components,
            Function<ShipKey, Optional<PowerAllocationView>> allocation,
            Map<ShipKey, List<BridgeReadoutCoordinator.Observer>> entitled,
            TickStamp tick,
            Sink sink,
            LongPredicate deferred) {
        Objects.requireNonNull(deferred, "deferred");
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(allocation, "allocation");
        Objects.requireNonNull(entitled, "entitled");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(sink, "sink");
        Set<ObserverShip> retained = new LinkedHashSet<>();
        Map<ShipKey, TacticalReadinessProjection> projected = new HashMap<>();
        int published = 0;
        for (Map.Entry<ShipKey, List<BridgeReadoutCoordinator.Observer>> entry : entitled.entrySet()) {
            ShipKey ship = Objects.requireNonNull(entry.getKey(), "ship");
            for (BridgeReadoutCoordinator.Observer observer : entry.getValue()) {
                Objects.requireNonNull(observer, "observer");
                if (!observer.weaponsPermitted()) {
                    continue;
                }
                ObserverShip key = new ObserverShip(observer.id(), ship);
                if (!retained.add(key)) {
                    continue;
                }
                if (deferred.test(observer.id())) {
                    continue;
                }
                Long last = considered.get(key);
                if (last != null && !BridgeReadoutCadence.pastInterval(last, tick.tick())) {
                    continue;
                }
                considered.put(key, tick.tick());
                TacticalReadinessProjection report = projected.computeIfAbsent(ship, hull -> projector
                        .project(components, allocation.apply(hull), hull, true)
                        .orElseThrow());
                if (report.equals(delivered.get(key))) {
                    continue;
                }
                if (sink.send(observer.id(), ship, report)) {
                    delivered.put(key, report);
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
     * Pairs a client is currently holding a report for, for bounded diagnostics and tests.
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

    /** Transport boundary; false means the channel could not queue this delivery. */
    public interface Sink {

        /**
         * Queues one report.
         *
         * @param observerId the addressed observer
         * @param ship the hull the report describes
         * @param report the report
         * @return whether the channel accepted it
         */
        boolean send(long observerId, ShipKey ship, TacticalReadinessProjection report);

        /**
         * Queues one entitlement removal.
         *
         * @param observerId the addressed observer
         * @param ship the hull whose report the client must drop
         * @return whether the channel accepted it
         */
        boolean clear(long observerId, ShipKey ship);
    }

    private record ObserverShip(long observerId, ShipKey ship) {
    }
}
