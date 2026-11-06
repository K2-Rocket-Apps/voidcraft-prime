package dev.voidcraft.domain.station;

import dev.voidcraft.domain.transporter.TransportOperations;
import dev.voidcraft.domain.transporter.TransportWindowRequests;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.transporter.TransportFaultCode;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Plan section 12.3 and D-07's commands: the Transporter console's {@code transporter.request_window}, Tactical's
 * {@code shield.answer_transport_window} and {@code shield.set_window_policy}, and Engineering's
 * {@code engineering.set_transporters} (plan section 13.5), which stands every installation of the ship by or brings it
 * back. The pipeline has proved role, lease, rate and context.
 */
@CalledOn(ThreadRole.GAME)
public final class TransportWindowRequestHandler implements StationCommandHandler {

    private final StationCommandKind kind;
    private final TransportWindowRequests requests;
    private final TransportOperations operations;

    private TransportWindowRequestHandler(StationCommandKind kind, TransportWindowRequests requests,
            TransportOperations operations) {
        this.kind = Objects.requireNonNull(kind, "kind");
        this.requests = Objects.requireNonNull(requests, "requests");
        this.operations = Objects.requireNonNull(operations, "operations");
    }

    /**
     * @param requests the window requests
     * @param operations the transport operations
     * @return the four handlers
     */
    public static List<StationCommandHandler> all(TransportWindowRequests requests, TransportOperations operations) {
        return List.of(
                new TransportWindowRequestHandler(StationCommandKinds.TRANSPORTER_REQUEST_WINDOW, requests, operations),
                new TransportWindowRequestHandler(StationCommandKinds.SHIELD_ANSWER_TRANSPORT_WINDOW, requests,
                        operations),
                new TransportWindowRequestHandler(StationCommandKinds.SHIELD_SET_WINDOW_POLICY, requests, operations),
                new TransportWindowRequestHandler(StationCommandKinds.ENGINEERING_SET_TRANSPORTERS, requests,
                        operations));
    }

    @Override
    public StationCommandKind kind() {
        return kind;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        if (!(target instanceof CommandTarget.None)) {
            return false;
        }
        if (kind.equals(StationCommandKinds.TRANSPORTER_REQUEST_WINDOW)) {
            return payload instanceof CommandPayload.TransporterCorePayload;
        }
        if (kind.equals(StationCommandKinds.SHIELD_ANSWER_TRANSPORT_WINDOW)) {
            return payload instanceof CommandPayload.TransportWindowAnswerPayload;
        }
        if (kind.equals(StationCommandKinds.SHIELD_SET_WINDOW_POLICY)) {
            return payload instanceof CommandPayload.TransportWindowPolicyPayload;
        }
        return payload instanceof CommandPayload.TransportersEnabledPayload;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        var ship = command.envelope().ship();
        long tick = command.tick().tick();
        CommandPayload payload = command.envelope().payload();
        Optional<TransportFaultCode> refused = Optional.empty();
        if (payload instanceof CommandPayload.TransporterCorePayload core) {
            refused = requests.request(ship, new ComponentKey(core.core()), tick);
        } else if (payload instanceof CommandPayload.TransportWindowAnswerPayload answer) {
            refused = requests.answer(ship, answer.request(), answer.approve(), tick);
        } else if (payload instanceof CommandPayload.TransportWindowPolicyPayload policy) {
            requests.setPolicy(ship.ship(), policy.autoApprove());
        } else {
            boolean enabled = ((CommandPayload.TransportersEnabledPayload) payload).enabled();
            for (var view : operations.installations().installationsOf(ship.ship())) {
                Optional<TransportFaultCode> one = operations.setStandby(ship, view.installation().core().key(),
                        !enabled, tick);
                if (one.isPresent() && refused.isEmpty()) {
                    refused = one;
                }
            }
        }
        return refused.map(fault -> StationFault.of(TransporterCommandHandler.translate(fault),
                command.session().ship(), command.session().station()));
    }
}
