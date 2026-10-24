package dev.voidcraft.contract.computer;

import dev.voidcraft.model.computer.LumenToolStatus;
import java.util.List;
import java.util.Objects;

/** One clientbound ship-computer message (ADR-0136 D7). */
public sealed interface LumenReply permits LumenReply.Status, LumenReply.Catalog, LumenReply.Result,
        LumenReply.Announcement, LumenReply.LinkState {

    /** The most tools one catalog lists. */
    int MAX_TOOLS = 96;

    /** The longest announcement text, in UTF-8 bytes. */
    int MAX_ANNOUNCEMENT_BYTES = 600;

    /** The longest speaker name, in UTF-8 bytes. */
    int MAX_SPEAKER_BYTES = 64;

    /** The longest link outcome word, in characters. */
    int MAX_OUTCOME_CHARS = 32;

    /**
     * The computer's status changed, or was asked for.
     *
     * @param view the status
     */
    record Status(ComputerView view) implements LumenReply {

        public Status {
            Objects.requireNonNull(view, "view");
        }
    }

    /**
     * The tools the caller may use now.
     *
     * @param requestId the caller's id
     * @param view the computer's status
     * @param seatRole the role of the station the caller holds, as {@code namespace:path}; empty when not seated
     * @param tools every registered tool, available or not
     */
    record Catalog(int requestId, ComputerView view, String seatRole, List<LumenToolEntry> tools)
            implements LumenReply {

        public Catalog {
            Objects.requireNonNull(view, "view");
            Objects.requireNonNull(seatRole, "seatRole");
            tools = List.copyOf(tools);
            if (tools.size() > MAX_TOOLS) {
                throw new IllegalArgumentException("too many tools in one catalog");
            }
        }
    }

    /**
     * The answer to one tool call.
     *
     * @param requestId the caller's id
     * @param tool the tool's name
     * @param status how it was answered
     * @param bodyJson the answer, one JSON object
     */
    record Result(int requestId, String tool, LumenToolStatus status, String bodyJson) implements LumenReply {

        public Result {
            Objects.requireNonNull(tool, "tool");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(bodyJson, "bodyJson");
        }
    }

    /**
     * A shipwide announcement, sent to everyone the ship carries (ADR-0136 D9). Each client speaks it with its own
     * voice; no audio crosses the server.
     *
     * @param speaker who made it
     * @param text what was announced, stripped of formatting
     */
    record Announcement(String speaker, String text) implements LumenReply {

        public Announcement {
            Objects.requireNonNull(speaker, "speaker");
            Objects.requireNonNull(text, "text");
        }
    }

    /**
     * Whether the caller holds a shipboard computer link, and why not when they do not (ADR-0137 D5): the answer to a
     * {@link LumenRequest.Link}, and sent unasked when the server closes one.
     *
     * @param open whether a link is held now
     * @param outcome the server's word for what happened ({@code OPEN}, {@code NOT_ABOARD}, {@code SEATED}, ...)
     */
    record LinkState(boolean open, String outcome) implements LumenReply {

        public LinkState {
            Objects.requireNonNull(outcome, "outcome");
            if (outcome.isEmpty() || outcome.length() > MAX_OUTCOME_CHARS) {
                throw new IllegalArgumentException("link outcome length out of range");
            }
        }
    }
}
