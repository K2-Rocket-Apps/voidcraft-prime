package dev.voidcraft.model.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.physics.ForceExperimentAnalysis.CadenceResult;
import dev.voidcraft.model.physics.ForceExperimentAnalysis.ComChangeResult;
import dev.voidcraft.model.physics.ForceExperimentAnalysis.KinematicSample;
import dev.voidcraft.model.physics.ForceExperimentAnalysis.OffCenterResult;
import dev.voidcraft.model.physics.ForceExperimentAnalysis.TranslateResult;
import dev.voidcraft.model.physics.ForceExperimentAnalysis.UnitsResult;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Pins the Issue #11 live-probe summary arithmetic so a conclude step cannot
 * quietly invent a ratio, a cadence, or an "agreement" from an empty window.
 *
 * <p>The live harness still has to produce honest samples. These tests exist so
 * that once it does, the numbers written into {@code experiment-result} records
 * are the ones the evidence gate reads, not a second copy of the formulae.
 */
class ForceExperimentAnalysisTest {

    private static final double TOLERANCE = 1.0e-9;

    private static KinematicSample sample(
            long tick,
            long physTickIndex,
            double deltaSeconds,
            double massKg,
            double worldVx,
            double worldVy,
            double worldVz,
            double shipAngularY,
            boolean sleeping,
            boolean kinematicsFinite) {
        double linear = Math.hypot(worldVx, Math.hypot(worldVy, worldVz));
        double angular = Math.abs(shipAngularY);
        return new KinematicSample(
                tick,
                deltaSeconds,
                physTickIndex,
                massKg,
                worldVx,
                worldVy,
                worldVz,
                linear,
                angular,
                shipAngularY,
                8.0,
                8.0,
                8.0,
                0.0,
                0.0,
                0.0,
                48000.0,
                sleeping,
                kinematicsFinite);
    }

    @Nested
    @DisplayName("cadence")
    class Cadence {

        @Test
        @DisplayName("three physics ticks per server tick at 0.0167 s is in the measured 60/20 Hz band")
        void threeToOneAtSixtyHertz() {
            List<KinematicSample> samples = List.of(
                    sample(100, 300, 0.0167, 1000, 0, 0, 0, 0, false, true),
                    sample(110, 330, 0.0167, 1000, 0, 0, 0, 0, false, true));
            CadenceResult result = ForceExperimentAnalysis.cadence(samples);
            assertEquals(3.0, result.physPerServerTick(), TOLERANCE);
            assertEquals(0.0167, result.meanDeltaSeconds(), TOLERANCE);
        }

        @Test
        @DisplayName("a window with fewer than two samples cannot claim a cadence")
        void oneSampleIsNotACadence() {
            CadenceResult result = ForceExperimentAnalysis.cadence(List.of(
                    sample(1, 3, 0.0167, 1000, 0, 0, 0, 0, false, true)));
            assertTrue(Double.isNaN(result.physPerServerTick()));
            assertTrue(Double.isNaN(result.meanDeltaSeconds()));
        }
    }

    @Nested
    @DisplayName("units: implied force from m Δv / Δt versus the commanded force")
    class Units {

        @Test
        @DisplayName("F = m a: 10000 N on 5000 kg for 1 s produces Δv = 2 m/s and ratio 1")
        void newtonSecondsMatchKilogramMetres() {
            List<KinematicSample> samples = List.of(
                    sample(0, 0, 0.0167, 5000, 0.0, 0, 0, 0, false, true),
                    sample(20, 60, 0.0167, 5000, 2.0, 0, 0, 0, false, true));
            UnitsResult result = ForceExperimentAnalysis.units(samples, 10_000.0);
            assertEquals(10_000.0, result.commandedForceNewtons(), TOLERANCE);
            assertEquals(5000.0, result.massKg(), TOLERANCE);
            assertEquals(1.0, result.ratio(), TOLERANCE);
        }

        @Test
        @DisplayName("a 1000× units error (thinking the API takes kilonewtons) is a ratio of 0.001")
        void aThousandTimesOffIsVisible() {
            List<KinematicSample> samples = List.of(
                    sample(0, 0, 0.0167, 5000, 0.0, 0, 0, 0, false, true),
                    sample(20, 60, 0.0167, 5000, 2.0, 0, 0, 0, false, true));
            UnitsResult result = ForceExperimentAnalysis.units(samples, 10_000_000.0);
            assertEquals(0.001, result.ratio(), 1.0e-12);
        }

