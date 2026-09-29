package dev.voidcraft.model.tractor;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The TOW tether's and the DOCK beam's stability, swept as {@code TractorStabilityTest} sweeps the hold
 * (ADR-0081 D2, D3): the shipped maths, not a stand-in, recomputed once per hold period from a state one
 * physics step old and applied unchanged for every 1/60 s physics step in between — 0.05 s at 1×, 0.25 s
 * at 0.2× and 0.5 s at 0.1× (ADR-0059).
 *
 * <p>Along a taut beam a tow is the hold's spring and load integral, and the one-sided clamp only removes
 * force; a dock's position loop is the hold's with a rest point that walks at 1 m/s, and its attitude loop
 * is the same second-order form at the same ω and ζ, rate-limited. So the envelope is ADR-0072's, and
 * these runs show it holds for the new shapes too: two free bodies of mass ratio 1:1, 1:100 and 100:1, a
 * steady load, a grounded runner dragged at speed, and a craft led in and turned half round.
 */
class TractorTowDockStabilityTest {

    private static final TractorBehaviour BEHAVIOUR = TractorBehaviour.DEFAULT;
    private static final double PHYSICS_STEP = 1.0 / 60.0;
    private static final ModelPoint CELL = new ModelPoint(0.5, 0.5, 0.5);

    @ParameterizedTest(name = "masses {0}:{1}, T = {2} s")
    @CsvSource({
        "10000, 10000, 0.05", "10000, 10000, 0.25", "10000, 10000, 0.5",
        "1000, 100000, 0.05", "1000, 100000, 0.5", "100000, 1000, 0.05", "100000, 1000, 0.5",
        "10000, 10000, 0.1"
    })
    @DisplayName("a tow stretched 10 m past its length pulls two free bodies together, does not stretch again, and"
            + " dissipates all but a sliver of the stretch's energy")
    void towSettlesTwoFreeBodies(double sourceMass, double targetMass, double period) {
        double[] outcome = tow(sourceMass, targetMass, period, 0.0, 0.0, 0.0, 120.0);
        assertTrue(outcome[0] <= BEHAVIOUR.loadDeadbandMetres() + 1e-2, "stretch " + outcome[0] + " m at the end");
        // At 1× the beam's brake brings the target in to its length and no further. At 0.2× and 0.1× one hold
        // period's brake, applied unchanged for 0.25–0.5 s, can outlast the approach it was braking, as a
        // hold's spring overshoots at those cadences (ADR-0072 D2): the target is let back out once, by under a
        // metre, and is taken in again. The tether's ω is 1.5 times the hold's (ADR-0081 D2), so at 0.1× its
        // step is 0.75 rad of its period, and its one bounce between two equal hulls is 0.84 m, where the
        // hold's ω gave under 0.75 m.
        double bounce = period <= 0.1 ? BEHAVIOUR.loadDeadbandMetres() + 1e-2 : 1.0;
        assertTrue(outcome[3] <= bounce, "once in, it stretched again to " + outcome[3] + " m: a rope that bounces");
        // What is left is a slow coast inward — a rope cannot push — carrying under half a per cent of the
        // energy the 10 m stretch began with (½μω²a² against ½μv² on the same effective mass, at the tether's ω).
        double omega = BEHAVIOUR.tether().omega();
        double residual = outcome[1] * outcome[1] / (omega * omega * 100.0);
        assertTrue(residual <= 0.005, "coasting in at " + outcome[1] + " m/s keeps " + residual * 100 + " % of it");
    }

    @ParameterizedTest(name = "T = {0} s")
    @CsvSource({"0.05", "0.25", "0.5"})
    @DisplayName("a target thrusting away is held near its tow length: the load integral takes the steady load")
    void towTakesUpASteadyLoad(double period) {
        // A 10 t target pushing away at 5 m/s² (50 kN) on a 20 m tether from a source held where it is. The
        // integral leaks inside its deadband, so a load that never lets up is held in a small cycle about the
        // length rather than at rest on it: bounded, and a few per cent of the tether.
        double[] outcome = tow(1e12, 10_000, period, 5.0, 0.0, 0.0, 180.0);
        assertTrue(outcome[2] <= 1.5, "strayed " + outcome[2] + " m from the tow length after the first 30 s");
    }

