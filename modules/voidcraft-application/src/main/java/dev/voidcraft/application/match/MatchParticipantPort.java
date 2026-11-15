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

    /**
     * Stores a connected participant's own inventory server-side and gives them a match kit in its place (Issue #316,
     * ADR-0120 D8). Every kit item is marked as the match's, so it never leaves the match: it cannot be dropped, and
     * {@link #restoreInventory} takes it back. Asked again while they are held, it replaces the kit and keeps the
     * inventory it first stored.
     *
     * @param player the participant
     * @param kit what their seat is issued
     * @return true when they hold the kit now, false when they are not connected
     */
    boolean holdInventory(UUID player, java.util.List<KitItem> kit);

    /**
     * Takes back every match item a participant holds and gives them back the inventory {@link #holdInventory} stored.
     * One who is offline gets it back when they next join.
     *
     * @param player the participant
     * @return true when it was given back now, false when it waits for them to rejoin
     */
    boolean restoreInventory(UUID player);

    /**
     * Adds more match items to what a held participant carries, each marked as {@link #holdInventory}'s are, without
     * clearing anything: a seat change's new tools (Issue #316), never a refill of what they used.
     *
     * @param player a participant whose inventory is held
     * @param items what to add
     * @return true when they were given, false when the participant is not connected or not held
     */
    boolean issueKitItems(UUID player, java.util.List<KitItem> items);

    /**
     * Registers who is told each time a player respawns (a death destroys every match item they carried, and puts them
     * wherever vanilla respawns them), so the match can board them again and issue the kit again aboard.
     *
     * @param listener told the respawned player's identity, on the server thread
     */
    default void onRespawn(java.util.function.Consumer<UUID> listener) {
    }
}
