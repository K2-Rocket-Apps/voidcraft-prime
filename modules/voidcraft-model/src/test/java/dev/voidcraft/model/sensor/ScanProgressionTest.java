package dev.voidcraft.model.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Issue #35: depth is earned from a real return, and every input that weakens the return costs
 * depth. Nothing here consults the target: a scan that could see further by reading the ship it is
 * scanning would not be a scan.
 */
class ScanProgressionTest {

    private static final ShipKey TARGET = new ShipKey(7L);
    private static final SensorCapability DEEP_SUITE =
            new SensorCapability(2000, 180, ScanTier.DEEP, 20, 4, 200);

    private static ObservationInput at(
            double rangeMetres, double aspectDegrees, int attenuation, int emission, int heldTicks) {
        return new ObservationInput(
                TARGET, rangeMetres, aspectDegrees, false, attenuation, emission, heldTicks,
                new TickStamp(100L));
    }

    @Nested
    @DisplayName("a return has to exist before it has a depth")
    class Detection {

        @Test
        void aTargetOutsideRangeReturnsNothing() {
            assertEquals(Optional.empty(), ScanProgression.evaluate(
                    DEEP_SUITE, 1000, at(2001, 0, 0, 0, 0), ScanThresholds.DEFAULT));
        }

        @Test
        void aTargetOutsideTheArcReturnsNothing() {
            assertEquals(Optional.empty(), ScanProgression.evaluate(
                    DEEP_SUITE, 1000, at(100, 91, 0, 0, 0), ScanThresholds.DEFAULT));
        }

        @Test
        void anOccludedTargetReturnsNothing() {
            ObservationInput blocked = new ObservationInput(
                    TARGET, 100, 0, true, 0, 0, 0, new TickStamp(100L));
            assertEquals(Optional.empty(), ScanProgression.evaluate(
                    DEEP_SUITE, 1000, blocked, ScanThresholds.DEFAULT));
        }

        @Test
        void aSuiteThatReturnsNothingDetectsNothingInsideItsOwnEnvelope() {
            assertEquals(Optional.empty(), ScanProgression.evaluate(
                    DEEP_SUITE, 0, at(10, 0, 0, 0, 0), ScanThresholds.DEFAULT));
        }

        @Test
        void totalInterferenceSuppressesAnOtherwisePerfectReturn() {
            assertEquals(Optional.empty(), ScanProgression.evaluate(
                    DEEP_SUITE, 1000, at(10, 0, 1000, 0, 0), ScanThresholds.DEFAULT));
        }

        @Test
        void aTargetAtTheVeryEdgeOfRangeFallsBelowTheDetectionFloor() {
            assertEquals(Optional.empty(), ScanProgression.evaluate(
                    DEEP_SUITE, 1000, at(2000, 0, 0, 0, 0), ScanThresholds.DEFAULT));
        }
    }

    @Nested
    @DisplayName("depth is bought with signal and with time")
    class Progression {

        @Test
        void aFreshCloseContactIsOnlyEverABasicDetection() {
            ScanReturn returned = ScanProgression.evaluate(
                    DEEP_SUITE, 1000, at(10, 0, 0, 0, 0), ScanThresholds.DEFAULT).orElseThrow();
            assertEquals(ScanTier.BASIC, returned.tier());
        }

        @Test
        void holdingAStrongContactEarnsAClassification() {
            ScanReturn returned = ScanProgression.evaluate(
                    DEEP_SUITE, 1000, at(10, 0, 0, 0, 40), ScanThresholds.DEFAULT).orElseThrow();
            assertEquals(ScanTier.BETTER, returned.tier());
        }

        @Test
        void holdingItForTheSuitesAnalysisTimeEarnsTheAnalysis() {
            ScanReturn returned = ScanProgression.evaluate(
                    DEEP_SUITE, 1000, at(10, 0, 0, 0, 200), ScanThresholds.DEFAULT).orElseThrow();
            assertEquals(ScanTier.DEEP, returned.tier());
        }

        @Test
        void aWeakReturnHeldForeverStillNeverAnalyses() {
            ScanReturn returned = ScanProgression.evaluate(
                    DEEP_SUITE, 1000, at(1200, 0, 0, 0, 100_000), ScanThresholds.DEFAULT)
                    .orElseThrow();
            assertEquals(ScanTier.BETTER, returned.tier());
        }

        @Test
        void aSuiteThatCannotAnalyseNeverAnalyses() {
            SensorCapability listening = new SensorCapability(2000, 300, ScanTier.BETTER, 20, 4, 200);
            ScanReturn returned = ScanProgression.evaluate(
                    listening, 1000, at(10, 0, 0, 0, 100_000), ScanThresholds.DEFAULT).orElseThrow();
            assertEquals(ScanTier.BETTER, returned.tier());
        }

