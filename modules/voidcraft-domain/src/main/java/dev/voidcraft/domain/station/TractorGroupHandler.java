package dev.voidcraft.domain.station;

import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorCommandResult;
import dev.voidcraft.domain.tractor.TractorSystem;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Objects;
import java.util.Optional;

/**
 * {@code tractor.group} (tractor v2, plan section 6.1): Engage or Release for the hull the seat designated. The mode
 * rides the {@link CommandPayload.TractorModePayload} the master keys use; its aim is ignored, the group is always the
 * designated hull's. Only the seat's own ship is honoured.
 */
@CalledOn(ThreadRole.GAME)
public final class TractorGroupHandler implements StationCommandHandler {

    private final TractorSystem tractors;
    private final ObserverDirectory observers;

    /**
     * @param tractors the authoritative tractor system
     * @param observers how a seated session becomes its observer, whose designation names the hull
     */
    public TractorGroupHandler(TractorSystem tractors, ObserverDirectory observers) {
        this.tractors = Objects.requireNonNull(tractors, "tractors");
        this.observers = Objects.requireNonNull(observers, "observers");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.TRACTOR_GROUP;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.TractorModePayload && target instanceof CommandTarget.OnShip;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        ShipKey named = ((CommandTarget.OnShip) command.envelope().target()).ship();
        return named.equals(command.session().ship()) && named.equals(command.envelope().ship().ship())
                ? Optional.empty()
                : Optional.of(StationFault.of(StationFaultCode.TARGET_UNAVAILABLE,
                        command.session().ship(), command.session().station()));
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        CommandPayload.TractorModePayload payload = (CommandPayload.TractorModePayload) command.envelope().payload();
        TractorCommandResult result = tractors.requestGroup(TractorCommandOrigin.SERVER, command.envelope().ship(),
                payload.mode(), observers.observerFor(command.session()).map(ObserverContext::id),
                Optional.of(StationAttackPrincipal.from(command).provenance()), command.tick());
        if (result.isApplied()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(TractorFaultTranslation.translate(result.refusal().orElseThrow()),
                command.session().ship(), command.session().station()));
    }
}
