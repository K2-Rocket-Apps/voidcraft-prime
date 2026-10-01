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
 * Applies {@code voidcraft:tractor.set_strength} (ADR-0072 D8): one emitter's strength setting,
 * written to its component, which the next tick's demand and force cap read.
 */
@CalledOn(ThreadRole.GAME)
public final class TractorStrengthHandler implements StationCommandHandler {

    private final ComponentRegistry components;
    private final TractorSystem tractors;

    /**
     * @param components the registry stage 9 resolves against
     * @param tractors the authoritative tractor system
     */
    public TractorStrengthHandler(ComponentRegistry components, TractorSystem tractors) {
        this.components = Objects.requireNonNull(components, "components");
        this.tractors = Objects.requireNonNull(tractors, "tractors");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.TRACTOR_SET_STRENGTH;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.TractorStrengthPayload && target instanceof CommandTarget.OnComponent;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        return TractorModeHandler.emitterAboard(components, command)
                ? Optional.empty()
                : Optional.of(StationFault.of(
                        StationFaultCode.TARGET_UNAVAILABLE, command.session().ship(), command.session().station()));
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        ComponentKey emitter = ((CommandTarget.OnComponent) command.envelope().target()).component();
        CommandPayload.TractorStrengthPayload payload =
                (CommandPayload.TractorStrengthPayload) command.envelope().payload();
        TractorCommandResult result = payload.relative()
                ? tractors.stepStrength(TractorCommandOrigin.SERVER, command.envelope().ship(), emitter,
                        payload.permille(), command.tick())
                : tractors.setStrength(TractorCommandOrigin.SERVER, command.envelope().ship(), emitter,
                        payload.permille(), command.tick());
        if (result.isApplied()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(TractorFaultTranslation.translate(result.refusal().orElseThrow()),
                command.session().ship(), command.session().station()));
    }
}
