package dev.voidcraft.model.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The interlock predicate, including the two boundaries the issue that built it names.
 *
 * <p>Both boundaries are load-bearing rather than pedantic. A rule that refused at exactly its own
 * rating would mean the documented number was never the number, and a lock that could not open its
 * exterior door once it had finished evacuating would be a lock that never works.
 */
class PressureInterlockTest {

    private static final double RATING = 5_000.0;
    private static final double SEA_LEVEL = AtmosphereTuning.SEA_LEVEL_PASCALS;

    @Test
    @DisplayName("a door onto vacuum from a pressurised room is refused")
    void vacuumDifferentialIsRefused() {
        PressureInterlock decision = PressureInterlock.decide(SEA_LEVEL, 0.0, RATING, false);

        assertEquals(InterlockVerdict.REFUSED_DIFFERENTIAL, decision.verdict());
        assertTrue(decision.refused());
        assertFalse(decision.permitsOpening());
        assertEquals(SEA_LEVEL, decision.differentialPascals(), 1.0e-9);
        assertEquals(SEA_LEVEL, decision.highestPascals(), 1.0e-9);
        assertEquals(0.0, decision.lowestPascals(), 1.0e-9);
        assertEquals(RATING, decision.thresholdPascals(), 1.0e-9);
    }

    @Test
    @DisplayName("exactly at the threshold the door opens")
    void atTheThresholdTheDoorOpens() {
        PressureInterlock decision = PressureInterlock.decide(RATING, 0.0, RATING, false);

        assertEquals(InterlockVerdict.PERMITTED, decision.verdict());
        assertTrue(decision.permitsOpening());
        assertFalse(decision.refused());
        assertEquals(RATING, decision.differentialPascals(), 1.0e-9);
    }

    @Test
    @DisplayName("one pascal above the threshold the door does not")
    void justAboveTheThresholdIsRefused() {
        assertEquals(
                InterlockVerdict.REFUSED_DIFFERENTIAL,
                PressureInterlock.decide(RATING + 1.0, 0.0, RATING, false).verdict());
        assertEquals(
                InterlockVerdict.PERMITTED,
                PressureInterlock.decide(RATING - 1.0, 0.0, RATING, false).verdict());
    }

    @Test
    @DisplayName("both sides in vacuum is a zero differential and opens")
    void bothSidesVacuumOpens() {
        PressureInterlock decision = PressureInterlock.decide(0.0, 0.0, RATING, false);

        assertEquals(InterlockVerdict.PERMITTED, decision.verdict());
        assertEquals(0.0, decision.differentialPascals(), 1.0e-12);
    }

    @Test
    @DisplayName("both sides equally pressurised is also a zero differential")
    void bothSidesPressurisedOpens() {
        PressureInterlock decision =
                PressureInterlock.decide(SEA_LEVEL, SEA_LEVEL, RATING, false);

        assertEquals(InterlockVerdict.PERMITTED, decision.verdict());
        assertEquals(0.0, decision.differentialPascals(), 1.0e-9);
    }

    @Test
    @DisplayName("the sides may be handed in either order")
    void sidesAreOrderIndependent() {
        PressureInterlock forward = PressureInterlock.decide(SEA_LEVEL, 0.0, RATING, false);
        PressureInterlock reversed = PressureInterlock.decide(0.0, SEA_LEVEL, RATING, false);

        assertEquals(forward, reversed);
    }

    @Test
    @DisplayName("an override turns a refusal into a named override, not into a permission")
    void overrideIsNamedSeparately() {
        PressureInterlock overridden = PressureInterlock.decide(SEA_LEVEL, 0.0, RATING, true);

        assertEquals(InterlockVerdict.OVERRIDDEN, overridden.verdict());
        assertTrue(overridden.permitsOpening());
        assertFalse(overridden.refused(), "an override is not a refusal to report or retry");
    }

    @Test
    @DisplayName("an override below the threshold is an ordinary permission")
    void overrideBelowTheThresholdIsOrdinary() {
        assertEquals(
                InterlockVerdict.PERMITTED,
                PressureInterlock.decide(100.0, 0.0, RATING, true).verdict());
    }

    @Test
    @DisplayName("a decision nobody took permits nothing and refuses nothing")
    void notEvaluatedIsNeither() {
        PressureInterlock none = PressureInterlock.notEvaluated();

        assertEquals(InterlockVerdict.NOT_EVALUATED, none.verdict());
        assertFalse(none.permitsOpening());
        assertFalse(none.refused());
    }

    @Test
    @DisplayName("a zero rating refuses every differential but still opens two vacuums")
    void aZeroRatingIsStillSatisfiedByEquality() {
        assertEquals(
                InterlockVerdict.REFUSED_DIFFERENTIAL,
                PressureInterlock.decide(1.0, 0.0, 0.0, false).verdict());
        assertEquals(
                InterlockVerdict.PERMITTED,
                PressureInterlock.decide(0.0, 0.0, 0.0, false).verdict());
    }

    @Test
    @DisplayName("non-finite or negative pressures are refused at construction")
    void malformedInputsThrow() {
        assertThrows(IllegalArgumentException.class,
                () -> PressureInterlock.decide(Double.NaN, 0.0, RATING, false));
        assertThrows(IllegalArgumentException.class,
                () -> PressureInterlock.decide(-1.0, 0.0, RATING, false));
        assertThrows(IllegalArgumentException.class,
                () -> PressureInterlock.decide(1.0, 0.0, -1.0, false));
        assertThrows(IllegalArgumentException.class,
                () -> new PressureInterlock(InterlockVerdict.PERMITTED, 0.0, 1.0, 2.0, RATING));
    }
}
