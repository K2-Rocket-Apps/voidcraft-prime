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
 * Issue #22: six quadrants modulating and resolving impacts at combat rate are bounded math per
 * region — no scans, no allocation-rate churn — and every impact's energy identity holds exactly.
 */
class ShieldFrequencyBenchmarkTest {

    private static final long CEILING_NS = TimeUnit.SECONDS.toNanos(8);
    private static final int TICKS = 100_000;

    @Test
    @DisplayName("100k six-quadrant combat-rate impacts stay inside the instrument-mode ceiling")
    void sixQuadrantImpactRate() {
        ShieldTuning tuning = new ShieldTuning(
                96, 8, 1500, 25, 30, 2, 1, 60, 120, 200, true,
                40, 10, 25, 2_000, 4_000, 100, 200, 4, 2, 10, 6, 8);
        ShieldFrequencyTuning frequencyTuning = new ShieldFrequencyTuning(
                20, 200, 5, 20, 50, 500, 200, 50, 0, 1000, 40, 250);
        Map<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            regions.put(region, new ShieldRegionState(
                    region, 384.0, 384.0, true, false, 50.0, List.of())
                    .withFrequencyTarget(500));
        }
        for (int warmup = 0; warmup < 1_000; warmup++) {
            ShieldRegion region = ShieldRegion.values()[warmup % 6];
            ShieldFrequencyMath.resolveImpact(
                    regions.get(region), tuning, frequencyTuning, 8, 500);
        }

        long start = System.nanoTime();
        long identityHeld = 0;
        for (int i = 0; i < TICKS; i++) {
            ShieldRegion region = ShieldRegion.values()[i % 6];
            ShieldRegionState modulated =
                    ShieldFrequencyMath.step(regions.get(region), frequencyTuning);
            // Combat-shaped attacker drift: the frequency sweeps across the whole design range.
            int attacker = ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ
                    + (i * 7) % ShieldFrequencyTuning.FREQUENCY_SPAN_DECI_GHZ;
            ShieldImpactOutcome outcome = ShieldFrequencyMath.resolveImpact(
                    modulated, tuning, frequencyTuning, 4, attacker);
            if (outcome.bypassedEnergy() + outcome.absorbedEnergy() + outcome.overflowEnergy()
                    == outcome.incomingEnergy()) {
                identityHeld++;
            }
            ShieldRegionState healed = outcome.next().charge() <= 0.0
                    ? new ShieldRegionState(
                            region, outcome.next().capacity(), outcome.next().capacity(),
                            true, false, outcome.next().frequency(), List.of())
                            .withFrequencyTarget(outcome.next().targetFrequencyDeciGhz())
                    : outcome.next();
            regions.put(region, healed);
        }
        long elapsed = System.nanoTime() - start;
        System.out.println("issue-22 quadrant impacts=" + TICKS + " identityHeld=" + identityHeld
                + " ns=" + elapsed + " nsPerImpact=" + (elapsed / (double) TICKS));
        assertEquals(TICKS, identityHeld, "every impact's energy split must be exact");
        assertTrue(elapsed < CEILING_NS,
                "instrument-mode ceiling exceeded: " + elapsed + "ns for " + TICKS + " impacts");
    }
}
