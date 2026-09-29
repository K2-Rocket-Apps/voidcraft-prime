package dev.voidcraft.adapter.vs.client.particle;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShipAnimateTickBudgetTest {

    /** Valkyrien Skies 2.4.11's two densities: 668 samples per 32³ and per 16³. */
    private static final double WIDE = 0.0203857421875;
    private static final double NEAR = 0.1630859375;

    @Test
    @DisplayName("a player wholly inside a hull is sampled at vanilla's count, not eight times it")
    void aPlayerInsideAHullIsSampledAtVanillasCount() {
        long wide = ShipAnimateTickBudget.volume(-32, -32, -32, 32, 32, 32);
        long near = ShipAnimateTickBudget.volume(-16, -16, -16, 16, 16, 16);
        assertEquals(5_598, (long) Math.floor(wide * WIDE), "Valkyrien Skies' own wide pass");
        assertEquals(5_860, (long) Math.floor(near * NEAR), "Valkyrien Skies' own near pass");
        assertEquals(ShipAnimateTickBudget.MAX_SAMPLES, Math.round(wide * ShipAnimateTickBudget.density(wide, WIDE)));
        assertEquals(ShipAnimateTickBudget.MAX_SAMPLES, Math.round(near * ShipAnimateTickBudget.density(near, NEAR)));
    }

    @Test
    @DisplayName("a turned hull's larger shipyard box is held to the same count")
    void aTurnedHullIsHeldToTheSameCount() {
        // A 65-block cube turned 45 degrees on two axes maps onto a box about 1.7 times as wide each way.
        long turned = ShipAnimateTickBudget.volume(-56, -56, -56, 56, 56, 56);
        assertEquals(ShipAnimateTickBudget.MAX_SAMPLES,
                Math.round(turned * ShipAnimateTickBudget.density(turned, WIDE)));
    }

    @Test
    @DisplayName("a small ship, or a sliver of a big one, is sampled exactly as Valkyrien Skies asks")
    void aSmallOverlapIsUnchanged() {
        long plate = ShipAnimateTickBudget.volume(0, 0, 0, 6, 0, 6);
        assertEquals(WIDE, ShipAnimateTickBudget.density(plate, WIDE));
        // A 20 x 8 x 4 sliver: 640 cells, about 104 samples at the near density.
        long sliver = ShipAnimateTickBudget.volume(0, 0, 0, 19, 7, 3);
        assertEquals(NEAR, ShipAnimateTickBudget.density(sliver, NEAR));
    }

    @Test
    @DisplayName("an empty, inverted or enormous box never divides by zero or overflows")
    void degenerateBoxesAreSafe() {
        assertEquals(0, ShipAnimateTickBudget.volume(5, 5, 5, 4, 9, 9));
        assertEquals(WIDE, ShipAnimateTickBudget.density(0, WIDE));
        assertEquals(0.0, ShipAnimateTickBudget.density(10_000, 0.0));
        long huge = ShipAnimateTickBudget.volume(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE,
                Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, huge);
        double density = ShipAnimateTickBudget.density(huge, WIDE);
        assertEquals(ShipAnimateTickBudget.MAX_SAMPLES / (double) Long.MAX_VALUE, density);
    }
}
