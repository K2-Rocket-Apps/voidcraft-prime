package dev.voidcraft.replication.power;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.power.PowerNetworkSummaryProjection;
import dev.voidcraft.contract.power.PowerShipProjection;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.model.power.PowerNetworkAggregates;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Builds per-observer power topology summaries from the published view.
 *
 * <p>Unauthorized observers receive {@link PowerShipProjection#omitted()}: no networks, no
 * counts, no version. Owners and allies receive bounded per-network declared aggregates on the
 * ADR-0003 {@code topology-summary} stream class. Internal route data — members, cells, edges,
 * spanning state — never appears in any projection, so an opposing client cannot learn where to
 * cut. The projector reads the published view only; it never touches the live graph and never
 * clears dirty state.
 */
public final class PowerProjector {

    /** Networks included per projection before {@code omittedNetworkCount} takes over. */
    public static final int MAX_NETWORKS = 32;

    /**
     * Projects one ship's power summary for an observer.
     *
     * @param system the authoritative power system
     * @param ship the ship
     * @param relation the observer's relationship
     * @return the projection
     */
    public PowerShipProjection project(
            PowerNetworkSystem system, ShipKey ship, ObserverRelation relation) {
        Objects.requireNonNull(system, "system");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(relation, "relation");
        if (relation != ObserverRelation.OWNER && relation != ObserverRelation.ALLIED) {
            return PowerShipProjection.omitted();
        }
        var published = system.published(ship);
        if (published.isEmpty()) {
            return PowerShipProjection.omitted();
        }
        PowerPublishedView view = published.get();
        List<Map.Entry<PowerNetworkId, PowerNetworkAggregates>> ordered =
                new ArrayList<>(view.aggregates().entrySet());
        ordered.sort(Comparator
                .<Map.Entry<PowerNetworkId, PowerNetworkAggregates>>comparingInt(
                        entry -> -entry.getValue().nodeCount())
                .thenComparingLong(entry -> entry.getKey().value()));
        int included = Math.min(ordered.size(), MAX_NETWORKS);
        List<PowerNetworkSummaryProjection> networks = new ArrayList<>(included);
        for (Map.Entry<PowerNetworkId, PowerNetworkAggregates> entry
                : ordered.subList(0, included)) {
            PowerNetworkAggregates aggregates = entry.getValue();
            networks.add(new PowerNetworkSummaryProjection(
                    entry.getKey().value(),
                    aggregates.nodeCount(),
                    aggregates.conduitCount(),
                    aggregates.breakerCount(),
                    aggregates.generationCapacity(),
                    aggregates.storageCapacity(),
                    aggregates.consumerDemand()));
        }
        return new PowerShipProjection(
                true,
                view.topologyVersion(),
                view.dirty(),
                networks,
                view.isolated().size(),
                ordered.size() - included);
    }
}
