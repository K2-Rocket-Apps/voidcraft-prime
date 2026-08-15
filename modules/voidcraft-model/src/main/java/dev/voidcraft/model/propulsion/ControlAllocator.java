package dev.voidcraft.model.propulsion;

import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The deterministic bounded solver: a demanded wrench in, per-actuator throttles out.
 *
 * <p><b>The problem.</b> Each feasible actuator {@code i} contributes
 * {@code u_i × T_i × (d_i, r_i × d_i)} for a throttle {@code u_i ∈ [0, 1]}, where {@code T_i} is
 * its effective limit, {@code d_i} its unit direction, and {@code r_i} its arm about the centre of
 * mass. The solver minimises the scaled squared residual against the demand over the box
 * {@code [0, 1]ⁿ} — box-constrained linear least squares. Throttles are nonnegative by the box:
 * an actuator cannot be commanded to pull.
 *
 * <p><b>The method, and why not an optimal solver.</b> Cyclic projected coordinate descent:
 * visit actuators in component-key order, set each throttle to its clamped one-dimensional
 * optimum, repeat up to the sweep cap. Each coordinate step never increases the residual, the
 * iterate stays in the box by construction, and the cost is {@code O(sweeps × n)} with no
 * allocation in the loop. The issue explicitly does not require an optimal high-cost solver when
 * a measured bounded one meets it; an active-set or interior-point method would find the same
 * fixed points at a cost that varies with the demand, which is exactly the unbounded behaviour
 * phase P6's budget forbids.
 *
 * <p><b>Determinism.</b> The output is a pure function of the arguments: fixed visit order (the
 * feasibility set is key-sorted), fixed evaluation order inside each step, no randomness, no
 * parallelism, no time. The same versioned inputs produce bit-identical output on the same JVM;
 * across JVMs the tolerance is that of IEEE-754 double arithmetic, which Java specifies for
 * these operations. The property test replays and permutes inputs to hold this.
 *
 * <p><b>Off-centre layouts fall out, they are not modelled.</b> An asymmetric ship's columns
 * simply contain the torques its geometry produces, so demanding pure forward thrust from a
 * lopsided thruster bank yields throttles that counter-rotate the layout's parasitic torque —
 * or a named residual when they cannot. Nothing here knows what "asymmetric" means.
 */
public final class ControlAllocator {

    private ControlAllocator() {
    }