        @Test
        @DisplayName("a zero-length window is NaN rather than a fake ratio of 1")
        void zeroDtIsNan() {
            List<KinematicSample> samples = List.of(
                    sample(5, 15, 0.0167, 5000, 0, 0, 0, 0, false, true),
                    sample(5, 15, 0.0167, 5000, 1, 0, 0, 0, false, true));
            assertTrue(Double.isNaN(ForceExperimentAnalysis.units(samples, 1000.0).ratio()));
        }
    }

    @Nested
    @DisplayName("translate-no-yaw and off-centre torque")
    class Motion {

        @Test
        @DisplayName("a translating ship that does not yaw reports a tiny peak angular speed")
        void translationWithoutYaw() {
            List<KinematicSample> samples = List.of(
                    sample(0, 0, 0.0167, 1000, 0, 0, 0, 0.0, false, true),
                    sample(10, 30, 0.0167, 1000, 4.5, 0, 0, 0.01, false, true));
            TranslateResult result = ForceExperimentAnalysis.translate(samples);
            assertEquals(4.5, result.peakLinearSpeed(), TOLERANCE);
            assertEquals(0.01, result.peakAngularSpeed(), TOLERANCE);
            assertEquals(0.0, result.startAngularSpeed(), TOLERANCE);
            assertEquals(0.01, result.angularGrowth(), TOLERANCE);
            assertEquals(0.01, result.signedYawDelta(), TOLERANCE);
        }

        @Test
        @DisplayName("leftover spin that does not grow is not a through-CoM yaw")
        void leftoverSpinThatDoesNotGrow() {
            List<KinematicSample> samples = List.of(
                    sample(0, 0, 0.0167, 1000, 4.0, 0, 0, 0.40, false, true),
                    sample(10, 30, 0.0167, 1000, 8.0, 0, 0, 0.39, false, true));
            TranslateResult result = ForceExperimentAnalysis.translate(samples);
            assertEquals(0.40, result.startAngularSpeed(), TOLERANCE);
            assertEquals(0.0, result.angularGrowth(), TOLERANCE);
            assertEquals(-0.01, result.signedYawDelta(), TOLERANCE);
        }

        @Test
        @DisplayName("spin that grows under a through-CoM force is a mapping error")
        void growingSpinIsYaw() {
            List<KinematicSample> samples = List.of(
                    sample(0, 0, 0.0167, 1000, 1.0, 0, 0, 0.10, false, true),
                    sample(10, 30, 0.0167, 1000, 4.5, 0, 0, 0.55, false, true));
            TranslateResult result = ForceExperimentAnalysis.translate(samples);
            assertEquals(0.45, result.angularGrowth(), TOLERANCE);
            assertEquals(0.45, result.signedYawDelta(), TOLERANCE);
        }

        @Test
        @DisplayName("yaw that turns leftover spin around is a mapping error even if |ω| does not grow")
        void opposingYawIsNotHiddenByLeftoverSpin() {
            List<KinematicSample> samples = List.of(
                    sample(0, 0, 0.0167, 1000, 4.0, 0, 0, 0.40, false, true),
                    sample(10, 30, 0.0167, 1000, 8.0, 0, 0, -0.35, false, true));
            TranslateResult result = ForceExperimentAnalysis.translate(samples);
            assertEquals(0.0, result.angularGrowth(), TOLERANCE);
            assertEquals(-0.75, result.signedYawDelta(), TOLERANCE);
        }

        @Test
        @DisplayName("an off-centre force that yaws about +Y reports the sign of that yaw")
        void offCentreYawSign() {
            List<KinematicSample> samples = List.of(
                    sample(0, 0, 0.0167, 1000, 0, 0, 0, 0.0, false, true),
                    sample(5, 15, 0.0167, 1000, 1, 0, 0, 0.2, false, true),
                    sample(10, 30, 0.0167, 1000, 2, 0, 0, 0.6, false, true));
            OffCenterResult result = ForceExperimentAnalysis.offCenter(samples, 4000.0);
            assertEquals(4000.0, result.expectedTorqueY(), TOLERANCE);
            assertEquals(0.6, result.peakAngularSpeed(), TOLERANCE);
            assertEquals(0.6, result.angularGrowth(), TOLERANCE);
            assertEquals(1.0, result.angularSign(), TOLERANCE);
        }

