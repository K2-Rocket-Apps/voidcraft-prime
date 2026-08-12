package dev.voidcraft.model.physics;

import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;

/**
 * The net force and torque Voidcraft asks a physics backend to apply to one ship.
 *
 * <p><b>One wrench, not a list of thruster forces.</b> A rigid body integrates a set of forces
 * exactly as it integrates their resultant, so submitting the resultant makes the cross-thread
 * payload a fixed size no matter how many actuators the ship has. That removes a whole class of
 * bound: there is no queue to declare a capacity for and no allocation that grows with a mega-ship.
 * Composing the resultant happens on the game thread, where the centre of mass is known and the
 * causal journal can record which actuators contributed.
 *
 * <p><b>Ship axes, and the torque is about the centre of mass.</b> Thrusters are mounted on the
 * ship, so ship axes are the space their contributions are naturally summed in. A world-space
 * assist rotates into this space with the frame the game thread already holds. Expressing the
 * torque about the centre of mass rather than the rigid body origin is what keeps the contract
 * correct on a ship whose mass distribution has changed; see
 * {@link dev.voidcraft.model.space.BodyOffset}.
 *
 * @param forceNewtons the net force on ship axes, in newtons
 * @param torqueNewtonMetres the net torque about the centre of mass on ship axes, in newton-metres
 */
public record Wrench(ModelVector forceNewtons, ModelVector torqueNewtonMetres) {

    /** No force and no torque: what a ship with no thrust asks for. */
    public static final Wrench ZERO = new Wrench(ModelVector.ZERO, ModelVector.ZERO);

    public Wrench {
        Objects.requireNonNull(forceNewtons, "forceNewtons");
        Objects.requireNonNull(torqueNewtonMetres, "torqueNewtonMetres");
    }
}
