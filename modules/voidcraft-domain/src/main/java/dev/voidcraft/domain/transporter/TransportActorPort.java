package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.transporter.ActorMove;

/**
 * Moves one player, once, in P8 (ADR-0152, plan section 19.2). The adapter closes their open container, teleports them
 * to {@link ActorMove#resolvedFeet()}, resets their fall, and tells crew gravity they now stand on the destination
 * ship. It never retries.
 */
@FunctionalInterface
public interface TransportActorPort {

    /**
     * @param move the move
     * @throws RuntimeException when the adapter could not move them; they are wherever it left them
     */
    void relocate(ActorMove move);
}
