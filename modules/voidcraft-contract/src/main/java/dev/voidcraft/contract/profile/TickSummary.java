package dev.voidcraft.contract.profile;

/** Actual completed-tick rates and server wall times, in microseconds. */
public record TickSummary(double one, double five, double minute, int samples, int latest,
        int p50, int p95, int p99, int max, int late) {
    public TickSummary {
        if (!valid(one) || !valid(five) || !valid(minute) || samples < 0 || samples > 1200
                || late < 0 || late > samples || latest < 0 || latest > max || p50 < 0
                || p50 > p95 || p95 > p99 || p99 > max) {
            throw new IllegalArgumentException("invalid tick summary");
        }
    }

    private static boolean valid(double rate) {
        return Double.isFinite(rate) && rate >= 0;
    }
}
