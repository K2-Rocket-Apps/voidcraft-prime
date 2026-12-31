package dev.voidcraft.model.lock;

import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * One observer's authoritative knowledge of one target's lock this tick: how good the lock is,
 * where the lock believes the target to be, and what state the lock itself is in.
 *
 * <p>Issue #26 shipped this as quality alone, and guidance filled the gap by reading the target's
 * real kinematics for its aim point. That made the sensor layer decide whether a round could steer
 * while having no say at all in where it steered — so a perfectly jammed, decoyed, hours-stale
 * contact still produced a round flying at the hull's true position. The believed position and
 * velocity close that: a round steers at what the crew believes, which is what makes a decoy
 * something other than decoration and what makes a stale solution cost accuracy.
 *
 * <p>Both are optional because a provider may legitimately have no belief to offer — a lock with no
 * quality has nothing to aim at, and the scripted provider test doubles use deliberately do not
 * model knowledge. A consumer handed an empty belief steers by whatever it steered by before; the
 * production provider always supplies one when quality is non-zero.
 *
 * @param target the designated target
 * @param quality the current lock quality
 * @param state the lock's own state, {@link LockState#UNLOCKED} when the provider models no lock
 * @param believedPosition where the observer's knowledge puts the target, never where it is
 * @param believedVelocity how the observer's knowledge has the target moving
 * @param asOf the tick this view was produced for
 * @param believedRotation target attitude only if the observer earned it, never inferred from live ship state
 */
public record LockQualityView(
        TargetRef target,
        LockQuality quality,
        LockState state,
        Optional<WorldPoint> believedPosition,
        Optional<WorldVector> believedVelocity,
        TickStamp asOf,
        Optional<Rotation> believedRotation) {

    /** Existing providers disclose position and motion only (ADR-0134 D6). */
    public LockQualityView(TargetRef target, LockQuality quality, LockState state,
            Optional<WorldPoint> believedPosition, Optional<WorldVector> believedVelocity, TickStamp asOf) {
        this(target, quality, state, believedPosition, believedVelocity, asOf, Optional.empty());
    }

    public LockQualityView {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(quality, "quality");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(believedPosition, "believedPosition");
        Objects.requireNonNull(believedVelocity, "believedVelocity");
        Objects.requireNonNull(asOf, "asOf");
        Objects.requireNonNull(believedRotation, "believedRotation");
        if (believedPosition.isEmpty() && believedRotation.isPresent()) {
            throw new IllegalArgumentException("a believed orientation requires a believed position");
        }
        if (quality.isLost() && believedPosition.isPresent()) {
            throw new IllegalArgumentException("a lost lock believes nothing about where its target is");
        }
    }

    /**
     * A view carrying quality but no modelled lock or belief.
     *
     * <p>This is what a provider that does not model knowledge returns. It is deliberately not the
     * canonical constructor: a production provider that forgot to supply a belief would otherwise
     * look identical to one that has none.
     *
     * @param target the designated target
     * @param quality the quality
     * @param asOf the tick
     * @return the view
     */
    public static LockQualityView of(TargetRef target, LockQuality quality, TickStamp asOf) {
        return new LockQualityView(
                target, quality, LockState.UNLOCKED, Optional.empty(), Optional.empty(), asOf);
    }

    /**
     * A view for a target this observer cannot lock at all.
     *
     * @param target the designated target
     * @param asOf the tick
     * @return the view, at zero quality with no belief
     */
    public static LockQualityView none(TargetRef target, TickStamp asOf) {
        return of(target, LockQuality.NONE, asOf);
    }

    /**
     * A view from a modelled lock, carrying the belief that lock is aiming by.
     *
     * @param target the designated target
     * @param quality the quality the lock delivers
     * @param state the lock's state
     * @param believedPosition where the observer believes the target is
     * @param believedVelocity how the observer believes the target is moving
     * @param asOf the tick
     * @return the view
     */
    public static LockQualityView believing(
            TargetRef target,
            LockQuality quality,
            LockState state,
            WorldPoint believedPosition,
            WorldVector believedVelocity,
            TickStamp asOf) {
        return new LockQualityView(
                target,
                quality,
                state,
                Optional.of(Objects.requireNonNull(believedPosition, "believedPosition")),
                Optional.of(Objects.requireNonNull(believedVelocity, "believedVelocity")),
                asOf);
    }
}
