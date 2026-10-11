package dev.voidcraft.bootstrap.space;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The ring {@code space stats} reads its tick-time percentiles from. */
class TickTimeWindowTest {

    @Test
    @DisplayName("a window with nothing in it says zero, never fails")
    void empty() {
        TickTimeWindow window = new TickTimeWindow(4);
        assertEquals(0, window.size());
        assertEquals(0L, TickTimeWindow.percentile(window.sorted(), 0.95));
        assertEquals(0, TickTimeWindow.countAbove(window.sorted(), 0L));
    }

    @Test
    @DisplayName("percentiles are nearest-rank over the sorted samples: the median, the 95th and the largest")
    void percentiles() {
        TickTimeWindow window = new TickTimeWindow(100);
        for (long value = 100; value >= 1; value--) {
            window.record(value);
        }
        long[] sorted = window.sorted();
        assertEquals(100, sorted.length);
        assertEquals(1L, sorted[0]);
        assertEquals(50L, TickTimeWindow.percentile(sorted, 0.50));
        assertEquals(95L, TickTimeWindow.percentile(sorted, 0.95));
        assertEquals(100L, TickTimeWindow.percentile(sorted, 1.0));
        assertEquals(1L, TickTimeWindow.percentile(sorted, 0.0));
    }

    @Test
    @DisplayName("once full, the ring forgets the oldest sample first")
    void forgetsTheOldest() {
        TickTimeWindow window = new TickTimeWindow(3);
        for (long value = 1; value <= 5; value++) {
            window.record(value);
        }
        assertEquals(3, window.size());
        assertArrayEquals(new long[] {3L, 4L, 5L}, window.sorted());
    }

    @Test
    @DisplayName("a reset forgets everything, and the ring fills again from the start")
    void reset() {
        TickTimeWindow window = new TickTimeWindow(3);
        window.record(9L);
        window.record(8L);
        window.reset();
        assertEquals(0, window.size());
        window.record(7L);
        assertArrayEquals(new long[] {7L}, window.sorted());
    }

    @Test
    @DisplayName("samples over a limit are counted strictly: one equal to it is not over")
    void countAbove() {
        TickTimeWindow window = new TickTimeWindow(8);
        for (long value : new long[] {10L, 50L, 50L, 51L, 70L, 5L}) {
            window.record(value);
        }
        long[] sorted = window.sorted();
        assertEquals(2, TickTimeWindow.countAbove(sorted, 50L));
        assertEquals(6, TickTimeWindow.countAbove(sorted, 0L));
        assertEquals(0, TickTimeWindow.countAbove(sorted, 70L));
    }

    @Test
    @DisplayName("the whole-tick line says the samples, the percentiles in ms and how many ticks went over 50 ms")
    void line() {
        TickTimeWindow window = new TickTimeWindow(8);
        for (long millis : new long[] {4L, 5L, 6L, 40L, 51L, 120L}) {
            window.record(millis * 1_000_000L);
        }
        assertEquals("server whole tick: samples=6 p50Ms=6.00 p95Ms=120.00 maxMs=120.00 over50Ms=2 "
                + "(vanilla's tally above ends before Voidcraft's end-of-tick work; this one includes it)",
                TickTimeWindow.wholeTickLine(window.sorted()));
        assertEquals("server whole tick: samples=0 p50Ms=0.00 p95Ms=0.00 maxMs=0.00 over50Ms=0 "
                + "(vanilla's tally above ends before Voidcraft's end-of-tick work; this one includes it)",
                TickTimeWindow.wholeTickLine(new TickTimeWindow(1).sorted()));
    }

    @Test
    @DisplayName("a window must hold at least one sample")
    void capacity() {
        assertThrows(IllegalArgumentException.class, () -> new TickTimeWindow(0));
    }
}
