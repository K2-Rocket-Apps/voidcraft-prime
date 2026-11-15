package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.match.MatchState;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Issue #313's idle budget: the runtime costs at most 0.1 ms a tick when no match runs. Measured the way the
 * composition root calls it, once per tick with that tick's drain, over 200,000 calls after a warm-up.
 */
class MatchRuntimeIdleCostTest {

    @Test
    void anIdleRuntimeCostsUnderATenthOfAMillisecondATick() {
        MatchRuntimeIntegrationTest.Rig rig = new MatchRuntimeIntegrationTest.Rig();
        assertEquals(MatchState.IDLE, rig.runtime.state());
        List<dev.voidcraft.model.station.CommandAcknowledgement> drained = List.of();
        for (int i = 0; i < 50_000; i++) {
            rig.runtime.tick(drained);
        }
        int calls = 200_000;
        long[] samples = new long[calls];
        for (int i = 0; i < calls; i++) {
            long began = System.nanoTime();
            rig.runtime.tick(drained);
            samples[i] = System.nanoTime() - began;
        }
        Arrays.sort(samples);
        double mean = Arrays.stream(samples).average().orElseThrow();
        long p50 = samples[calls / 2];
        long p99 = samples[(int) (calls * 0.99)];
        long max = samples[calls - 1];
        System.out.printf("Issue #313 idle MatchRuntime.tick: mean %.1f ns, p50 %d ns, p99 %d ns, max %d ns over %d"
                + " calls%n", mean, p50, p99, max, calls);
        assertTrue(mean < 100_000, "mean " + mean + " ns");
        assertTrue(p99 < 100_000, "p99 " + p99 + " ns");
        assertEquals(MatchState.IDLE, rig.runtime.state());
    }
}
