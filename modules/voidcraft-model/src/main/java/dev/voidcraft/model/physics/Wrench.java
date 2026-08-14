package dev.voidcraft.model.physics;

import dev.voidcraft.model.space.ModelPoint;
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
 * <p><b>The adapter's obligation, and the assumption behind it.</b> A wrench is delivered by
 * applying the net force <i>at the centre of mass</i> — contributing no torque of its own — and
 * then the torque as a pure couple. That is correct provided the physics backend computes a
 * force's torque contribution about the centre of mass rather than about the body origin, which
 * is what every rigid-body integrator does. ADR-0011 measured it: a through-CoM force does not
 * add yaw, and {@code applyModelForce} at a point agrees with this mapping. A ship that yaws
 * when asked to translate is still what a wrong answer looks like.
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

    /**
     * The wrench equivalent of a single force applied at a model-space point.
     *
     * <p>The net force is {@code force} itself. The torque is {@code (application − centreOfMass)
     * × force}, which is zero when the two points coincide. That is the composition Issue #12 will
     * run for every actuator, and it is what makes one net wrench reproduce any set of forces —
     * provided the physics backend computes a force's own torque about the centre of mass, which
     * ADR-0011 measured.
     *
     * @param force the force on ship axes, in newtons
     * @param application where that force acts, in model space
     * @param centreOfMass the centre of mass the torque is taken about, in model space
     * @return the equivalent wrench about {@code centreOfMass}
     */
    public static Wrench fromForceAt(ModelVector force, ModelPoint application, ModelPoint centreOfMass) {
        Objects.requireNonNull(force, "force");
        Objects.requireNonNull(application, "application");
        Objects.requireNonNull(centreOfMass, "centreOfMass");
        return new Wrench(force, application.minus(centreOfMass).cross(force));
    }

    /**
     * The resultant of this wrench and another, about the same centre of mass.
     *
     * <p>This is the only batching the physics bridge needs: any number of actuators compose here,
     * on the game thread, into one payload whose size does not grow with the actuator count.
     *
     * @param other the wrench to add
     * @return the sum
     */
    public Wrench plus(Wrench other) {
        Objects.requireNonNull(other, "other");
        return new Wrench(
                forceNewtons.plus(other.forceNewtons),
                torqueNewtonMetres.plus(other.torqueNewtonMetres));
    }
}
