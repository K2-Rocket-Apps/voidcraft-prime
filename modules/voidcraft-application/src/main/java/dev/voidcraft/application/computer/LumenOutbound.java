package dev.voidcraft.application.computer;

import dev.voidcraft.contract.computer.LumenReply;
import dev.voidcraft.model.actor.ActorKey;

/** Delivers one clientbound ship-computer message to one player; the transport implements it (ADR-0136 D7). */
@FunctionalInterface
public interface LumenOutbound {

    /** Delivers nothing; for fixtures that compose no transport. */
    LumenOutbound NONE = (actor, reply) -> false;

    /**
     * Sends a reply.
     *
     * @param actor the recipient
     * @param reply the message
     * @return whether it was handed to the transport
     */
    boolean send(ActorKey actor, LumenReply reply);
}
