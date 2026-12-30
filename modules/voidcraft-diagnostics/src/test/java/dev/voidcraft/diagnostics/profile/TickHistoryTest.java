package dev.voidcraft.diagnostics.profile;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class TickHistoryTest {
    private final TickHistory history = new TickHistory();

    @Test
    void throughputCountsCompletedIntervalsRatherThanInvertingWorkTime() {
        assertEquals(0, history.summary().samples());
        history.add(0, 5_000_000);
        assertEquals(0, history.summary().one());
        for (int i = 1; i <= 20; i++) {
            history.add(i * 50_000_000L, 5_000_000);
        }
        var result = history.summary();
        assertEquals(20, result.one(), .001);
        assertEquals(5_000, result.p95());
        assertEquals(5_000, result.latest());
        history.add(4_000_000_000L, 3_000_000_000L);
        assertEquals(1. / 3, history.summary().one(), .001);
        assertEquals(21. / 4, history.summary().five(), .001);
        assertEquals(1, history.summary().late());
        assertEquals(3_000_000, history.summary().p99());
    }

    @Test
    void boundedRingAndMonotonicWrap() {
        for (int i = 0; i < 1600; i++) {
            history.add(Long.MAX_VALUE - 200_000_000L + i * 100_000_000L, 72_000_000);
        }
        var result = history.summary();
        assertEquals(601, result.samples());
        assertEquals(10, result.minute(), .0001);
        assertEquals(601, result.late());
        assertEquals(72000, result.max());
        history.reset();
        assertEquals(0, history.summary().samples());
    }

    @Test
    void fullMinuteKeepsATpsPredecessorButDropsExpiredMsptSamples() {
        history.add(0, 500_000_000);
        for (int i = 1; i <= 1200; i++) {
            history.add((i + 1L) * 50_000_000L, 50_000_001);
        }
        assertEquals(1200 / 60.05, history.summary().minute(), .00001);
        assertEquals(1200, history.summary().late());
        history.add(125_000_000_000L, 1000);
        assertEquals(1, history.summary().max());
        assertEquals(1, history.summary().samples());
    }
}
