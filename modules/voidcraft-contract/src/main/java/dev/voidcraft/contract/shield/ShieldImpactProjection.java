package dev.voidcraft.contract.shield;

import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.Objects;

/**
 * A committed Issue #22 frequency-warfare impact an entitled observer may see: enough to drive
 * exterior ripple/collapse and bridge feedback, and nothing an opponent could use as a sensor
 * oracle. No attacker frequency, no exact energy, no bypass permille — only the region, how the
 * outcome should read, and a per-ship sequence for coalescing.
 *
 * @param region the region that was hit
 * @param severity how this outcome should read to presentation
 * @param collapsed whether this impact collapsed the region
 * @param sequence per-ship impact sequence, positive
 */
public record ShieldImpactProjection(
        ShieldRegion region, ShieldImpactSeverity severity, boolean collapsed, long sequence) {

    public ShieldImpactProjection {
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(severity, "severity");
        if (sequence <= 0L) {
            throw new IllegalArgumentException(
                    "shield impact sequence must be positive, got " + sequence);
        }
    }
}
