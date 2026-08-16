package dev.voidcraft.model.shield;

import java.util.Objects;

/**
 * One resolved Issue #22 frequency-warfare impact against one region.
 *
 * <p>Exact integer energy identity, matching {@link ShieldPowerMath}'s and ADR-0020's rule that
 * no term is a silent loss: {@code incomingEnergy == bypassedEnergy + absorbedEnergy +
 * overflowEnergy}. {@code overflowEnergy} is energy the region could not hold once its remaining
 * charge ran out; what happens to it past the shield is Issue #24's authoritative damage
 * pipeline, not this one — this outcome only reports that the shield failed to stop it.
 *
 * @param region the face this outcome resolved against
 * @param next the region's committed successor state
 * @param incomingEnergy total energy the stimulus carried, non-negative
 * @param attackerFrequencyDeciGhz the attacker's frequency, tenths of a GHz
 * @param defenderFrequencyDeciGhz the defender's radiated frequency at resolution time, tenths of
 *     a GHz
 * @param matchDistanceDeciGhz {@code abs(attacker - defender)}, non-negative
 * @param bypassPermille thousandths of incoming that skipped the region entirely, 0..1000
 * @param bypassedEnergy energy that skipped the region
 * @param absorbedEnergy energy the region's remaining charge removed
 * @param overflowEnergy energy that reached the region after its charge was exhausted
 * @param collapsedThisImpact whether this impact alone collapsed the region
 * @param severity how this outcome should read to presentation
 */
public record ShieldImpactOutcome(
        ShieldRegion region,
        ShieldRegionState next,
        int incomingEnergy,
        int attackerFrequencyDeciGhz,
        int defenderFrequencyDeciGhz,
        int matchDistanceDeciGhz,
        int bypassPermille,
        int bypassedEnergy,
        int absorbedEnergy,
        int overflowEnergy,
        boolean collapsedThisImpact,
        ShieldImpactSeverity severity) {

    public ShieldImpactOutcome {
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(next, "next");
        Objects.requireNonNull(severity, "severity");
        if (next.region() != region) {
            throw new IllegalArgumentException(
                    "region " + region + " carries a next state for " + next.region());
        }
        if (incomingEnergy < 0) {
            throw new IllegalArgumentException(
                    "incoming energy must not be negative, got " + incomingEnergy);
        }
        if (matchDistanceDeciGhz < 0) {
            throw new IllegalArgumentException(
                    "match distance must not be negative, got " + matchDistanceDeciGhz);
        }
        if (bypassPermille < 0 || bypassPermille > 1000) {
            throw new IllegalArgumentException(
                    "bypass permille must be 0..1000, got " + bypassPermille);
        }
        if (bypassedEnergy < 0 || absorbedEnergy < 0 || overflowEnergy < 0) {
            throw new IllegalArgumentException("energy terms must not be negative");
        }
        int accounted = Math.addExact(Math.addExact(bypassedEnergy, absorbedEnergy), overflowEnergy);
        if (accounted != incomingEnergy) {
            throw new IllegalArgumentException(
                    "incoming " + incomingEnergy + " != bypassed " + bypassedEnergy
                            + " + absorbed " + absorbedEnergy + " + overflow " + overflowEnergy);
        }
        if (collapsedThisImpact && severity != ShieldImpactSeverity.COLLAPSE) {
            throw new IllegalArgumentException("a collapsing impact must report COLLAPSE severity");
        }
    }
}
