package dev.voidcraft.client.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DecompressionVentBudgetTest {

    @Test
    @DisplayName("a stream inside both caps is granted in full")
    void streamInsideBothCapsIsGrantedInFull() {
        DecompressionVentBudget budget = new DecompressionVentBudget(4, 24);

        assertEquals(3, budget.grant(3, 100L));
    }

    @Test
    @DisplayName("a single oversized request is clamped to the per-source cap")
    void oversizedRequestIsClampedPerSource() {
        DecompressionVentBudget budget = new DecompressionVentBudget(4, 24);

        assertEquals(4, budget.grant(1_000, 100L));
    }

    @Test
    @DisplayName("requests in one tick are clamped in total, not just individually")
    void requestsAreClampedPerTickAcrossAllSources() {
        DecompressionVentBudget budget = new DecompressionVentBudget(4, 10);

        assertEquals(4, budget.grant(4, 100L));
        assertEquals(4, budget.grant(4, 100L));
        assertEquals(2, budget.grant(4, 100L), "only 2 of the tick's 10 are left");
        assertEquals(0, budget.grant(4, 100L), "the tick's allowance is spent");
    }

    @Test
    @DisplayName("the per-tick allowance refreshes on the next tick")
    void allowanceRefreshesOnTheNextTick() {
        DecompressionVentBudget budget = new DecompressionVentBudget(4, 4);

        assertEquals(4, budget.grant(4, 100L));
        assertEquals(0, budget.grant(4, 100L));
        assertEquals(4, budget.grant(4, 101L));
    }

    @Test
    @DisplayName("a tick that moves backwards refreshes rather than locking the budget out")
    void backwardsTickRefreshes() {
        DecompressionVentBudget budget = new DecompressionVentBudget(4, 4);

        assertEquals(4, budget.grant(4, 100L));
        assertEquals(4, budget.grant(4, 5L), "a reset clock must not leave venting suppressed");
    }

    @Test
    @DisplayName("a zero or negative request grants nothing and spends nothing")
    void nonPositiveRequestGrantsNothing() {
        DecompressionVentBudget budget = new DecompressionVentBudget(4, 4);

        assertEquals(0, budget.grant(0, 100L));
        assertEquals(0, budget.grant(-5, 100L));
        assertEquals(4, budget.grant(4, 100L), "the tick's allowance was never touched");
    }

    @Test
    @DisplayName("reset restores the whole tick allowance, as a disconnect must")
    void resetRestoresTheAllowance() {
        DecompressionVentBudget budget = new DecompressionVentBudget(4, 4);
        assertEquals(4, budget.grant(4, 100L));

        budget.reset();

        assertEquals(4, budget.grant(4, 100L));
    }

    @Test
    @DisplayName("non-positive caps are refused")
    void nonPositiveCapsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new DecompressionVentBudget(0, 24));
        assertThrows(IllegalArgumentException.class, () -> new DecompressionVentBudget(4, 0));
    }

    @Test
    @DisplayName("a per-source cap above the per-tick cap is refused as unreachable tuning")
    void perSourceCapAboveTheTickCapIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new DecompressionVentBudget(25, 24));
    }

    /**
     * Issue #160's particle-cap acceptance criterion: many simultaneous breaches must never push
     * the global per-tick total past {@link DecompressionVentBudget#DEFAULT_MAX_PER_TICK}, however
     * many breach sources ask for particles in the same tick.
     *
     * <p>Simulates 40 simultaneous active breach sources (well past what any single ship's {@code
     * DecompressionShipProjection#MAX_SOURCES} of 32 could carry, so this also covers the
     * multi-ship case) each asking for the shipped per-source maximum every tick, over 50 ticks,
     * and records the measured peak granted-per-tick total for the verification note.
     */
    @Test
    @DisplayName("many simultaneous breaches never push the granted total past the global cap")
    void globalCapHoldsWithManySimultaneousBreaches() {
        DecompressionVentBudget budget = new DecompressionVentBudget();
        int sources = 40;
        int peak = 0;

        for (long tick = 0L; tick < 50L; tick++) {
            int grantedThisTick = 0;
            for (int source = 0; source < sources; source++) {
                grantedThisTick += budget.grant(DecompressionVentBudget.DEFAULT_MAX_PER_SOURCE, tick);
            }
            assertTrue(grantedThisTick <= DecompressionVentBudget.DEFAULT_MAX_PER_TICK,
                    "tick " + tick + " granted " + grantedThisTick + " past the global cap");
            peak = Math.max(peak, grantedThisTick);
        }

        assertEquals(DecompressionVentBudget.DEFAULT_MAX_PER_TICK, peak,
                "with far more demand than the cap, every tick should saturate it exactly");
        System.out.println("issue-160 vent-budget-cap simultaneousSources=" + sources
                + " maxPerSource=" + DecompressionVentBudget.DEFAULT_MAX_PER_SOURCE
                + " maxPerTick=" + DecompressionVentBudget.DEFAULT_MAX_PER_TICK
                + " measuredPeakGrantedPerTick=" + peak);
    }
}
