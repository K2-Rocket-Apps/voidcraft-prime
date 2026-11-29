package dev.voidcraft.application.damage;

import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.ship.ShipHandle;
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

    /** Existing actor grants confer weapon authority. Collision grants require the C3 policy. */
    public ProtectionVerdict evaluateContact(ShipHandle target, DamageProvenance provenance) {
        Objects.requireNonNull(target, "target");
        var source = provenance.contact();
        if (source.isEmpty() || source.orElseThrow().otherShip().map(ShipHandle::ship)
                .filter(target.ship()::equals).isPresent()) {
            return ProtectionVerdict.deny("COLLISION_SOURCE_INVALID");
        }
        if (claimOf(target.ship()).isPresent()) {
            return ProtectionVerdict.deny("COLLISION_CLAIM_PROTECTED");
        }
        return ProtectionVerdict.deny(ProtectionPolicy.COLLISION_POLICY_UNCONFIGURED);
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
