package dev.voidcraft.contract.shield;

import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;

/**
 * A committed Issue #22 frequency-warfare impact an entitled observer may see: enough to drive
 * exterior ripple/collapse and bridge feedback, and nothing an opponent could use as a sensor
 * oracle. No attacker frequency, no exact energy, no bypass permille — only the region, where on
 * it the hit landed, how the outcome should read, and a per-ship sequence for coalescing.
 *
 * <p>{@code localImpact} and {@code rippleRadiusCapMetres} are the minimal extension the issue's
 * own acceptance criterion "exterior effects identify the correct local-space quadrant/impact/
 * severity" needs. Neither discloses anything hidden: the point is where a shot the observer
 * could already watch arrive struck the field, expressed on the defender's own axes, and the cap
 * is the presentation bound on how far a ripple may spread from it. Both are derived from the
 * field geometry the server classified with, never from the attacker.
 *
 * @param region the region that was hit
 * @param localImpact where on that region's face the impact landed, in the struck ship's model
 *     space
 * @param rippleRadiusCapMetres the largest radius presentation may draw at that point, positive
 * @param severity how this outcome should read to presentation
 * @param collapsed whether this impact collapsed the region
 * @param sequence per-ship impact sequence, positive
 */
public record ShieldImpactProjection(
        ShieldRegion region,
        ModelPoint localImpact,
        double rippleRadiusCapMetres,
        ShieldImpactSeverity severity,
        boolean collapsed,
        long sequence) {

    public ShieldImpactProjection {
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(localImpact, "localImpact");
        Objects.requireNonNull(severity, "severity");
        if (!Double.isFinite(rippleRadiusCapMetres) || rippleRadiusCapMetres <= 0.0) {
            throw new IllegalArgumentException(
                    "ripple radius cap must be finite and positive, got "
                            + rippleRadiusCapMetres);
        }
        if (sequence <= 0L) {
            throw new IllegalArgumentException(
                    "shield impact sequence must be positive, got " + sequence);
        }
    }
}
