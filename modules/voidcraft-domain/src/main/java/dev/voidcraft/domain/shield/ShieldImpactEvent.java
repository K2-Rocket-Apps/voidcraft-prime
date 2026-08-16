package dev.voidcraft.domain.shield;

import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One committed Issue #22 frequency-warfare impact, for presentation hooks.
 *
 * <p>Emitted only after {@link dev.voidcraft.model.shield.ShieldFrequencyMath#resolveImpact}'s
 * outcome committed, so exterior ripple/collapse and bridge feedback derive from an authoritative
 * outcome, never a fabricated animation. The attacker's exact frequency does not ride here: this
 * event is what presentation may know, and presentation is not the sensor-entitlement surface
 * Issue #35 owns.
 *
 * @param ship the ship
 * @param region the region that was hit
 * @param bypassPermille thousandths of incoming that skipped the region
 * @param absorbedEnergy energy the region's charge removed
 * @param severity how this outcome should read to presentation
 * @param collapsed whether this impact collapsed the region
 * @param tick the committing tick
 * @param sequence per-ship impact sequence, positive
 */
public record ShieldImpactEvent(
        ShipKey ship,
        ShieldRegion region,
        int bypassPermille,
        int absorbedEnergy,
        ShieldImpactSeverity severity,
        boolean collapsed,
        TickStamp tick,
        long sequence) {

    public ShieldImpactEvent {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(tick, "tick");
        if (bypassPermille < 0 || bypassPermille > 1000) {
            throw new IllegalArgumentException(
                    "bypass permille must be 0..1000, got " + bypassPermille);
        }
        if (absorbedEnergy < 0) {
            throw new IllegalArgumentException(
                    "absorbed energy must not be negative, got " + absorbedEnergy);
        }
        if (sequence <= 0L) {
            throw new IllegalArgumentException(
                    "shield impact sequence must be positive, got " + sequence);
        }
    }
}
