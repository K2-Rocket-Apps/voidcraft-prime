package dev.voidcraft.model.power;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The published throughput structure of a ship: which nodes sit behind which rated links.
 *
 * <p>Empty for every ship that carries no metered link, which is the ordinary case and the
 * allocator's unchanged fast path. When a ship does carry one, P4 publishes the decomposition of
 * each affected network into {@link PowerSegmentId segments} joined by {@link PowerCutLink cut
 * links}; because every listed link is a cut link, the segments of one network always form a
 * tree, and the watts crossing each link are therefore determined rather than chosen.
 *
 * <p>This is topology provenance published with the view it was computed from, not allocated
 * flow: {@link PowerAllocator} turns it into per-link loads.
 *
 * @param segmentOf conducting node to segment, for nodes in a decomposed network only
 * @param links every metered cut link, ordered by edge id
 */
public record PowerDeliveryLimits(
        Map<PowerNodeId, PowerSegmentId> segmentOf,
        List<PowerCutLink> links) {

    private static final PowerDeliveryLimits NONE =
            new PowerDeliveryLimits(Map.of(), List.of());

    public PowerDeliveryLimits {
        Objects.requireNonNull(segmentOf, "segmentOf");
        Objects.requireNonNull(links, "links");
        segmentOf = Map.copyOf(segmentOf);
        links = List.copyOf(links);
        for (PowerCutLink link : links) {
            requireSegment(segmentOf, link.a(), link.segmentA(), link);
            requireSegment(segmentOf, link.b(), link.segmentB(), link);
        }
    }

    /** The limits of a ship whose links are all unmetered or all redundant. */
    public static PowerDeliveryLimits none() {
        return NONE;
    }

    /** Whether the allocator may take its unsegmented pool path for every network. */
    public boolean isEmpty() {
        return links.isEmpty();
    }

    /**
     * The segment a conducting node delivers within.
     *
     * @param node the node
     * @return empty when the node's network carries no metered cut link
     */
    public Optional<PowerSegmentId> segmentOf(PowerNodeId node) {
        return Optional.ofNullable(segmentOf.get(Objects.requireNonNull(node, "node")));
    }

    /**
     * Cut links grouped by the network each one sits in.
     *
     * @param networkOf the published node-to-network assignment
     * @return insertion-stable groups; networks with no cut link are absent
     */
    public Map<PowerNetworkId, List<PowerCutLink>> byNetwork(
            Map<PowerNodeId, PowerNetworkId> networkOf) {
        Objects.requireNonNull(networkOf, "networkOf");
        Map<PowerNetworkId, List<PowerCutLink>> grouped = new LinkedHashMap<>();
        for (PowerCutLink link : links) {
            PowerNetworkId network = networkOf.get(link.a());
            if (network == null || !network.equals(networkOf.get(link.b()))) {
                continue;
            }
            grouped.computeIfAbsent(network, ignored -> new ArrayList<>()).add(link);
        }
        return grouped;
    }

    private static void requireSegment(
            Map<PowerNodeId, PowerSegmentId> segmentOf,
            PowerNodeId node,
            PowerSegmentId segment,
            PowerCutLink link) {
        PowerSegmentId published = segmentOf.get(node);
        if (published == null) {
            throw new IllegalArgumentException(
                    "cut link " + link.link() + " endpoint " + node + " has no published segment");
        }
        if (!published.equals(segment)) {
            throw new IllegalArgumentException(
                    "cut link " + link.link() + " endpoint " + node + " is in " + published
                            + ", not " + segment);
        }
    }
}
