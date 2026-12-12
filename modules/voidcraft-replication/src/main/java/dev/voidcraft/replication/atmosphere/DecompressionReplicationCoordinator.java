package dev.voidcraft.replication.atmosphere;

import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.atmosphere.DecompressionWireBudget;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.domain.atmosphere.DecompressionViewSource;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * P9 change-only delivery state for decompression projections.
 *
 * <p>The caller supplies the complete entitlement frame each tick. Missing pairs are actively
 * cleared, so leaving a Damage Control seat cannot leave privileged topology on a client. A new
 * coordinator after restart and a reconnected observer both have no delivered version and receive
 * the current authoritative snapshot immediately.
 */
public final class DecompressionReplicationCoordinator {

    /** This channel's aggregate allowance per observer in one publish, including revocations. */
    public static final int MAX_OBSERVER_BYTES = DecompressionWireBudget.MAX_ENCODED_BYTES;
    private static final System.Logger LOGGER =
            System.getLogger(DecompressionReplicationCoordinator.class.getName());
    private static final long FAILURE_WARNING_NANOS = 5_000_000_000L;

    private final DecompressionProjector projector = new DecompressionProjector();
    private final Map<ObserverShip, Delivered> delivered = new LinkedHashMap<>();
    private final Map<ObserverShip, DecompressionShipProjection> pending = new LinkedHashMap<>();
    private long nextFailureWarning;
    private boolean failureReported;

