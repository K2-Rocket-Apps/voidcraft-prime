package dev.voidcraft.bootstrap.scenario;

import java.util.Arrays;

/**
 * What a run costs, measured on the server thread while it runs.
 *
 * <p>Three series, each a bounded ring of nanosecond samples: the scenario controller's own time per
 * engagement tick (the step machine, the monitors, the crews' seat renewals and their presses); its
 * time on the ticks that built the stage, which is one-off world work — surveying, laying pads,
 * assembling and fitting ships — and would otherwise hide the per-tick figure; and the whole server
 * tick as the server reports it. The first is what this framework adds; the second brackets vanilla,
 * the physics engine and every Voidcraft system together, so it is an upper bound on the systems
 * the scenario exercises and not a Voidcraft budget.
 */
public final class ScenarioMetrics {

    /** How many samples each series keeps: about fourteen minutes of ticks. */
    static final int CAPACITY = 16_384;

    private final long[] controller = new long[CAPACITY];
    private final long[] server = new long[CAPACITY];
    private final long[] staging = new long[CAPACITY];
    private int stagingCount;
    private long stagingMax;
    private int controllerCount;
    private int serverCount;
    private long controllerMax;
    private long serverMax;

    void controller(long nanos) {
        controller[controllerCount % CAPACITY] = nanos;
        controllerCount++;
        controllerMax = Math.max(controllerMax, nanos);
    }

    void staging(long nanos) {
        staging[stagingCount % CAPACITY] = nanos;
        stagingCount++;
        stagingMax = Math.max(stagingMax, nanos);
    }

    void server(long nanos) {
        server[serverCount % CAPACITY] = nanos;
        serverCount++;
        serverMax = Math.max(serverMax, nanos);
    }

    /** @return how many controller ticks were measured */
    public int controllerSamples() {
        return controllerCount;
    }

    /** @return a line: controller p50/p95/p99/max, then the server tick's */
    public String summary() {
        return "controller " + describe(controller, controllerCount, controllerMax)
                + "; staging " + describe(staging, stagingCount, stagingMax)
                + "; server tick " + describe(server, serverCount, serverMax);
    }

    /**
     * One percentile of the controller series.
     *
     * @param percentile 0..100
     * @return nanoseconds
     */
    public long controllerPercentile(double percentile) {
        return percentile(controller, controllerCount, percentile);
    }

    /**
     * One percentile of the server series.
     *
     * @param percentile 0..100
     * @return nanoseconds
     */
    public long serverPercentile(double percentile) {
        return percentile(server, serverCount, percentile);
    }

    private static String describe(long[] ring, int count, long max) {
        if (count == 0) {
            return "n=0";
        }
        return String.format(java.util.Locale.ROOT, "n=%d p50=%.3fms p95=%.3fms p99=%.3fms max=%.3fms",
                count, millis(percentile(ring, count, 50)), millis(percentile(ring, count, 95)),
                millis(percentile(ring, count, 99)), millis(max));
    }

    private static long percentile(long[] ring, int count, double percentile) {
        int n = Math.min(count, ring.length);
        if (n == 0) {
            return 0L;
        }
        long[] sorted = Arrays.copyOf(ring, n);
        Arrays.sort(sorted);
        int index = (int) Math.min(n - 1, Math.max(0, Math.ceil(percentile / 100.0 * n) - 1));
        return sorted[index];
    }

    private static double millis(long nanos) {
        return nanos / 1_000_000.0;
    }
}
