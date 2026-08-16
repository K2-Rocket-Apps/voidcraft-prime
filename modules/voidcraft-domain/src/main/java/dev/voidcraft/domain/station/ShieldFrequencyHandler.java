package dev.voidcraft.domain.station;

import dev.voidcraft.domain.shield.ShieldCommandOrigin;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Objects;
import java.util.Optional;

/**
 * Applies {@code voidcraft:shield.set_frequency} through the Issue #22 shield power system.
 *
 * <p>Tactical's frequency-warfare control. The pipeline has already proved role, lease, rate, and
 * context; stage 10 lets the shield system refuse a target outside the fixed design range with a
 * named fault.
 */
@CalledOn(ThreadRole.GAME)
public final class ShieldFrequencyHandler implements StationCommandHandler {

    private final ShieldPowerSystem shields;

    /**
     * @param shields the authoritative shield power system
     */
    public ShieldFrequencyHandler(ShieldPowerSystem shields) {
        this.shields = Objects.requireNonNull(shields, "shields");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.SHIELD_SET_FREQUENCY;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.ShieldFrequencyPayload
                && target instanceof CommandTarget.OnRegion;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        ShieldRegion region = ((CommandTarget.OnRegion) command.envelope().target()).region();
        int targetDeciGhz = ((CommandPayload.ShieldFrequencyPayload) command.envelope().payload())
                .targetDeciGhz();
        ShieldResult<Integer> result = shields.setFrequencyTarget(
                ShieldCommandOrigin.SERVER, command.envelope().ship(), region, targetDeciGhz);
        if (result.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(
                ShieldFaultTranslation.translate(result.fault().orElseThrow().code()),
                command.session().ship(),
                command.session().station()));
    }
}
