package dev.voidcraft.replication.atmosphere;

import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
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

    private final DecompressionProjector projector = new DecompressionProjector();
    private final Map<ObserverShip, Delivered> delivered = new LinkedHashMap<>();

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
                    continue;
                }
                long transportVersion = previous == null ? 1L : Math.incrementExact(previous.version());
                DecompressionShipProjection versioned = withTransportVersion(projection, transportVersion);
                if (sink.send(observer.id(), ship, versioned)) {
                    delivered.put(key, new Delivered(transportVersion, projection));
                }
            }
        }
        for (ObserverShip stale : new ArrayList<>(delivered.keySet())) {
            if (!retained.contains(stale)) {
                if (sink.clear(stale.observerId(), stale.ship())) {
                    delivered.remove(stale);
                }
            }
        }
    }

    /** Forget one disconnected observer so reconnect is a full current-state delivery. */
    public void disconnect(long observerId) {
        delivered.keySet().removeIf(key -> key.observerId() == observerId);
    }

    /** Retained pairs, exposed for bounded diagnostics and tests. */
    public int retainedPairs() {
        return delivered.size();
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
