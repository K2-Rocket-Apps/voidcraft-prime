package dev.voidcraft.model.projectile;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;

/** Pure guidance/propulsion/fuse math for one projectile. No I/O, no registry access. */
public final class ProjectileMotionMath {

    private ProjectileMotionMath() {
    }

    /**
     * Advances one projectile by {@code deltaTicks}: turns toward {@code guidancePoint} (capped by
     * the tuning's turn rate, itself scaled by the round's current lock quality) or holds heading
     * when absent, accelerates toward max speed, and advances position and cumulative travelled
     * distance.
     *
     * <p>Scaling the turn budget by quality is what makes a degraded lock cost something. Issue
     * #26 carried a 0..1000 quality on every guided round and read exactly one bit of it — whether
     * it was zero — so a lock at 1 permille flew the same perfect intercept as a lock at 1000.
     * Electronic warfare had no lever short of severing guidance outright, which is a switch
     * rather than a countermeasure. A round that cannot hold a turn still flies, still closes, and
     * still detonates if it happens to arrive; it just loses the ability to follow a manoeuvring
     * target, which is the consequence degradation should have.
     *
     * <p>The budget is scaled only while a guidance point is present. An unguided round and a
     * coasting one both fly the heading they already have, so their turn budget is irrelevant and
     * multiplying it by a quality they never earned would be arithmetic about nothing.
     *
     * @param state the state entering this tick
     * @param guidancePoint the point to steer toward this tick, empty to fly the current heading
     * @param deltaTicks ticks to advance, positive
     * @return the next state
     */
    public static ProjectileState integrate(ProjectileState state, Optional<WorldPoint> guidancePoint, int deltaTicks) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(guidancePoint, "guidancePoint");
        if (deltaTicks <= 0) {
            throw new IllegalArgumentException("deltaTicks must be positive, got " + deltaTicks);
        }
        PropulsionSpec propulsion = state.tuning().propulsion();
        WorldVector currentVelocity = state.velocity();
        double currentSpeed = currentVelocity.length();
        WorldVector currentDirection = currentSpeed > 0.0
                ? currentVelocity.scaled(1.0 / currentSpeed)
                : new WorldVector(1, 0, 0);

        WorldVector desiredDirection = guidancePoint
                .map(point -> {
                    WorldVector toPoint = point.minus(state.position());
                    double length = toPoint.length();
                    return length > 0.0 ? toPoint.scaled(1.0 / length) : currentDirection;
                })
                .orElse(currentDirection);

        long turnBudget = propulsion.maxTurnMilliDegreesPerTick() * (long) deltaTicks;
        if (guidancePoint.isPresent()) {
            turnBudget = turnBudget * state.lastQuality().partsPerThousand() / 1000L;
        }
        WorldVector nextDirection = rotateToward(currentDirection, desiredDirection, turnBudget);

        double nextSpeed = Math.min(propulsion.maxSpeedMetresPerTick(),
                currentSpeed + (double) propulsion.accelerationMetresPerTick2() * deltaTicks);
        WorldVector nextVelocity = nextDirection.scaled(nextSpeed);
        WorldPoint nextPosition = state.position().plus(nextVelocity.scaled(deltaTicks));
        int nextTravelled = (int) Math.min(Integer.MAX_VALUE,
                state.travelledMetres() + Math.round(nextVelocity.length() * deltaTicks));

        return state.withMotion(nextPosition, nextVelocity, nextTravelled);
    }

    /**
     * Whether propulsion's range budget is spent.
     *
     * @param state the state to check
     * @return true when travelled distance is at or past maxRangeMetres
     */
    public static boolean hasExceededRange(ProjectileState state) {
        Objects.requireNonNull(state, "state");
        return state.travelledMetres() >= state.tuning().propulsion().maxRangeMetres();
    }

    /**
     * Whether a guided round has nothing to steer by this tick.
     *
     * @param state the state to check
     * @return true only for a round with a target whose last quality is zero
     */
    public static boolean hasLostGuidance(ProjectileState state) {
        Objects.requireNonNull(state, "state");
        return state.tuning().guidanceMode() == GuidanceMode.LOCK_FOLLOWING
                && state.target().isPresent()
                && state.lastQuality().isLost();
    }

    /**
     * Whether a proximity-fused warhead should detonate against a threat point this tick.
     *
     * @param state the projectile
     * @param threatPoint the world point to test proximity against (the target's current position)
     * @return true when the fuse is PROXIMITY and the point is within its radius
     */
    public static boolean shouldDetonateProximity(ProjectileState state, WorldPoint threatPoint) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(threatPoint, "threatPoint");
        WarheadSpec warhead = state.tuning().warhead();
        if (warhead.fuseKind() != FuseKind.PROXIMITY) {
            return false;
        }
        return state.position().distanceTo(threatPoint) <= warhead.proximityRadiusMetres();
    }

    private static WorldVector rotateToward(WorldVector from, WorldVector to, long maxMilliDegrees) {
        double cos = Math.max(-1.0, Math.min(1.0, from.dot(to)));
        double angleMilliDegrees = Math.toDegrees(Math.acos(cos)) * 1000.0;
        if (angleMilliDegrees <= maxMilliDegrees || angleMilliDegrees < 1e-6) {
            return to;
        }
        double t = maxMilliDegrees / angleMilliDegrees;
        WorldVector blended = from.scaled(1 - t).plus(to.scaled(t));
        double length = blended.length();
        return length > 0.0 ? blended.scaled(1.0 / length) : from;
    }
}
