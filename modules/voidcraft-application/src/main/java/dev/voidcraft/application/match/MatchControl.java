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
    List<String> start(List<UUID> participants, OptionalInt shipsPerSide, OptionalInt timeLimitSeconds,
            String operator);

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
