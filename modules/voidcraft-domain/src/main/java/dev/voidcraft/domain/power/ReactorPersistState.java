package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.ReactorState;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Map;
import java.util.Objects;

/**
 * The durable Issue #17 state of one ship: reactor stocks, breaker stress, and unprotected
 * overload counters.
 *
 * <p>Derived views, queued trips, and per-tick flows rebuild from these stocks and the published
 * view (ADR-0017 D8). Persisting stress means a ship saved mid-fault reloads mid-fault rather
 * than with a freshly forgiven trunk.
 *
 * @param ship the ship
 * @param reactors per-reactor state, keyed by generator node
 * @param breakerStress accumulated stress per breaker node
 * @param unprotectedTicks consecutive overloaded ticks per network id
 */
public record ReactorPersistState(
        ShipKey ship,
        Map<PowerNodeId, ReactorState> reactors,
        Map<PowerNodeId, Integer> breakerStress,
        Map<Long, Integer> unprotectedTicks) {

    public ReactorPersistState {
        Objects.requireNonNull(ship, "ship");
        reactors = Map.copyOf(Objects.requireNonNull(reactors, "reactors"));
        breakerStress = Map.copyOf(Objects.requireNonNull(breakerStress, "breakerStress"));
        unprotectedTicks = Map.copyOf(Objects.requireNonNull(unprotectedTicks, "unprotectedTicks"));
    }
}
