package dev.voidcraft.contract.shield;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One ship's shield projection for one observer.
 *
 * @param regions six region projections in enum order, empty when unauthorized
 * @param lastHit the last committed hit, empty when none or unauthorized
 */
public record ShieldShipProjection(
        List<ShieldRegionProjection> regions, Optional<ShieldHitProjection> lastHit) {

    public ShieldShipProjection {
        Objects.requireNonNull(regions, "regions");
        Objects.requireNonNull(lastHit, "lastHit");
        regions = List.copyOf(regions);
    }

    /**
     * An omitted projection: unauthorized observers receive this, not redacted rows.
     *
     * @return empty regions and no hit
     */
    public static ShieldShipProjection omitted() {
        return new ShieldShipProjection(List.of(), Optional.empty());
    }
}
