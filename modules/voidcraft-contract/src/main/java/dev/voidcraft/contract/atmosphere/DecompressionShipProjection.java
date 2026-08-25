package dev.voidcraft.contract.atmosphere;

import java.util.List;
import java.util.Objects;

/** Role-scoped decompression, bulkhead, alarm, and task state for one ship. */
public record DecompressionShipProjection(
        boolean available,
        long stateVersion,
        long topologyVersion,
        boolean degraded,
        String degradeReason,
        List<DecompressionSourceProjection> sources,
        List<BulkheadProjection> bulkheads,
        List<DamageControlTaskProjection> tasks,
        int affectedEntityCount,
        int omittedSourceCount,
        int omittedBulkheadCount,
        int omittedTaskCount,
        boolean workBudgetExhausted) {

    public static final int MAX_SOURCES = 32;
    public static final int MAX_BULKHEADS = 64;
    public static final int MAX_TASKS = 64;

    public DecompressionShipProjection {
        Objects.requireNonNull(degradeReason, "degradeReason");
        Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(bulkheads, "bulkheads");
        Objects.requireNonNull(tasks, "tasks");
        if (stateVersion < 0L || topologyVersion < 0L
                || affectedEntityCount < 0 || omittedSourceCount < 0
                || omittedBulkheadCount < 0 || omittedTaskCount < 0) {
            throw new IllegalArgumentException("projection versions and counters must not be negative");
        }
        sources = List.copyOf(sources);
        bulkheads = List.copyOf(bulkheads);
        tasks = List.copyOf(tasks);
        if (sources.size() > MAX_SOURCES
                || bulkheads.size() > MAX_BULKHEADS
                || tasks.size() > MAX_TASKS) {
            throw new IllegalArgumentException("projection row count exceeds its wire bound");
        }
        if (!available && (stateVersion != 0L || topologyVersion != 0L
                || degraded || !degradeReason.isEmpty()
                || !sources.isEmpty() || !bulkheads.isEmpty() || !tasks.isEmpty()
                || affectedEntityCount != 0
                || omittedSourceCount != 0 || omittedBulkheadCount != 0
                || omittedTaskCount != 0 || workBudgetExhausted)) {
            throw new IllegalArgumentException("an omitted projection cannot carry ship state");
        }
    }

    public static DecompressionShipProjection omitted() {
        return new DecompressionShipProjection(
                false, 0L, 0L, false, "", List.of(), List.of(), List.of(),
                0, 0, 0, 0, false);
    }

    public boolean alarmActive() {
        return available && !sources.isEmpty();
    }
}
