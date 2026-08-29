package dev.voidcraft.bootstrap.cascade;

import java.util.Arrays;

/**
 * A sorted percentile view of one sample set, in the shape Issue #27's benchmarks print.
 *
 * <p>Shared by the instrument-mode cases in this package so that a figure labelled {@code p99} in
 * one evidence line means the same arithmetic as a figure labelled {@code p99} in another. The
 * quantile is picked from the sorted samples at a rounded {@code q * (n - 1)} index — the R-7
 * position rounded to a real sample rather than interpolated between two — which is what makes
 * {@code max} and {@code p99} coincide on a small sample set instead of disagreeing by an
 * interpolation nobody chose.
 *
 * @param p50 the median sample
 * @param p95 the 95th percentile sample
 * @param p99 the 99th percentile sample
 * @param max the largest sample
 */
record CascadePercentiles(long p50, long p95, long p99, long max) {

    /**
     * Percentiles of a sample set, which is copied before sorting so the caller keeps its order.
     *
     * @param samples at least one sample
     * @return the percentiles
     * @throws IllegalArgumentException when there are no samples, because every percentile of an
     *     empty set would otherwise have to be reported as a zero that looks like a measurement
     */
    static CascadePercentiles of(long[] samples) {
        if (samples.length == 0) {
            throw new IllegalArgumentException("percentiles need at least one sample");
        }
        long[] sorted = Arrays.copyOf(samples, samples.length);
        Arrays.sort(sorted);
        return new CascadePercentiles(
                at(sorted, 0.50), at(sorted, 0.95), at(sorted, 0.99), sorted[sorted.length - 1]);
    }

    private static long at(long[] sorted, double quantile) {
        int index = (int) Math.min(sorted.length - 1L, Math.round(quantile * (sorted.length - 1)));
        return sorted[index];
    }
}
