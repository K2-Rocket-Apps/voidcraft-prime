package dev.voidcraft.application.computer;

import dev.voidcraft.model.computer.LumenToolResult;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.station.SessionKey;
import java.util.Objects;

/** What a tool did with one call: answered at once, or submitted a command whose answer drains later (ADR-0136 D6). */
public sealed interface ToolReply permits ToolReply.Done, ToolReply.Pending {

    /**
     * Answered at once: a read, a refusal at submission, or a tool's own refusal.
     *
     * @param result the answer
     */
    record Done(LumenToolResult result) implements ToolReply {

        public Done {
            Objects.requireNonNull(result, "result");
        }
    }

    /**
     * A command the station pipeline accepted at submission; its applied-or-refused answer is read from the drained
     * acknowledgements by its session and sequence.
     *
     * @param session the caller's session it was submitted under
     * @param sequence its sequence
     * @param asked what was asked, echoed in the answer so a model can tell its calls apart
     */
    record Pending(SessionKey session, long sequence, JsonValue.Obj asked) implements ToolReply {

        public Pending {
            Objects.requireNonNull(session, "session");
            Objects.requireNonNull(asked, "asked");
            if (sequence <= 0L) {
                throw new IllegalArgumentException("sequence must be positive");
            }
        }
    }
}
