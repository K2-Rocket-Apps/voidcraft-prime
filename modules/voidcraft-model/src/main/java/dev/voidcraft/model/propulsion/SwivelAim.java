package dev.voidcraft.model.propulsion;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Where each swivel engine's nozzle should point for a demanded wrench (ADR-0197).
 *
 * <p>A swivel engine can push along any direction in the half-space away from its mount. This finds the pushes, one
 * per engine, that together come nearest the demand: least squares over half-balls, by projected steps one engine at
 * a time. It decides only where nozzles <i>should</i> point. They turn there at {@link #turnToward a limited rate},
 * and {@link ControlAllocator} then sets every throttle from where they really point, so a nozzle still on its way
 * never pushes the wrong way.
 *
 * <p>Pure, bounded ({@value #SWEEPS} sweeps) and deterministic. An engine whose share is next to nothing is left out
 * of the answer: it has no reason to turn.
 */
public final class SwivelAim {

    /** Sweeps over the engines; each starts from the last tick's pushes, so few are needed. */
    static final int SWEEPS = 30;
    /** A push under this share of an engine's thrust gives its nozzle no direction to turn to. */
    static final double LEAST_SHARE = 0.03;
    /** How much the answer prefers small, evenly shared pushes, beside one engine's own weight in the demand. */
    private static final double EVENNESS = 0.02;
    private static final double UNIT = 1.0e-9;

    private SwivelAim() {
    }

    /**
     * @param demand the demanded wrench about {@code centreOfMass}
     * @param feasible the swivel engines that can push this tick
     * @param mounts each swivel engine's thrust direction when its nozzle points straight out of its mount
     * @param last each swivel engine's push last tick, as a share of its thrust; empty to start from nothing
     * @param centreOfMass what arms are taken about
     * @param settings the scales force and torque are weighed by
     * @return each swivel engine's push as a share of its thrust, on ship axes, zero included
     */
    public static Map<ComponentKey, ModelVector> solve(Wrench demand, List<FeasibleActuator> feasible,
            Map<ComponentKey, ModelVector> mounts, Map<ComponentKey, ModelVector> last, ModelPoint centreOfMass,
            AllocationSettings settings) {
        Objects.requireNonNull(demand, "demand");
        Objects.requireNonNull(mounts, "mounts");
        int count = feasible.size();
        double perForce = 1.0 / settings.forceScaleNewtons();
        double perTorque = 1.0 / settings.torqueScaleNewtonMetres();
        ModelVector[] arm = new ModelVector[count];
        ModelVector[] mount = new ModelVector[count];
        ModelVector[] push = new ModelVector[count];
        double[] thrust = new double[count];
        double[] step = new double[count];
        ModelVector force = demand.forceNewtons().scaled(-perForce);
        ModelVector torque = demand.torqueNewtonMetres().scaled(-perTorque);
        for (int i = 0; i < count; i++) {
            FeasibleActuator engine = feasible.get(i);
            ComponentKey key = engine.descriptor().key();
            thrust[i] = engine.effectiveMaxThrustNewtons();
            arm[i] = engine.descriptor().applicationInModel().minus(centreOfMass);
            mount[i] = Objects.requireNonNull(mounts.get(key), "a swivel engine without a mount");
            push[i] = held(last.getOrDefault(key, ModelVector.ZERO), mount[i]);
            double weight = square(thrust[i] * perForce) + square(thrust[i] * perTorque * arm[i].length());
            step[i] = 1.0 / (weight + EVENNESS * square(thrust[i] * perForce));
            force = force.plus(push[i].scaled(thrust[i] * perForce));
            torque = torque.plus(arm[i].cross(push[i]).scaled(thrust[i] * perTorque));
        }
        for (int sweep = 0; sweep < SWEEPS; sweep++) {
            for (int i = 0; i < count; i++) {
                // The squared error's gradient in this engine's push: force, and torque through its arm.
                ModelVector gradient = force.scaled(thrust[i] * perForce)
                        .plus(torque.cross(arm[i]).scaled(thrust[i] * perTorque))
                        .plus(push[i].scaled(EVENNESS * square(thrust[i] * perForce)));
                ModelVector next = held(push[i].minus(gradient.scaled(step[i])), mount[i]);
                ModelVector change = next.minus(push[i]);
                push[i] = next;
                force = force.plus(change.scaled(thrust[i] * perForce));
                torque = torque.plus(arm[i].cross(change).scaled(thrust[i] * perTorque));
            }
        }
        Map<ComponentKey, ModelVector> pushes = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            pushes.put(feasible.get(i).descriptor().key(), push[i]);
        }
        return pushes;
    }

    /** Whether a push is enough of an engine's thrust to turn its nozzle for. */
    public static boolean worthTurning(ModelVector push) {
        return push.length() >= LEAST_SHARE;
    }

    /** The nearest push an engine can make: never into its mount, never above its thrust. */
    static ModelVector held(ModelVector push, ModelVector mount) {
        double into = push.dot(mount);
        ModelVector out = into < 0.0 ? push.minus(mount.scaled(into)) : push;
        double length = out.length();
        return length > 1.0 ? out.scaled(1.0 / length) : out;
    }

    /**
     * One step of a nozzle turning.
     *
     * @param now the unit direction it has
     * @param wanted the unit direction it is to have
     * @param mount its mount's own direction, which it turns through when the two are opposite
     * @param most the most it turns in this step, in radians
     * @return the unit direction it has after the step, always outside its mount
     */
    public static ModelVector turnToward(ModelVector now, ModelVector wanted, ModelVector mount, double most) {
        double cosine = Math.max(-1.0, Math.min(1.0, now.dot(wanted)));
        double angle = Math.acos(cosine);
        if (angle <= most) {
            return wanted;
        }
        // Square to where it points, toward where it is to point; straight across the mount from side to side.
        ModelVector side = wanted.minus(now.scaled(cosine));
        if (side.length() < 1.0e-6) {
            side = mount.minus(now.scaled(mount.dot(now)));
        }
        if (side.length() < UNIT) {
            return wanted;
        }
        ModelVector turned = now.scaled(Math.cos(most)).plus(side.scaled(Math.sin(most) / side.length()));
        ModelVector clear = held(turned, mount);
        return clear.length() < UNIT ? wanted : clear.scaled(1.0 / clear.length());
    }

    private static double square(double value) {
        return value * value;
    }
}
