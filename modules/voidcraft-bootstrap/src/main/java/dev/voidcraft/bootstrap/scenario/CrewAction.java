package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandStatus;
import java.util.Objects;
import java.util.Optional;

/**
 * What one scripted crew action came to at the moment it was taken.
 *
 * <p>Either the seat submitted an envelope, whose stage 0-3 answer is {@link #submitted}, or the
 * console's own key refused it before anything was submitted — {@code NO_DESIGNATION}, say — which
 * is {@link #refusedLocally}. The drain's later answer is read from the crew by
 * {@link ScriptedCrew#drainOf}.
 *
 * @param seat who acted
 * @param what what they pressed, in words
 * @param submitted the submission-stage acknowledgement, when an envelope was submitted
 * @param refusedLocally the console's named refusal, when nothing was submitted
 */
public record CrewAction(CrewSeat seat, String what, Optional<CommandAcknowledgement> submitted,
        Optional<String> refusedLocally) {

    public CrewAction {
        Objects.requireNonNull(seat, "seat");
        Objects.requireNonNull(what, "what");
        Objects.requireNonNull(submitted, "submitted");
        Objects.requireNonNull(refusedLocally, "refusedLocally");
    }

    /** @return whether an envelope reached the bus and was accepted for the next drain */
    public boolean accepted() {
        return submitted.map(ack -> ack.status() == CommandStatus.ACCEPTED).orElse(false);
    }

    /** @return a one-line account for status and logs */
    public String describe() {
        if (refusedLocally.isPresent()) {
            return seat.name() + " " + what + ": refused at the console, " + refusedLocally.orElseThrow();
        }
        CommandAcknowledgement ack = submitted.orElseThrow();
        return seat.name() + " " + what + ": " + ack.status()
                + ack.reason().map(code -> " " + code.name()).orElse("");
    }
}
