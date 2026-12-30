package dev.voidcraft.diagnostics.profile;

import dev.voidcraft.contract.profile.TickSummary;
import java.util.Arrays;

/** Completed tick endpoints, excluding the partial interval at server start. Server thread only. */
public final class TickHistory {
    private static final int CAPACITY = 1201; // Include the predecessor for 1,200 completed intervals.
    private final boolean[] slow = new boolean[CAPACITY];
    private final long[] times = new long[CAPACITY];
    private final int[] work = new int[CAPACITY];
    private final int[] sorted = new int[CAPACITY];
    private int next;
    private int count;

    public void add(long now, long wallNanos) {
        times[next] = now;
        slow[next] = wallNanos > 50_000_000L;
        work[next] = micros(wallNanos);
        next = (next + 1) % CAPACITY;
        count = Math.min(CAPACITY, count + 1);
    }

    static int micros(long nanos) {
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0, nanos / 1000));
    }

    public void reset() {
        count = next = 0;
    }

    private int index(int age) {
        return (next + CAPACITY - 1 - age) % CAPACITY;
    }

    // Include the predecessor even across a stall longer than the entire requested window.
    private int intervals(int seconds) {
        int n = 0;
        while (n + 1 < count && times[index(0)] - times[index(n)] < seconds * 1_000_000_000L) {
            n++;
        }
        return n;
    }

    private double rate(int n) {
        long elapsed = times[index(0)] - times[index(n)];
        return elapsed > 0 ? n * 1e9 / elapsed : 0;
    }

    private int rank(int percent, int n) {
        return sorted[(percent * n + 99) / 100 - 1];
    }

    public TickSummary summary() {
        if (count == 0) {
            return new TickSummary(0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        }
        int span = intervals(60);
        int n = Math.min(1200, span + 1);
        if (times[index(0)] - times[index(n - 1)] > 60_000_000_000L) {
            n--;
        }
        int late = 0;
        for (int i = 0; i < n; i++) {
            sorted[i] = work[index(i)];
            if (slow[index(i)]) {
                late++;
            }
        }
        Arrays.sort(sorted, 0, n);
        return new TickSummary(rate(intervals(1)), rate(intervals(5)), rate(span), n, work[index(0)],
                rank(50, n), rank(95, n), rank(99, n), sorted[n - 1], late);
    }
}
