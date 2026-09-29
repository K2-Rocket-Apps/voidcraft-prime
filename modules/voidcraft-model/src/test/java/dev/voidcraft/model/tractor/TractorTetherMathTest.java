package dev.voidcraft.model.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link TractorTetherMath}: a TOW beam's one-sided tether (ADR-0081 D2) — it acts along the beam as it
 * lies now, only when the target stands beyond the tow length, where it pulls and damps; it never holds a
 * target off inside its length, never turns the target, takes up a steady load with the load observer, and
 * answers a non-number as a non-finite result.
 */
class TractorTetherMathTest {

    private static final TractorBehaviour BEHAVIOUR = TractorBehaviour.DEFAULT;
    /** What a tether solves with: the hold's at {@link TractorBehaviour#TETHER_FREQUENCY_RATIO} times its ω. */
    private static final TractorBehaviour TETHER = BEHAVIOUR.tether();
    private static final ModelPoint CELL = new ModelPoint(0.5, 0.5, 0.5);
    private static final double MASS = 10_000.0;

    @Test
    @DisplayName("a target inside its tow length is slack: no force, no strain, no torque")
    void aSlackTetherPullsNothing() {
        TractorSpringMath.Result result = solve(at(20, 0, 0), WorldVector.ZERO, 25.0, 0.0, 1e9);
        assertTrue(result.finite());
        assertEquals(0.0, result.force().length(), 0.0);
        assertEquals(0.0, result.unclampedForce().length(), 0.0);
        assertEquals(0.0, result.torque().length(), 0.0);
        assertEquals(0.0, result.overload(1e6), 0.0);
        assertEquals(-5.0, result.error().x(), 1e-9, "the stretch along the beam, negative while slack");
    }

    @Test
    @DisplayName("a taut tether pulls along the beam as it lies now, toward the emitter, and the source toward it")
    void aTautTetherPullsAlongTheCurrentBeam() {
        // The target stands 30 m away at 45 degrees off the source's X axis: a hold would pull it back onto
        // its latch direction; a tether pulls straight at the emitter, whatever the direction.
        double d = 30.0 / Math.sqrt(2.0);
        TractorSpringMath.Result result = solve(at(d, 0, d), WorldVector.ZERO, 20.0, 0.0, 1e9);
        WorldVector along = result.attachmentWorld().minus(result.emitterWorld());
        along = along.scaled(1.0 / along.length());
        WorldVector force = result.force();
        assertEquals(-1.0, force.dot(along) / force.length(), 1e-9, "only along the beam, toward the emitter");
        assertEquals(10.0, result.error().length(), 1e-9);
        double mu = result.effectiveMass();
        double spring = mu * TETHER.omega() * TETHER.omega() * 10.0;
        assertEquals(1.5 * BEHAVIOUR.omega(), TETHER.omega(), 1e-12, "a tether is stiffer than a hold's spring");
        double load = mu * BEHAVIOUR.loadIntegralPerSecondCubed() * 10.0 * TractorBehaviour.TICK_SECONDS;
        assertEquals(spring + load, force.length(), 1e-6,
                "at rest the pull is the tether's spring on the stretch, k·a, plus one tick of load taken up");
        assertEquals(spring, result.unclampedForce().length(), 1e-6, "the ask strained against is the spring's");
        // Both hulls are unturned, so each one's model axes are the world's.
        ModelVector sum = result.onSource().forceNewtons().plus(result.onTarget().forceNewtons());
        assertEquals(0.0, sum.length(), 1e-6, "equal and opposite: linear momentum is conserved");
    }

    @Test
    @DisplayName("while taut the beam damps along itself: it pulls harder on a hull drawing away and brakes one"
            + " closing on its length; inside the length it does neither")
    void dampingAlongATautBeamOnly() {
        TractorSpringMath.Result away = solve(at(20.5, 0, 0), new WorldVector(3, 0, 0), 20.0,
                TractorSpringMath.FRESH_LOAD, 1e9);
        TractorSpringMath.Result still = solve(at(20.5, 0, 0), WorldVector.ZERO, 20.0, TractorSpringMath.FRESH_LOAD,
                1e9);
        double c = 2.0 * TETHER.dampingRatio() * away.effectiveMass() * TETHER.omega();
        assertEquals(still.unclampedForce().length() + c * 3.0, away.unclampedForce().length(), 1e-6);
        TractorSpringMath.Result closing = solve(at(20.5, 0, 0), new WorldVector(-8, 0, 0), 20.0,
                TractorSpringMath.FRESH_LOAD, 1e9);
        assertTrue(closing.finite());
        double k = closing.effectiveMass() * TETHER.omega() * TETHER.omega();
        assertEquals(k * 0.5 - c * 8.0, -closing.unclampedForce().x(), 1e-6,
                "a hull closing fast while still beyond its length is braked");
        assertTrue(closing.force().x() > 0.0, "the brake acts away from the emitter: " + closing.force());
        TractorSpringMath.Result inside = solve(at(19.0, 0, 0), new WorldVector(-8, 0, 0), 20.0,
                TractorSpringMath.FRESH_LOAD, 1e9);
        assertEquals(0.0, inside.force().length(), 0.0, "inside its length nothing holds it off");
    }

