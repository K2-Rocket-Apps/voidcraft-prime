package dev.voidcraft.model.projectile;

import static org.junit.jupiter.api.Assertions.*;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ProjectileMotionMathTest {

    private static ProjectileState freshMissile(WorldPoint position, WorldVector velocity) {
        return new ProjectileState(
                new ProjectileKey(1L), new ShipKey(1L), new ComponentKey(1L),
                ProjectileTuning.missileDefaults(), Optional.of(new TargetRef(new ShipKey(2L))),
                position, velocity, 0, LockQuality.FULL, ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L);
    }

    @Test
    void withNoGuidancePointItContinuesStraightAndAccelerates() {
        ProjectileState state = freshMissile(WorldPoint.ORIGIN, new WorldVector(5, 0, 0));

        ProjectileState next = ProjectileMotionMath.integrate(state, Optional.empty(), 1);

        assertEquals(8.0, next.velocity().x(), 1e-9, "accelerates toward maxSpeed by accelerationMetresPerTick2");
        assertEquals(0.0, next.velocity().y(), 1e-9);
        assertEquals(0.0, next.velocity().z(), 1e-9);
        assertTrue(next.travelledMetres() > state.travelledMetres());
    }

    @Test
    void steersTowardAGuidancePointWithinTurnLimit() {
        ProjectileState state = freshMissile(WorldPoint.ORIGIN, new WorldVector(10, 0, 0));
        WorldPoint farToTheSide = new WorldPoint(1_000_000, 1_000_000, 0);

        ProjectileState next = ProjectileMotionMath.integrate(state, Optional.of(farToTheSide), 1);

        assertTrue(next.velocity().y() > 0, "turns toward the guidance point rather than continuing straight");
    }

    @Test
    void aDegradedLockTurnsLessFarThanAFullOne() {
        WorldPoint abeam = new WorldPoint(0, 1_000_000, 0);
        ProjectileState full = freshMissile(WorldPoint.ORIGIN, new WorldVector(10, 0, 0))
                .withQuality(LockQuality.FULL);
        ProjectileState degraded = freshMissile(WorldPoint.ORIGIN, new WorldVector(10, 0, 0))
                .withQuality(new LockQuality(300));

        double fullTurn = ProjectileMotionMath.integrate(full, Optional.of(abeam), 1).velocity().y();
        double degradedTurn =
                ProjectileMotionMath.integrate(degraded, Optional.of(abeam), 1).velocity().y();

        assertTrue(degradedTurn > 0, "a degraded lock still steers");
        assertTrue(degradedTurn < fullTurn, "a degraded lock steers less than a full one");
    }

    @Test
    void aBarelyHeldLockBuysATurnTooSmallToFollowAnything() {
        WorldPoint abeam = new WorldPoint(0, 1_000_000, 0);
        ProjectileState marginal = freshMissile(WorldPoint.ORIGIN, new WorldVector(10, 0, 0))
                .withQuality(new LockQuality(1));
        ProjectileState full = freshMissile(WorldPoint.ORIGIN, new WorldVector(10, 0, 0))
                .withQuality(LockQuality.FULL);

        double marginalTurn =
                ProjectileMotionMath.integrate(marginal, Optional.of(abeam), 1).velocity().y();
        double fullTurn = ProjectileMotionMath.integrate(full, Optional.of(abeam), 1).velocity().y();

        assertTrue(marginalTurn > 0.0, "the turn is proportional, not switched off");
        assertTrue(marginalTurn < fullTurn / 100.0,
                "one permille of lock buys under a hundredth of the turn a full one does");
    }

    @Test
    void anUnguidedRoundsHeadingDoesNotDependOnAQualityItNeverEarned() {
        ProjectileState lost = freshMissile(WorldPoint.ORIGIN, new WorldVector(10, 0, 0))
                .withQuality(LockQuality.NONE);

        ProjectileState next = ProjectileMotionMath.integrate(lost, Optional.empty(), 1);

        assertEquals(0.0, next.velocity().y(), 1e-9);
        assertEquals(0.0, next.velocity().z(), 1e-9);
        assertTrue(next.velocity().x() > 10.0, "it still accelerates while coasting");
    }

    @Test
    void hasExceededRangeIsTrueOnlyAtOrPastMaxRange() {
        ProjectileState state = freshMissile(WorldPoint.ORIGIN, WorldVector.ZERO);
        ProjectileState underRange = state.withMotion(state.position(), state.velocity(),
                ProjectileTuning.missileDefaults().propulsion().maxRangeMetres() - 1);
        ProjectileState atRange = state.withMotion(state.position(), state.velocity(),
                ProjectileTuning.missileDefaults().propulsion().maxRangeMetres());

        assertFalse(ProjectileMotionMath.hasExceededRange(underRange));
        assertTrue(ProjectileMotionMath.hasExceededRange(atRange));
    }

    @Test
    void hasLostGuidanceIsTrueOnlyForAGuidedRoundAtZeroQuality() {
        ProjectileState guided = freshMissile(WorldPoint.ORIGIN, WorldVector.ZERO);
        ProjectileState lost = guided.withQuality(LockQuality.NONE);
        ProjectileState stillLocked = guided.withQuality(LockQuality.FULL);

        assertTrue(ProjectileMotionMath.hasLostGuidance(lost));
        assertFalse(ProjectileMotionMath.hasLostGuidance(stillLocked));
    }

    @Test
    void shouldDetonateProximityRespectsTheWarheadsRadiusAndFuseKind() {
        WarheadSpec proximity = WarheadSpec.missileDefaults();
        ProjectileTuning tuning = new ProjectileTuning(
            PropulsionSpec.missileDefaults(), proximity, GuidanceMode.LOCK_FOLLOWING);
        ProjectileState state = new ProjectileState(
                new ProjectileKey(1L), new ShipKey(1L), new ComponentKey(1L), tuning,
                Optional.of(new TargetRef(new ShipKey(2L))), WorldPoint.ORIGIN, WorldVector.ZERO, 0,
                LockQuality.FULL, ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L);

        assertTrue(ProjectileMotionMath.shouldDetonateProximity(
                state, new WorldPoint(proximity.proximityRadiusMetres() - 1, 0, 0)));
        assertFalse(ProjectileMotionMath.shouldDetonateProximity(
                state, new WorldPoint(proximity.proximityRadiusMetres() + 10, 0, 0)));
    }
}
