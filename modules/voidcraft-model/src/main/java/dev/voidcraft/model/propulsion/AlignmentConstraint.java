package dev.voidcraft.model.propulsion;

import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;

/**
 * A data-driven restriction on which demands an actuator may serve.
 *
 * <p>A spinal main engine only ever produces force along its mounted axis; the constraint is not
 * about what it <i>can</i> do but about what it may be <i>asked</i> to do. An unconstrained
 * allocator will happily fire a main engine differentially to trim yaw or to serve a demand almost
 * perpendicular to its axis; a spinal-alignment policy says the engine participates only when the
 * demanded linear force lies within {@link #maxAngleRadians} of {@link #axis}. Outside that cone —
 * including a pure-torque demand, which has no linear direction at all — the actuator is excluded
 * with {@link ActuatorExclusionReason#ALIGNMENT_EXCLUDED} before the solver runs.
 *
 * <p>This is a value carried per actuator in its persisted extension, not a constant: the issue
 * requires the policy to be data/config driven, and the test that rotates a demand across the cone
 * boundary is what keeps the cone real.
 *
 * @param axis the ship-axes direction demands must roughly point in; unit length within 1e-6
 * @param maxAngleRadians the half-angle of the admission cone, in (0, π]
 */
public record AlignmentConstraint(ModelVector axis, double maxAngleRadians) {

    /** The unit-length tolerance shared with {@link ActuatorDescriptor}. */
    static final double UNIT_TOLERANCE = 1e-6;

    public AlignmentConstraint {
        Objects.requireNonNull(axis, "axis");
        if (Math.abs(axis.length() - 1.0) > UNIT_TOLERANCE) {
            throw new IllegalArgumentException(
                    "alignment axis must be unit length, got length " + axis.length());
        }
        if (!Double.isFinite(maxAngleRadians) || maxAngleRadians <= 0.0 || maxAngleRadians > Math.PI) {
            throw new IllegalArgumentException(
                    "alignment half-angle must be in (0, pi], got " + maxAngleRadians);
        }
    }

    /**
     * A constraint whose axis is normalised here, as a deliberate act.
     *
     * <p>Mirrors {@link dev.voidcraft.model.space.Rotation#normalized}: the strict constructor
     * refuses a non-unit axis so drift cannot creep in silently, and this factory is the one
     * place a raw direction becomes a unit one.
     *
     * @param direction any non-zero finite direction on ship axes
     * @param maxAngleRadians the half-angle of the admission cone
     * @return the constraint with a unit axis
     */
    public static AlignmentConstraint along(ModelVector direction, double maxAngleRadians) {
        Objects.requireNonNull(direction, "direction");
        double length = direction.length();
        if (length == 0.0 || !Double.isFinite(length)) {
            throw new IllegalArgumentException("alignment direction must be non-zero and finite");
        }
        return new AlignmentConstraint(direction.scaled(1.0 / length), maxAngleRadians);
    }

    /**
     * Whether a demanded linear force direction is inside the admission cone.
     *
     * @param demandedForce the demanded net force on ship axes; zero means no linear demand
     * @return true when the demand is non-zero and within the cone
     */
    public boolean admits(ModelVector demandedForce) {
        Objects.requireNonNull(demandedForce, "demandedForce");
        double length = demandedForce.length();
        if (length == 0.0) {
            return false;
        }
        double cosine = axis.dot(demandedForce) / length;
        return cosine >= Math.cos(maxAngleRadians) - 1e-12;
    }
}
