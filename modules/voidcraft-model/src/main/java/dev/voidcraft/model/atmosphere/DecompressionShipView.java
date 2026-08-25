package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Objects;

/** Immutable P6 outcome for effects, alarms, diagnostics, task hooks, and replication. */
public record DecompressionShipView(
        ShipKey ship,
        TickStamp tick,
        long topologyVersion,
        long stateVersion,
        DecompressionDegradeReason degrade,
        List<DecompressionSource> sources,
        List<DecompressionEntityEffect> entityEffects,
        List<BulkheadStatus> bulkheads,
        List<DamageControlTask> tasks,
        int candidatesExamined,
        boolean sourceBudgetExhausted,
        boolean entityBudgetExhausted,
        boolean bulkheadBudgetExhausted) {

    public DecompressionShipView {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(degrade, "degrade");
        Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(entityEffects, "entityEffects");
        Objects.requireNonNull(bulkheads, "bulkheads");
        Objects.requireNonNull(tasks, "tasks");
        if (topologyVersion < 0L || stateVersion < 0L || candidatesExamined < 0) {
            throw new IllegalArgumentException("versions and counters must not be negative");
        }
        sources = List.copyOf(sources);
        entityEffects = List.copyOf(entityEffects);
        bulkheads = List.copyOf(bulkheads);
        tasks = List.copyOf(tasks);
    }

    /** Whether at least one material decompression source is active. */
    public boolean alarmActive() {
        return !sources.isEmpty();
    }
}
