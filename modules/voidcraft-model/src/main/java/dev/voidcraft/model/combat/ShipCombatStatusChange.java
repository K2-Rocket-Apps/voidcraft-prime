package dev.voidcraft.model.combat;

import java.util.Objects;
import java.util.Optional;

/**
 * A ship's combat status changed: the event the match runtime (#313) consumes.
 *
 * @param before her record before
 * @param after her record now
 * @param tick the Voidcraft tick it changed on
 * @param destructionStrike proven committed damage responsible for destruction; structural evidence
 *     survives the bounded recount delay and is not inferred from unrelated equipment loss
 */
public record ShipCombatStatusChange(ShipCombatRecord before, ShipCombatRecord after, long tick,
        Optional<StrikeProvenance> destructionStrike) {

    public ShipCombatStatusChange(ShipCombatRecord before, ShipCombatRecord after, long tick) {
        this(before, after, tick, Optional.empty());
    }

    public ShipCombatStatusChange {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(after, "after");
        Objects.requireNonNull(destructionStrike, "destructionStrike");
        if (destructionStrike.isPresent() && (after.status() != ShipCombatStatus.DESTROYED
                || destructionStrike.orElseThrow().tick() > tick)) {
            throw new IllegalArgumentException("destruction evidence must precede a destroyed outcome");
        }
        if (!before.ship().equals(after.ship())) {
            throw new IllegalArgumentException("a change is one ship's");
        }
        if (before.status() == after.status()) {
            throw new IllegalArgumentException("a change changes the status");
        }
    }
}