    /** Publish one complete P9 entitlement frame. */
    public void publish(
            DecompressionViewSource source,
            Map<ShipKey, List<Observer>> entitled,
            Sink sink) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(entitled, "entitled");
        Objects.requireNonNull(sink, "sink");
        Set<ObserverShip> retained = new LinkedHashSet<>();
        for (Map.Entry<ShipKey, List<Observer>> entry : entitled.entrySet()) {
            ShipKey ship = Objects.requireNonNull(entry.getKey(), "ship");
            for (Observer observer : unique(entry.getValue())) {
                ObserverShip key = new ObserverShip(observer.id(), ship);
                DecompressionShipProjection projection = projector.project(
                        source,
                        ship,
                        observer.relation(),
                        observer.damageControlPermitted());
                if (!projection.available()) {
                    continue;
                }
                retained.add(key);
                Delivered previous = delivered.get(key);
                if (previous != null && sameContent(previous.projection(), projection)) {
                    pending.remove(key);
                    continue;
                }
                // Replacing the latest state must not move deferred work behind a busy ship.
                pending.put(key, projection);
            }
        }
        pending.keySet().retainAll(retained);
        Map<Long, Integer> spent = new LinkedHashMap<>();
        // Revocations are sent before new state so a full update cannot delay a role-loss erase.
        for (ObserverShip stale : new ArrayList<>(delivered.keySet())) {
            if (!retained.contains(stale)
                    && reserve(spent, stale.observerId(), DecompressionWireBudget.CLEAR_BYTES)) {
                if (clear(sink, stale)) {
                    delivered.remove(stale);
                }
            }
        }
        for (ObserverShip key : new ArrayList<>(pending.keySet())) {
            DecompressionShipProjection projection = pending.get(key);
            if (!reserve(spent, key.observerId(), DecompressionWireBudget.encodedBytes(projection))) {
                continue;
            }
            Delivered previous = delivered.get(key);
            long version = previous == null ? 1L : Math.incrementExact(previous.version());
            pending.remove(key);
            if (send(sink, key, withTransportVersion(projection, version))) {
                delivered.put(key, new Delivered(version, projection));
            } else {
                // Charge attempts conservatively and rotate failures so one unavailable pair
                // cannot starve another ship for this observer. No failed version is acknowledged.
                pending.put(key, projection);
            }
        }
    }

    /** Forget one disconnected observer so reconnect is a full current-state delivery. */
    public void disconnect(long observerId) {
        delivered.keySet().removeIf(key -> key.observerId() == observerId);
        pending.keySet().removeIf(key -> key.observerId() == observerId);
    }

    /** Retained pairs, exposed for bounded diagnostics and tests. */
    public int retainedPairs() {
        return delivered.size();
    }

    /**
     * Immutable snapshot of ships still held by any observer, including erases not yet queued.
     * One pass and an allocation bounded by delivered pairs; the transport retains each routing
     * identity until its final erase or disconnect without rescanning every pair for every ship.
     */
    public Set<ShipKey> retainedShips() {
        Set<ShipKey> ships = new LinkedHashSet<>();
        for (ObserverShip key : delivered.keySet()) {
            ships.add(key.ship());
        }
        return Set.copyOf(ships);
    }

    private static boolean reserve(Map<Long, Integer> spent, long observer, int bytes) {
        int used = spent.getOrDefault(observer, 0);
        if (bytes > MAX_OBSERVER_BYTES - used) {
            return false;
        }
        spent.put(observer, used + bytes);
        return true;
    }

    private boolean send(Sink sink, ObserverShip key, DecompressionShipProjection projection) {
        try {
            return sink.send(key.observerId(), key.ship(), projection);
        } catch (RuntimeException failure) {
            reportFailure(key, failure);
            return false;
        }
    }

    private boolean clear(Sink sink, ObserverShip key) {
        try {
            return sink.clear(key.observerId(), key.ship());
        } catch (RuntimeException failure) {
            reportFailure(key, failure);
            return false;
        }
    }

    private void reportFailure(ObserverShip key, RuntimeException failure) {
        long now = System.nanoTime();
        if (!failureReported || now - nextFailureWarning >= 0L) {
            failureReported = true;
            nextFailureWarning = now + FAILURE_WARNING_NANOS;
            LOGGER.log(System.Logger.Level.WARNING,
                    "Decompression delivery deferred for observer " + key.observerId()
                            + " ship " + key.ship() + "; the current state will be retried", failure);
        }
    }

    private static List<Observer> unique(List<Observer> observers) {
        Objects.requireNonNull(observers, "observers");
        Map<Long, Observer> byId = new LinkedHashMap<>();
        for (Observer observer : observers) {
            Objects.requireNonNull(observer, "observer");
            byId.putIfAbsent(observer.id(), observer);
        }
        return List.copyOf(byId.values());
    }

    private static boolean sameContent(
            DecompressionShipProjection previous, DecompressionShipProjection next) {
        return previous.topologyVersion() == next.topologyVersion()
                && previous.degraded() == next.degraded()
                && previous.degradeReason().equals(next.degradeReason())
                && previous.sources().equals(next.sources())
                && previous.bulkheads().equals(next.bulkheads())
                && previous.tasks().equals(next.tasks())
                && previous.affectedEntityCount() == next.affectedEntityCount()
                && previous.omittedSourceCount() == next.omittedSourceCount()
                && previous.omittedBulkheadCount() == next.omittedBulkheadCount()
                && previous.omittedTaskCount() == next.omittedTaskCount()
                && previous.workBudgetExhausted() == next.workBudgetExhausted();
    }

    private static DecompressionShipProjection withTransportVersion(
            DecompressionShipProjection projection, long version) {
        return new DecompressionShipProjection(
                true, version, projection.topologyVersion(), projection.degraded(),
                projection.degradeReason(), projection.sources(), projection.bulkheads(),
                projection.tasks(), projection.affectedEntityCount(), projection.omittedSourceCount(),
                projection.omittedBulkheadCount(), projection.omittedTaskCount(),
                projection.workBudgetExhausted());
    }

    /** One authenticated online observer and the role scope derived for this ship. */
    public record Observer(
            long id, ObserverRelation relation, boolean damageControlPermitted) {

        public Observer {
            Objects.requireNonNull(relation, "relation");
            if (id <= 0L) {
                throw new IllegalArgumentException("observer id must be positive");
            }
        }
    }

    /** Transport boundary; false means the channel could not queue this delivery. */
    public interface Sink {

        boolean send(long observerId, ShipKey ship, DecompressionShipProjection projection);

        boolean clear(long observerId, ShipKey ship);
    }

    private record ObserverShip(long observerId, ShipKey ship) {
    }

    private record Delivered(long version, DecompressionShipProjection projection) {
    }
}
