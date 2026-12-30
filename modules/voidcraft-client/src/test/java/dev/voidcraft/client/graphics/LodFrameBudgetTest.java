package dev.voidcraft.client.graphics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class LodFrameBudgetTest {
    private final LodFrameBudget budget = new LodFrameBudget();
    private long now = 1;

    @Test
    void independentPressureLeavesCoverageAndUserCapsIntact() {
        var cpu = sample(120, 12, 2, 60);
        assertEquals(LodFrameBudget.Bottleneck.CPU, cpu.bottleneck());
        assertFalse(cpu.prefetch());
        assertEquals(5, cpu.uploads(5));
        assertEquals(640, cpu.draws(640, 120));
        assertTrue(cpu.pending(16) < 16);
        assertTrue(cpu.duty(35) < 35);

        budget.reset();
        var gpu = sample(120, 2, 12, 60);
        assertEquals(LodFrameBudget.Bottleneck.GPU, gpu.bottleneck());
        assertEquals(16, gpu.pending(16));
        assertTrue(gpu.uploads(5) < 5);
        assertTrue(gpu.draws(640, 120) >= 120);
        assertTrue(gpu.draws(640, 120) < 640);
        assertEquals(128, gpu.draws(128, 500));
    }

    @Test
    void aShortHitchDoesNotRaisePressureAndRecoveryIsSlower() {
        sample(60, 2, 2, 35);
        sample(60, 24, 3, 1);
        assertEquals(0, sample(60, 2, 2, 30).cpuPressure());
        assertEquals(3, sample(60, 30, 2, 100).cpuPressure());
        assertEquals(3, sample(60, 3, 2, 70).cpuPressure());
        assertTrue(sample(60, 3, 2, 180).cpuPressure() < 3);
        assertEquals(0, sample(0, 3, 2, 1).cpuPressure());
    }

    @Test
    void missingGpuTimestampsNeverAssignAGpuBottleneck() {
        var decision = sample(144, 15, -1, 60);
        assertEquals(LodFrameBudget.Bottleneck.UNRESOLVED, decision.bottleneck());
        assertEquals(0, decision.gpuPressure());
        assertTrue(decision.cpuPressure() > 0);
    }

    @Test
    void onlyWorkOverTheTargetIncreasesPressure() {
        var decision = sample(60, 18.67, 17.9, 60);
        assertEquals(LodFrameBudget.Bottleneck.CPU, decision.bottleneck());
        assertTrue(decision.cpuPressure() > 0);
        assertEquals(0, decision.gpuPressure());
    }

    private LodFrameBudget.Decision sample(int target, double cpuMillis, double gpuMillis, int frames) {
        LodFrameBudget.Decision result = null;
        for (int i = 0; i < frames; i++) {
            now += 20_000_000;
            result = budget.sample(target, now, (long) (cpuMillis * 1_000_000), (long) (gpuMillis * 1_000_000));
        }
        return result;
    }
}
