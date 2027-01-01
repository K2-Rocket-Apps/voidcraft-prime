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
 * A group of N beams is clamped to N times one beam's acceleration cap (plan 3.2, as amended): {@code 20 m/s² × N × the
 * lighter hull's mass}. The spring itself is one beam's spring whatever N is, so the loop near the rest point is the
 * one {@link TractorStabilityTest} proves; what N changes is how far from it the pull is still saturated. These runs
 * are that proof's for the wider clamp, as {@link TractorStabilityTest#loadIntegralSettlesTwoBodies} runs it: the
 * shipped solvers recomputed every hold period from a state one physics step old, held for the physics steps
 * between, with the load integral (D13) carried from hold to hold, on the lightest pairs the game builds and lighter,
 * started saturated (well past the rest point and running away from it), at 1× (0.05 s), and at the developer
 * timescales' 0.25 s and 0.5 s holds.
 */
class TractorGroupCapStabilityTest {

    private static final TractorBehaviour BEHAVIOUR = TractorBehaviour.DEFAULT;
    private static final double PHYSICS_STEP = 1.0 / 60.0;
    private static final ModelPoint CELL = new ModelPoint(0.5, 0.5, 0.5);
    private static final double REST = 20.0;

    @ParameterizedTest(name = "{0} beams, {1} kg : {2} kg, T = {3} s, {4} m out at {5} m/s")
    @CsvSource({
        "1, 1000, 1000, 0.05, 300, 50", "2, 1000, 1000, 0.05, 300, 50", "3, 1000, 1000, 0.05, 300, 50",
        "4, 1000, 1000, 0.05, 300, 50", "5, 1000, 1000, 0.05, 300, 50", "6, 1000, 1000, 0.05, 300, 50",
        "2, 1000, 1000, 0.25, 300, 50", "6, 1000, 1000, 0.25, 300, 50",
        "2, 1000, 1000, 0.5, 300, 50", "6, 1000, 1000, 0.5, 300, 50",
        "2, 1000, 100000, 0.05, 150, 35", "6, 1000, 100000, 0.05, 150, 35", "6, 1000, 100000, 0.5, 150, 35",
        "2, 20000, 50000, 0.05, 90, 35", "6, 20000, 50000, 0.05, 300, 80", "6, 20000, 50000, 0.25, 300, 80",
        "6, 20000, 50000, 0.5, 300, 80", "6, 50000, 20000, 0.5, 300, 80"
    })
    @DisplayName("HOLD: N beams clamped to N times one beam's acceleration cap settle two free bodies from saturation")
    void holdSettles(int beams, double sourceMass, double targetMass, double period, double out, double speed) {
        double[] outcome = run(false, beams, sourceMass, targetMass, period, out, speed, 240.0);
        assertTrue(outcome[2] > 0.0, "the run started saturated: the clamp bound at least once");
        assertTrue(outcome[0] <= BEHAVIOUR.loadDeadbandMetres() + 1e-2,
                "residual error " + outcome[0] + " m after 240 s");
        assertTrue(outcome[1] < 1e-3 * Math.min(sourceMass, targetMass), "net force " + outcome[1] + " N at rest");
    }

    @ParameterizedTest(name = "{0} beams, {1} kg : {2} kg, T = {3} s")
    @CsvSource({
        "1, 1000, 1000, 0.05", "2, 1000, 1000, 0.05", "4, 1000, 1000, 0.05", "6, 1000, 1000, 0.05",
        "6, 1000, 1000, 0.25", "6, 1000, 1000, 0.5", "6, 1000, 100000, 0.05", "6, 1000, 100000, 0.5",
        "2, 20000, 50000, 0.05", "6, 20000, 50000, 0.05", "6, 20000, 50000, 0.5",
        "1, 1000, 1000, 0.25", "1, 1000, 1000, 0.5", "1, 20000, 50000, 0.5", "1, 1000, 100000, 0.5"
    })
    @DisplayName("TOW: N beams clamped to N times one beam's acceleration cap take a runner in and hold her at"
            + " the tether's length")
    void towSettles(int beams, double sourceMass, double targetMass, double period) {
        double[] outcome = run(true, beams, sourceMass, targetMass, period, 150.0, 35.0, 240.0);
        double[] alone = run(true, 1, sourceMass, targetMass, period, 150.0, 35.0, 240.0);
        System.out.printf("TOW %d beams %s:%s T=%s: stretch %.3f m, drift %.3f m/s (one beam: %.3f m/s)%n", beams,
                sourceMass, targetMass, period, outcome[3], outcome[4], alone[4]);
        assertTrue(outcome[2] > 0.0, "the run started saturated: the clamp bound at least once");
        // A tether only pulls: she comes to rest inside its length or at it, never run off past it.
        assertTrue(outcome[3] <= BEHAVIOUR.loadDeadbandMetres() + 0.05,
                "she was still " + outcome[3] + " m past the tether's length over the last tenth");
        // At 1x she is at rest; at the developer timescales' long holds a slack tether lets her drift inside its
        // length, with one beam as with six (the same runs with one beam drift as much).
        double drift = period <= 0.05 ? 0.05 : 0.25;
        assertTrue(Math.abs(outcome[4]) < drift, "and at rest relative to the tug: " + outcome[4] + " m/s");
    }

