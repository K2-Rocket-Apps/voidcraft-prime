package dev.voidcraft.model.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Task #35 (ADR-0098): the Helm's power distribution, in pips. */
class PowerDistributionTest {

    @Test
    @DisplayName("balanced is four pips each, and every family's factor is then exactly one")
    void balancedIsHowEveryShipRan() {
        PowerDistribution balanced = PowerDistribution.BALANCED;
        assertEquals(new PowerDistribution(4, 4, 4), balanced);
        for (PowerFamily family : PowerFamily.values()) {
            assertEquals(1.0, balanced.factor(family), 0.0, family.toString());
        }
        assertTrue(balanced.balanced());
    }

    @Test
    @DisplayName("a family's factor is its pips over four: half at two, twice at eight")
    void factorsFollowThePips() {
        PowerDistribution shields = new PowerDistribution(2, 8, 2);
        assertEquals(0.5, shields.factor(PowerFamily.ENGINES), 0.0);
        assertEquals(2.0, shields.factor(PowerFamily.SHIELDS), 0.0);
        assertEquals(0.5, shields.factor(PowerFamily.WEAPONS), 0.0);
    }

    @Test
    @DisplayName("moving one family rebalances the other two in proportion, always twelve pips, each two to eight")
    void movingOneRebalancesTheOthers() {
        PowerDistribution next = PowerDistribution.BALANCED.with(PowerFamily.SHIELDS, 6);
        assertEquals(new PowerDistribution(3, 6, 3), next);
        assertEquals(new PowerDistribution(2, 8, 2), next.with(PowerFamily.SHIELDS, 8));
        assertEquals(new PowerDistribution(8, 2, 2), PowerDistribution.BALANCED.with(PowerFamily.ENGINES, 8));
        assertEquals(new PowerDistribution(3, 4, 5), new PowerDistribution(2, 4, 6).with(PowerFamily.ENGINES, 3));
        // Every family, every setting, from every reachable distribution: twelve pips, each in bounds, the moved
        // family exactly where it was put.
        for (int e = 2; e <= 8; e++) {
            for (int s = 2; s <= 8; s++) {
                int w = PowerDistribution.TOTAL - e - s;
                if (w < 2 || w > 8) {
                    continue;
                }
                PowerDistribution from = new PowerDistribution(e, s, w);
                for (PowerFamily family : PowerFamily.values()) {
                    for (int pips = 2; pips <= 8; pips++) {
                        PowerDistribution to = from.with(family, pips);
                        assertEquals(pips, to.pips(family), from + " -> " + family + " " + pips);
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("a setting past either end is pinned to it, and a distribution out of bounds cannot be made")
    void boundsAreKept() {
        assertEquals(8, PowerDistribution.BALANCED.with(PowerFamily.WEAPONS, 12).weapons());
        assertEquals(2, PowerDistribution.BALANCED.with(PowerFamily.WEAPONS, 0).weapons());
        assertThrows(IllegalArgumentException.class, () -> new PowerDistribution(1, 5, 6));
        assertThrows(IllegalArgumentException.class, () -> new PowerDistribution(4, 4, 5));
        assertThrows(IllegalArgumentException.class, () -> new PowerDistribution(9, 2, 1));
    }
}
