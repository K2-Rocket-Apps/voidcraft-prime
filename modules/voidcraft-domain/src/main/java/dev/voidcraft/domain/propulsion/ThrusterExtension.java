package dev.voidcraft.domain.propulsion;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.propulsion.AlignmentConstraint;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * The type-owned state of one thruster or main engine, persisted with its component.
 *
 * <p>Placement and orientation live on {@code ComponentRecord.placement} and health on
 * {@code ComponentRecord.health} — this extension carries only what the component system does not
 * already own: the rating, the control state, the power availability, the last committed demand,
 * and the optional data-driven alignment constraint. Together those are exactly the
 * "placement/orientation, health, demand, availability, and control state" the issue requires a
 * component to persist.
 *
 * <p>Demand is the last committed throttle, not a promise: it is written back in phase P8 when a
 * solve changed it materially, so a restart restores roughly the thrust picture the ship had,
 * and an idle ship's components are not re-dirtied every tick by an unchanged number.
 *
 * @param typeId which of the two actuator types this payload belongs to
 * @param maxThrustNewtons the rated maximum at full health and power; positive and finite
 * @param controlState whether the actuator may currently be commanded
 * @param powerFraction the fraction of demanded power currently available, in [0, 1]
 * @param demandThrottle the last committed throttle, in [0, 1]
 * @param alignment the data-driven admission cone, empty for an unconstrained actuator
 */
public record ThrusterExtension(
        ComponentTypeId typeId,
        double maxThrustNewtons,
        ActuatorControlState controlState,
        double powerFraction,
        double demandThrottle,
        Optional<AlignmentConstraint> alignment)
        implements ComponentExtension {

    /** Schema version 1: the fields above, big-endian, alignment optional. */
    public static final int SCHEMA_VERSION = 1;

    public ThrusterExtension {
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(controlState, "controlState");
        Objects.requireNonNull(alignment, "alignment");
        if (!typeId.equals(ThrusterTypes.MANEUVERING_THRUSTER) && !typeId.equals(ThrusterTypes.MAIN_ENGINE)) {
            throw new IllegalArgumentException(typeId + " is not a propulsion actuator type");
        }
        if (!Double.isFinite(maxThrustNewtons) || maxThrustNewtons <= 0.0) {
            throw new IllegalArgumentException(
                    "max thrust must be positive and finite, got " + maxThrustNewtons);
        }
        requireFraction(powerFraction, "power fraction");
        requireFraction(demandThrottle, "demand throttle");
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public String diagnosticSummary() {
        return String.format(Locale.ROOT,
                "thruster:max=%.0fN state=%s power=%.2f demand=%.3f aligned=%s",
                maxThrustNewtons,
                controlState,
                powerFraction,
                demandThrottle,
                alignment.isPresent());
    }

    /**
     * This extension with a different committed demand.
     *
     * @param throttle the newly committed throttle, in [0, 1]
     * @return the updated payload
     */
    public ThrusterExtension withDemand(double throttle) {
        return new ThrusterExtension(
                typeId, maxThrustNewtons, controlState, powerFraction, throttle, alignment);
    }

    /**
     * This extension with a different power availability.
     *
     * @param fraction the available fraction, in [0, 1]
     * @return the updated payload
     */
    public ThrusterExtension withPowerFraction(double fraction) {
        return new ThrusterExtension(
                typeId, maxThrustNewtons, controlState, fraction, demandThrottle, alignment);
    }

    /**
     * This extension with a different control state.
     *
     * @param state the new control state
     * @return the updated payload
     */
    public ThrusterExtension withControlState(ActuatorControlState state) {
        return new ThrusterExtension(
                typeId, maxThrustNewtons, state, powerFraction, demandThrottle, alignment);
    }

    private static void requireFraction(double value, String name) {
        if (!Double.isFinite(value) || value < 0.0 || value > 1.0) {
            throw new IllegalArgumentException(name + " must be in [0, 1], got " + value);
        }
    }
}
