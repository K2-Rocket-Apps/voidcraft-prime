package dev.voidcraft.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0083: the harness reads the exterior pass's min, p50 and p95 from the renderer's own samples. */
class ViewscreenPassTimingsTest {

    @Test
    @DisplayName("min, p50, p95 and max come from the recent samples; the mean from every pass")
    void percentiles() {
        ViewscreenPassTimings timings = new ViewscreenPassTimings();
        assertEquals(0, timings.summary().samples());
        for (int ms = 1; ms <= 100; ms++) {
            timings.record(ms * 1_000_000L);
        }
        ViewscreenPassTimings.Summary summary = timings.summary();
        assertEquals(100, summary.samples());
        assertEquals(100L, summary.passes());
        assertEquals(1.0, summary.minMs(), 1e-9);
        assertEquals(50.0, summary.p50Ms(), 1e-9);
        assertEquals(95.0, summary.p95Ms(), 1e-9);
        assertEquals(100.0, summary.maxMs(), 1e-9);
        assertEquals(50.5, summary.meanMs(), 1e-9);
        assertTrue(summary.line().contains("p95=95.00"), summary.line());
    }

    @Test
    @DisplayName("only the last 512 passes are kept, so a long run's early passes fall out of the spread")
    void aBoundedWindow() {
        ViewscreenPassTimings timings = new ViewscreenPassTimings();
        for (int pass = 0; pass < 1_000; pass++) {
            timings.record(pass < 488 ? 50_000_000L : 1_000_000L);
        }
        ViewscreenPassTimings.Summary summary = timings.summary();
        assertEquals(ViewscreenPassTimings.CAPACITY, summary.samples());
        assertEquals(1_000L, summary.passes());
        assertEquals(1.0, summary.p95Ms(), 1e-9, "the 512 kept are the last, all 1 ms");
        timings.clear();
        assertEquals(0L, timings.passes());
    }
}
