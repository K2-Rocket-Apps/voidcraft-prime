package dev.voidcraft.bootstrap.space;

import java.util.Arrays;
import java.util.Locale;

/**
 * The most recent tick-time samples, in nanoseconds, in a fixed ring (ADR-0109 D12): what {@code space stats} reads its
 * percentiles from. Owned by the server thread, which records and reads it; it is not thread-safe.
 */
final class TickTimeWindow {

    private final long[] samples;
    private int count;
    private int next;

    /** @param capacity how many of the most recent samples are kept, at least one */
    TickTimeWindow(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1: " + capacity);
        }
        samples = new long[capacity];
    }

    /** Keeps one more sample, dropping the oldest once the ring is full. */
    void record(long nanos) {
        samples[next] = nanos;
        next = (next + 1) % samples.length;
        count = Math.min(count + 1, samples.length);
    }

    /** Forgets every sample. */
    void reset() {
        Arrays.fill(samples, 0L);
        count = 0;
        next = 0;
    }

    /** @return how many samples are held, at most the capacity */
    int size() {
        return count;
    }

    /** @return the samples held, smallest first */
    long[] sorted() {
        long[] copy = Arrays.copyOf(samples, count);
        Arrays.sort(copy);
        return copy;
    }

    /**
     * Nearest-rank percentile of a sorted array: the smallest value at least as large as the given share of them.
     *
     * @param sorted the samples, smallest first
     * @param share between 0 and 1; 1 is the largest
     * @return the percentile, or 0 for no samples
     */
    static long percentile(long[] sorted, double share) {
        if (sorted.length == 0) {
            return 0L;
        }
        int index = (int) Math.ceil(share * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(sorted.length - 1, index))];
    }

    /**
     * The {@code space stats} line for the whole tick.
     *
     * @param sorted the samples, smallest first
     * @return {@code server whole tick: samples=<n> p50Ms=.. p95Ms=.. maxMs=.. over50Ms=<n>} and a note
     */
    static String wholeTickLine(long[] sorted) {
        return String.format(Locale.ROOT,
                "server whole tick: samples=%d p50Ms=%.2f p95Ms=%.2f maxMs=%.2f over50Ms=%d "
                        + "(vanilla's tally above ends before Voidcraft's end-of-tick work; this one includes it)",
                sorted.length, percentile(sorted, 0.50) / 1.0e6, percentile(sorted, 0.95) / 1.0e6,
                percentile(sorted, 1.0) / 1.0e6, countAbove(sorted, 50_000_000L));
    }

    /** @return how many of the sorted samples are strictly larger than the limit */
    static int countAbove(long[] sorted, long limitNanos) {
        int first = 0;
        int last = sorted.length;
        while (first < last) {
            int middle = (first + last) >>> 1;
            if (sorted[middle] > limitNanos) {
                last = middle;
            } else {
                first = middle + 1;
            }
        }
        return sorted.length - first;
    }
}
