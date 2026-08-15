package dev.voidcraft.model.station;

import java.util.Objects;
import java.util.Optional;

/**
 * The actionable answer to one submitted envelope.
 *
 * <p>Actionable means the operator can do something with it. A refusal names its stage's reason,
 * so a console can say "you do not hold the helm lease" rather than "command failed"; an applied
 * command names the audit sequence that links it to its outcome, so "why did my throttle do
 * nothing?" is answerable from the journal instead of from a guess.
 *
 * @param session the submitting session and incarnation
 * @param sequence the submitted sequence
 * @param kind the submitted kind
 * @param status what happened
 * @param reason the refusal, present exactly when the status is {@code REJECTED} or
 *     {@code SUPERSEDED}
 * @param tick the tick this acknowledgement was decided
 * @param auditSequence the journal sequence linking this command to its outcome, zero when the
 *     command was refused before any audit entry was warranted
 */
public record CommandAcknowledgement(
        SessionKey session,
        long sequence,
        StationCommandKind kind,
        CommandStatus status,
        Optional<StationFaultCode> reason,
        long tick,
        long auditSequence) {

    public CommandAcknowledgement {
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(reason, "reason");
        if (sequence <= 0L) {
            throw new IllegalArgumentException("command sequence must be positive, got " + sequence);
        }
        if (tick < 0L) {
            throw new IllegalArgumentException("tick must not be negative, got " + tick);
        }
        if (auditSequence < 0L) {
            throw new IllegalArgumentException(
                    "audit sequence must not be negative, got " + auditSequence);
        }
        boolean refused = status == CommandStatus.REJECTED || status == CommandStatus.SUPERSEDED;
        if (refused != reason.isPresent()) {
            throw new IllegalArgumentException(
                    "a " + status + " acknowledgement must" + (refused ? "" : " not") + " name a reason");
        }
    }

    /**
     * Whether the request reached authoritative state.
     *
     * @return true only for {@code APPLIED}
     */
    public boolean applied() {
        return status == CommandStatus.APPLIED;
    }
}
