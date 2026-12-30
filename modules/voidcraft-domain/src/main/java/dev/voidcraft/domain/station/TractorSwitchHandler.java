package dev.voidcraft.domain.station;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorCommandResult;
import dev.voidcraft.domain.tractor.TractorSystem;
import dev.voidcraft.model.component.ComponentKey;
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
 * Applies {@code voidcraft:tractor.set_switch} (tractor v2): one of the crew's switches (Arm, Stay armed, Auto
 * re-latch, Power) on one emitter, or on every emitter aboard the commanding ship.
 *
 * <p>The pipeline has decided who may send it, as for the mode: a seat whose role holds the TRACTOR domain, under
 * its own lease, at a console of the ship. Stage 9 resolves one emitter aboard the session's own ship, or the
 * session's own ship for all of them.
 */
@CalledOn(ThreadRole.GAME)
public final class TractorSwitchHandler implements StationCommandHandler {

    private final ComponentRegistry components;
    private final TractorSystem tractors;

    /**
     * @param components the registry stage 9 resolves against
     * @param tractors the authoritative tractor system
     */
    public TractorSwitchHandler(ComponentRegistry components, TractorSystem tractors) {
        this.components = Objects.requireNonNull(components, "components");
        this.tractors = Objects.requireNonNull(tractors, "tractors");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.TRACTOR_SET_SWITCH;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.TractorSwitchPayload
                && (target instanceof CommandTarget.OnComponent || target instanceof CommandTarget.OnShip);
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        boolean ok;
        if (command.envelope().target() instanceof CommandTarget.OnShip onShip) {
            ShipKey named = onShip.ship();
            ok = named.equals(command.session().ship()) && named.equals(command.envelope().ship().ship());
        } else {
            ok = TractorModeHandler.emitterAboard(components, command);
        }
        return ok ? Optional.empty()
                : Optional.of(StationFault.of(StationFaultCode.TARGET_UNAVAILABLE,
                        command.session().ship(), command.session().station()));
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        CommandPayload.TractorSwitchPayload payload =
                (CommandPayload.TractorSwitchPayload) command.envelope().payload();
        Optional<ComponentKey> emitter = command.envelope().target() instanceof CommandTarget.OnComponent one
                ? Optional.of(one.component()) : Optional.empty();
        TractorCommandResult result = tractors.setSwitch(TractorCommandOrigin.SERVER, command.envelope().ship(),
                emitter, payload.which(), payload.on(), command.tick());
        if (result.isApplied()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(TractorFaultTranslation.translate(result.refusal().orElseThrow()),
                command.session().ship(), command.session().station()));
    }
}
