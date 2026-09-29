package dev.voidcraft.client.viewscreen;

import java.util.Arrays;

/**
 * What the exterior passes have cost, kept as the last {@value #CAPACITY} samples (ADR-0083).
 *
 * <p>The renderer records one sample per secondary world pass — the wall-clock time from entering the
 * pass to finishing its overlay — and a capture harness reads the summary. Recording is allocation-free;
 * only {@link #summary()} copies and sorts, and nothing in the game calls it per frame. Render thread
 * only.
 */
public final class ViewscreenPassTimings {

    /** How many recent samples are kept. */
    public static final int CAPACITY = 512;

    private final long[] samples = new long[CAPACITY];
    private int next;
    private int size;
    private long total;
    private long passes;

    /**
     * Records one pass.
     *
     * @param nanos how long it took
     */
    public void record(long nanos) {
        samples[next] = Math.max(0L, nanos);
        next = (next + 1) % CAPACITY;
        size = Math.min(CAPACITY, size + 1);
        total += Math.max(0L, nanos);
        passes++;
    }

    /** Forgets every sample. */
    public void clear() {
        next = 0;
        size = 0;
        total = 0L;
        passes = 0L;
    }

    /** @return how many passes have been recorded since the last clear */
    public long passes() {
        return passes;
    }

    /**
     * The recent samples' spread.
     *
     * @return the summary; all zero when nothing has been recorded
     */
    public Summary summary() {
        if (size == 0) {
            return new Summary(0, 0L, 0.0, 0.0, 0.0, 0.0, 0.0);
        }
        long[] sorted = Arrays.copyOf(samples, size);
        Arrays.sort(sorted);
        return new Summary(size, passes, millis(sorted[0]), millis(percentile(sorted, 0.50)),
                millis(percentile(sorted, 0.95)), millis(sorted[size - 1]), millis(total) / passes);
    }

    private static long percentile(long[] sorted, double quantile) {
        int index = (int) Math.ceil(quantile * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(sorted.length - 1, index))];
    }

    private static double millis(long nanos) {
        return nanos / 1_000_000.0;
    }

    /**
     * The spread of the recent passes.
     *
     * @param samples how many recent passes it covers
     * @param passes how many passes since the last clear
     * @param minMs the quickest
     * @param p50Ms the median
     * @param p95Ms the 95th percentile
     * @param maxMs the slowest
     * @param meanMs the mean over every pass since the last clear
     */
    public record Summary(int samples, long passes, double minMs, double p50Ms, double p95Ms, double maxMs,
            double meanMs) {

        /** @return one log line: {@code passes=… min=… p50=… p95=… max=… ms} */
        public String line() {
            return String.format(java.util.Locale.ROOT, "passes=%d samples=%d min=%.2f p50=%.2f p95=%.2f max=%.2f"
                    + " mean=%.2f ms", passes, samples, minMs, p50Ms, p95Ms, maxMs, meanMs);
        }
    }
}