        @Test
        @DisplayName("a negative expected torque with a negative yaw still agrees in sign")
        void negativeYaw() {
            List<KinematicSample> samples = List.of(
                    sample(0, 0, 0.0167, 1000, 0, 0, 0, 0.0, false, true),
                    sample(10, 30, 0.0167, 1000, 1, 0, 0, -0.4, false, true));
            OffCenterResult result = ForceExperimentAnalysis.offCenter(samples, -4000.0);
            assertEquals(-1.0, result.angularSign(), TOLERANCE);
            assertEquals(
                    Math.signum(result.expectedTorqueY()),
                    Math.signum(result.angularSign()),
                    TOLERANCE);
        }
    }

    @Nested
    @DisplayName("centre-of-mass shift")
    class CentreOfMass {

        @Test
        @DisplayName("a 0.45 m shift is reported as a length, not a per-axis delta")
        void shiftIsEuclidean() {
            ComChangeResult result = ForceExperimentAnalysis.comChange(
                    new ModelPoint(8, 8, 8), new ModelPoint(8.45, 8, 8));
            assertEquals(0.45, result.comShiftMetres(), TOLERANCE);
        }

        @Test
        @DisplayName("reusing the same point is a zero shift, which the gate rejects")
        void staleOriginIsZero() {
            ModelPoint point = new ModelPoint(10, 8, 8);
            assertEquals(0.0, ForceExperimentAnalysis.comChange(point, point).comShiftMetres(), TOLERANCE);
        }
    }

    @Nested
    @DisplayName("diagnostic force-at versus the production wrench mapping")
    class Diagnostic {

        @Test
        @DisplayName("two yaw rates within a factor of two, same sign, agree")
        void similarYawAgrees() {
            assertTrue(ForceExperimentAnalysis.diagnosticAgrees(0.60, 0.55));
        }

        @Test
        @DisplayName("opposite signs are a mapping disagreement, not noise")
        void oppositeSignsDisagree() {
            assertFalse(ForceExperimentAnalysis.diagnosticAgrees(0.60, -0.60));
        }

        @Test
        @DisplayName("unsigned |ω| peaks must not be fed to diagnosticAgrees as if they carried a sign")
        void signedYawPeakPreservesDirection() {
            List<KinematicSample> samples = List.of(
                    sample(0, 0, 0.0167, 1000, 0, 0, 0, -0.2, false, true),
                    sample(10, 30, 0.0167, 1000, 0, 0, 0, -1.4, false, true));
            assertEquals(-1.4, ForceExperimentAnalysis.signedYawPeak(samples), TOLERANCE);
            assertFalse(ForceExperimentAnalysis.diagnosticAgrees(
                    ForceExperimentAnalysis.signedYawPeak(samples), 1.4));
        }
    }

    @Nested
    @DisplayName("sleep/wake and excessive-force finiteness")
    class Flags {

        @Test
        @DisplayName("a ship that slept and then did not is a wake")
        void sleptThenMoved() {
            List<KinematicSample> samples = List.of(
                    sample(0, 0, 0.0167, 1000, 0, 0, 0, 0, true, true),
                    sample(10, 30, 0.0167, 1000, 1, 0, 0, 0, false, true));
            assertTrue(ForceExperimentAnalysis.wasSleeping(samples));
            assertTrue(ForceExperimentAnalysis.woke(samples));
        }

        @Test
        @DisplayName("a ship that never slept is not a failed wake")
        void neverSlept() {
            List<KinematicSample> samples = List.of(
                    sample(0, 0, 0.0167, 1000, 0, 0, 0, 0, false, true),
                    sample(10, 30, 0.0167, 1000, 1, 0, 0, 0, false, true));
            assertFalse(ForceExperimentAnalysis.wasSleeping(samples));
            assertFalse(ForceExperimentAnalysis.woke(samples));
        }

        @Test
        @DisplayName("an excessive force that keeps kinematics finite is recorded as such")
        void finiteKinematics() {
            List<KinematicSample> samples = List.of(
                    sample(0, 0, 0.0167, 1000, 0, 0, 0, 0, false, true),
                    sample(10, 30, 0.0167, 1000, 100, 0, 0, 0, false, true));
            assertTrue(ForceExperimentAnalysis.kinematicsFinite(samples));
        }

        @Test
        @DisplayName("a mixed window did not stay finite")
        void oneNonFiniteSamplePoisonsTheWindow() {
            List<KinematicSample> samples = List.of(
                    sample(0, 0, 0.0167, 1000, 0, 0, 0, 0, false, true),
                    sample(10, 30, 0.0167, 1000, 100, 0, 0, 0, false, false));
            assertFalse(ForceExperimentAnalysis.kinematicsFinite(samples));
        }
    }
}
