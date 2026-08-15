package dev.voidcraft.contract.power;

/**
 * One power network's aggregate summary, as an entitled observer sees it.
 *
 * <p>The token is the session-local network id's numeric value: it is stable while the network
 * exists this session and reconstructible by nothing, so it grants no cross-restart identity.
 * The summary carries declared aggregates only — never members, cells, or routes, because
 * ADR-0012 replicates role-appropriate aggregates and causal changes, not the graph.
 *
 * @param networkToken session-local network identity for delta correlation
 * @param nodeCount conducting members
 * @param conduitCount conducting conduits among the members
 * @param breakerCount conducting breakers among the members
 * @param generationCapacity declared generation, in watts
 * @param storageCapacity declared storage, in watt-ticks
 * @param consumerDemand declared demand, in watts
 * @param generation allocated generator output this tick
 * @param consumption served demand this tick
 * @param storageCharge energy stored this tick
 * @param storageDischarge energy drawn from storage this tick
 * @param unused generation neither consumed nor stored
 */
public record PowerNetworkSummaryProjection(
        long networkToken,
        int nodeCount,
        int conduitCount,
        int breakerCount,
        int generationCapacity,
        int storageCapacity,
        int consumerDemand,
        int generation,
        int consumption,
        int storageCharge,
        int storageDischarge,
        int unused) {

    public PowerNetworkSummaryProjection {
        if (networkToken <= 0L) {
            throw new IllegalArgumentException(
                    "network token must be positive, got " + networkToken);
        }
        if (nodeCount < 0 || conduitCount < 0 || breakerCount < 0) {
            throw new IllegalArgumentException("member counts must not be negative");
        }
        if (generationCapacity < 0 || storageCapacity < 0 || consumerDemand < 0) {
            throw new IllegalArgumentException("declared aggregates must not be negative");
        }
        if (generation < 0 || consumption < 0 || storageCharge < 0 || storageDischarge < 0
                || unused < 0) {
            throw new IllegalArgumentException("allocated flow must not be negative");
        }
    }
}
