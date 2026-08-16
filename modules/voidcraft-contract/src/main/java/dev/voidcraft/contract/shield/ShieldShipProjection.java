package dev.voidcraft.contract.shield;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One ship's shield projection for one observer.
 *
 * @param regions six region projections in enum order, empty when unauthorized
 * @param lastHit the last committed hit, empty when none or unauthorized
 * @param lastImpact the last committed Issue #22 frequency-warfare impact, empty when none or
 *     unauthorized
 */
public record ShieldShipProjection(
        List<ShieldRegionProjection> regions,
        Optional<ShieldHitProjection> lastHit,
        Optional<ShieldImpactProjection> lastImpact) {

    public ShieldShipProjection {
        Objects.requireNonNull(regions, "regions");
        Objects.requireNonNull(lastHit, "lastHit");
        Objects.requireNonNull(lastImpact, "lastImpact");
        regions = List.copyOf(regions);
    }

    /**
     * An omitted projection: unauthorized observers receive this, not redacted rows.
     *
     * @return empty regions, no hit, no impact
     */
    public static ShieldShipProjection omitted() {
        return new ShieldShipProjection(List.of(), Optional.empty(), Optional.empty());
    }
}
