package dev.voidcraft.domain.station;

import dev.voidcraft.domain.transporter.TransportRecallService;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.transporter.TransportFaultCode;
import java.util.Objects;
import java.util.Optional;

/**
 * {@code transporter.recall_crew} (ADR-0152 Amendment 8): a seat holding the TRANSPORTER domain asks to beam one of its
 * ship's paired crew home. The recall service decides with their consent; a prompt sent to the holder is an accepted
 * command, not a refusal, since asking is what was asked for. {@code transporter.revoke_communicator} (plan section
 * 9.1, Amendment 15) revokes one of her crew's communicators.
 */
public final class TransportRecallHandler implements StationCommandHandler {

    private final TransportRecallService recalls;
    private final StationCommandKind kind;

    /** @param recalls the recall service */
    public TransportRecallHandler(TransportRecallService recalls) {
        this(recalls, StationCommandKinds.TRANSPORTER_RECALL_CREW);
    }

    private TransportRecallHandler(TransportRecallService recalls, StationCommandKind kind) {
        this.recalls = Objects.requireNonNull(recalls, "recalls");
        this.kind = Objects.requireNonNull(kind, "kind");
    }

    /**
     * @param recalls the recall service
     * @return the recall and the revoke handlers
     */
    public static java.util.List<StationCommandHandler> all(TransportRecallService recalls) {
        return java.util.List.of(new TransportRecallHandler(recalls),
                new TransportRecallHandler(recalls, StationCommandKinds.TRANSPORTER_REVOKE_COMMUNICATOR));
    }

    @Override
    public StationCommandKind kind() {
        return kind;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return target instanceof CommandTarget.None && payload instanceof CommandPayload.TransporterRecallPayload;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        CommandPayload.TransporterRecallPayload recall =
                (CommandPayload.TransporterRecallPayload) command.envelope().payload();
        if (kind.equals(StationCommandKinds.TRANSPORTER_REVOKE_COMMUNICATOR)) {
            return recalls.revoke(command.envelope().ship().ship(), recall.communicator())
                    .map(fault -> StationFault.of(TransporterCommandHandler.translate(fault),
                            command.session().ship(), command.session().station()));
        }
        Optional<TransportFaultCode> refused = recalls.beamUp(command.envelope().ship().ship(),
                recall.communicator(), recall.emergency(), command.tick().tick());
        return refused.filter(fault -> fault != TransportFaultCode.CONSENT_REQUIRED)
                .map(fault -> StationFault.of(TransporterCommandHandler.translate(fault), command.session().ship(),
                        command.session().station()));
    }
}
