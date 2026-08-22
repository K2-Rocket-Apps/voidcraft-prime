package dev.voidcraft.model.sensor;

import java.util.Objects;

/**
 * What one ship's sensor suite is able to earn, declared without implementing scanning.
 *
 * <p>Issue #34 owns the knowledge model and stops at the edge of the sensor itself. This record is
 * that edge: a later issue computes whether a given target is observable and at what depth, and it
 * has to answer in these terms. Declaring the terms now is what stops the eventual implementation
 * from inventing a second, incompatible notion of range or depth.
 *
 * @param rangeMetres the furthest a target can be and still be observable, positive
 * @param arcDegrees the full cone the suite covers, 1 to 360
 * @param bestTier the deepest tier this suite can ever earn
 * @param revisitIntervalTicks how often the suite can re-observe one target, positive
 * @param maximumSimultaneousTargets how many targets one sweep may consider, positive
 * @param deepScanTicks how long a target must be held continuously to earn {@link ScanTier#DEEP}
 */
public record SensorCapability(
        int rangeMetres,
        int arcDegrees,
        ScanTier bestTier,
        int revisitIntervalTicks,
        int maximumSimultaneousTargets,
        int deepScanTicks) {

    public SensorCapability {
        if (rangeMetres < 1) {
            throw new IllegalArgumentException("range must be positive, got " + rangeMetres);
        }
        if (arcDegrees < 1 || arcDegrees > 360) {
            throw new IllegalArgumentException("arc must be 1..360 degrees, got " + arcDegrees);
        }
        Objects.requireNonNull(bestTier, "bestTier");
        if (bestTier == ScanTier.NONE) {
            throw new IllegalArgumentException("a suite that can earn nothing is not a sensor");
        }
        if (revisitIntervalTicks < 1) {
            throw new IllegalArgumentException(
                    "revisit interval must be positive, got " + revisitIntervalTicks);
        }
        if (maximumSimultaneousTargets < 1) {
            throw new IllegalArgumentException(
                    "a suite must consider at least one target, got " + maximumSimultaneousTargets);
        }
        if (deepScanTicks < 1) {
            throw new IllegalArgumentException("deep scan time must be positive, got " + deepScanTicks);
        }
    }

    /**
     * The deepest tier this suite may earn against one observation.
     *
     * <p>Depth is capped by the suite and by how long the target has been held. A suite that
     * reaches {@link ScanTier#DEEP} still returns {@link ScanTier#BETTER} until the target has
     * been held for {@link #deepScanTicks}, which is what makes deep intelligence something a
     * crew commits time to rather than something a good sensor grants on contact.
     *
     * @param heldTicks how long this target has been continuously held, non-negative
     * @return the tier an observation may earn
     */
    public ScanTier attainableTier(int heldTicks) {
        if (heldTicks < 0) {
            throw new IllegalArgumentException("held ticks must not be negative, got " + heldTicks);
        }
        if (bestTier == ScanTier.DEEP && heldTicks < deepScanTicks) {
            return ScanTier.BETTER;
        }
        return bestTier;
    }
}
