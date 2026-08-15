package dev.voidcraft.model.station;

import dev.voidcraft.model.ship.ShipHandle;
import java.util.Objects;

/**
 * One submitted command, exactly as ADR-0002 Decision D5 shapes it.
 *
 * <p>{@code sessionId + incarnation + sequence + kind + ship + station/role + target + arguments}.
 * Two absences are deliberate and both are load-bearing.
 *
 * <p><b>There is no actor field.</b> Identity is never taken from the envelope: the session key is
 * a claim, and the authenticated session is what resolves who is behind it. An envelope that could
 * name its own actor is a forged-identity path however carefully the pipeline then checks it.
 *
 * <p><b>There is no {@code observedStateVersion} field.</b> ADR-0002 deleted it: the token a
 * client must echo has to be replicated and persisted before any wire-driven client can supply
 * one, and stage 8 is deferred until that exists. Carrying the field without the check would
 * reintroduce the fake the record removed.
 *
 * <p>The role is not carried either. A session's role is fixed when it is seated, so an envelope
 * that named a role would be offering somewhere for a claim to disagree with the seat.
 *
 * @param session the claimed session and incarnation
 * @param sequence the per-incarnation strictly increasing sequence, positive
 * @param kind the registered command kind
 * @param ship the incarnation the submitter believes is live
 * @param station the station the submitter claims to be at
 * @param target what the command is aimed at
 * @param payload the arguments
 */
public record CommandEnvelope(
        SessionKey session,
        long sequence,
        StationCommandKind kind,
        ShipHandle ship,
        StationId station,
        CommandTarget target,
        CommandPayload payload) {

    public CommandEnvelope {
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(station, "station");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(payload, "payload");
        if (sequence <= 0L) {
            throw new IllegalArgumentException("command sequence must be positive, got " + sequence);
        }
    }
}
