package dev.voidcraft.model.hangar;

import java.util.Objects;

/** The server's answer to one hangar console press (ADR-0076): what it started, or why not. */
public sealed interface HangarResponse {

    /**
     * The action was accepted. Its work runs over the following ticks and reports as it goes; an
     * accepted launch can still fail, and says so.
     *
     * @param message what was started, in a player's words
     */
    record Accepted(String message) implements HangarResponse {

        public Accepted {
            Objects.requireNonNull(message, "message");
        }
    }

    /**
     * The action was refused and nothing changed.
     *
     * @param fault why
     * @param detail the numbers behind it, such as the carrier's speed; may be empty
     */
    record Refused(HangarFault fault, String detail) implements HangarResponse {

        public Refused {
            Objects.requireNonNull(fault, "fault");
            Objects.requireNonNull(detail, "detail");
        }
    }
}