    @Test
    @DisplayName("it never turns the target: relative spin is left alone, and the only couple is the lever's")
    void noAttitudeLock() {
        TractorSpringMath.Body source = TractorBodies.body(frameAt(0, 0, 0), MASS, CELL, TractorBodies.diagonal(1e5),
                WorldVector.ZERO, new WorldVector(0, 0.3, 0));
        TractorSpringMath.Body target = TractorBodies.body(frameAt(30, 0, 0), MASS, new ModelPoint(0.5, 0.5, 2.5),
                TractorBodies.diagonal(1e5), WorldVector.ZERO, new WorldVector(0.2, -0.4, 0.1));
        TractorSpringMath.Result result = TractorTetherMath.solve(source, target, CELL, CELL, 20.0, 0.0, 1e9,
                BEHAVIOUR);
        assertEquals(0.0, result.torque().length(), 0.0);
        ModelVector lever = CELL.minus(new ModelPoint(0.5, 0.5, 2.5));
        ModelVector expected = lever.cross(result.onTarget().forceNewtons());
        assertEquals(expected.x(), result.onTarget().torqueNewtonMetres().x(), 1e-6);
        assertEquals(expected.y(), result.onTarget().torqueNewtonMetres().y(), 1e-6);
        assertEquals(expected.z(), result.onTarget().torqueNewtonMetres().z(), 1e-6);
    }

    @Test
    @DisplayName("the load observer takes up a load past the deadband, never goes negative, and leaks inside it")
    void theLoadIntegralTakesUpAndLetsGo() {
        TractorSpringMath.Result stretched = solve(at(22, 0, 0), WorldVector.ZERO, 20.0, 0.0, 1e9);
        assertEquals(2.0 * TractorBehaviour.TICK_SECONDS, stretched.loadIntegral(), 1e-12);
        TractorSpringMath.Result again = solve(at(22, 0, 0), WorldVector.ZERO, 20.0, stretched.loadIntegral(), 1e9);
        assertTrue(again.force().length() > stretched.force().length(), "the load taken up adds to the pull");
        TractorSpringMath.Result slack = solve(at(15, 0, 0), WorldVector.ZERO, 20.0, 1.0, 1e9);
        assertEquals(0.0, slack.loadIntegral(), 0.0, "a slack tether drops the load it had taken up");
        TractorSpringMath.Result settled = solve(at(20.1, 0, 0), WorldVector.ZERO, 20.0, 1.0, 1e9);
        assertEquals(Math.exp(-BEHAVIOUR.loadLeakPerSecond() * TractorBehaviour.TICK_SECONDS), settled.loadIntegral(),
                1e-12, "inside the deadband it leaks");
        assertTrue(settled.force().length() > 0.0, "and still holds the load it has while it leaks");
    }

    @Test
    @DisplayName("the pull is capped by the force cap and by the lighter hull at the Helm stick's acceleration")
    void theCapsHold() {
        TractorSpringMath.Result capped = solve(at(60, 0, 0), WorldVector.ZERO, 20.0, 0.0, 5_000.0);
        assertEquals(5_000.0, capped.force().length(), 1e-6);
        assertTrue(capped.overload(5_000.0) > 0.0, "the spring asked for more: strain accrues");
        TractorSpringMath.Result light = solve(at(60, 0, 0), WorldVector.ZERO, 20.0, 0.0, 1e12);
        assertEquals(BEHAVIOUR.maxAccelerationMetresPerSecondSquared() * MASS, light.force().length(), 1e-6);
    }

    @Test
    @DisplayName("a length that is not a number, or a negative one, is reported, not thrown")
    void nonFiniteIsReported() {
        assertFalse(solve(at(30, 0, 0), WorldVector.ZERO, Double.NaN, 0.0, 1e9).finite());
        assertFalse(solve(at(30, 0, 0), WorldVector.ZERO, -1.0, 0.0, 1e9).finite());
        assertFalse(solve(at(30, 0, 0), WorldVector.ZERO, 20.0, Double.POSITIVE_INFINITY, 1e9).finite());
        TractorSpringMath.Result coincident = solve(at(0, 0, 0), WorldVector.ZERO, 20.0, 0.0, 1e9);
        assertTrue(coincident.finite());
        assertEquals(0.0, coincident.force().length(), 0.0);
    }

    private static TractorSpringMath.Result solve(ShipFrame targetFrame, WorldVector targetVelocity, double length,
            double integral, double cap) {
        TractorSpringMath.Body source = TractorBodies.still(frameAt(0, 0, 0), MASS, CELL, TractorBodies.diagonal(1e5));
        TractorSpringMath.Body target = TractorBodies.body(targetFrame, MASS, CELL, TractorBodies.diagonal(1e5),
                targetVelocity, WorldVector.ZERO);
        return TractorTetherMath.solve(source, target, CELL, CELL, length, integral, cap, BEHAVIOUR);
    }

    private static ShipFrame at(double x, double y, double z) {
        return frameAt(x, y, z);
    }

    private static ShipFrame frameAt(double x, double y, double z) {
        return TractorBodies.frame(new WorldPoint(x, 100 + y, z), Rotation.IDENTITY);
    }
}
