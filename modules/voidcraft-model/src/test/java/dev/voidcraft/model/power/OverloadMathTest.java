package dev.voidcraft.model.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #17: over-capacity networks stress their protective devices by the documented permille
 * rule, stress decays when load returns under the rating, and a trunkless network is exempt.
 */
class OverloadMathTest {

    private static final ReactorTuning TUNING = ReactorTuning.defaults();

    @Test
    @DisplayName("network rating sums uniform conduit and breaker carrying capacity")
    void ratingSumsConduitAndBreakerCapacity() {
        assertEquals(
                2 * TUNING.conduitRatingWatts() + TUNING.breakerRatingWatts(),
                OverloadMath.networkRating(2, 1, TUNING));
        assertEquals(0, OverloadMath.networkRating(0, 0, TUNING));
    }

    @Test
    @DisplayName("a network with no conduits and no breakers is exempt from overload")
    void trunklessNetworkIsExempt() {
        assertFalse(OverloadMath.overloadEvaluated(0, 0));
        assertTrue(OverloadMath.overloadEvaluated(1, 0));
        assertTrue(OverloadMath.overloadEvaluated(0, 1));
    }

    @Test
    @DisplayName("stress accumulates by the overload permille beyond the rating")
    void stressAccumulatesByOverloadPermille() {
        int rating = 100;
        assertEquals(1000, OverloadMath.stepStress(0, 200, rating, TUNING));
        assertEquals(1250, OverloadMath.stepStress(1000, 125, rating, TUNING));
    }

    @Test
    @DisplayName("stress decays while load is at or under the rating and floors at zero")
    void stressDecaysUnderRating() {
        int rating = 100;
        int decayed = OverloadMath.stepStress(600, 100, rating, TUNING);
        assertEquals(Math.max(0, 600 - TUNING.stressDecayPerTick()), decayed);
        assertEquals(0, OverloadMath.stepStress(1, 0, rating, TUNING));
    }

    @Test
    @DisplayName("a sustained 2x overload trips within one tick and 1.25x within four")
    void tripThresholdTiming() {
        int rating = 100;
        assertTrue(OverloadMath.stepStress(0, 200, rating, TUNING)
                >= TUNING.breakerTripStress());
        int stress = 0;
        int ticks = 0;
        while (stress < TUNING.breakerTripStress()) {
            stress = OverloadMath.stepStress(stress, 125, rating, TUNING);
            ticks++;
        }
        assertEquals(4, ticks);
    }

    @Test
    @DisplayName("a zero-rating trunked network counts as fully overloaded, not a division error")
    void zeroRatingTrunkIsFullyOverloaded() {
        int stress = OverloadMath.stepStress(0, 50, 0, TUNING);
        assertTrue(stress >= TUNING.breakerTripStress());
    }

    @Test
    @DisplayName("a load just above a large rating still stresses: no truncation dead zone")
    void noTruncationDeadZoneJustAboveRating() {
        int stress = OverloadMath.stepStress(0, 2_001, 2_000, TUNING);
        assertTrue(stress >= 1, "a sustained marginal overload must integrate stress, got "
                + stress);
    }

    @Test
    @DisplayName("stress saturates at twice the trip threshold instead of overflowing")
    void stressSaturatesInsteadOfOverflowing() {
        int cap = 2 * TUNING.breakerTripStress();
        assertEquals(cap, OverloadMath.stepStress(cap, Integer.MAX_VALUE, 1, TUNING));
        assertEquals(cap, OverloadMath.stepStress(cap - 1, Integer.MAX_VALUE, 0, TUNING));
        int drained = OverloadMath.stepStress(cap, 0, 100, TUNING);
        assertEquals(cap - TUNING.stressDecayPerTick(), drained,
                "capped stress drains at the decay rate once the overload is fixed");
    }
}
