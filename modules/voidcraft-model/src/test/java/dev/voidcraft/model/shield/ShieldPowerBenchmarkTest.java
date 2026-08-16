package dev.voidcraft.model.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #21: six quadrants advancing at combat rate are bounded math per region — no scans, no
 * allocation-rate churn — and every tick conserves both identities exactly.
 */
class ShieldPowerBenchmarkTest {

    private static final long CEILING_NS = TimeUnit.SECONDS.toNanos(8);
    private static final int TICKS = 100_000;

    @Test
    @DisplayName("100k six-quadrant combat ticks stay inside the instrument-mode ceiling")
    void sixQuadrantCombatRate() {
        ShieldTuning tuning = new ShieldTuning(
                96, 8, 1500, 25, 30, 2, 1, 60, 120, 200, true,
                40, 10, 25, 2_000, 4_000, 100, 200, 4, 2, 10, 6, 8);
        Map<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            regions.put(region, new ShieldRegionState(
                    region, 384.0, 0.0, true, false, 0.0, List.of())
                    .withOverchargeTarget(1200));
        }
        for (int warmup = 0; warmup < 1_000; warmup++) {
            ShieldRegion region = ShieldRegion.values()[warmup % 6];
            ShieldPowerMath.tick(regions.get(region), tuning, 4, 16, 16);
        }

        long start = System.nanoTime();
        long conserved = 0;
        for (int i = 0; i < TICKS; i++) {
            ShieldRegion region = ShieldRegion.values()[i % 6];
            ShieldRegionState before = regions.get(region);
            int demand = ShieldPowerMath.demand(before, tuning, 4);
            // Combat-shaped delivery: alternating starvation halves the served watts.
            int delivered = (i & 1) == 0 ? demand : demand / 2;
            ShieldQuadrantTick tick = ShieldPowerMath.tick(
                    before, tuning, 4, delivered, demand);
            if (tick.conservesEnergy(before) && tick.conservesHeat(before)) {
                conserved++;
            }
            regions.put(region, tick.next());
        }
        long elapsed = System.nanoTime() - start;
        System.out.println("issue-21 quadrant ticks=" + TICKS + " conserved=" + conserved
                + " ns=" + elapsed + " nsPerTick=" + (elapsed / (double) TICKS));
        assertEquals(TICKS, conserved, "every tick must conserve energy and heat exactly");
        for (ShieldRegion region : ShieldRegion.values()) {
            assertTrue(regions.get(region).charge() > 0.0,
                    "benchmark must exercise recharge on " + region);
        }
        assertTrue(elapsed < CEILING_NS, "100k quadrant ticks took " + elapsed + " ns");
    }
}