    /**
     * Allocates a demanded wrench across the feasible set.
     *
     * @param demand the demanded wrench about {@code centreOfMass}
     * @param feasibility the reduced actuator set; only its feasible list is consulted
     * @param centreOfMass the point arms and torques are taken about
     * @param settings bounds and scales
     * @return the commands, the achieved and residual wrench, and the outcome
     */
    public static AllocationResult allocate(
            Wrench demand,
            ActuatorFeasibility feasibility,
            ModelPoint centreOfMass,
            AllocationSettings settings) {
        Objects.requireNonNull(demand, "demand");
        Objects.requireNonNull(feasibility, "feasibility");
        Objects.requireNonNull(centreOfMass, "centreOfMass");
        Objects.requireNonNull(settings, "settings");

        List<FeasibleActuator> actuators = feasibility.feasible();
        int count = actuators.size();
        double inverseForceScale = 1.0 / settings.forceScaleNewtons();
        double inverseTorqueScale = 1.0 / settings.torqueScaleNewtonMetres();

        // Column i is actuator i at full throttle: force f, torque t = arm × f, both scaled.
        double[] fx = new double[count];
        double[] fy = new double[count];
        double[] fz = new double[count];
        double[] tx = new double[count];
        double[] ty = new double[count];
        double[] tz = new double[count];
        double[] selfDot = new double[count];
        for (int i = 0; i < count; i++) {
            FeasibleActuator actuator = actuators.get(i);
            ModelVector force = actuator.descriptor().thrustDirection()
                    .scaled(actuator.effectiveMaxThrustNewtons());
            ModelVector arm = actuator.descriptor().applicationInModel().minus(centreOfMass);
            ModelVector torque = arm.cross(force);
            fx[i] = force.x() * inverseForceScale;
            fy[i] = force.y() * inverseForceScale;
            fz[i] = force.z() * inverseForceScale;
            tx[i] = torque.x() * inverseTorqueScale;
            ty[i] = torque.y() * inverseTorqueScale;
            tz[i] = torque.z() * inverseTorqueScale;
            selfDot[i] = fx[i] * fx[i] + fy[i] * fy[i] + fz[i] * fz[i]
                    + tx[i] * tx[i] + ty[i] * ty[i] + tz[i] * tz[i];
        }

        // Residual r = (Σ u_i c_i) − demand, in scaled space; u starts at zero.
        double rfx = -demand.forceNewtons().x() * inverseForceScale;
        double rfy = -demand.forceNewtons().y() * inverseForceScale;
        double rfz = -demand.forceNewtons().z() * inverseForceScale;
        double rtx = -demand.torqueNewtonMetres().x() * inverseTorqueScale;
        double rty = -demand.torqueNewtonMetres().y() * inverseTorqueScale;
        double rtz = -demand.torqueNewtonMetres().z() * inverseTorqueScale;
        double[] throttle = new double[count];

        int sweepsUsed = 0;
        for (int sweep = 0; sweep < settings.maxSweeps() && count > 0; sweep++) {
            double largestChange = 0.0;
            for (int i = 0; i < count; i++) {
                // One-dimensional optimum of u_i with every other throttle held fixed, clamped.
                double gradient = fx[i] * rfx + fy[i] * rfy + fz[i] * rfz
                        + tx[i] * rtx + ty[i] * rty + tz[i] * rtz;
                double next = clamp(throttle[i] - gradient / selfDot[i]);
                double change = next - throttle[i];
                if (change != 0.0) {
                    throttle[i] = next;
                    rfx += change * fx[i];
                    rfy += change * fy[i];
                    rfz += change * fz[i];
                    rtx += change * tx[i];
                    rty += change * ty[i];
                    rtz += change * tz[i];
                }
                largestChange = Math.max(largestChange, Math.abs(change));
            }
            sweepsUsed++;
            if (largestChange <= settings.convergenceEpsilon()) {
                break;
            }
        }

        // Recompose in unscaled space from the throttles, exactly as Wrench.fromForceAt would.
        List<ActuatorCommand> commands = new ArrayList<>(count);
        Wrench achieved = Wrench.ZERO;
        for (int i = 0; i < count; i++) {
            FeasibleActuator actuator = actuators.get(i);
            ModelVector force = actuator.descriptor().thrustDirection()
                    .scaled(actuator.effectiveMaxThrustNewtons() * throttle[i]);
            Wrench contribution = Wrench.fromForceAt(
                    force, actuator.descriptor().applicationInModel(), centreOfMass);
            commands.add(new ActuatorCommand(
                    actuator.descriptor().key(), throttle[i], force, contribution));
            achieved = achieved.plus(contribution);
        }
        Wrench residual = new Wrench(
                demand.forceNewtons().minus(achieved.forceNewtons()),
                demand.torqueNewtonMetres().minus(achieved.torqueNewtonMetres()));

        double scaledResidualNorm = Math.sqrt(
                rfx * rfx + rfy * rfy + rfz * rfz + rtx * rtx + rty * rty + rtz * rtz);
        AllocationOutcome outcome;
        if (scaledResidualNorm <= settings.residualTolerance()) {
            outcome = AllocationOutcome.ACHIEVED;
        } else if (anySaturated(throttle)) {
            outcome = AllocationOutcome.SATURATED;
        } else {
            outcome = AllocationOutcome.INFEASIBLE;
        }
        return new AllocationResult(demand, achieved, residual, commands, sweepsUsed, outcome);
    }

    private static boolean anySaturated(double[] throttle) {
        for (double value : throttle) {
            // The same near-limit definition ActuatorCommand.saturated uses, so the outcome and
            // the per-command flags cannot disagree about who was pinned.
            if (value >= 1.0 - ActuatorCommand.SATURATION_TOLERANCE) {
                return true;
            }
        }
        return false;
    }

    private static double clamp(double value) {
        if (value <= 0.0 || Double.isNaN(value)) {
            return 0.0;
        }
        return Math.min(value, 1.0);
    }
}
