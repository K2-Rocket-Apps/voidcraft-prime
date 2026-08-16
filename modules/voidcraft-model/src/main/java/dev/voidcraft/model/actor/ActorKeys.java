package dev.voidcraft.model.actor;

import java.util.UUID;

/**
 * Deterministic {@link ActorKey} minting for actors whose durable identity is a {@link UUID}.
 *
 * <p>Every human operator a Fabric transport module resolves has one. This is a pure function
 * rather than a stateful registry: the same player always resolves to the same key without a
 * lookup table to persist, rebuild, or leak across a restart. Collisions are not eliminated, only
 * astronomically unlikely — the same guarantee a UUID itself offers.
 */
public final class ActorKeys {

    private ActorKeys() {
    }

    /**
     * The actor key for a UUID-identified operator.
     *
     * @param uuid the operator's durable identity
     * @return a positive, stable key
     */
    public static ActorKey fromUuid(UUID uuid) {
        long candidate = uuid.getLeastSignificantBits() & Long.MAX_VALUE;
        return new ActorKey(candidate == 0L ? 1L : candidate);
    }
}
