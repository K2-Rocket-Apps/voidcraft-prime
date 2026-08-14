package dev.voidcraft.contract.shield;

import dev.voidcraft.model.shield.ShieldRegion;
import java.util.Objects;

/**
 * What one entitled observer may see of one shield region.
 *
 * <p>Frequency is omitted: it is a placeholder for Issue #22 and is not a client-facing value in
 * this issue. Unauthorized observers receive no projection at all.
 *
 * @param region the face
 * @param capacity maximum charge
 * @param charge remaining charge
 * @param enabled whether the region is intended to operate
 * @param collapsed whether the region has failed
 * @param emitterCount how many emitters are associated; keys are not sent
 */
public record ShieldRegionProjection(
        ShieldRegion region,
        double capacity,
        double charge,
        boolean enabled,
        boolean collapsed,
        int emitterCount) {

    public ShieldRegionProjection {
        Objects.requireNonNull(region, "region");
        if (emitterCount < 0) {
            throw new IllegalArgumentException("emitter count must not be negative, got " + emitterCount);
        }
    }
}
