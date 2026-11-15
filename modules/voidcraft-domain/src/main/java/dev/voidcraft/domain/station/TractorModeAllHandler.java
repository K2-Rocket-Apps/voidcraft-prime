package dev.voidcraft.domain.station;

import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorCommandResult;
import dev.voidcraft.domain.tractor.TractorSystem;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.tractor.TractorAim;
import java.util.Objects;
import java.util.Optional;

/**
 * Applies {@code voidcraft:tractor.set_mode_all}: one mode for every tractor emitter aboard the commanding ship,
 * the Operations console's master keys (ADR-0119 Amendment 1).
 *
 * <p>The pipeline has decided what it decides for {@link TractorModeHandler}: the seat's session, sequence, rate,
 * TRACTOR domain and lease. The target names the seat's own ship and nothing else. Which emitters take part is
 * {@link TractorSystem#requestModeAll}'s decision on the server, from where each emitter is and what it holds,
 * never the console's: the envelope carries only the mode and whether to aim at the seat's own designation.
 */
@CalledOn(ThreadRole.GAME)
public final class TractorModeAllHandler implements StationCommandHandler {

    private final TractorSystem tractors;
    private final ObserverDirectory observers;

    /**
     * @param tractors the authoritative tractor system
     * @param observers how a seated session becomes its observer, for a designated engage
     */
    public TractorModeAllHandler(TractorSystem tractors, ObserverDirectory observers) {
        this.tractors = Objects.requireNonNull(tractors, "tractors");
        this.observers = Objects.requireNonNull(observers, "observers");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.TRACTOR_SET_MODE_ALL;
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
        Optional<ObserverId> observer = payload.aim() == TractorAim.DESIGNATED
                ? observers.observerFor(command.session()).map(ObserverContext::id)
                : Optional.empty();
        TractorCommandResult result = tractors.requestModeAll(
                TractorCommandOrigin.SERVER, command.envelope().ship(), payload.mode(), payload.aim(), observer,
                Optional.of(StationAttackPrincipal.from(command).provenance()), command.tick());
        if (result.isApplied()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(TractorFaultTranslation.translate(result.refusal().orElseThrow()),
                command.session().ship(), command.session().station()));
    }
}
