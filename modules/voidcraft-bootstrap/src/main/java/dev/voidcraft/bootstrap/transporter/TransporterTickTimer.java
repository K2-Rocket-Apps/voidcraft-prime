package dev.voidcraft.bootstrap.transporter;

import java.util.Arrays;
import java.util.Locale;

/**
 * What the transporter's own server work costs each tick (plan section 20.1, ADR-0152 Amendment 11), measured
 * live: the P3 demand, P6 step, P7 resolve and P8 commit calls of every ship, summed into one figure a tick, kept for
 * the last {@link #WINDOW} ticks. It is what {@code /voidcraftdev transporter stats} reports and
 * {@code scripts/transporter-load-measure.sh} reads. It is those four phases' calls and nothing else: the console views
 * and projections, the command ingest and the work after P8 (recalls, brig fields, warnings, site walks, personnel
 * sensing, appearance shells, saves) are not in it.
 *
 * <p>The cost of measuring is two {@link System#nanoTime()} reads around each call, on the server thread; it holds
 * no per-ship state and allocates nothing after construction. Not thread-safe: the server thread alone writes and
 * reads it.
 */
public final class TransporterTickTimer {

    /** Ticks kept: one minute at 20 ticks a second. */
    public static final int WINDOW = 1200;

    private final long[] tickNanos = new long[WINDOW];
    private int next;
    private int filled;
    private long current;
    private long ticks;
    private long overBudget;

    /** Nanoseconds spent in one transporter call this tick. */
    public void add(long nanos) {
        current += Math.max(0L, nanos);
    }

    /** Closes this tick's sum into the window; called once a tick after the last transporter phase. */
    public void endTick() {
        tickNanos[next] = current;
        next = (next + 1) % WINDOW;
        filled = Math.min(WINDOW, filled + 1);
        ticks++;
        if (current > 2_000_000L) {
            overBudget++;
        }
        current = 0L;
    }

    /** Forgets every tick measured so far, so a measurement window starts clean. */
    public void reset() {
        Arrays.fill(tickNanos, 0L);
        next = 0;
        filled = 0;
        current = 0L;
        ticks = 0L;
        overBudget = 0L;
    }

    /** One line: ticks in the window, then mean, p50, p95, p99 and max in milliseconds. */
    public String line() {
        if (filled == 0) {
            return "transporter tick: no ticks measured yet";
        }
        long[] sorted = new long[filled];
        for (int i = 0; i < filled; i++) {
            sorted[i] = tickNanos[(next - filled + i + WINDOW) % WINDOW];
        }
        long total = 0L;
        for (long value : sorted) {
            total += value;
        }
        Arrays.sort(sorted);
        return String.format(Locale.ROOT,
                "transporter tick: window=%d ticks mean=%.4f p50=%.4f p95=%.4f p99=%.4f max=%.4f ms"
                        + " over2ms=%d of %d since reset", filled, total / (double) filled / 1e6,
                at(sorted, 0.50) / 1e6, at(sorted, 0.95) / 1e6, at(sorted, 0.99) / 1e6, sorted[filled - 1] / 1e6,
                overBudget, ticks);
    }

    private static long at(long[] sorted, double quantile) {
        int index = (int) Math.ceil(quantile * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(sorted.length - 1, index))];
    }
}
