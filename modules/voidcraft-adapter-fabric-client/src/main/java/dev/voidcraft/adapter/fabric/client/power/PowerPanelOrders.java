package dev.voidcraft.adapter.fabric.client.power;

import dev.voidcraft.contract.power.PowerPanelReport;
import dev.voidcraft.contract.power.PowerPanelReport.Breaker;
import dev.voidcraft.model.space.BlockCell;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Which panel orders may be sent now. An order is sent once and then waits for its answer: a breaker's until the
 * report shows it moved, is gone or took another cell, the lock's until the report shows it off; either for at most
 * {@link #ANSWER_MILLIS}, after which the server is taken to have refused it. Nothing is sent from a stale report.
 */
final class PowerPanelOrders {
    /** How long an order waits for the report to answer it: two periodic reports and the one a change sends. */
    static final long ANSWER_MILLIS = 1_000;

    private record Waiting(BlockCell cell, boolean closed, long sentMillis) {}

    private final Map<Integer, Waiting> breakers = new HashMap<>();
    private long lockSentMillis = Long.MIN_VALUE;

    /** Forgets every order, as when another console's report arrives. */
    void clear() {
        breakers.clear();
        lockSentMillis = Long.MIN_VALUE;
    }

    /**
     * Drops the orders a new report has answered.
     *
     * @param report the report just received
     */
    void answered(PowerPanelReport report) {
        breakers.entrySet().removeIf(entry -> find(report, entry.getKey(), entry.getValue().cell())
                .map(breaker -> breaker.closed() == entry.getValue().closed())
                .orElse(true));
        if (!report.lock().on() || report.lock().offOrdered()) {
            lockSentMillis = Long.MIN_VALUE;
        }
    }

    /**
     * @param report the report the press was made on, if any
     * @param stale whether that report is stale
     * @param number the breaker's number as shown
     * @param cell its cell as shown
     * @param now the wall clock
     * @return the breaker to order, empty when nothing may be sent
     */
    Optional<Breaker> breaker(Optional<PowerPanelReport> report, boolean stale, int number, BlockCell cell,
            long now) {
        Objects.requireNonNull(cell, "cell");
        if (stale || report.isEmpty() || waiting(number, now)) {
            return Optional.empty();
        }
        Optional<Breaker> breaker = find(report.get(), number, cell);
        breaker.ifPresent(shown -> breakers.put(number, new Waiting(cell, !shown.closed(), now)));
        return breaker;
    }

    /**
     * @param report the report the press was made on, if any
     * @param stale whether that report is stale
     * @param now the wall clock
     * @return whether the lock order may be sent; true records it as sent
     */
    boolean lock(Optional<PowerPanelReport> report, boolean stale, long now) {
        if (stale || report.isEmpty() || !report.get().lock().on() || report.get().lock().offOrdered()
                || lockWaiting(now)) {
            return false;
        }
        lockSentMillis = now;
        return true;
    }

    /**
     * @param number a breaker's number
     * @param now the wall clock
     * @return whether an order for it is waiting for its answer
     */
    boolean waiting(int number, long now) {
        Waiting waiting = breakers.get(number);
        if (waiting != null && now - waiting.sentMillis() >= ANSWER_MILLIS) {
            breakers.remove(number);
            return false;
        }
        return waiting != null;
    }

    /**
     * @param now the wall clock
     * @return whether the lock order is waiting for its answer
     */
    boolean lockWaiting(long now) {
        if (lockSentMillis != Long.MIN_VALUE && now - lockSentMillis >= ANSWER_MILLIS) {
            lockSentMillis = Long.MIN_VALUE;
        }
        return lockSentMillis != Long.MIN_VALUE;
    }

    private static Optional<Breaker> find(PowerPanelReport report, int number, BlockCell cell) {
        return report.breakers().stream().filter(b -> b.number() == number && b.cell().equals(cell)).findFirst();
    }
}
