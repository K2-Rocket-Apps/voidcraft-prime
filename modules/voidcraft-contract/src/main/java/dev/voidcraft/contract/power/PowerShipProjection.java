package dev.voidcraft.contract.power;

import java.util.List;
import java.util.Objects;

/**
 * One ship's power topology summary for one observer, carried on the ADR-0003
 * {@code topology-summary} stream class.
 *
 * <p>An unauthorized observer receives {@link #omitted()}: no networks, no counts, no version. A
 * redacted row that still names a network would be a disclosure, so it does not exist. The
 * network list is bounded by the projector; {@code omittedNetworkCount} says how many further
 * networks exist beyond the bound, so a truncated view never claims to be complete.
 *
 * @param available whether the observer is entitled to this projection at all
 * @param topologyVersion the graph version the view was computed from, zero when omitted
 * @param dirty whether the authoritative view is still catching up
 * @param networks bounded per-network summaries, largest first
 * @param isolatedCount known nodes currently conducting in no network
 * @param omittedNetworkCount networks beyond the projector's bound
 */
public record PowerShipProjection(
        boolean available,
        long topologyVersion,
        boolean dirty,
        List<PowerNetworkSummaryProjection> networks,
        int isolatedCount,
        int omittedNetworkCount) {

    public PowerShipProjection {
        Objects.requireNonNull(networks, "networks");
        networks = List.copyOf(networks);
        if (!available && (!networks.isEmpty() || topologyVersion != 0L || isolatedCount != 0
                || omittedNetworkCount != 0)) {
            throw new IllegalArgumentException("an omitted projection cannot carry any field");
        }
        if (topologyVersion < 0L) {
            throw new IllegalArgumentException(
                    "topology version must not be negative, got " + topologyVersion);
        }
        if (isolatedCount < 0 || omittedNetworkCount < 0) {
            throw new IllegalArgumentException("counts must not be negative");
        }
    }

    /**
     * An omitted projection: unauthorized observers receive this, not redacted rows.
     *
     * @return no networks, no counts, no version
     */
    public static PowerShipProjection omitted() {
        return new PowerShipProjection(false, 0L, false, List.of(), 0, 0);
    }
}
