package dev.voidcraft.contract.computer;

import java.util.Objects;

/**
 * One serverbound ship-computer message (ADR-0136 D7). None names a ship, station or session: the server resolves
 * every one of those from the sender.
 */
public sealed interface LumenRequest permits LumenRequest.Subscribe, LumenRequest.Catalog, LumenRequest.Call,
        LumenRequest.Cancel, LumenRequest.Link {

    /** The longest tool name. */
    int MAX_TOOL_CHARS = 48;

    /** The longest argument text, in UTF-8 bytes. */
    int MAX_ARGUMENT_BYTES = 2_048;

    /**
     * Start or stop being told the computer's status when it changes.
     *
     * @param on whether to be told
     */
    record Subscribe(boolean on) implements LumenRequest {
    }

    /**
     * Ask which tools the caller may use now.
     *
     * @param requestId the caller's id for the answer, positive
     */
    record Catalog(int requestId) implements LumenRequest {

        public Catalog {
            requirePositive(requestId);
        }
    }

    /**
     * Call one tool.
     *
     * @param requestId the caller's id for the answer, positive
     * @param tool the tool's name
     * @param argumentsJson its arguments, one JSON object
     */
    record Call(int requestId, String tool, String argumentsJson) implements LumenRequest {

        public Call {
            requirePositive(requestId);
            Objects.requireNonNull(tool, "tool");
            Objects.requireNonNull(argumentsJson, "argumentsJson");
            if (tool.isEmpty() || tool.length() > MAX_TOOL_CHARS) {
                throw new IllegalArgumentException("tool name length out of range");
            }
        }
    }

    /**
     * Stop waiting on an action's answer; it does not undo what was already asked of the ship.
     *
     * @param requestId the call to stop waiting on
     */
    record Cancel(int requestId) implements LumenRequest {

        public Cancel {
            requirePositive(requestId);
        }
    }

    /**
     * Open or close the shipboard computer link (ADR-0137 D5): a session at the ship's Computer Station for a player
     * aboard who holds no seat. The server decides whether one may be held, and closes it on its own when it may not.
     *
     * @param open true to open, false to close
     */
    record Link(boolean open) implements LumenRequest {
    }

    private static void requirePositive(int requestId) {
        if (requestId <= 0) {
            throw new IllegalArgumentException("request id must be positive");
        }
    }
}
