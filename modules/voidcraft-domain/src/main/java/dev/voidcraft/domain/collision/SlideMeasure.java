package dev.voidcraft.domain.collision;

import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.collision.ScrapeMath;
import dev.voidcraft.model.space.WorldVector;

/**
 * One step's sliding contact as measured by A2 (Issue #676, C9): the slip in the contact plane, the normal force the
 * body's measured response implies, and the kinetic energy the pair's relative motion in the contact plane actually
 * lost over the step. Server state only; nothing here is predicted.
 *
 * @param slipSpeed the contact point's relative speed in the contact plane before the step, m/s
 * @param normalForceNewtons the measured normal impulse over the step divided by the step
 * @param tangentialLossJoules the drop in relative tangential kinetic energy over the step; zero when it rose
 */
public record SlideMeasure(double slipSpeed, double normalForceNewtons, double tangentialLossJoules) {
    /** The friction coefficient of bare hull plate on hull plate or stone (the catalog's 0.45). */
    public static final double NOMINAL_FRICTION = 0.45;

    /**
     * @param witness the witness
     * @return the measurement
     */
    public static SlideMeasure of(CollisionWitness witness) {
        WorldVector n = witness.normal();
        CollisionWitness.Body a = witness.bodyA();
        CollisionWitness.Body b = witness.bodyB() instanceof CollisionWitness.Body body ? body : null;
        WorldVector relative = a.preContactPointVelocity().minus(b == null ? WorldVector.ZERO
                : b.preContactPointVelocity());
        double slip = tangential(relative, n).length();
        double impulse = a.derivedImpulse().map(value -> Math.abs(value.dot(n))).orElse(0.0);
        double force = impulse / GroundContactColumns.STEP_SECONDS;
        double massA = a.beforeResponse().kinematics().mass().massKg();
        double reduced = b == null ? massA : reduced(massA, b.beforeResponse().kinematics().mass().massKg());
        WorldVector before = a.beforeResponse().kinematics().linearVelocityMetresPerSecond().minus(b == null
                ? WorldVector.ZERO
                : b.beforeResponse().kinematics().linearVelocityMetresPerSecond());
        WorldVector after = a.after().kinematics().linearVelocityMetresPerSecond().minus(b == null
                ? WorldVector.ZERO
                : b.after().kinematics().linearVelocityMetresPerSecond());
        double tb = tangential(before, n).length();
        double ta = tangential(after, n).length();
        double loss = Math.max(0, 0.5 * reduced * (tb * tb - ta * ta));
        return new SlideMeasure(finite(slip), finite(force), finite(loss));
    }

    /**
     * @param mu the pair's friction coefficient
     * @return the step's credited sliding work, whole joules
     */
    public long work(double mu) {
        return ScrapeMath.slideWork(mu, normalForceNewtons, slipSpeed, GroundContactColumns.STEP_SECONDS,
                tangentialLossJoules);
    }

    private static WorldVector tangential(WorldVector v, WorldVector n) {
        return v.minus(n.scaled(v.dot(n)));
    }

    private static double reduced(double a, double b) {
        return a > 0 && b > 0 ? a * b / (a + b) : Math.max(a, b);
    }

    private static double finite(double value) {
        return Double.isFinite(value) && value > 0 ? value : 0;
    }
}
