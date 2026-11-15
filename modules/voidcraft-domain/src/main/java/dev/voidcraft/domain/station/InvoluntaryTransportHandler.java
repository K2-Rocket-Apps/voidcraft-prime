package dev.voidcraft.domain.station;

import dev.voidcraft.domain.transporter.BrigFields;
import dev.voidcraft.domain.transporter.CaptainAuthorizations;
import dev.voidcraft.domain.transporter.TransportOperations;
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
 * Involuntary transport's three commands (ADR-0156 D5, plan sections 5.12 and 11.4): the Captain's authorization
 * ({@code command.authorize_involuntary}, the COMMAND domain), the transport itself
 * ({@code transporter.involuntary_energize}) and the brig's release ({@code transporter.release_brig}), both the
 * TRANSPORTER domain. The pipeline has proved role, lease, rate and context; the operations decide the rest from the
 * server's rules and state.
 */
@CalledOn(ThreadRole.GAME)
public final class InvoluntaryTransportHandler implements StationCommandHandler {

    private final StationCommandKind kind;
    private final TransportOperations operations;
    private final CaptainAuthorizations authorizations;
    private final BrigFields brigs;

    private InvoluntaryTransportHandler(StationCommandKind kind, TransportOperations operations,
            CaptainAuthorizations authorizations, BrigFields brigs) {
        this.kind = Objects.requireNonNull(kind, "kind");
        this.operations = Objects.requireNonNull(operations, "operations");
        this.authorizations = Objects.requireNonNull(authorizations, "authorizations");
        this.brigs = Objects.requireNonNull(brigs, "brigs");
    }

    /**
     * @param operations the transport operations
     * @param authorizations the Captain's authorizations
     * @param brigs the brig receivers' cages
     * @return the three handlers
     */
    public static List<StationCommandHandler> all(TransportOperations operations,
            CaptainAuthorizations authorizations, BrigFields brigs) {
        return List.of(
                new InvoluntaryTransportHandler(StationCommandKinds.COMMAND_AUTHORIZE_INVOLUNTARY, operations,
                        authorizations, brigs),
                new InvoluntaryTransportHandler(StationCommandKinds.TRANSPORTER_INVOLUNTARY_ENERGIZE, operations,
                        authorizations, brigs),
                new InvoluntaryTransportHandler(StationCommandKinds.TRANSPORTER_RELEASE_BRIG, operations,
                        authorizations, brigs));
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
        if (kind.equals(StationCommandKinds.COMMAND_AUTHORIZE_INVOLUNTARY)) {
            return payload instanceof CommandPayload.InvoluntaryAuthorizationPayload;
        }
        if (kind.equals(StationCommandKinds.TRANSPORTER_INVOLUNTARY_ENERGIZE)) {
            return payload instanceof CommandPayload.TransporterInvoluntaryPayload;
        }
        return payload instanceof CommandPayload.TransporterCorePayload;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        var ship = command.envelope().ship();
        long tick = command.tick().tick();
        Optional<TransportFaultCode> refused;
        CommandPayload payload = command.envelope().payload();
        if (payload instanceof CommandPayload.InvoluntaryAuthorizationPayload authorization) {
            authorizations.authorize(ship.ship(), authorization.grant(), tick);
            refused = Optional.empty();
        } else if (payload instanceof CommandPayload.TransporterInvoluntaryPayload energize) {
            refused = operations.involuntary(ship, new ComponentKey(energize.core()), energize.toBrig(), tick);
        } else {
            ComponentKey core = new ComponentKey(((CommandPayload.TransporterCorePayload) payload).core());
            refused = operations.installations().installationOf(ship.ship(), core)
                    .map(view -> {
                        brigs.release(ship, view.installation());
                        return Optional.<TransportFaultCode>empty();
                    }).orElse(Optional.of(TransportFaultCode.CORE_OFFLINE));
        }
        return refused.map(fault -> StationFault.of(TransporterCommandHandler.translate(fault),
                command.session().ship(), command.session().station()));
    }
}
