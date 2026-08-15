package dev.voidcraft.model.helm;

import java.util.Objects;

/**
 * Snaps presentation to a server sample when the error exceeds a bound.
 *
 * <p>Reconciliation is a presentation correction. It cannot mutate authoritative kinematics,
 * cannot change allocation, and cannot conceal a persistent {@link HelmStatus#SATURATED} or
 * {@link HelmStatus#INFEASIBLE} — those travel on the authority stream, which this class does
 * not touch.
 */
public final class PresentationReconciler {

    /** Default position error, in metres, beyond which presentation snaps to the server sample. */
    public static final double DEFAULT_POSITION_METRES = 2.0;

    private PresentationReconciler() {
    }

    /**
     * Reconcile a presented pose against the latest authoritative sample.
     *
     * @param presented what the interpolator showed
     * @param authoritative the latest server sample
     * @param positionLimitMetres snap when the position error exceeds this; positive
     * @return the presented pose, possibly snapped, with {@code reconciled} set
     */
    public static PresentedPose reconcile(
            PresentedPose presented, KinematicsSample authoritative, double positionLimitMetres) {
        Objects.requireNonNull(presented, "presented");
        Objects.requireNonNull(authoritative, "authoritative");
        if (!presented.ship().equals(authoritative.ship())) {
            throw new IllegalArgumentException(
                    "cannot reconcile " + presented.ship() + " against " + authoritative.ship());
        }
        if (!Double.isFinite(positionLimitMetres) || positionLimitMetres <= 0.0) {
            throw new IllegalArgumentException(
                    "position limit must be finite and positive, got " + positionLimitMetres);
        }
        double error = presented.position().distanceTo(authoritative.position());
        if (error <= positionLimitMetres) {
            return presented;
        }
        PresentedPose held = KinematicsInterpolator.hold(authoritative);
        return new PresentedPose(
                held.ship(),
                held.position(),
                held.orientation(),
                held.linearVelocityMetresPerSecond(),
                held.angularVelocityRadiansPerSecond(),
                true);
    }
}