        @Test
        void heldTimeAloneNeverSubstitutesForSignal() {
            ScanReturn near = ScanProgression.evaluate(
                    DEEP_SUITE, 1000, at(1800, 0, 0, 0, 100_000), ScanThresholds.DEFAULT)
                    .orElseThrow();
            assertEquals(ScanTier.BASIC, near.tier());
        }
    }

    @Nested
    @DisplayName("confidence is the strength of the return")
    class Signal {

        @Test
        void confidenceFallsWithRange() {
            int close = ScanProgression.evaluate(
                    DEEP_SUITE, 1000, at(100, 0, 0, 0, 0), ScanThresholds.DEFAULT)
                    .orElseThrow().confidence().permille();
            int far = ScanProgression.evaluate(
                    DEEP_SUITE, 1000, at(1500, 0, 0, 0, 0), ScanThresholds.DEFAULT)
                    .orElseThrow().confidence().permille();
            assertTrue(close > far, close + " should beat " + far);
        }

        @Test
        void confidenceFallsWithInterference() {
            int clear = ScanProgression.evaluate(
                    DEEP_SUITE, 1000, at(100, 0, 0, 0, 0), ScanThresholds.DEFAULT)
                    .orElseThrow().confidence().permille();
            int noisy = ScanProgression.evaluate(
                    DEEP_SUITE, 1000, at(100, 0, 500, 0, 0), ScanThresholds.DEFAULT)
                    .orElseThrow().confidence().permille();
            assertTrue(clear > noisy, clear + " should beat " + noisy);
        }

        @Test
        void confidenceFallsOffBoresight() {
            int ahead = ScanProgression.evaluate(
                    DEEP_SUITE, 1000, at(100, 0, 0, 0, 0), ScanThresholds.DEFAULT)
                    .orElseThrow().confidence().permille();
            int edge = ScanProgression.evaluate(
                    DEEP_SUITE, 1000, at(100, 89, 0, 0, 0), ScanThresholds.DEFAULT)
                    .orElseThrow().confidence().permille();
            assertTrue(ahead > edge, ahead + " should beat " + edge);
        }

        @Test
        void aLoudTargetIsEasierToSeeThanAQuietOne() {
            int quiet = ScanProgression.evaluate(
                    DEEP_SUITE, 700, at(1200, 0, 0, 0, 0), ScanThresholds.DEFAULT)
                    .orElseThrow().confidence().permille();
            int loud = ScanProgression.evaluate(
                    DEEP_SUITE, 700, at(1200, 0, 0, 1000, 0), ScanThresholds.DEFAULT)
                    .orElseThrow().confidence().permille();
            assertTrue(loud > quiet, loud + " should beat " + quiet);
        }

        @Test
        void confidenceNeverExceedsCertainty() {
            ScanReturn returned = ScanProgression.evaluate(
                    DEEP_SUITE, 1000, at(0, 0, 0, 1000, 0), ScanThresholds.DEFAULT).orElseThrow();
            assertEquals(1000, returned.confidence().permille());
        }
    }

    @Nested
    @DisplayName("the scanner never reads the ship it is scanning")
    class Isolation {

        @Test
        void twoTargetsWithIdenticalGeometryReturnIdenticalDepthAndConfidence() {
            ObservationInput first = new ObservationInput(
                    new ShipKey(11L), 300, 10, false, 100, 200, 50, new TickStamp(100L));
            ObservationInput second = new ObservationInput(
                    new ShipKey(4_000_003L), 300, 10, false, 100, 200, 50, new TickStamp(100L));
            assertEquals(
                    ScanProgression.evaluate(DEEP_SUITE, 900, first, ScanThresholds.DEFAULT)
                            .orElseThrow().confidence(),
                    ScanProgression.evaluate(DEEP_SUITE, 900, second, ScanThresholds.DEFAULT)
                            .orElseThrow().confidence());
        }

        @Test
        void everyArgumentIsRequired() {
            assertThrows(NullPointerException.class, () -> ScanProgression.evaluate(
                    null, 1000, at(10, 0, 0, 0, 0), ScanThresholds.DEFAULT));
            assertThrows(NullPointerException.class, () -> ScanProgression.evaluate(
                    DEEP_SUITE, 1000, null, ScanThresholds.DEFAULT));
            assertThrows(NullPointerException.class, () -> ScanProgression.evaluate(
                    DEEP_SUITE, 1000, at(10, 0, 0, 0, 0), null));
        }

        @Test
        void anImpossibleSuiteQualityIsRefused() {
            assertThrows(IllegalArgumentException.class, () -> ScanProgression.evaluate(
                    DEEP_SUITE, 1001, at(10, 0, 0, 0, 0), ScanThresholds.DEFAULT));
            assertThrows(IllegalArgumentException.class, () -> ScanProgression.evaluate(
                    DEEP_SUITE, -1, at(10, 0, 0, 0, 0), ScanThresholds.DEFAULT));
        }
    }
}
