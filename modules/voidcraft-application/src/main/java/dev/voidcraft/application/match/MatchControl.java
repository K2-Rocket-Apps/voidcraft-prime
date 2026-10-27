package dev.voidcraft.application.match;

import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * The operator surface of the server's one match (Issue #313): {@code /vcmatch start|abort|status}. The command
 * adapter checks the operator's permission; everything a request may do is decided here, on the server thread.
 */
public interface MatchControl {

    /**
     * Starts a match.
     *
     * @param participants the players taking part
     * @param shipsPerSide 1 or 2, or empty for the definition's default
     * @param timeLimitSeconds the time limit, or empty for ADR-0120 D6's 15 minutes
     * @param operator who asked, for the log
     * @return the lines to show
     * @throws MatchRefusedException when a match already holds the server, or the request is out of range
     */
    default List<String> start(List<UUID> participants, OptionalInt shipsPerSide, OptionalInt timeLimitSeconds,
            String operator) {
        return start(participants, java.util.Map.of(), shipsPerSide, timeLimitSeconds, operator);
    }

    /**
     * Starts a match with each participant's preferred seat (Issue #316): the queue (#322) passes what each player
     * asked for; a seat somebody on the same ship was given first is not theirs, and they are given a free one.
     *
     * @param participants the players taking part
     * @param preferred each participant's preferred seat, where they named one
     * @param shipsPerSide 1 or 2, or empty for the definition's default
     * @param timeLimitSeconds the time limit, or empty for ADR-0120 D6's 15 minutes
     * @param operator who asked, for the log
     * @return the lines to show
     * @throws MatchRefusedException when a match already holds the server, or the request is out of range
     */
    List<String> start(List<UUID> participants, java.util.Map<UUID, MatchRole> preferred, OptionalInt shipsPerSide,
            OptionalInt timeLimitSeconds, String operator);

    /**
     * A participant asks for another seat on their own ship (Issue #316's role swap). It is theirs when no other
     * human of their ship holds it; they are issued its kit and moved to its console.
     *
     * @param player who asks: the command adapter's player, never a name the client typed
     * @param role the seat's name as typed
     * @return the lines to show them
     * @throws MatchRefusedException naming why when the seat is not theirs to take
     */
    default List<String> requestRole(UUID player, String role) {
        throw new MatchRefusedException("there is no match on this server");
    }

    /**
     * @param player a player
     * @return the lines telling them their ship and seat, or that they are not crew in a match
     */
    default List<String> post(UUID player) {
        return List.of("You are not crew in a match.");
    }

    /**
     * Aborts the match from whatever state it is in; it always reaches idle.
     *
     * @param operator who asked
     * @return the lines to show
     */
    List<String> abort(String operator);

    /** @return the match's state, in lines */
    List<String> status();

    /** Retained match records; the Fabric command uses the same operator permission as start and abort. */
    default List<String> history(int count) {
        return List.of("Match history is not composed");
    }
}
