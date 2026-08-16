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
 * Applies {@code voidcraft:shield.set_reinforcement} through the Issue #22 shield power system.
 *
 * <p>Tactical's other frequency-warfare control. The pipeline has already proved role, lease,
 * rate, and context; stage 10 lets the shield system refuse the configured maximum and a
 * disabled or collapsed region with a named fault.
 */
@CalledOn(ThreadRole.GAME)
public final class ShieldReinforcementHandler implements StationCommandHandler {

    private final ShieldPowerSystem shields;

    /**
     * @param shields the authoritative shield power system
     */
    public ShieldReinforcementHandler(ShieldPowerSystem shields) {
        this.shields = Objects.requireNonNull(shields, "shields");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.SHIELD_SET_REINFORCEMENT;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.ShieldReinforcementPayload
                && target instanceof CommandTarget.OnRegion;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        ShieldRegion region = ((CommandTarget.OnRegion) command.envelope().target()).region();
        int permille = ((CommandPayload.ShieldReinforcementPayload) command.envelope().payload())
                .permille();
        ShieldResult<Integer> result = shields.setReinforcement(
                ShieldCommandOrigin.SERVER, command.envelope().ship(), region, permille);
        if (result.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(
                ShieldFaultTranslation.translate(result.fault().orElseThrow().code()),
                command.session().ship(),
                command.session().station()));
    }
}
