package dev.voidcraft.client.hud;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #216: the lead pip's intercept, checked against intercepts worked out by hand. */
class LeadSolutionTest {

    private static final double EPSILON = 1e-9;

    @Test
    @DisplayName("a crossing target: 1 km out, crossing at 100 m/s, a 200 m/s round meets it at 1000/sqrt(30000) s")
    void aCrossingTargetMatchesTheAnalyticIntercept() {
        double seconds = LeadSolution.interceptSeconds(1000, 0, 0, 0, 0, 100, 200);
        // |p + v t| = s t  =>  1e6 + 1e4 t^2 = 4e4 t^2  =>  t = sqrt(1e6 / 3e4)
        assertEquals(Math.sqrt(1e6 / 3e4), seconds, EPSILON);
        double aimX = 1000;
        double aimZ = 100 * seconds;
        assertEquals(200 * seconds, Math.hypot(aimX, aimZ), 1e-6,
                "the round covers exactly the distance to the aim point");
    }

    @Test
    @DisplayName("a stationary target is met after range over speed")
    void aStationaryTarget() {
        assertEquals(5.0, LeadSolution.interceptSeconds(0, 0, -1000, 0, 0, 0, 200), EPSILON);
    }

    @Test
    @DisplayName("a closing target is met sooner, a receding one later")
    void closingAndReceding() {
        double closing = LeadSolution.interceptSeconds(0, 0, -1000, 0, 0, 50, 200);
        double receding = LeadSolution.interceptSeconds(0, 0, -1000, 0, 0, -50, 200);
        assertEquals(1000.0 / 250.0, closing, EPSILON);
        assertEquals(1000.0 / 150.0, receding, EPSILON);
    }

    @Test
    @DisplayName("a target closing faster than the round is met at the earlier of the two roots")
    void aFastClosingTargetIsMetAtTheEarlierRoot() {
        // (9e4 - 4e4) t^2 - 6e5 t + 1e6 = 0: t = 2 or t = 10. At t = 10 the target has flown past.
        assertEquals(2.0, LeadSolution.interceptSeconds(0, 0, -1000, 0, 0, 300, 200), EPSILON);
    }

    @Test
    @DisplayName("a grazing intercept, where the two roots meet, is met at that one instant")
    void aGrazingIntercept() {
        // |v| > s, and the discriminant is exactly zero: the round just reaches the target at t = 5.
        double seconds = LeadSolution.interceptSeconds(0, 0, -1000, 100, 0, 200, 100);
        assertEquals(5.0, seconds, 1e-9);
        assertEquals(100 * seconds, Math.hypot(100 * seconds, -1000 + 200 * seconds), 1e-6);
    }

    @Test
    @DisplayName("a target running away faster than the round is never met: no solution, not a guess")
    void anUncatchableTargetHasNoSolution() {
        assertTrue(Double.isNaN(LeadSolution.interceptSeconds(0, 0, -1000, 0, 0, -300, 200)));
    }

    @Test
    @DisplayName("a target as fast as the round is met only when it is closing")
    void anEquallyFastTarget() {
        assertEquals(1000.0 / 400.0, LeadSolution.interceptSeconds(0, 0, -1000, 0, 0, 200, 200), 1e-9);
        assertTrue(Double.isNaN(LeadSolution.interceptSeconds(0, 0, -1000, 0, 0, -200, 200)));
    }

    @Test
    @DisplayName("no round speed, or a nonsense input, is no solution")
    void noSpeedIsNoSolution() {
        assertTrue(Double.isNaN(LeadSolution.interceptSeconds(0, 0, -1000, 0, 0, 0, Double.NaN)));
        assertTrue(Double.isNaN(LeadSolution.interceptSeconds(0, 0, -1000, 0, 0, 0, 0)));
        assertTrue(Double.isNaN(LeadSolution.interceptSeconds(0, 0, 0, 0, 0, 0, 200)));
        assertTrue(Double.isNaN(LeadSolution.interceptSeconds(Double.NaN, 0, -1000, 0, 0, 0, 200)));
    }

    @Test
    @DisplayName("a hitscan weapon meets the target now, whatever either ship is doing (Issue #224)")
    void hitscanIsImmediate() {
        assertEquals(0.0, LeadSolution.interceptSeconds(0, 0, -1000, 0, 0, 0, LeadSolution.HITSCAN), EPSILON);
        assertEquals(0.0, LeadSolution.interceptSeconds(1000, 0, 0, 0, 0, 5000, LeadSolution.HITSCAN), EPSILON,
                "even a target outrunning any finite round");
        assertTrue(Double.isNaN(LeadSolution.interceptSeconds(0, 0, 0, 0, 0, 10, LeadSolution.HITSCAN)),
                "a target at the muzzle has no direction to aim in");
        assertTrue(Double.isNaN(LeadSolution.interceptSeconds(Double.NaN, 0, -1000, 0, 0, 0, LeadSolution.HITSCAN)));
        assertTrue(Double.isNaN(LeadSolution.interceptSeconds(0, 0, -1000, 0, 0, 0, Double.NEGATIVE_INFINITY)));
    }

    @Test
    @DisplayName("a believed position is carried forward by its velocity over the contact's age, in server ticks")
    void extrapolationIsVelocityTimesAge() {
        assertEquals(-1000.0, LeadSolution.extrapolated(-1000, 50, 0), EPSILON, "a fresh contact is where it was seen");
        assertEquals(-950.0, LeadSolution.extrapolated(-1000, 50, 20), EPSILON, "twenty ticks is one second");
        assertEquals(-1005.0, LeadSolution.extrapolated(-1000, -100, 1), EPSILON);
    }
}
