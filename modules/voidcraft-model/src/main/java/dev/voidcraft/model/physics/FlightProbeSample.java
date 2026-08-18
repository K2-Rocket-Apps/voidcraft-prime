package dev.voidcraft.model.physics;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * What the physics thread did with one ship's actuator frame, and what the body did about it.
 *
 * <p>The last link of the flight chain, and until this existed the only one nobody could see. Helm
 * could report a held control token, propulsion could report a feasible bank and a nonzero achieved
 * wrench, P10 could publish a frame — and a developer watching a ship sit still had no way to tell
 * which of "the mailbox was empty", "the wrench arrived and was tiny", "the body is static and
 * swallowed it", or "the wrench arrived, was large, and the body genuinely did not accelerate" was
 * true. Each of those has a different fix and they were indistinguishable.
 *
 * <p><b>The two velocity readings lag the wrench by one step, and a reader has to know that.</b>
 * Velocity is sampled at the start of the callback, before this step's wrench is applied, and
 * {@link #velocityAtPreviousCallback} carries the reading from the step before. So their difference
 * is the Δv the <i>previously</i> held frame produced — not this record's {@link #wrench}, which
 * has been handed to the backend and not yet integrated. On the first callback after thrust begins
 * the two are therefore a large wrench next to a genuinely zero Δv, which is a correct reading of
 * two different moments and would be a badly wrong reading of one.
 *
 * <p>Diagnostic only. Nothing gameplay reads this; kinematics still reach the game thread through
 * the result ring, under ADR-0002's rejection rules.
 *
 * @param ship the incarnation the callback was serving
 * @param engineId the physics body the wrench was actually handed to, as the engine indexes it.
 *     Recorded because "the force was applied" and "the force was applied to <i>this</i> ship" are
 *     different claims, and a diagnostic that cannot tell them apart cannot rule out the one
 *     failure that would look identical from every other vantage point
 * @param appliedAtInModel the point the force was applied at, which is meant to be the centre of
 *     mass the allocator took every actuator's arm about. If the two ever disagree, a pure force
 *     silently becomes a force plus a torque, and the achieved wrench upstream would still read
 *     torque-free
 * @param frameVersion the version of the actuator frame read from the mailbox, zero when the
 *     mailbox held nothing
 * @param wrench the wrench that frame carried, {@link Wrench#ZERO} when the mailbox held nothing
 * @param applied whether {@code applyModelForce}/{@code applyModelTorque} were actually called
 * @param bodyStatic whether the backend has the body pinned; a static body silently discards every
 *     applied force, which is a total, unlogged loss of thrust on the engine's side of the boundary
 * @param bodySleeping whether the backend had stopped simulating the body
 * @param wrenchDuringMeasuredStep the wrench that was held while the backend integrated the step
 *     the two velocity readings bracket — the previous callback's {@link #wrench}, and the one the
 *     Δv is actually attributable to. {@link Wrench#ZERO} on the first callback of an incarnation
 * @param velocityAtPreviousCallback the body's world linear velocity one callback ago
 * @param velocityAtThisCallback the body's world linear velocity now, after the backend integrated
 *     {@code wrenchDuringMeasuredStep}
 * @param physTickDeltaSeconds the {@code PhysTickEvent} delta, seconds
 * @param physTickIndex the adapter's own physics-tick counter for this incarnation
 */
public record FlightProbeSample(
        ShipHandle ship,
        long engineId,
        ModelPoint appliedAtInModel,
        long frameVersion,
        Wrench wrench,
        boolean applied,
        boolean bodyStatic,
        boolean bodySleeping,
        Wrench wrenchDuringMeasuredStep,
        WorldVector velocityAtPreviousCallback,
        WorldVector velocityAtThisCallback,
        double physTickDeltaSeconds,
        long physTickIndex) {

    public FlightProbeSample {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(appliedAtInModel, "appliedAtInModel");
        Objects.requireNonNull(wrench, "wrench");
        Objects.requireNonNull(wrenchDuringMeasuredStep, "wrenchDuringMeasuredStep");
        Objects.requireNonNull(velocityAtPreviousCallback, "velocityAtPreviousCallback");
        Objects.requireNonNull(velocityAtThisCallback, "velocityAtThisCallback");
        if (frameVersion < 0L) {
            throw new IllegalArgumentException(
                    "frame version must not be negative, got " + frameVersion);
        }
        if (physTickIndex < 0L) {
            throw new IllegalArgumentException(
                    "physics tick index must not be negative, got " + physTickIndex);
        }
    }

    /**
     * How much the body's speed changed across the step {@link #wrenchDuringMeasuredStep} was held.
     *
     * <p>A change of speed <i>magnitude</i>, so a body that reverses or turns without slowing reads
     * as decelerating. That is the right summary for the one question this record exists to answer
     * — did the applied wrench do anything at all — and the wrong one for anything else.
     *
     * @return the signed change in world speed, metres per second
     */
    public double speedChangeAcrossMeasuredStep() {
        return velocityAtThisCallback.length() - velocityAtPreviousCallback.length();
    }
}
