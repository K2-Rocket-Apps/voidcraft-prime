package dev.voidcraft.domain.station;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorCommandResult;
import dev.voidcraft.domain.tractor.TractorSystem;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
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
 * Applies {@code voidcraft:tractor.set_mode} (ADR-0072 D8).
 *
 * <p>The pipeline has already decided everything a handler must not: that a client with a session
 * sent it, in sequence and within rate, for a ship that is loaded, from a seat whose role holds the
 * WEAPONS domain (Tactical — never the Helm), under that seat's own control lease, from where the
 * console is. Stage 9 resolves the emitter aboard the session's own ship. Stage 10 hands the tractor
 * system the desired mode with the two things only the server may supply: the principal this admitted
 * command mints for the protection policy, and — for a designated engage — the seat's own observer,
 * resolved from the session, so the designation that is later spent is this seat's and nobody
 * else's. The payload names no ship.
 */
@CalledOn(ThreadRole.GAME)
public final class TractorModeHandler implements StationCommandHandler {

    private final ComponentRegistry components;
    private final TractorSystem tractors;
    private final ObserverDirectory observers;

    /**
     * @param components the registry stage 9 resolves against
     * @param tractors the authoritative tractor system
     * @param observers how a seated session becomes its observer, for a designated engage
     */
    public TractorModeHandler(ComponentRegistry components, TractorSystem tractors, ObserverDirectory observers) {
        this.components = Objects.requireNonNull(components, "components");
        this.tractors = Objects.requireNonNull(tractors, "tractors");
        this.observers = Objects.requireNonNull(observers, "observers");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.TRACTOR_SET_MODE;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.TractorModePayload && target instanceof CommandTarget.OnComponent;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        return emitterAboard(components, command)
                ? Optional.empty()
                : Optional.of(StationFault.of(
                        StationFaultCode.TARGET_UNAVAILABLE, command.session().ship(), command.session().station()));
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        ComponentKey emitter = ((CommandTarget.OnComponent) command.envelope().target()).component();
        CommandPayload.TractorModePayload payload = (CommandPayload.TractorModePayload) command.envelope().payload();
        var observer = payload.aim() == TractorAim.DESIGNATED
                ? observers.observerFor(command.session()).map(ObserverContext::id)
                : Optional.<dev.voidcraft.model.sensor.ObserverId>empty();
        TractorCommandResult result = tractors.requestMode(
                TractorCommandOrigin.SERVER, command.envelope().ship(), emitter, payload.mode(), payload.aim(),
                observer, Optional.of(StationAttackPrincipal.from(command).provenance()), command.tick());
        if (result.isApplied()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(TractorFaultTranslation.translate(result.refusal().orElseThrow()),
                command.session().ship(), command.session().station()));
    }

    /** Whether the command's target is a tractor emitter aboard the session's own ship. */
    static boolean emitterAboard(ComponentRegistry components, AdmittedCommand command) {
        ComponentKey emitter = ((CommandTarget.OnComponent) command.envelope().target()).component();
        ComponentResult<ComponentRecord> found = components.get(emitter, command.session().ship());
        return found.isAvailable() && TractorTypes.isEmitter(found.orElseThrow().typeId());
    }
}
