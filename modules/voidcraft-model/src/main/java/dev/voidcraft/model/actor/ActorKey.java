package dev.voidcraft.model.actor;

/**
 * The identity of something that can act on a ship: a player, an automation routine, an NPC crew
 * member, or enemy command logic.
 *
 * <p>ADR-0002 Decision D5 is explicit that identity is never taken from a wire envelope — the
 * envelope carries a claim, and the authenticated session is what resolves it. This type is the
 * resolved result, not the claim, and the Ship API only ever sees resolved actors.
 *
 * <p>It carries no kind. The only permitted differences between actor kinds are transport,
 * authentication, and rate policy; validation, permissions, leases, resource checks, and outcome
 * resolution are identical, so a Ship API that could tell a player from an NPC would be offering
 * somewhere to put a difference that is not allowed to exist.
 *
 * @param value the identity, positive
 */
public record ActorKey(long value) {

    public ActorKey {
        if (value <= 0L) {
            throw new IllegalArgumentException("actor key must be positive, got " + value);
        }
    }

    @Override
    public String toString() {
        return "actor#" + value;
    }
}
