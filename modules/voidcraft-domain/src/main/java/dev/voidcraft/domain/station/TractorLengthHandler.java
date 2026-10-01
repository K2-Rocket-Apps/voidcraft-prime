package dev.voidcraft.domain.station;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorCommandResult;
import dev.voidcraft.domain.tractor.TractorSystem;
import dev.voidcraft.model.component.ComponentKey;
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
 * Applies {@code voidcraft:tractor.set_length} (ADR-0081 D2): one emitter's tow length, clamped by the
 * tractor system to the emitter's own standoff and range and written to its component, which a TOW beam
 * the emitter holds reels its tether to.
 *
 * <p>The pipeline has decided who may send it — a seat whose role holds WEAPONS, under its own lease, at
 * a console of the ship the emitter is aboard — exactly as for the mode and strength. Stage 9 resolves the
 * emitter aboard the session's own ship; the payload is a length and names nothing else.
 */
@CalledOn(ThreadRole.GAME)
public final class TractorLengthHandler implements StationCommandHandler {

    private final ComponentRegistry components;
    private final TractorSystem tractors;

    /**
     * @param components the registry stage 9 resolves against
     * @param tractors the authoritative tractor system
     */
    public TractorLengthHandler(ComponentRegistry components, TractorSystem tractors) {
        this.components = Objects.requireNonNull(components, "components");
        this.tractors = Objects.requireNonNull(tractors, "tractors");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.TRACTOR_SET_LENGTH;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.TractorLengthPayload && target instanceof CommandTarget.OnComponent;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        return TractorModeHandler.emitterAboard(components, command)
                ? Optional.empty()
                : Optional.of(StationFault.of(StationFaultCode.TARGET_UNAVAILABLE,
                        command.session().ship(), command.session().station()));
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        ComponentKey emitter = ((CommandTarget.OnComponent) command.envelope().target()).component();
        CommandPayload.TractorLengthPayload payload =
                (CommandPayload.TractorLengthPayload) command.envelope().payload();
        TractorCommandResult result = payload.relative()
                ? tractors.stepTowLength(TractorCommandOrigin.SERVER, command.envelope().ship(), emitter,
                        payload.decimetres(), command.tick())
                : tractors.setTowLength(TractorCommandOrigin.SERVER, command.envelope().ship(), emitter,
                        payload.decimetres(), command.tick());
        if (result.isApplied()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(TractorFaultTranslation.translate(result.refusal().orElseThrow()),
                command.session().ship(), command.session().station()));
    }
}
