package dev.voidcraft.model.propulsion;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;
import java.util.Optional;

/**
 * One actuator's placement-derived contribution geometry, before condition is applied.
 *
 * <p>This is what a thruster <i>is</i> to the allocator: a point the force acts at, a unit
 * direction the force acts in, and a rated maximum. It is derived on the game thread from the
 * component's {@link dev.voidcraft.model.component.ComponentPlacement} — the application point is
 * the occupied cell's centre, the thrust direction is the placement's forward axis — so moving or
 * rotating the block changes the descriptor and nothing else has to be told.
 *
 * <p><b>The thrust direction is the direction of force on the ship</b>, not the exhaust direction.
 * A thruster whose nozzle points aft pushes the ship forward; the component's forward axis is the
 * push. Writing the convention here once is cheaper than debugging a fleet that flies backwards.
 *
 * @param key the component this geometry was derived from, for traceability
 * @param actuatorClass maneuvering thruster or main engine
 * @param applicationInModel where the force acts, in model space
 * @param thrustDirection the unit direction of force on the ship, on ship axes
 * @param maxThrustNewtons the rated maximum at full health and power; positive and finite
 * @param alignment the data-driven admission cone, empty for an unconstrained actuator
 */
public record ActuatorDescriptor(
        ComponentKey key,
        ActuatorClass actuatorClass,
        ModelPoint applicationInModel,
        ModelVector thrustDirection,
        double maxThrustNewtons,
        Optional<AlignmentConstraint> alignment) {

    public ActuatorDescriptor {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(actuatorClass, "actuatorClass");
        Objects.requireNonNull(applicationInModel, "applicationInModel");
        Objects.requireNonNull(thrustDirection, "thrustDirection");
        Objects.requireNonNull(alignment, "alignment");
        if (Math.abs(thrustDirection.length() - 1.0) > AlignmentConstraint.UNIT_TOLERANCE) {
            throw new IllegalArgumentException(
                    "thrust direction must be unit length, got length " + thrustDirection.length());
        }
        if (!Double.isFinite(maxThrustNewtons) || maxThrustNewtons <= 0.0) {
            throw new IllegalArgumentException(
                    "max thrust must be positive and finite, got " + maxThrustNewtons);
        }
    }

    /**
     * A descriptor whose direction is normalised here, as a deliberate act.
     *
     * <p>{@code ComponentPlacement.forward} is deliberately not normalised — Issue #9 kept the
     * placement honest about what was authored — so the one place a placement axis becomes a unit
     * thrust direction is this factory, mirroring {@link AlignmentConstraint#along}.
     *
     * @param key the component
     * @param actuatorClass the family
     * @param applicationInModel where the force acts
     * @param direction any non-zero finite direction of force on the ship
     * @param maxThrustNewtons the rated maximum
     * @param alignment the admission cone, if any
     * @return the descriptor with a unit direction
     */
    public static ActuatorDescriptor of(
            ComponentKey key,
            ActuatorClass actuatorClass,
            ModelPoint applicationInModel,
            ModelVector direction,
            double maxThrustNewtons,
            Optional<AlignmentConstraint> alignment) {
        Objects.requireNonNull(direction, "direction");
        double length = direction.length();
        if (length == 0.0 || !Double.isFinite(length)) {
            throw new IllegalArgumentException("thrust direction must be non-zero and finite");
        }
        return new ActuatorDescriptor(
                key,
                actuatorClass,
                applicationInModel,
                direction.scaled(1.0 / length),
                maxThrustNewtons,
                alignment);
    }
}
