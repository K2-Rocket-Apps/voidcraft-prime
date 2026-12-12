package dev.voidcraft.bootstrap.drone;

import java.util.Arrays;
import java.util.Locale;

/** Developer measurement of all installed drives on one ship. Times from the same tick are summed before sampling. */
final class DroneBayTiming {
    private static final int WINDOW = 1200;
    private final long[] nanos = new long[WINDOW];
    private final int[] active = new int[WINDOW];
    private final long[] busyIds = new long[dev.voidcraft.model.drone.DroneFleetSnapshot.MAX_BAYS];
    private long sampleTick = -1;
    private long duration;
    private int busy;
    private int index;
    private int count;

    void record(long tick, long id, boolean moving, long elapsed) {
        if (sampleTick != tick) {
            if (sampleTick >= 0) {
                nanos[index] = duration;
                active[index] = busy;
                index = (index + 1) % WINDOW;
                count = Math.min(WINDOW, count + 1);
            }
            sampleTick = tick;
            duration = 0L;
            busy = 0;
        }
        duration += elapsed;
        if (moving && busy < busyIds.length) {
            for (int i = 0; i < busy; i++) {
                if (busyIds[i] == id) {
                    return;
                }
            }
            busyIds[busy++] = id;
        }
    }

    String report() {
        if (count == 0) {
            return "bay drive awaiting a completed ship tick";
        }
        var sorted = Arrays.copyOf(nanos, count);
        Arrays.sort(sorted);
        int peak = 0;
        for (int i = 0; i < count; i++) {
            peak = Math.max(peak, active[i]);
        }
        return String.format(Locale.ROOT,
                "bay drive ticks=%d window=%d peakActive=%d p50Us=%.2f p95Us=%.2f p99Us=%.2f maxUs=%.2f",
                count, WINDOW, peak, percentile(sorted, .50), percentile(sorted, .95), percentile(sorted, .99),
                sorted[count - 1] / 1000.0);
    }

    private static double percentile(long[] sorted, double quantile) {
        return sorted[(int) Math.ceil(sorted.length * quantile) - 1] / 1000.0;
    }
}
