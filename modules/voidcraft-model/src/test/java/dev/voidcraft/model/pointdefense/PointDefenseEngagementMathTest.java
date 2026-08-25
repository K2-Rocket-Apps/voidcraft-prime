package dev.voidcraft.model.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class PointDefenseEngagementMathTest {

    /** Range 100 m, field of fire 10 degrees (10000 milli-degrees). */
    private static final PointDefenseTuning TUNING =
            new PointDefenseTuning(100, 10000, 10, 30, 2, 100, 200, 300, 400, 600);

    private static final WorldPoint MOUNT_POSITION = new WorldPoint(0, 0, 0);

    /** South, per {@code WorldVector}'s axis convention. */
    private static final WorldVector MOUNT_FORWARD = new WorldVector(0, 0, 1);

    @Test
    void selectTargetPicksNearestInRangeInArcCandidate() {
        ProjectileThreatView near = new ProjectileThreatView(new ProjectileKey(1), new WorldPoint(0, 0, 50));
        ProjectileThreatView farther = new ProjectileThreatView(new ProjectileKey(2), new WorldPoint(0, 0, 80));
        ProjectileThreatView outOfRangeInArc =
                new ProjectileThreatView(new ProjectileKey(3), new WorldPoint(0, 0, 200));
        ProjectileThreatView inRangeOutOfArc =
                new ProjectileThreatView(new ProjectileKey(4), new WorldPoint(50, 0, 0));

        Optional<ProjectileKey> selected = PointDefenseEngagementMath.selectTarget(
                List.of(near, farther, outOfRangeInArc, inRangeOutOfArc), MOUNT_POSITION, MOUNT_FORWARD, TUNING);

        assertEquals(Optional.of(new ProjectileKey(1)), selected);
    }

    @Test
    void selectTargetExcludesOutOfRangeCandidateEvenThoughItIsInArc() {
        ProjectileThreatView outOfRangeInArc =
                new ProjectileThreatView(new ProjectileKey(3), new WorldPoint(0, 0, 200));

        Optional<ProjectileKey> selected = PointDefenseEngagementMath.selectTarget(
                List.of(outOfRangeInArc), MOUNT_POSITION, MOUNT_FORWARD, TUNING);

        assertEquals(Optional.empty(), selected);
    }

    @Test
    void selectTargetExcludesOutOfArcCandidateEvenThoughItIsInRange() {
        ProjectileThreatView inRangeOutOfArc =
                new ProjectileThreatView(new ProjectileKey(4), new WorldPoint(50, 0, 0));

        Optional<ProjectileKey> selected = PointDefenseEngagementMath.selectTarget(
                List.of(inRangeOutOfArc), MOUNT_POSITION, MOUNT_FORWARD, TUNING);

        assertEquals(Optional.empty(), selected);
    }

    /**
     * A threat well off the mount's exact forward axis, but inside the shipped field of fire, is
     * still engageable.
     *
     * <p>Every other case in this file — and every point-defense case elsewhere in the repository —
     * places its threat at an angle of exactly zero, which is how {@code
     * PointDefenseTuning.defaults()} came to ship a 15-degree cone (about 1.7% of the sphere, a
     * mount that could barely see anything) without a single test noticing. This one is
     * deliberately off-axis, and it uses {@code defaults()} rather than this file's own narrow
     * fixture tuning so it fails if that default is ever narrowed back.
     */
    @Test
    void selectTargetEngagesAThreatWellOffTheForwardAxisButInsideTheShippedFieldOfFire() {
        PointDefenseTuning shipped = PointDefenseTuning.defaults();
        // 45 degrees off the mount's +Z forward axis, at ~35 m — comfortably inside the 64 m
        // engagement range and well outside any narrow on-axis cone.
        ProjectileThreatView offAxis =
                new ProjectileThreatView(new ProjectileKey(5), new WorldPoint(25, 0, 25));

        Optional<ProjectileKey> selected = PointDefenseEngagementMath.selectTarget(
                List.of(offAxis), MOUNT_POSITION, MOUNT_FORWARD, shipped);

        assertEquals(Optional.of(new ProjectileKey(5)), selected,
                "a 45-degree bearing must be inside a " + shipped.fieldOfFireMilliDegrees() / 1000
                        + "-degree field of fire");
    }

    @Test
    void selectTargetStillExcludesAThreatBehindTheMountEvenWithTheShippedFieldOfFire() {
        PointDefenseTuning shipped = PointDefenseTuning.defaults();
        // Directly astern: 180 degrees off the forward axis. A wider cone is not an omnidirectional
        // one, and the other mounts on that side of the hull are what cover this bearing.
        ProjectileThreatView astern =
                new ProjectileThreatView(new ProjectileKey(6), new WorldPoint(0, 0, -30));

        Optional<ProjectileKey> selected = PointDefenseEngagementMath.selectTarget(
                List.of(astern), MOUNT_POSITION, MOUNT_FORWARD, shipped);

        assertEquals(Optional.empty(), selected);
    }

    @Test
    void selectTargetReturnsEmptyWhenNoCandidatesQualify() {
        Optional<ProjectileKey> selected =
                PointDefenseEngagementMath.selectTarget(List.of(), MOUNT_POSITION, MOUNT_FORWARD, TUNING);

        assertEquals(Optional.empty(), selected);
    }

    @Test
    void resolveInterceptIsDeterministicForAFixedSeed() {
        long seed = 1234L;
        InterceptOutcome first = PointDefenseEngagementMath.resolveIntercept(TUNING, LockQuality.FULL, seed);
        InterceptOutcome second = PointDefenseEngagementMath.resolveIntercept(TUNING, LockQuality.FULL, seed);

        assertEquals(first, second);
    }

    @Test
    void resolveInterceptHitRateMatchesBaseChanceAtFullLock() {
        int sampleSize = 2000;
        int hits = 0;
        for (long seed = 0; seed < sampleSize; seed++) {
            if (PointDefenseEngagementMath.resolveIntercept(TUNING, LockQuality.FULL, seed)
                    == InterceptOutcome.HIT) {
                hits++;
            }
        }
        double hitRatePercent = hits * 100.0 / sampleSize;
        double expectedPercent = TUNING.baseInterceptChancePermille() / 10.0;

        assertTrue(Math.abs(hitRatePercent - expectedPercent) <= 5.0,
                "expected hit rate near " + expectedPercent + "%, got " + hitRatePercent + "% over "
                        + sampleSize + " seeds");
    }

    @Test
    void resolveInterceptNeverHitsWithNoLock() {
        int sampleSize = 2000;
        for (long seed = 0; seed < sampleSize; seed++) {
            assertEquals(InterceptOutcome.MISS,
                    PointDefenseEngagementMath.resolveIntercept(TUNING, LockQuality.NONE, seed),
                    "seed " + seed + " must not hit with no lock");
        }
    }
}