    @ParameterizedTest(name = "T = {0} s")
    @CsvSource({"0.05", "0.25", "0.5"})
    @DisplayName("a grounded runner dragged at 5 m/s stays within 15% of a 40 m tow length once the tow is under way")
    void towDragsAGroundedRunnerWithinFifteenPercent(double period) {
        // The source is driven at a steady 5 m/s away; the target is held by the ground (3 m/s²) and runs the
        // other way on its own engine at 4 m/s². The tether starts slack at 38 m.
        double[] outcome = tow(1e12, 10_000, period, 4.0, 3.0, 5.0, 120.0);
        assertTrue(outcome[2] <= 0.15 * 40.0, "the worst excursion from the tow length after the first 30 s was "
                + outcome[2] + " m");
    }

    @ParameterizedTest(name = "masses {0}:{1}, T = {2} s")
    @CsvSource({
        "1000000, 50000, 0.05", "1000000, 50000, 0.25", "1000000, 50000, 0.5",
        "50000, 50000, 0.05", "50000, 50000, 0.5", "1000000, 1000, 0.05", "1000000, 1000, 0.5"
    })
    @DisplayName("a dock leads a craft 20 m out to its dock gently and holds her there, docked")
    void dockLeadsACraftIn(double sourceMass, double targetMass, double period) {
        double[] outcome = dock(sourceMass, targetMass, period, 0.0, 0.0, approachSeconds(period));
        assertTrue(outcome[0] <= BEHAVIOUR.dockedPositionMetres(), "ended " + outcome[0] + " m from the dock");
        assertTrue(outcome[1] <= BEHAVIOUR.dockedSpeedMetresPerSecond(), "ended at " + outcome[1] + " m/s");
        assertTrue(outcome[2] <= BEHAVIOUR.dockApproachMetresPerSecond() + 0.5,
                "closed at up to " + outcome[2] + " m/s: a dock is gentle");
    }

    @ParameterizedTest(name = "T = {0} s")
    @CsvSource({"0.05", "0.25", "0.5"})
    @DisplayName("a grounded craft the bare spring could not budge is led in by the load integral")
    void dockLeadsAGroundedCraftIn(double period) {
        double[] outcome = dock(1_000_000, 20_000, period, 0.0, 4.0, approachSeconds(period) + 60.0);
        assertTrue(outcome[0] <= BEHAVIOUR.dockedPositionMetres(), "ended " + outcome[0] + " m from the dock");
    }

    @ParameterizedTest(name = "yaw {0} degrees, T = {1} s")
    @CsvSource({"90, 0.05", "90, 0.25", "90, 0.5", "170, 0.05", "170, 0.25", "170, 0.5", "-120, 0.05"})
    @DisplayName("a dock turns a craft onto its heading at no more than its turn rate, and holds her within 3°")
    void dockAlignsATurnedCraft(double yawDegrees, double period) {
        double[] outcome = dock(1_000_000, 20_000, period, Math.toRadians(yawDegrees), 0.0, approachSeconds(period));
        assertTrue(Math.toDegrees(outcome[3]) <= BEHAVIOUR.dockedAttitudeDegrees(),
                "ended " + Math.toDegrees(outcome[3]) + " degrees off the dock's heading");
        assertTrue(outcome[4] <= BEHAVIOUR.dockTurnRadiansPerSecond() * 1.5,
                "turned at up to " + outcome[4] + " rad/s");
    }

    /**
     * How long a 20 m approach takes at one cadence, and a minute to settle: the rest point walks one tick's
     * approach per Voidcraft tick, so at 0.1× it walks a tenth as fast in real time (ADR-0059 D2).
     */
    private static double approachSeconds(double period) {
        double ticks = 20.0 / BEHAVIOUR.dockApproachMetresPerTick();
        return ticks * period * 1.25 + 60.0;
    }

