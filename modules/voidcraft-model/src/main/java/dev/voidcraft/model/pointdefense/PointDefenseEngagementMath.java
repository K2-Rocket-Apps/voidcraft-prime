package dev.voidcraft.model.pointdefense;

import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;

/**
 * Pure engagement math for one point-defense mount: which threat to shoot at, and whether a shot
 * against it connects. No I/O, no mutable state.
 *
 * <p><b>Design note (correcting the originating draft):</b> {@link #selectTarget} takes the
 * mount's forward axis as a {@link WorldVector}, not a {@code ModelVector}. This method compares
 * the forward axis against the world-space direction from {@code mountPosition} to each candidate
 * (itself a {@code WorldPoint} difference, i.e. a {@code WorldVector}); a ship-local
 * {@code ModelVector} is not directly comparable to that without first being rotated into world
 * space via {@link dev.voidcraft.model.space.ShipFrame#toWorld(dev.voidcraft.model.space.ModelVector)}.
 * Accepting the already-converted world vector keeps this class free of ship-frame lookups and
 * matches the type {@code ShipFrame.toWorld(ModelVector)} actually produces for a mount's forward
 * axis.
 */
public final class PointDefenseEngagementMath {

    private PointDefenseEngagementMath() {
    }

    /**
     * The nearest candidate within both this mount's engagement range and its field of fire.
     *
     * <p>The angular test is against {@link PointDefenseTuning#fieldOfFireMilliDegrees}, which is
     * the fixed cone a mount covers rather than a tolerance around a commanded aim — a
     * point-defense mount is never aimed and never turns. See that field's own javadoc for why it
     * is deliberately not named the way {@code LauncherTuning}/{@code WeaponTuning} name theirs.
     *
     * @param candidates the threats visible to this mount
     * @param mountPosition the mount's current world position
     * @param mountForwardWorld the mount's forward axis, already converted to world space
     * @param tuning the mount's tuning
     * @return the nearest qualifying candidate's key, or empty if none qualify
     */
    public static Optional<ProjectileKey> selectTarget(
            List<ProjectileThreatView> candidates,
            WorldPoint mountPosition,
            WorldVector mountForwardWorld,
            PointDefenseTuning tuning) {
        Objects.requireNonNull(candidates, "candidates");
        Objects.requireNonNull(mountPosition, "mountPosition");
        Objects.requireNonNull(mountForwardWorld, "mountForwardWorld");
        Objects.requireNonNull(tuning, "tuning");

        double fieldOfFireRadians = Math.toRadians(tuning.fieldOfFireMilliDegrees() / 1000.0);
        double forwardLength = mountForwardWorld.length();

        ProjectileThreatView nearest = null;
        double nearestDistance = Double.POSITIVE_INFINITY;
        for (ProjectileThreatView candidate : candidates) {
            Objects.requireNonNull(candidate, "candidate");
            double distance = mountPosition.distanceTo(candidate.position());
            if (distance > tuning.engagementRangeMetres()) {
                continue;
            }
            if (!withinFieldOfFire(
                    mountPosition, mountForwardWorld, forwardLength, candidate.position(), fieldOfFireRadians)) {
                continue;
            }
            if (distance < nearestDistance) {
                nearestDistance = distance;
                nearest = candidate;
            }
        }
        return Optional.ofNullable(nearest).map(ProjectileThreatView::key);
    }

    private static boolean withinFieldOfFire(
            WorldPoint mountPosition,
            WorldVector mountForwardWorld,
            double forwardLength,
            WorldPoint candidatePosition,
            double fieldOfFireRadians) {
        WorldVector toCandidate = candidatePosition.minus(mountPosition);
        double toCandidateLength = toCandidate.length();
        if (forwardLength == 0.0 || toCandidateLength == 0.0) {
            // No well-defined angle when either vector is degenerate; don't exclude on it.
            return true;
        }
        double cosine = mountForwardWorld.dot(toCandidate) / (forwardLength * toCandidateLength);
        double clamped = Math.max(-1.0, Math.min(1.0, cosine));
        double angleRadians = Math.acos(clamped);
        return angleRadians <= fieldOfFireRadians;
    }

    /**
     * Whether one engagement against a locked threat connects.
     *
     * <p>Draws from a {@code Random} constructed fresh from {@code seed} for this call alone, so
     * the same seed always reproduces the same outcome. A shared mutable {@code Random} field
     * would not be replay-safe: its result for a given seed would depend on how many draws came
     * before it.
     *
     * @param tuning the mount's tuning
     * @param quality how well this threat is currently locked
     * @param seed the deterministic draw seed for this engagement
     * @return {@link InterceptOutcome#HIT} or {@link InterceptOutcome#MISS}
     */
    public static InterceptOutcome resolveIntercept(PointDefenseTuning tuning, LockQuality quality, long seed) {
        Objects.requireNonNull(tuning, "tuning");
        Objects.requireNonNull(quality, "quality");
        int effectiveChance = tuning.baseInterceptChancePermille() * quality.partsPerThousand() / 1000;
        int draw = new Random(seed).nextInt(1000);
        return draw < effectiveChance ? InterceptOutcome.HIT : InterceptOutcome.MISS;
    }
}
