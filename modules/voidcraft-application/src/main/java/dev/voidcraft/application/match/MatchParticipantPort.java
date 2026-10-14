package dev.voidcraft.application.match;

import java.util.Optional;
import java.util.UUID;

/**
 * What the match runtime (Issue #313) needs of the players taking part, and nothing else: whether each is
 * connected, a line told to each, and their game mode set for the match and given back after it.
 *
 * <p>Implemented by the Fabric adapter over the server's player list; every call is on the server thread.
 */
public interface MatchParticipantPort {

    /** Public participant display name; unknown identities must never fall back to private UUIDs. */
    default String name(UUID player) {
        return "Crew member";
    }

    /** Sends the one bounded public result, or returns false for chat fallback/offline retry. */
    default boolean sendResults(UUID player, dev.voidcraft.contract.match.MatchResultsProjection results) {
        return false;
    }

    /**
     * @param player a participant
     * @return whether they are connected now
     */
    boolean online(UUID player);

    /**
     * Tells one participant something, if they are connected.
     *
     * @param player the participant
     * @param line what to say
     */
    void tell(UUID player, String line);

    /**
     * Puts a connected participant in the match's game mode (ADR-0120 D8: Adventure) and remembers the one they
     * had, to give back with {@link #restoreGameMode}.
     *
     * @param player the participant
     * @param mode the game mode's name, as vanilla spells it ({@code adventure})
     * @return the mode they had, or empty when they are not connected
     */
    Optional<String> holdGameMode(UUID player, String mode);

    /**
     * Gives a participant back the game mode {@link #holdGameMode} took. One who is offline gets it back when they
     * next join.
     *
     * @param player the participant
     * @return true when it was given back now, false when it waits for them to rejoin
     */
    boolean restoreGameMode(UUID player);

    /**
     * @param player a participant
     * @return the game mode they are in now, if connected
     */
    Optional<String> gameMode(UUID player);
}