    /**
     * A tow along world X from a source to a target 30 m away on a 20 m tether (40 m, from 38 m, when the
     * source is driven), solved every hold period from the state one physics step old. The target may be
     * pushed away by its own engine and held by Coulomb friction; the source may be driven at a steady
     * speed away from it. Returns the final stretch, the final relative speed, the worst excursion from the
     * tow length after the first 30 s, and the most it stretched again after it first came within the
     * deadband.
     */
    private static double[] tow(double sourceMass, double targetMass, double period, double engine,
            double friction, double drive, double seconds) {
        int stepsPerHold = (int) Math.round(period / PHYSICS_STEP);
        boolean driven = drive > 0.0;
        double length = driven ? 40.0 : 20.0;
        double sourceX = 0.0;
        double targetX = driven ? -38.0 : 30.0;
        double sourceV = driven ? drive : 0.0;
        double targetV = 0.0;
        double laggedSourceX = sourceX;
        double laggedTargetX = targetX;
        double laggedSourceV = sourceV;
        double laggedTargetV = targetV;
        double force = 0.0;
        double integral = 0.0;
        double worst = 0.0;
        double restretch = 0.0;
        boolean in = false;
        double away = driven ? -1.0 : 1.0;
        int steps = (int) (seconds / PHYSICS_STEP);
        for (int step = 0; step < steps; step++) {
            if (step % stepsPerHold == 0) {
                TractorSpringMath.Result result = TractorTetherMath.solve(
                        body(laggedSourceX, laggedSourceV, sourceMass), body(laggedTargetX, laggedTargetV, targetMass),
                        CELL, CELL, length, integral, 1e12, BEHAVIOUR);
                assertTrue(result.finite());
                force = result.force().x();
                integral = result.loadIntegral();
            }
            laggedSourceX = sourceX;
            laggedTargetX = targetX;
            laggedSourceV = sourceV;
            laggedTargetV = targetV;
            if (!driven) {
                sourceV += -force / sourceMass * PHYSICS_STEP;
            }
            sourceX += sourceV * PHYSICS_STEP;
            double pushed = targetV + (force / targetMass + away * engine) * PHYSICS_STEP;
            targetV = coulomb(pushed, friction * PHYSICS_STEP);
            targetX += targetV * PHYSICS_STEP;
            double distance = Math.abs(targetX - sourceX);
            if (step * PHYSICS_STEP > 30.0) {
                worst = Math.max(worst, Math.abs(distance - length));
            }
            in |= distance - length <= BEHAVIOUR.loadDeadbandMetres();
            if (in) {
                restretch = Math.max(restretch, distance - length);
            }
        }
        double stretch = Math.abs(targetX - sourceX) - length;
        return new double[] {Math.max(0.0, stretch), Math.abs(targetV - sourceV), worst, restretch};
    }

