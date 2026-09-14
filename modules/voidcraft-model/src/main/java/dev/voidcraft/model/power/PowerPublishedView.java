package dev.voidcraft.model.power;

import dev.voidcraft.model.ship.ShipKey;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Immutable published connectivity for one ship.
 *
 * <p>P5 reads this cached view. It must not walk the live graph. A missing node means the node is
 * damaged, absent, or the view is still catching up; solvers degrade rather than inventing a path.
 * A dirty or ownership-invalid view is not solvable.
 *
 * @param ship the ship this view describes
 * @param topologyVersion graph version the view was computed from
 * @param ownershipValid false while split/merge ownership is unassigned
 * @param dirty true when the live graph is ahead of this view
 * @param networkOf conducting node to network; damaged nodes are omitted
 * @param members network to conducting members, insertion-stable
 * @param aggregates per-network declared capacities
 * @param isolated why a known node is absent from {@link #networkOf}
 * @param contributions role, declared watts, and cell of every known node, including isolated
 * @param delivery metered cut links and the segments they join, empty when no link is metered
 */
public record PowerPublishedView(
        ShipKey ship,
        long topologyVersion,
        boolean ownershipValid,
        boolean dirty,
        Map<PowerNodeId, PowerNetworkId> networkOf,
        Map<PowerNetworkId, List<PowerNodeId>> members,
        Map<PowerNetworkId, PowerNetworkAggregates> aggregates,
        Map<PowerNodeId, PowerIsolationCause> isolated,
        Map<PowerNodeId, PowerNodeContribution> contributions,
        PowerDeliveryLimits delivery) {

    public PowerPublishedView {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(networkOf, "networkOf");
        Objects.requireNonNull(members, "members");
        Objects.requireNonNull(aggregates, "aggregates");
        Objects.requireNonNull(isolated, "isolated");
        Objects.requireNonNull(contributions, "contributions");
        Objects.requireNonNull(delivery, "delivery");
        if (topologyVersion < 0L) {
            throw new IllegalArgumentException(
                    "topology version must not be negative, got " + topologyVersion);
        }
        networkOf = Map.copyOf(networkOf);
        Map<PowerNetworkId, List<PowerNodeId>> copiedMembers = new LinkedHashMap<>();
        for (Map.Entry<PowerNetworkId, List<PowerNodeId>> entry : members.entrySet()) {
            copiedMembers.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        members = Map.copyOf(copiedMembers);
        aggregates = Map.copyOf(aggregates);
        isolated = Map.copyOf(isolated);
        contributions = Map.copyOf(contributions);
        Set<PowerNodeId> claimed = new HashSet<>();
        if (!members.keySet().equals(aggregates.keySet())) {
            throw new IllegalArgumentException("aggregates must name the same networks as members");
        }
        for (Map.Entry<PowerNetworkId, List<PowerNodeId>> entry : members.entrySet()) {
            PowerNetworkId network = entry.getKey();
            for (PowerNodeId node : entry.getValue()) {
                if (!claimed.add(node)) {
                    throw new IllegalArgumentException(
                            "node " + node + " belongs to more than one network");
                }
                if (!network.equals(networkOf.get(node))) {
                    throw new IllegalArgumentException(
                            "node " + node + " membership does not match networkOf");
                }
                if (!contributions.containsKey(node)) {
                    throw new IllegalArgumentException(
                            "conducting node " + node + " has no contribution");
                }
                if (isolated.containsKey(node)) {
                    throw new IllegalArgumentException(
                            "conducting node " + node + " cannot also be isolated");
                }
            }
        }
        if (claimed.size() != networkOf.size()) {
            throw new IllegalArgumentException("networkOf must name exactly the conducting members");
        }
        for (PowerNodeId node : isolated.keySet()) {
            if (!contributions.containsKey(node)) {
                throw new IllegalArgumentException(
                        "isolated node " + node + " has no contribution");
            }
        }
        for (PowerNodeId node : delivery.segmentOf().keySet()) {
            if (!networkOf.containsKey(node)) {
                throw new IllegalArgumentException(
                        "node " + node + " has a delivery segment but does not conduct");
            }
        }
        Set<PowerNetworkId> decomposed = new LinkedHashSet<>();
        for (PowerCutLink link : delivery.links()) {
            PowerNetworkId network = networkOf.get(link.a());
            if (network == null || !network.equals(networkOf.get(link.b()))) {
                throw new IllegalArgumentException(
                        "cut link " + link.link() + " does not join one published network");
            }
            decomposed.add(network);
        }
        for (PowerNetworkId network : decomposed) {
            for (PowerNodeId node : members.getOrDefault(network, List.of())) {
                if (!delivery.segmentOf().containsKey(node)) {
                    throw new IllegalArgumentException(
                            "decomposed network " + network + " leaves " + node
                                    + " without a delivery segment");
                }
            }
        }
    }

    /**
     * A view whose links are all unmetered, for every caller that predates delivery limits.
     *
     * @param ship the ship this view describes
     * @param topologyVersion graph version the view was computed from
     * @param ownershipValid false while split/merge ownership is unassigned
     * @param dirty true when the live graph is ahead of this view
     * @param networkOf conducting node to network
     * @param members network to conducting members
     * @param aggregates per-network declared capacities
     * @param isolated why a known node is absent from {@code networkOf}
     * @param contributions role, declared watts, and cell of every known node
     */
    public PowerPublishedView(
            ShipKey ship,
            long topologyVersion,
            boolean ownershipValid,
            boolean dirty,
            Map<PowerNodeId, PowerNetworkId> networkOf,
            Map<PowerNetworkId, List<PowerNodeId>> members,
            Map<PowerNetworkId, PowerNetworkAggregates> aggregates,
            Map<PowerNodeId, PowerIsolationCause> isolated,
            Map<PowerNodeId, PowerNodeContribution> contributions) {
        this(
                ship,
                topologyVersion,
                ownershipValid,
                dirty,
                networkOf,
                members,
                aggregates,
                isolated,
                contributions,
                PowerDeliveryLimits.none());
    }

    /** Empty current view for a ship that has no conducting nodes. */
    public static PowerPublishedView empty(ShipKey ship, long topologyVersion) {
        return new PowerPublishedView(
                ship,
                topologyVersion,
                true,
                false,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                PowerDeliveryLimits.none());
    }

    /**
     * Topology-published facts for one node.
     *
     * @param node the node
     * @return empty when the node is unknown to this view
     */
    public Optional<PowerNodeContribution> contributionOf(PowerNodeId node) {
        return Optional.ofNullable(contributions.get(Objects.requireNonNull(node, "node")));
    }

    /**
     * The network a conducting node currently belongs to.
     *
     * @param node the node
     * @return the network, or empty when the node does not conduct in this view
     */
    public Optional<PowerNetworkId> networkOf(PowerNodeId node) {
        return Optional.ofNullable(networkOf.get(Objects.requireNonNull(node, "node")));
    }

    /**
     * Topology provenance for a node omitted from {@link #networkOf}.
     *
     * @param node the node
     * @return the cause, or empty when the node is conducting in this view
     */
    public Optional<PowerIsolationCause> isolationOf(PowerNodeId node) {
        Objects.requireNonNull(node, "node");
        if (dirty) {
            return Optional.of(PowerIsolationCause.UNPUBLISHED);
        }
        if (!ownershipValid) {
            return Optional.of(PowerIsolationCause.OWNERSHIP_INVALID);
        }
        if (networkOf.containsKey(node)) {
            return Optional.empty();
        }
        return Optional.of(
                isolated.getOrDefault(node, PowerIsolationCause.UNPUBLISHED));
    }

    /** Canonical partition fingerprint, independent of network ids. */
    public PowerChecksum checksum() {
        return PowerChecksum.ofGroups(members.values());
    }
}
