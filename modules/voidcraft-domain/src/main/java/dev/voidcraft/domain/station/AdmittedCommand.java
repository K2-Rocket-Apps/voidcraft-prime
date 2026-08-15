package dev.voidcraft.domain.station;

import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One envelope that has passed every stage a handler does not own.
 *
 * <p>A handler receives the resolved session and lease rather than looking them up again, which
 * is what stops a handler from reaching a different answer than the pipeline did. The actor comes
 * from {@code session.actor()} — it is never read back off the envelope, which carries no actor
 * field at all.
 *
 * @param envelope the submitted command
 * @param session the resolved session
 * @param lease the lease the command is admitted under
 * @param tick the draining tick
 */
public record AdmittedCommand(
        CommandEnvelope envelope, StationSession session, ControlLease lease, TickStamp tick) {

    public AdmittedCommand {
        Objects.requireNonNull(envelope, "envelope");
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(lease, "lease");
        Objects.requireNonNull(tick, "tick");
    }
}
