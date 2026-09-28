package dev.voidcraft.model.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The tractor spring's stability envelope, re-derived rather than trusted (ADR-0072 D2, plan §2).
 *
 * <p><b>The model.</b> The server recomputes the spring once per Voidcraft tick and the physics
 * thread applies that force, unchanged, for every physics step until the next frame: a zero-order
 * hold of period {@code T} over the relative coordinate {@code x'' = −ω²x − c'x'}, with
 * {@code c' = 2ζω} (plus a Helm damping assist where named). {@code T} is 0.05 s at 1×, 0.25 s at
 * the 0.2× developer timescale and 0.5 s at 0.1× (ADR-0059): the physics thread keeps running while
 * the Voidcraft tick is slowed, so a slow timescale is a long hold.
 *
 * <p><b>What is proven.</b> (1) The exact discrete matrices' spectral radii — the plan's table — are
 * reproduced and are below one wherever the design relies on them. (2) The one row above one (a whole
 * sample of measurement delay at 0.1×) does not occur: the pinned view is at most one physics step old,
 * and a 1/60 s-step simulation with exactly that lag decays for every ω up to 2 rad/s at 0.1×, so the
 * shipped ω = 1 has about twice the margin. (3) The shipped {@link TractorSpringMath} itself, not a
 * scalar stand-in, decays two real bodies of mass ratio 1:1, 1:100 and 100:1, against a static target,
 * and with the Helm's damping assist fighting it, at every cadence.
 */
class TractorStabilityTest {

    private static final double OMEGA = TractorBehaviour.DEFAULT.omega();
    private static final double ZETA = TractorBehaviour.DEFAULT.dampingRatio();
    private static final double HELM_DAMPING = 1.3;
    private static final double PHYSICS_STEP = 1.0 / 60.0;

    @ParameterizedTest(name = "T = {0} s: ρ = {1}, delayed {2}, with Helm damping {3}")
    @CsvSource({
        "0.05, 0.957, 0.961, 0.983",
        "0.25, 0.824, 0.843, 0.919",
        "0.5, 0.695, 1.094, 0.846"
    })
    @DisplayName("the plan's spectral-radius table is reproduced from the exact hold matrices")
    void spectralRadiusTable(double period, double plain, double delayed, double withHelm) {
        assertEquals(plain, spectralRadius(holdMatrix(OMEGA, 2 * ZETA * OMEGA, period)), 0.002);
        assertEquals(delayed, spectralRadius(delayedHoldMatrix(OMEGA, 2 * ZETA * OMEGA, period)), 0.002);
        assertEquals(withHelm, spectralRadius(holdMatrix(OMEGA, 2 * ZETA * OMEGA + HELM_DAMPING, period)), 0.002);
    }

    @ParameterizedTest(name = "T = {0} s")
    @CsvSource({"0.05", "0.1", "0.25", "0.5"})
    @DisplayName("with no measurement delay the hold is stable at every cadence, with or without Helm damping")
    void holdIsStableAtEveryCadence(double period) {
        assertTrue(spectralRadius(holdMatrix(OMEGA, 2 * ZETA * OMEGA, period)) < 1.0);
        assertTrue(spectralRadius(holdMatrix(OMEGA, 2 * ZETA * OMEGA + HELM_DAMPING, period)) < 1.0);
    }

    @ParameterizedTest(name = "ω = {0} rad/s")
    @CsvSource({"0.5", "1.0", "1.5", "2.0"})
    @DisplayName("at 0.1×, a 1/60 s-step simulation with one physics step of lag decays for every ω ≤ 2")
    void oneStepLagDecaysAtTenthSpeed(double omega) {
        int stepsPerHold = 30;
        double x = 10.0;
        double v = 0.0;
        double laggedX = x;
        double laggedV = v;
        double force = 0.0;
        double worstLate = 0.0;
        int steps = (int) (120.0 / PHYSICS_STEP);
        for (int step = 0; step < steps; step++) {
            if (step % stepsPerHold == 0) {
                force = -omega * omega * laggedX - 2 * ZETA * omega * laggedV;
            }
            laggedX = x;
            laggedV = v;
            v += force * PHYSICS_STEP;
            x += v * PHYSICS_STEP;
            if (step > steps * 9 / 10) {
                worstLate = Math.max(worstLate, Math.abs(x));
            }
        }
        assertTrue(worstLate < 1e-3, "ω = " + omega + " did not decay: |x| = " + worstLate);
    }

    @ParameterizedTest(name = "masses {0}:{1}, T = {2} s")
    @CsvSource({
        "10000, 10000, 0.05", "10000, 10000, 0.25", "10000, 10000, 0.5",
        "1000, 100000, 0.05", "1000, 100000, 0.25", "1000, 100000, 0.5",
        "100000, 1000, 0.05", "100000, 1000, 0.25", "100000, 1000, 0.5",
        "10000, 10000, 0.1"
    })
    @DisplayName("the shipped spring decays two real bodies at every mass ratio and cadence")
    void shippedSpringDecaysTwoBodies(double sourceMass, double targetMass, double period) {
        double worst = simulate(sourceMass, targetMass, false, period, 0.0);
        assertTrue(worst < 1e-2, "residual error " + worst + " m after 90 s");
    }

    @ParameterizedTest(name = "T = {0} s")
    @CsvSource({"0.05", "0.25", "0.5"})
    @DisplayName("against a static target the spring is softer, never unstable")
    void staticTargetDecays(double period) {
        double worst = simulate(10_000, 10_000, true, period, 0.0);
        assertTrue(worst < 1e-2, "residual error " + worst + " m after 90 s");
    }

    @ParameterizedTest(name = "T = {0} s")
    @CsvSource({"0.05", "0.25", "0.5"})
    @DisplayName("with both hulls' Helm damping assists fighting it, the spring still decays")
    void helmDampingDecays(double period) {
        double worst = simulate(10_000, 20_000, false, period, HELM_DAMPING);
        assertTrue(worst < 1e-2, "residual error " + worst + " m after 90 s");
    }

    /**
     * Two bodies 30 m apart on world X, a hold commanded at 20 m, both at rest: a 10 m initial error.
     * The spring is recomputed every hold period from the state one physics step old, and applied
     * unchanged for every physics step in between. Returns the worst error magnitude over the last
     * tenth of 90 simulated seconds.
     */
    private static double simulate(
            double sourceMass, double targetMass, boolean targetStatic, double period, double helmDamping) {
        ModelPoint cell = new ModelPoint(0.5, 0.5, 0.5);
        int stepsPerHold = (int) Math.round(period / PHYSICS_STEP);
        double sourceX = 0.0;
        double targetX = 30.0;
        double sourceV = 0.0;
        double targetV = 0.0;
        double laggedSourceX = sourceX;
        double laggedTargetX = targetX;
        double laggedSourceV = sourceV;
        double laggedTargetV = targetV;
        double forceOnTarget = 0.0;
        double helmOnSource = 0.0;
        double helmOnTarget = 0.0;
        double worst = 0.0;
        int steps = (int) (90.0 / PHYSICS_STEP);
        TractorSpringMath.Link link = new TractorSpringMath.Link(cell, new ModelVector(1, 0, 0), 20.0, cell);
        for (int step = 0; step < steps; step++) {
            if (step % stepsPerHold == 0) {
                TractorSpringMath.Body source = body(laggedSourceX, laggedSourceV, sourceMass);
                TractorSpringMath.Body target = body(laggedTargetX, laggedTargetV, targetMass);
                TractorSpringMath.Result result =
                        TractorSpringMath.solve(source, target, link, 1e12, TractorBehaviour.DEFAULT);
                assertTrue(result.finite());
                forceOnTarget = result.force().x();
                helmOnSource = -helmDamping * laggedSourceV * sourceMass;
                helmOnTarget = -helmDamping * laggedTargetV * targetMass;
            }
            laggedSourceX = sourceX;
            laggedTargetX = targetX;
            laggedSourceV = sourceV;
            laggedTargetV = targetV;
            sourceV += (-forceOnTarget + helmOnSource) / sourceMass * PHYSICS_STEP;
            sourceX += sourceV * PHYSICS_STEP;
            if (!targetStatic) {
                targetV += (forceOnTarget + helmOnTarget) / targetMass * PHYSICS_STEP;
                targetX += targetV * PHYSICS_STEP;
            }
            if (step > steps * 9 / 10) {
                worst = Math.max(worst, Math.abs((targetX - sourceX) - 20.0));
            }
        }
        return worst;
    }

    private static TractorSpringMath.Body body(double x, double v, double mass) {
        ShipFrame frame = TractorBodies.frame(new WorldPoint(x, 100, 0), Rotation.IDENTITY);
        return TractorBodies.body(frame, mass, new ModelPoint(0.5, 0.5, 0.5), TractorBodies.diagonal(mass * 100),
                new WorldVector(v, 0, 0), WorldVector.ZERO);
    }

    /** The exact zero-order-hold step of {@code x'' = −ω²x − c·x'} over one period. */
    static double[][] holdMatrix(double omega, double damping, double period) {
        double t = period;
        return new double[][] {
            {1 - omega * omega * t * t / 2, t - damping * t * t / 2},
            {-omega * omega * t, 1 - damping * t}
        };
    }

    /** The same hold, with the force computed from the state one whole sample earlier. */
    static double[][] delayedHoldMatrix(double omega, double damping, double period) {
        double t = period;
        return new double[][] {
            {1, t, -omega * omega * t * t / 2, -damping * t * t / 2},
            {0, 1, -omega * omega * t, -damping * t},
            {1, 0, 0, 0},
            {0, 1, 0, 0}
        };
    }

    /**
     * The largest eigenvalue magnitude of a small real matrix: its characteristic polynomial by
     * Faddeev–LeVerrier, then every complex root by Durand–Kerner.
     */
    static double spectralRadius(double[][] matrix) {
        int n = matrix.length;
        double[] coefficients = characteristicPolynomial(matrix);
        double[] re = new double[n];
        double[] im = new double[n];
        for (int k = 0; k < n; k++) {
            double angle = 2 * Math.PI * k / n + 0.4;
            re[k] = 0.9 * Math.cos(angle);
            im[k] = 0.9 * Math.sin(angle);
        }
        for (int iteration = 0; iteration < 2000; iteration++) {
            for (int k = 0; k < n; k++) {
                double[] value = evaluate(coefficients, re[k], im[k]);
                double denRe = 1.0;
                double denIm = 0.0;
                for (int j = 0; j < n; j++) {
                    if (j != k) {
                        double dr = re[k] - re[j];
                        double di = im[k] - im[j];
                        double nr = denRe * dr - denIm * di;
                        double ni = denRe * di + denIm * dr;
                        denRe = nr;
                        denIm = ni;
                    }
                }
                double magnitude = denRe * denRe + denIm * denIm;
                double qr = (value[0] * denRe + value[1] * denIm) / magnitude;
                double qi = (value[1] * denRe - value[0] * denIm) / magnitude;
                re[k] -= qr;
                im[k] -= qi;
            }
        }
        double radius = 0.0;
        for (int k = 0; k < n; k++) {
            radius = Math.max(radius, Math.hypot(re[k], im[k]));
        }
        return radius;
    }

    /** Coefficients of {@code det(λI − A)}, highest power first, leading 1. */
    private static double[] characteristicPolynomial(double[][] a) {
        int n = a.length;
        double[] c = new double[n + 1];
        c[0] = 1.0;
        double[][] m = new double[n][n];
        for (int k = 1; k <= n; k++) {
            double[][] next = new double[n][n];
            for (int i = 0; i < n; i++) {
                for (int j = 0; j < n; j++) {
                    double sum = 0.0;
                    for (int l = 0; l < n; l++) {
                        sum += a[i][l] * m[l][j];
                    }
                    next[i][j] = sum + (i == j ? c[k - 1] : 0.0);
                }
            }
            m = next;
            double trace = 0.0;
            for (int i = 0; i < n; i++) {
                double sum = 0.0;
                for (int l = 0; l < n; l++) {
                    sum += a[i][l] * m[l][i];
                }
                trace += sum;
            }
            c[k] = -trace / k;
        }
        return c;
    }

    private static double[] evaluate(double[] coefficients, double re, double im) {
        double vr = 0.0;
        double vi = 0.0;
        for (double coefficient : coefficients) {
            double nr = vr * re - vi * im + coefficient;
            double ni = vr * im + vi * re;
            vr = nr;
            vi = ni;
        }
        return new double[] {vr, vi};
    }
}