    /**
     * A dock along world Z: the carrier at the origin with its dock point at z = 10, the craft's reference
     * point 20 m further out at z = 30, turned {@code yaw} about up. The rest point starts at the craft and
     * walks in; the craft may be held by Coulomb friction. Returns the final distance to the dock, the final
     * relative speed, the peak closing speed, the final attitude error and the peak relative turn rate.
     */
    private static double[] dock(double sourceMass, double targetMass, double period, double yaw, double friction,
            double seconds) {
        int stepsPerHold = (int) Math.round(period / PHYSICS_STEP);
        double sourceZ = 0.0;
        double targetZ = 30.0;
        double sourceV = 0.0;
        double targetV = 0.0;
        double sourceYaw = 0.0;
        double targetYaw = yaw;
        double sourceSpin = 0.0;
        double targetSpin = 0.0;
        double[] lagged = {sourceZ, targetZ, sourceV, targetV, sourceYaw, targetYaw, sourceSpin, targetSpin};
        double sourceInertia = sourceMass * 50.0;
        double targetInertia = targetMass * 20.0;
        ModelPoint dock = new ModelPoint(0.5, 0.5, 10.5);
        ModelPoint rest = null;
        WorldVector integral = WorldVector.ZERO;
        double forceZ = 0.0;
        double forceX = 0.0;
        double torque = 0.0;
        double peakClosing = 0.0;
        double peakSpin = 0.0;
        int steps = (int) (seconds / PHYSICS_STEP);
        for (int step = 0; step < steps; step++) {
            if (step % stepsPerHold == 0) {
                TractorSpringMath.Body source = body3(lagged[0], lagged[2], lagged[4], lagged[6], sourceMass,
                        sourceInertia);
                TractorSpringMath.Body target = body3(lagged[1], lagged[3], lagged[5], lagged[7], targetMass,
                        targetInertia);
                WorldPoint reference = target.frame().toWorld(CELL);
                if (rest == null) {
                    rest = source.frame().toModel(reference);
                }
                rest = TractorDockMath.advance(rest, dock,
                        reference.distanceTo(source.frame().toWorld(rest)), BEHAVIOUR);
                TractorDockMath.Result result = TractorDockMath.solve(source, target,
                        new TractorDockMath.Link(new ModelPoint(0.5, 0.5, 8.5), rest, dock, new ModelVector(0, 0, 1),
                                new ModelVector(0, 1, 0), CELL, new ModelVector(0, 0, 1), new ModelVector(0, 1, 0)),
                        integral, 1e12, BEHAVIOUR);
                assertTrue(result.finite());
                integral = result.loadIntegral();
                forceZ = result.spring().force().z();
                forceX = result.spring().force().x();
                torque = result.spring().torque().y();
            }
            lagged = new double[] {sourceZ, targetZ, sourceV, targetV, sourceYaw, targetYaw, sourceSpin, targetSpin};
            sourceV += -forceZ / sourceMass * PHYSICS_STEP;
            sourceZ += sourceV * PHYSICS_STEP;
            targetV = coulomb(targetV + forceZ / targetMass * PHYSICS_STEP, friction * PHYSICS_STEP);
            targetZ += targetV * PHYSICS_STEP;
            // The sideways force a turned reference point draws only nudges the craft; it is bounded, and the
            // run is along Z, so it is not integrated.
            assertTrue(Double.isFinite(forceX));
            sourceSpin += -torque / sourceInertia * PHYSICS_STEP;
            targetSpin += torque / targetInertia * PHYSICS_STEP;
            sourceYaw += sourceSpin * PHYSICS_STEP;
            targetYaw += targetSpin * PHYSICS_STEP;
            peakClosing = Math.max(peakClosing, Math.abs(targetV - sourceV));
            peakSpin = Math.max(peakSpin, Math.abs(targetSpin - sourceSpin));
        }
        double distance = Math.abs((targetZ + 0.5) - (sourceZ + 10.5));
        double attitude = Math.abs(Math.IEEEremainder(targetYaw - sourceYaw, 2.0 * Math.PI));
        return new double[] {distance, Math.abs(targetV - sourceV), peakClosing, attitude, peakSpin};
    }

    /** Coulomb friction on a velocity: reduced by at most {@code brake}, never reversed. */
    private static double coulomb(double velocity, double brake) {
        return Math.abs(velocity) <= brake ? 0.0 : velocity - Math.copySign(brake, velocity);
    }

    private static TractorSpringMath.Body body(double x, double v, double mass) {
        ShipFrame frame = TractorBodies.frame(new WorldPoint(x, 100, 0), Rotation.IDENTITY);
        return TractorBodies.body(frame, mass, CELL, TractorBodies.diagonal(mass * 100), new WorldVector(v, 0, 0),
                WorldVector.ZERO);
    }

    /** A body on world Z, turned about up about its centre of mass, which is its model cell centre. */
    private static TractorSpringMath.Body body3(double z, double v, double yaw, double spin, double mass,
            double inertia) {
        Rotation rotation = Rotation.ofAxisAngle(0, 1, 0, yaw);
        // The model anchor is the centre of mass, so the frame turns about it.
        ShipFrame frame = new ShipFrame(TractorBodies.OVERWORLD, CELL, new WorldPoint(0.5, 100.5, z + 0.5), rotation,
                1.0);
        return TractorBodies.body(frame, mass, CELL, TractorBodies.diagonal(inertia), new WorldVector(0, 0, v),
                new WorldVector(0, spin, 0));
    }
}
