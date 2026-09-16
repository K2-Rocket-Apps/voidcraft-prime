package dev.voidcraft.application.damage;

import dev.voidcraft.model.actor.ActorKey;
import java.util.Objects;
import java.util.Set;

/** Server-configured principals entitled to damage one claimed ship. */
public record DamageClaim(ActorKey owner, Set<ActorKey> allies) {

    public DamageClaim {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(allies, "allies");
        allies = Set.copyOf(allies);
        if (allies.contains(owner)) {
            throw new IllegalArgumentException("claim owner must not also be an ally");
        }
    }

    public boolean entitles(ActorKey actor) {
        return owner.equals(actor) || allies.contains(actor);
    }
}
