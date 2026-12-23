package dev.voidcraft.bootstrap.match;

import java.util.Locale;
import java.util.function.Supplier;

/** Counts a run of whole server ticks and keeps the worst of them, with when it was and what was going on (#473). */
final class TickCosts {

    private int count;
    private ServerTickCost worst;
    private long worstTick;
    private String worstDuring = "";

    /**
     * @param cost what the tick cost
     * @param tick the simulation tick it was, as the match's transition lines number them
     * @param during what the match was doing, asked for only when this is the worst tick yet
     */
    void add(ServerTickCost cost, long tick, Supplier<String> during) {
        count++;
        if (worst == null || cost.wallNanos() > worst.wallNanos()) {
            worst = cost;
            worstTick = tick;
            worstDuring = during.get();
        }
    }

    int count() {
        return count;
    }

    long worstNanos() {
        return worst == null ? 0L : worst.wallNanos();
    }

    /** @return the worst tick in one phrase, or {@code none} when there was no tick */
    String describeWorst() {
        if (worst == null) {
            return "none";
        }
        String cpu = worst.cpuNanos() < 0 ? "unknown" : milliseconds(worst.cpuNanos());
        return "max=" + milliseconds(worst.wallNanos()) + " at tick " + worstTick + " " + worstDuring
                + " (server thread " + cpu + ", garbage collection " + worst.gcMillis() + "ms)";
    }

    static String milliseconds(long nanos) {
        return String.format(Locale.ROOT, "%.3fms", nanos / 1e6);
    }
}
