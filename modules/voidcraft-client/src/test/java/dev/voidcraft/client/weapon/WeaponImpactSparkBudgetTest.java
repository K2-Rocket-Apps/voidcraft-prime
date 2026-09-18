package dev.voidcraft.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WeaponImpactSparkBudgetTest {

    @Test
    @DisplayName("a burst inside both caps is granted in full")
    void burstInsideBothCapsIsGrantedInFull() {
        WeaponImpactSparkBudget budget = new WeaponImpactSparkBudget(8, 24);

        assertEquals(6, budget.grant(6, 100L));
    }

    @Test
    @DisplayName("a single oversized burst is clamped to the per-impact cap")
    void oversizedBurstIsClampedPerImpact() {
        WeaponImpactSparkBudget budget = new WeaponImpactSparkBudget(8, 24);

        assertEquals(8, budget.grant(1_000, 100L));
    }

    @Test
    @DisplayName("bursts in one tick are clamped in total, not just individually")
    void burstsAreClampedPerTickAcrossAllImpacts() {
        WeaponImpactSparkBudget budget = new WeaponImpactSparkBudget(8, 20);

        assertEquals(8, budget.grant(8, 100L));
        assertEquals(8, budget.grant(8, 100L));
        assertEquals(4, budget.grant(8, 100L), "only 4 of the tick's 20 are left");
        assertEquals(0, budget.grant(8, 100L), "the tick's allowance is spent");
    }

    @Test
    @DisplayName("the per-tick allowance refreshes on the next tick")
    void allowanceRefreshesOnTheNextTick() {
        WeaponImpactSparkBudget budget = new WeaponImpactSparkBudget(8, 8);

        assertEquals(8, budget.grant(8, 100L));
        assertEquals(0, budget.grant(8, 100L));
        assertEquals(8, budget.grant(8, 101L));
    }

    @Test
    @DisplayName("a tick that moves backwards refreshes rather than locking the budget out")
    void backwardsTickRefreshes() {
        WeaponImpactSparkBudget budget = new WeaponImpactSparkBudget(8, 8);

        assertEquals(8, budget.grant(8, 100L));
        assertEquals(8, budget.grant(8, 5L), "a reset clock must not leave sparks suppressed");
    }

    @Test
    @DisplayName("a zero or negative request grants nothing and spends nothing")
    void nonPositiveRequestGrantsNothing() {
        WeaponImpactSparkBudget budget = new WeaponImpactSparkBudget(8, 8);

        assertEquals(0, budget.grant(0, 100L));
        assertEquals(0, budget.grant(-5, 100L));
        assertEquals(8, budget.grant(8, 100L), "the tick's allowance was never touched");
    }

    @Test
    @DisplayName("reset restores the whole tick allowance, as a disconnect must")
    void resetRestoresTheAllowance() {
        WeaponImpactSparkBudget budget = new WeaponImpactSparkBudget(8, 8);
        assertEquals(8, budget.grant(8, 100L));

        budget.reset();

        assertEquals(8, budget.grant(8, 100L));
    }

    @Test
    @DisplayName("the shipped defaults cap a burst per impact and a total per tick")
    void shippedDefaultsAreBounded() {
        WeaponImpactSparkBudget budget = new WeaponImpactSparkBudget();

        int granted = 0;
        for (int impact = 0; impact < 1_000; impact++) {
            granted += budget.grant(1_000, 7L);
        }

        assertEquals(WeaponImpactSparkBudget.DEFAULT_MAX_PER_TICK, granted);
    }

    @Test
    @DisplayName("non-positive caps are refused")
    void nonPositiveCapsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new WeaponImpactSparkBudget(0, 24));
        assertThrows(IllegalArgumentException.class, () -> new WeaponImpactSparkBudget(8, 0));
    }

    @Test
    @DisplayName("a per-impact cap above the per-tick cap is refused as unreachable tuning")
    void perImpactCapAboveTheTickCapIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new WeaponImpactSparkBudget(25, 24));
    }

    @Test
    @DisplayName("a miss is granted nothing at all")
    void aMissIsGrantedNothing() {
        WeaponImpactSparkBudget budget = new WeaponImpactSparkBudget(8, 24);

        assertEquals(0, budget.grantForImpact(false, 8, 100L));
    }

    @Test
    @DisplayName("a miss does not spend the tick's allowance, so it cannot starve the hits near it")
    void aMissSpendsNothing() {
        WeaponImpactSparkBudget budget = new WeaponImpactSparkBudget(8, 16);

        for (int miss = 0; miss < 100; miss++) {
            budget.grantForImpact(false, 8, 100L);
        }

        assertEquals(8, budget.grantForImpact(true, 8, 100L));
        assertEquals(8, budget.grantForImpact(true, 8, 100L));
    }

    @Test
    @DisplayName("a hit goes through the same two caps as a direct grant")
    void aHitIsMeteredLikeAnyOtherBurst() {
        WeaponImpactSparkBudget budget = new WeaponImpactSparkBudget(8, 12);

        assertEquals(8, budget.grantForImpact(true, 1_000, 100L), "clamped per impact");
        assertEquals(4, budget.grantForImpact(true, 8, 100L), "clamped by what the tick has left");
        assertEquals(0, budget.grantForImpact(true, 8, 100L));
        assertEquals(8, budget.grantForImpact(true, 8, 101L), "the next tick refreshes");
    }
}
