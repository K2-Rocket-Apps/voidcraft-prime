package dev.voidcraft.domain.station;

import dev.voidcraft.domain.transporter.TransportRequestLimits;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Plan section 4.5's per-player limit on transporter requests: a handler wrapped by this gate refuses
 * {@code RATE_LIMITED}, before it acts, the eleventh request a player makes within a second, over every transporter
 * command together. The player is the session's actor, which the gateway authenticated, never the envelope.
 */
public final class TransportRequestGate implements StationCommandHandler {

    private final StationCommandHandler handler;
    private final TransportRequestLimits limits;

    private TransportRequestGate(StationCommandHandler handler, TransportRequestLimits limits) {
        this.handler = Objects.requireNonNull(handler, "handler");
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    /**
     * @param handlers the transporter's handlers
     * @param limits the limits they share
     * @return each, behind the gate
     */
    public static List<StationCommandHandler> limited(List<StationCommandHandler> handlers,
            TransportRequestLimits limits) {
        return handlers.stream().<StationCommandHandler>map(each -> new TransportRequestGate(each, limits)).toList();
    }

    /**
     * @param handler one handler
     * @param limits the limits it shares
     * @return it, behind the gate
     */
    public static StationCommandHandler limited(StationCommandHandler handler, TransportRequestLimits limits) {
        return new TransportRequestGate(handler, limits);
    }

    @Override
    public StationCommandKind kind() {
        return handler.kind();
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return handler.accepts(payload, target);
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        return handler.resolveTarget(command);
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        if (!limits.admitRequest(command.session().actor(), command.tick().tick())) {
            return Optional.of(StationFault.of(StationFaultCode.RATE_LIMITED, command.session().ship(),
                    command.session().station()));
        }
        return handler.apply(command);
    }
}
