package dev.voidcraft.application.ownership;

import java.util.List;
import java.util.UUID;

/**
 * The player commands for one world's crew. The server resolves every ship; a caller cannot name a ship id.
 */
public interface CrewCommandPort {

    /**
     * @param actor the player who typed it
     * @param player the invited player's name
     * @param role the rank
     * @return what to tell them
     */
    String invite(UUID actor, String player, String role);

    /** @return what to tell them */
    String cancel(UUID actor, String player);

    /** @return what to tell them */
    String roster(UUID actor);

    /** @return what to tell them */
    String remove(UUID actor, String player);

    /** @return what to tell them */
    String role(UUID actor, String player, String role);

    /** @return what to tell them */
    String leave(UUID actor);

    /** @return what to tell them */
    String transfer(UUID actor, String player);

    /**
     * Accepts a pending ownership offer. {@code shipHint} is the display name from the inbox card, or empty when
     * the server should pick the only offer / the ship the actor already chose.
     *
     * @return what to tell them
     */
    String transferAccept(UUID actor, String shipHint);

    /**
     * Declines a pending ownership offer. See {@link #transferAccept(UUID, String)}.
     *
     * @return what to tell them
     */
    String transferDecline(UUID actor, String shipHint);

    /** @return what to tell them */
    String invites(UUID actor);

    /** @return what to tell them */
    String accept(UUID actor, long invitation);

    /** @return what to tell them */
    String decline(UUID actor, long invitation);

    /** @return what to tell them */
    String use(UUID actor, int index);

    /**
     * @param operator a permission-level-4 player, already checked by the command
     * @param player who becomes the owner
     * @return what to tell them
     */
    String commission(UUID operator, String player);

    /**
     * Turns one of the owner's switches. The book decides whether this player may.
     *
     * @param actor the player
     * @param which {@code helm}, {@code hull} or {@code officer}
     * @param on the new state
     * @return what to tell them
     */
    String policy(UUID actor, String which, boolean on);

    /**
     * @param actor the player
     * @return the crew page for the ship the server chose, or an empty desk when they are on none
     */
    CrewDesk desk(UUID actor);

    /**
     * @param actor the player
     * @return invitations still open for them
     */
    List<CrewInviteView> inbox(UUID actor);

    /**
     * @param actor the player
     * @return ownership offers still waiting for them to accept or decline
     */
    List<CrewTransferOffer> transfers(UUID actor);
}
