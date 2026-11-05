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
 * command, not a refusal, since asking is what was asked for.
 */
public final class TransportRecallHandler implements StationCommandHandler {

    private final TransportRecallService recalls;

    /** @param recalls the recall service */
    public TransportRecallHandler(TransportRecallService recalls) {
        this.recalls = Objects.requireNonNull(recalls, "recalls");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.TRANSPORTER_RECALL_CREW;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return target instanceof CommandTarget.None && payload instanceof CommandPayload.TransporterRecallPayload;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        CommandPayload.TransporterRecallPayload recall =
                (CommandPayload.TransporterRecallPayload) command.envelope().payload();
        Optional<TransportFaultCode> refused = recalls.beamUp(command.envelope().ship().ship(),
                recall.communicator(), recall.emergency(), command.tick().tick());
        return refused.filter(fault -> fault != TransportFaultCode.CONSENT_REQUIRED)
                .map(fault -> StationFault.of(TransporterCommandHandler.translate(fault), command.session().ship(),
                        command.session().station()));
    }
}
