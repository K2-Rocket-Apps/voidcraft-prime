package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable published compartment topology for one ship.
 *
 * <p>Later phases read this cached view and never walk the live grid. A dirty or
 * ownership-invalid view is not solvable: pressure work degrades rather than flowing gas across
 * a topology that is known to be behind. Compartment membership is answered by {@link #lookup()}
 * against immutable region tables; nothing here enumerates air cells.
 *
 * @param ship the ship this view describes
 * @param topologyVersion grid version the view was computed from; one version can be published twice with its rooms
 *     numbered differently, so what is kept by room is kept for this version and this very {@code lookup}
 * @param ownershipValid false while split/merge ownership is unassigned
 * @param dirty true when the live grid is ahead of this view
 * @param compartments per-compartment aggregates
 * @param connections published conducting apertures
 * @param lookup bounded member resolution
 */
public record CompartmentPublishedView(
        ShipKey ship,
        long topologyVersion,
        boolean ownershipValid,
        boolean dirty,
        Map<CompartmentId, CompartmentAggregates> compartments,
        Map<ConnectionId, CompartmentConnection> connections,
        CompartmentLookup lookup) {

    public CompartmentPublishedView {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(compartments, "compartments");
        Objects.requireNonNull(connections, "connections");
        Objects.requireNonNull(lookup, "lookup");
        if (topologyVersion < 0L) {
            throw new IllegalArgumentException(
                    "topology version must not be negative, got " + topologyVersion);
        }
        compartments = Map.copyOf(compartments);
        connections = Map.copyOf(connections);
        for (Map.Entry<ConnectionId, CompartmentConnection> entry : connections.entrySet()) {
            CompartmentConnection connection = entry.getValue();
            if (!entry.getKey().equals(connection.id())) {
                throw new IllegalArgumentException(
                        "connection " + connection.id() + " filed under " + entry.getKey());
            }
            for (CompartmentId endpoint : connection.endpoints()) {
                if (!compartments.containsKey(endpoint)) {
                    throw new IllegalArgumentException(
                            connection.id() + " names unknown endpoint " + endpoint);
                }
            }
        }
    }

    /**
     * Empty current view for a ship with no interior at all.
     *
     * @param ship the ship
     * @param topologyVersion the grid version
     * @return a clean, ownership-valid, empty view
     */
    public static CompartmentPublishedView empty(ShipKey ship, long topologyVersion) {
        return new CompartmentPublishedView(
                ship, topologyVersion, true, false, Map.of(), Map.of(), CompartmentLookup.empty());
    }
}
