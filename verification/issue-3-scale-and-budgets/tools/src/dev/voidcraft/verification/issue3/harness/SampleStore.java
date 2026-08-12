package dev.voidcraft.verification.issue3.harness;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Bounded retention for per-tick timing samples.
 *
 * <p>A twenty-four hour release soak is 1,728,000 ticks. Keeping every raw
 * sample would make the archived artifact grow with run length, which is the
 * same unbounded-growth mistake the budgets exist to prevent, so this store has
 * three parts and each has a declared bound:</p>
 *
 * <ul>
 *   <li>a <b>raw buffer</b> capped at the specification's {@code raw-sample-max};
 *       once full it stops growing and the exact percentiles it can answer are
 *       no longer available, which is stated rather than papered over;</li>
 *   <li>a <b>log-spaced histogram</b> that answers percentiles for any run
 *       length at a bounded relative error, and counts underflow and overflow so
 *       a run outside the configured range is visible instead of silently
 *       clamped;</li>
 *   <li>a <b>reservoir</b> of fixed size that is the archived raw artifact. It
 *       draws from a seeded generator, so the same sample stream always yields
 *       the same reservoir and the artifact is reproducible.</li>
 * </ul>
 */
public final class SampleStore {

    private final int rawMax;
    private final int reservoirSize;
    private final double histogramMinUs;
    private final double histogramMaxUs;
    private final int bucketCount;
    private final double logMin;
    private final double logScale;

    private final long[] raw;
    private int rawCount;
    private boolean rawTruncated;

    private final long[] buckets;
    private long underflow;
    private long overflow;

    private final long[] reservoir;
    private int reservoirCount;
    private final SplitMix64 reservoirRandom;

    private long count;
    private long sum;
    private long minimum = Long.MAX_VALUE;
    private long maximum = Long.MIN_VALUE;

    public SampleStore(int rawMax, int reservoirSize, double histogramMinUs, double histogramMaxUs,
                       int bucketCount, long reservoirSeed) {
        if (rawMax <= 0 || reservoirSize <= 0 || bucketCount <= 1
                || !(histogramMinUs > 0) || !(histogramMaxUs > histogramMinUs)) {
            throw new IllegalArgumentException("sample store bounds must be positive and ordered");
        }
        this.rawMax = rawMax;
        this.reservoirSize = reservoirSize;
        this.histogramMinUs = histogramMinUs;
        this.histogramMaxUs = histogramMaxUs;
        this.bucketCount = bucketCount;
        this.logMin = Math.log(histogramMinUs);
        this.logScale = (bucketCount - 1) / (Math.log(histogramMaxUs) - logMin);
        this.raw = new long[rawMax];
        this.buckets = new long[bucketCount];
        this.reservoir = new long[reservoirSize];
        this.reservoirRandom = new SplitMix64(reservoirSeed);
    }

    /** Records one sample in nanoseconds. */
    public void record(long nanos) {
        count++;
        sum += nanos;
        minimum = Math.min(minimum, nanos);
        maximum = Math.max(maximum, nanos);

        if (rawCount < rawMax) {
            raw[rawCount++] = nanos;
        } else {
            rawTruncated = true;
        }

        double micros = nanos / 1000.0;
        if (micros < histogramMinUs) {
            underflow++;
        } else if (micros > histogramMaxUs) {
            overflow++;
        } else {
            int bucket = (int) Math.round((Math.log(micros) - logMin) * logScale);
            buckets[Math.min(Math.max(bucket, 0), bucketCount - 1)]++;
        }

        if (reservoirCount < reservoirSize) {
            reservoir[reservoirCount++] = nanos;
        } else {
            long slot = Math.floorMod(reservoirRandom.nextLong(), count);
            if (slot < reservoirSize) {
                reservoir[(int) slot] = nanos;
            }
        }
    }

    public long count() {
        return count;
    }

    public double meanNanos() {
        return count == 0 ? 0 : (double) sum / count;
    }

    public long minimumNanos() {
        return count == 0 ? 0 : minimum;
    }

    public long maximumNanos() {
        return count == 0 ? 0 : maximum;
    }

    public boolean rawTruncated() {
        return rawTruncated;
    }

    public int rawCount() {
        return rawCount;
    }

    public long histogramUnderflow() {
        return underflow;
    }

    public long histogramOverflow() {
        return overflow;
    }

    public int reservoirCount() {
        return reservoirCount;
    }

    public List<Long> reservoirSamples() {
        List<Long> samples = new ArrayList<>(reservoirCount);
        for (int index = 0; index < reservoirCount; index++) {
            samples.add(reservoir[index]);
        }
        return samples;
    }

    /** Exact nearest-rank percentile over the raw buffer; only valid when the buffer did not truncate. */
    public long exactPercentileNanos(double percentile) {
        if (rawTruncated) {
            throw new IllegalStateException("the raw buffer truncated; no exact percentile is available");
        }
        return Percentiles.nearestRank(Arrays.copyOf(raw, rawCount), percentile);
    }

    /** Percentile answered from the bounded histogram, available at any run length. */
    public long histogramPercentileNanos(double percentile) {
        long total = 0;
        for (long bucket : buckets) {
            total += bucket;
        }
        total += underflow + overflow;
        if (total == 0) {
            return 0;
        }
        long rank = (long) Math.ceil(percentile / 100.0 * total);
        rank = Math.max(1, Math.min(rank, total));
        long seen = underflow;
        if (rank <= seen) {
            return (long) (histogramMinUs * 1000.0);
        }
        for (int index = 0; index < bucketCount; index++) {
            seen += buckets[index];
            if (rank <= seen) {
                double micros = Math.exp(logMin + index / logScale);
                return Math.round(micros * 1000.0);
            }
        }
        return (long) (histogramMaxUs * 1000.0);
    }
}