    /**
     * One pair on world X, the target {@code out} metres past the rest point and running away at {@code speed}.
     * Returns the worst |error| over the last tenth (HOLD), the last force's magnitude, how many holds the clamp
     * bound, the worst stretch past the tether's length over the last tenth (TOW), and the last relative speed.
     */
    private static double[] run(boolean tow, int beams, double sourceMass, double targetMass, double period,
            double out, double speed, double seconds) {
        int stepsPerHold = (int) Math.round(period / PHYSICS_STEP);
        double accelerationCap = beams * TractorSpringMath.accelerationCap(BEHAVIOUR, sourceMass, targetMass);
        double sourceX = 0.0;
        double targetX = REST + out;
        double sourceV = 0.0;
        double targetV = speed;
        double laggedSourceX = sourceX;
        double laggedTargetX = targetX;
        double laggedSourceV = sourceV;
        double laggedTargetV = targetV;
        double force = 0.0;
        double integral = TractorSpringMath.FRESH_LOAD;
        double worst = 0.0;
        double stretch = 0.0;
        int saturated = 0;
        int steps = (int) (seconds / PHYSICS_STEP);
        TractorSpringMath.Link link = new TractorSpringMath.Link(CELL, new ModelVector(1, 0, 0), REST, CELL);
        for (int step = 0; step < steps; step++) {
            if (step % stepsPerHold == 0) {
                TractorSpringMath.Body source = body(laggedSourceX, laggedSourceV, sourceMass);
                TractorSpringMath.Body target = body(laggedTargetX, laggedTargetV, targetMass);
                TractorSpringMath.Result result = tow
                        ? TractorTetherMath.solve(source, target, CELL, CELL, REST, integral, accelerationCap,
                                accelerationCap, BEHAVIOUR)
                        : TractorSpringMath.solve(source, target, link, integral, accelerationCap, accelerationCap,
                                BEHAVIOUR);
                assertTrue(result.finite());
                force = result.force().x();
                integral = result.loadIntegral();
                if (Math.abs(force) >= accelerationCap * (1.0 - 1e-9)) {
                    saturated++;
                }
                assertTrue(Math.abs(force) <= accelerationCap * (1.0 + 1e-9), "within the group's clamp");
            }
            laggedSourceX = sourceX;
            laggedTargetX = targetX;
            laggedSourceV = sourceV;
            laggedTargetV = targetV;
            sourceV += -force / sourceMass * PHYSICS_STEP;
            sourceX += sourceV * PHYSICS_STEP;
            targetV += force / targetMass * PHYSICS_STEP;
            targetX += targetV * PHYSICS_STEP;
            if (step > steps * 9 / 10) {
                worst = Math.max(worst, Math.abs((targetX - sourceX) - REST));
                stretch = Math.max(stretch, (targetX - sourceX) - REST);
            }
        }
        return new double[] {worst, Math.abs(force), saturated, stretch, targetV - sourceV};
    }

    private static TractorSpringMath.Body body(double x, double v, double mass) {
        ShipFrame frame = TractorBodies.frame(new WorldPoint(x, 100, 0), Rotation.IDENTITY);
        return TractorBodies.body(frame, mass, CELL, TractorBodies.diagonal(mass * 100), new WorldVector(v, 0, 0),
                WorldVector.ZERO);
    }
}
