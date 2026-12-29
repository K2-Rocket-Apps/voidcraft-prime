package dev.voidcraft.domain.shield;

import dev.voidcraft.model.shield.ShieldImpactOutcome;
import dev.voidcraft.model.shield.ShieldFrequencyMath;
import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.Objects;

/**
 * Immutable P7 shield consequence consumed exactly once by a P8 damage commit.
 *
 * <p>{@code source} is what struck, carried unchanged to the committed {@link ShieldImpactEvent}; it is
 * presentation provenance and decides nothing about the outcome.
 */
public record PlannedShieldImpact(
        ShipHandle ship,
        ShieldRegion region,
        long expectedBankRevision,
        ShieldRegionState before,
        ShieldImpactOutcome outcome,
        ShieldSurfaceAnchor anchor,
        int attackerFrequencyDeciGhz,
        ShieldHitSource source) {

    /** A planned impact nothing named a source for: {@link ShieldHitSource#OTHER}. */
    public PlannedShieldImpact(
            ShipHandle ship,
            ShieldRegion region,
            long expectedBankRevision,
            ShieldRegionState before,
            ShieldImpactOutcome outcome,
            ShieldSurfaceAnchor anchor,
            int attackerFrequencyDeciGhz) {
        this(ship, region, expectedBankRevision, before, outcome, anchor, attackerFrequencyDeciGhz,
                ShieldHitSource.OTHER);
    }

    public PlannedShieldImpact {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(anchor, "anchor");
        if (expectedBankRevision < 0L) {
            throw new IllegalArgumentException("bank revision must not be negative");
        }
        if (before.region() != region || outcome.region() != region || anchor.region() != region) {
            throw new IllegalArgumentException("planned impact values must name one region");
        }
        if (outcome.attackerFrequencyDeciGhz() != attackerFrequencyDeciGhz
                || outcome.defenderFrequencyDeciGhz()
                        != ShieldFrequencyMath.toDeciGhz(before.frequency())) {
            throw new IllegalArgumentException("planned impact frequencies do not match its state");
        }
    }
}
