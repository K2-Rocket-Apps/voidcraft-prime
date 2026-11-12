package dev.voidcraft.contract.computer;

import java.util.Objects;

/**
 * One serverbound ship-computer message (ADR-0136 D7). None names a ship, station or session: the server resolves
 * every one of those from the sender. A call may say which computer it was meant for, which the server only checks.
 */
public sealed interface LumenRequest permits LumenRequest.Subscribe, LumenRequest.Catalog, LumenRequest.Call,
        LumenRequest.Cancel {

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
     * <p>{@code computer} is the computer the caller believes it is talking to, from the last {@link ComputerView}
     * it was sent (ADR-0141 D4). It grants nothing: the server resolves the caller's ship and computer from server
     * state as always, and only refuses the call, {@code WRONG_COMPUTER}, when they differ — so an order given aboard
     * one ship is never carried out aboard the next. Zero means the caller has no computer in mind (the typed console
     * before any status arrived), and the server then acts on the one it resolves.
     *
     * @param requestId the caller's id for the answer, positive
     * @param tool the tool's name
     * @param argumentsJson its arguments, one JSON object
     * @param computer the computer the call is meant for, or zero
     */
    record Call(int requestId, String tool, String argumentsJson, long computer) implements LumenRequest {

        public Call {
            requirePositive(requestId);
            Objects.requireNonNull(tool, "tool");
            Objects.requireNonNull(argumentsJson, "argumentsJson");
            if (tool.isEmpty() || tool.length() > MAX_TOOL_CHARS) {
                throw new IllegalArgumentException("tool name length out of range");
            }
            if (computer < 0) {
                throw new IllegalArgumentException("computer must not be negative");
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

    private static void requirePositive(int requestId) {
        if (requestId <= 0) {
            throw new IllegalArgumentException("request id must be positive");
        }
    }
}
