package dev.voidcraft.model.propulsion;

/**
 * The two propulsion actuator families Issue #12 implements.
 *
 * <p>One enum rather than two component hierarchies, because the issue requires main engines and
 * maneuvering thrusters to share one model: both contribute a feasible force at a ship-local
 * position and an {@code r × F} torque about the centre of mass, and the allocator treats them
 * identically. What separates them is data — a main engine typically carries an
 * {@link AlignmentConstraint} and a maneuvering thruster typically does not — not a second code
 * path.
 */
public enum ActuatorClass {

    /** A small thruster mounted for attitude and translation control. */
    MANEUVERING_THRUSTER,

    /** A high-thrust engine, usually spinal, usually alignment-constrained. */
    MAIN_ENGINE
}
