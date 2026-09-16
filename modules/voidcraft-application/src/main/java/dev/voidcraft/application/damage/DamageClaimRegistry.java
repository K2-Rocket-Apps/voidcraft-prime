package dev.voidcraft.application.damage;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Atomic server-owned claim snapshot; a reload cannot expose half a policy. */
public final class DamageClaimRegistry {

    private volatile State state = new State(false, Map.of());

    public boolean configured() {
        return state.configured();
    }

    public Optional<DamageClaim> claimOf(ShipKey ship) {
        return Optional.ofNullable(state.claims().get(Objects.requireNonNull(ship, "ship")));
    }

    /** Read one immutable snapshot for an entire protection decision. */
    public Snapshot snapshot() {
        State current = state;
        return new Snapshot(current.configured(), current.claims());
    }

    public void replace(Map<ShipKey, DamageClaim> next) {
        state = new State(true, Map.copyOf(Objects.requireNonNull(next, "next")));
    }

    public void disable() {
        state = new State(false, Map.of());
    }

    private record State(boolean configured, Map<ShipKey, DamageClaim> claims) {
    }

    public record Snapshot(boolean configured, Map<ShipKey, DamageClaim> claims) {
    }
}
