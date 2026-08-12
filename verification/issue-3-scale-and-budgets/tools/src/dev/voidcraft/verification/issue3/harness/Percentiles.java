package dev.voidcraft.verification.issue3.harness;

import java.util.Arrays;

/**
 * Exact nearest-rank percentiles.
 *
 * <p>The definition matters because a budget is written against it. Nearest rank
 * with {@code ceil(p/100 * n)} always returns an observed sample, never an
 * interpolated value that no tick actually took, and p100 is the maximum. The
 * scenarios check it against hand-computed answers, including the ties and
 * single-sample cases where percentile implementations usually disagree.</p>
 */
public final class Percentiles {

    private Percentiles() {
    }

    /** Nearest-rank percentile of {@code samples}; the array is sorted in place. */
    public static long nearestRank(long[] samples, double percentile) {
        if (samples.length == 0) {
            throw new IllegalArgumentException("no samples");
        }
        if (percentile < 0 || percentile > 100) {
            throw new IllegalArgumentException("percentile out of range: " + percentile);
        }
        Arrays.sort(samples);
        int rank = (int) Math.ceil(percentile / 100.0 * samples.length);
        rank = Math.max(1, Math.min(rank, samples.length));
        return samples[rank - 1];
    }

    /** Relative difference between two values as a percentage of {@code reference}. */
    public static double relativeErrorPct(double value, double reference) {
        if (reference == 0) {
            return value == 0 ? 0 : Double.POSITIVE_INFINITY;
        }
        return Math.abs(value - reference) / Math.abs(reference) * 100.0;
    }
}
