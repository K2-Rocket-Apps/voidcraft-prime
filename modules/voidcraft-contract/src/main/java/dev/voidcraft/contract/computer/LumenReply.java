package dev.voidcraft.contract.computer;

import dev.voidcraft.model.computer.LumenToolStatus;
import java.util.List;
import java.util.Objects;

/** One clientbound ship-computer message (ADR-0136 D7). */
public sealed interface LumenReply permits LumenReply.Status, LumenReply.Catalog, LumenReply.Result,
        LumenReply.Announcement {

    /** The most tools one catalog lists. */
    int MAX_TOOLS = 96;

    /** The longest announcement text, in UTF-8 bytes. */
    int MAX_ANNOUNCEMENT_BYTES = 600;

    /** The longest speaker name, in UTF-8 bytes. */
    int MAX_SPEAKER_BYTES = 64;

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
     * @param seatRole the role of the station the caller sits at aboard this ship, as {@code namespace:path}; empty
     *     when they sit at none (the computer then acts from the ship's own seat)
     * @param tools every registered tool, available or not
     * @param consoles who has each console's controls, as the ship's computer sees them (ADR-0140 D3)
     */
    record Catalog(int requestId, ComputerView view, String seatRole, List<LumenToolEntry> tools,
            List<LumenConsole> consoles) implements LumenReply {

        public Catalog {
            Objects.requireNonNull(view, "view");
            Objects.requireNonNull(seatRole, "seatRole");
            tools = List.copyOf(tools);
            consoles = List.copyOf(consoles);
            if (tools.size() > MAX_TOOLS) {
                throw new IllegalArgumentException("too many tools in one catalog");
            }
            if (consoles.size() > LumenConsole.MAX_CONSOLES) {
                throw new IllegalArgumentException("too many consoles in one catalog");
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
}
