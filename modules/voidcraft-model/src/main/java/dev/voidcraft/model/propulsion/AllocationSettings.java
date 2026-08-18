package dev.voidcraft.model.propulsion;

import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import java.util.Objects;

/**
 * The allocator's bounds and scales — configuration, not hidden constants.
 *
 * <p>The solver minimises a residual that mixes newtons and newton-metres, and the two are not
 * comparable without a scale. {@link #forceScaleNewtons} and {@link #torqueScaleNewtonMetres} are
 * the characteristic magnitudes the residual is measured against; {@link #scaledTo} derives them
 * from the feasible set so a patrol craft and a mega-ship are both solved in a well-conditioned
 * space. The sweep cap is the issue's required bound: the solver's cost is
 * {@code O(maxSweeps × actuators)} whatever the demand, and a cap of {@value #STANDARD_MAX_SWEEPS}
 * was chosen because every fixture in the test suite converges well inside it.
 *
 * <p><b>That is a statement about the fixtures, not a guarantee about every layout.</b> Coordinate
 * descent converges at a rate set by how correlated the columns are, and a bank whose two opposing
 * pairs carry very different arms is correlated enough to miss by a lot: an interior optimum on
 * such a layout was measured leaving 29.4 kN·m of residual torque at sixteen sweeps, 4.3 kN·m at
 * thirty-two and 93 N·m at sixty-four, reported {@code INFEASIBLE} throughout because the residual
 * never fell under the tolerance. A demand that saturates the bank hides it completely, because
 * the clamp is a fixed point the sweep loop reaches immediately. The lesson is for whoever places
 * actuators — mirrored pairs want matching arms — and it is why {@code DevFixtureRig} lays its two
 * pairs out in the same columns. A layout that needs more sweeps than this cap is not refused, it
 * is answered approximately, and {@link dev.voidcraft.model.propulsion.AllocationResult#sweepsUsed}
 * hitting the cap is the signal.
 *
 * @param maxSweeps the hard bound on coordinate-descent sweeps; in [1, 64]
 * @param convergenceEpsilon a full sweep whose largest throttle change is at or below this stops
 *     early; non-negative, and zero disables early exit
 * @param residualTolerance the scaled residual norm at or below which the demand counts as
 *     achieved; positive. Under {@link #scaledTo} this is <b>relative to total ship authority</b>:
 *     a mega-ship with 1e8 N of thrust reports {@code ACHIEVED} while carrying up to ~100 N of
 *     absolute residual, so a consumer that needs "residual ≈ 0 in newtons" must read the
 *     residual wrench, not the outcome
 * @param forceScaleNewtons the characteristic force magnitude; positive and finite
 * @param torqueScaleNewtonMetres the characteristic torque magnitude; positive and finite
 */
public record AllocationSettings(
        int maxSweeps,
        double convergenceEpsilon,
        double residualTolerance,
        double forceScaleNewtons,
        double torqueScaleNewtonMetres) {

    /** The standard sweep cap; see the class comment for why. */
    public static final int STANDARD_MAX_SWEEPS = 16;

    public AllocationSettings {
        if (maxSweeps < 1 || maxSweeps > 64) {
            throw new IllegalArgumentException("max sweeps must be in [1, 64], got " + maxSweeps);
        }
        if (!Double.isFinite(convergenceEpsilon) || convergenceEpsilon < 0.0) {
            throw new IllegalArgumentException(
                    "convergence epsilon must be non-negative and finite, got " + convergenceEpsilon);
        }
        if (!Double.isFinite(residualTolerance) || residualTolerance <= 0.0) {
            throw new IllegalArgumentException(
                    "residual tolerance must be positive and finite, got " + residualTolerance);
        }
        requireScale(forceScaleNewtons, "force scale");
        requireScale(torqueScaleNewtonMetres, "torque scale");
    }

    /**
     * Unit scales: residuals measured directly in newtons and newton-metres.
     *
     * @return the standard settings with unit scales
     */
    public static AllocationSettings standard() {
        return new AllocationSettings(STANDARD_MAX_SWEEPS, 1e-12, 1e-6, 1.0, 1.0);
    }

    /**
     * Standard bounds with scales derived from the feasible set.
     *
     * <p>The force scale is the summed effective thrust; the torque scale is the summed effective
     * thrust times each lever arm about the centre of mass. Both are floored at one so an empty or
     * tiny set cannot divide by zero. Deterministic: a pure function of the set and the centre of
     * mass, which are both versioned inputs.
     *
     * @param feasible the actuators the solver will see
     * @param centreOfMass the point torques are taken about
     * @return settings whose residual space is conditioned to this ship
     */
    public static AllocationSettings scaledTo(List<FeasibleActuator> feasible, ModelPoint centreOfMass) {
        Objects.requireNonNull(feasible, "feasible");
        Objects.requireNonNull(centreOfMass, "centreOfMass");
        double totalForce = 0.0;
        double totalTorque = 0.0;
        for (FeasibleActuator actuator : feasible) {
            double thrust = actuator.effectiveMaxThrustNewtons();
            totalForce += thrust;
            totalTorque += thrust
                    * actuator.descriptor().applicationInModel().minus(centreOfMass).length();
        }
        return new AllocationSettings(
                STANDARD_MAX_SWEEPS,
                1e-12,
                1e-6,
                Math.max(1.0, totalForce),
                Math.max(1.0, totalTorque));
    }

    private static void requireScale(double value, String name) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(name + " must be positive and finite, got " + value);
        }
    }
}
