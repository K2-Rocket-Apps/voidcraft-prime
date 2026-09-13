package dev.voidcraft.model.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Issue #35: a ship's sensor envelope is what its powered, healthy, cool arrays earn, and nothing
 * else. Every number here comes from {@link SensorArrayTuning} and {@link SensorMode} rather than
 * from a constant in the aggregation, so balance stays data-driven.
 */
class SensorSuiteMathTest {

    private static final ShipKey SHIP = new ShipKey(1L);

    private static final SensorArrayTuning TUNING = new SensorArrayTuning(
            2000, 180, ScanTier.DEEP, 20, 4, 200, 40, 4, 400, 120, 250);

    private static SensorContribution array(
            long key, SensorMode mode, int heat, int healthPermille, boolean powered,
            ComponentOperatingState operatingState) {
        return new SensorContribution(
                SHIP,
                new ComponentKey(key),
                new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(0.0, 0.0, 1.0)),
                TUNING,
                new SensorArrayState(mode, heat, 0),
                healthPermille,
                powered,
                operatingState);
    }

    private static SensorContribution healthy(long key, SensorMode mode) {
        return array(key, mode, 0, 1000, true, ComponentOperatingState.OPERATIONAL);
    }

    @Nested
    @DisplayName("an array only contributes when it physically can")
    class Contribution {

        @Test
        void aHealthyPoweredArrayContributes() {
            assertTrue(SensorSuiteMath.contributes(healthy(1L, SensorMode.ACTIVE)));
        }

        @Test
        void anUnpoweredArrayContributesNothing() {
            SensorContribution unpowered =
                    array(1L, SensorMode.ACTIVE, 0, 1000, false, ComponentOperatingState.OPERATIONAL);
            assertFalse(SensorSuiteMath.contributes(unpowered));
            assertEquals(Optional.empty(), SensorSuiteMath.assess(List.of(unpowered)));
        }

        @Test
        void aDestroyedArrayContributesNothing() {
            assertFalse(SensorSuiteMath.contributes(
                    array(1L, SensorMode.ACTIVE, 0, 0, true, ComponentOperatingState.DESTROYED)));
        }

        @Test
        void anArrayBelowItsMinimumHealthContributesNothing() {
            assertFalse(SensorSuiteMath.contributes(
                    array(1L, SensorMode.ACTIVE, 0, 249, true, ComponentOperatingState.DEGRADED)));
            assertTrue(SensorSuiteMath.contributes(
                    array(1L, SensorMode.ACTIVE, 0, 250, true, ComponentOperatingState.DEGRADED)));
        }

        @Test
        void anArrayAtItsHeatLimitStopsContributingUntilItCools() {
            assertFalse(SensorSuiteMath.contributes(
                    array(1L, SensorMode.ACTIVE, 400, 1000, true, ComponentOperatingState.OPERATIONAL)));
            assertTrue(SensorSuiteMath.contributes(
                    array(1L, SensorMode.ACTIVE, 399, 1000, true, ComponentOperatingState.OPERATIONAL)));
        }
    }

    @Nested
    @DisplayName("one array's effective envelope")
    class ArrayEnvelope {

        @Test
        void anUndamagedCoolActiveArrayEarnsItsTunedEnvelope() {
            SensorCapability capability =
                    SensorSuiteMath.arrayCapability(healthy(1L, SensorMode.ACTIVE)).orElseThrow();
            assertEquals(2000, capability.rangeMetres());
            assertEquals(180, capability.arcDegrees());
            assertEquals(ScanTier.DEEP, capability.bestTier());
            assertEquals(20, capability.revisitIntervalTicks());
            assertEquals(200, capability.deepScanTicks());
        }

        @Test
        void damageCostsRangeInProportion() {
            SensorContribution half =
                    array(1L, SensorMode.ACTIVE, 0, 500, true, ComponentOperatingState.DEGRADED);
            assertEquals(1000, SensorSuiteMath.arrayCapability(half).orElseThrow().rangeMetres());
            assertEquals(500, SensorSuiteMath.arrayQualityPermille(half));
        }

        @Test
        void heatCostsRangeAndQualityShortOfTheLimit() {
            SensorContribution hot =
                    array(1L, SensorMode.ACTIVE, 200, 1000, true, ComponentOperatingState.OPERATIONAL);
            assertEquals(1000, SensorSuiteMath.arrayCapability(hot).orElseThrow().rangeMetres());
            assertEquals(500, SensorSuiteMath.arrayQualityPermille(hot));
        }

        @Test
        void passiveTradesRangeAndDepthForArcAndSilence() {
            SensorCapability passive =
                    SensorSuiteMath.arrayCapability(healthy(1L, SensorMode.PASSIVE)).orElseThrow();
            assertEquals(800, passive.rangeMetres());
            assertEquals(252, passive.arcDegrees());
            assertEquals(ScanTier.BETTER, passive.bestTier());
        }

        @Test
        void focusedTradesArcForRangeAndFasterAnalysis() {
            SensorCapability focused =
                    SensorSuiteMath.arrayCapability(healthy(1L, SensorMode.FOCUSED)).orElseThrow();
            assertEquals(3400, focused.rangeMetres());
            assertEquals(63, focused.arcDegrees());
            assertEquals(ScanTier.DEEP, focused.bestTier());
            assertEquals(120, focused.deepScanTicks());
            assertTrue(focused.revisitIntervalTicks() < 20);
        }

        @Test
        void anArcNeverExceedsAFullSphereOfCoverage() {
            SensorArrayTuning wide = new SensorArrayTuning(
                    2000, 340, ScanTier.DEEP, 20, 4, 200, 40, 4, 400, 120, 250);
            SensorContribution contribution = new SensorContribution(
                    SHIP,
                    new ComponentKey(1L),
                    new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(0.0, 0.0, 1.0)),
                    wide,
                    new SensorArrayState(SensorMode.PASSIVE, 0, 0),
                    1000,
                    true,
                    ComponentOperatingState.OPERATIONAL);
            assertEquals(360, SensorSuiteMath.arrayCapability(contribution).orElseThrow().arcDegrees());
        }
    }

    @Nested
    @DisplayName("the suite is the best of its arrays, not their sum")
    class Suite {

        @Test
        void rangeArcAndDepthTakeTheBestArrayAndCadenceTheFastest() {
            SuiteAssessment assessment = SensorSuiteMath.assess(List.of(
                    healthy(1L, SensorMode.PASSIVE), healthy(2L, SensorMode.FOCUSED))).orElseThrow();
            assertEquals(3400, assessment.capability().rangeMetres());
            assertEquals(252, assessment.capability().arcDegrees());
            assertEquals(ScanTier.DEEP, assessment.capability().bestTier());
            assertEquals(14, assessment.capability().revisitIntervalTicks());
            assertEquals(120, assessment.capability().deepScanTicks());
        }

        @Test
        void simultaneousTargetsAddUpBecauseEachArrayTracksItsOwn() {
            SuiteAssessment one =
                    SensorSuiteMath.assess(List.of(healthy(1L, SensorMode.ACTIVE))).orElseThrow();
            SuiteAssessment two = SensorSuiteMath.assess(
                    List.of(healthy(1L, SensorMode.ACTIVE), healthy(2L, SensorMode.ACTIVE)))
                    .orElseThrow();
            assertEquals(4, one.capability().maximumSimultaneousTargets());
            assertEquals(8, two.capability().maximumSimultaneousTargets());
        }

        @Test
        void qualityIsTheBestArrayNotTheAverage() {
            SuiteAssessment assessment = SensorSuiteMath.assess(List.of(
                    array(1L, SensorMode.ACTIVE, 0, 300, true, ComponentOperatingState.DEGRADED),
                    healthy(2L, SensorMode.ACTIVE))).orElseThrow();
            assertEquals(1000, assessment.qualityPermille());
        }

        @Test
        void aSuiteOfNothingIsNotASuite() {
            assertEquals(Optional.empty(), SensorSuiteMath.assess(List.of()));
        }

        @Test
        void onlyArraysThatCanReturnSomethingAreCounted() {
            SuiteAssessment assessment = SensorSuiteMath.assess(List.of(
                    healthy(1L, SensorMode.ACTIVE),
                    array(2L, SensorMode.ACTIVE, 0, 1000, false, ComponentOperatingState.OPERATIONAL)))
                    .orElseThrow();
            assertEquals(1, assessment.contributingArrays());
        }

        @Test
        void aNullContributionListIsRefused() {
            assertThrows(NullPointerException.class, () -> SensorSuiteMath.assess(null));
        }
    }
}
