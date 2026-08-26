package dev.voidcraft.model.hazard;

import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Objects;

/** Immutable P6 view consumed by alerts, diagnostics, persistence, and replication. */
public record HazardShipView(
        ShipKey ship,
        TickStamp tick,
        long stateVersion,
        List<HazardState> hazards,
        List<DamageControlTask> tasks,
        boolean activeBudgetExhausted) {

    public HazardShipView {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(hazards, "hazards");
        Objects.requireNonNull(tasks, "tasks");
        if (stateVersion < 0L) {
            throw new IllegalArgumentException("state version must not be negative");
        }
        hazards = List.copyOf(hazards);
        tasks = List.copyOf(tasks);
    }
}
