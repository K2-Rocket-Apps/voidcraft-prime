package dev.voidcraft.model.content;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Objects;

/**
 * One player's discovery of one hidden object (ADR-0109 D9): durable, per player, and never shared. The existing
 * knowledge ledger is scoped to station seats and ship contacts and cannot hold an object that is not a ship, so
 * this is its own record.
 *
 * @param player who found it
 * @param object the object's key
 */
public record Discovery(ActorKey player, CelestialKey object) {

    public Discovery {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(object, "object");
        if (!object.isReplicable()) {
            throw new IllegalArgumentException("a discovered object's key must be one a client can be told about: "
                    + object);
        }
    }
}
