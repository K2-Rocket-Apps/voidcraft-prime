package dev.voidcraft.domain.station;

import dev.voidcraft.domain.shield.ShieldCommandOrigin;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.model.shield.ShieldColour;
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
 * Applies {@code voidcraft:shield.set_colour} through the shield power system (ADR-0063 D13).
 *
 * <p>Tactical's bubble-colour control. The pipeline has already proved role (the SHIELDS domain),
 * lease, rate, and context; the ship is the envelope's own, so the only target shape is
 * {@link CommandTarget.None}. Stage 10 hands the colour to the shield system as a SERVER-origin
 * command, exactly as {@link ShieldFrequencyHandler} does for a frequency.
 */
@CalledOn(ThreadRole.GAME)
public final class ShieldColourHandler implements StationCommandHandler {

    private final ShieldPowerSystem shields;

    /**
     * @param shields the authoritative shield power system
     */
    public ShieldColourHandler(ShieldPowerSystem shields) {
        this.shields = Objects.requireNonNull(shields, "shields");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.SHIELD_SET_COLOUR;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.ShieldColourPayload
                && target instanceof CommandTarget.None;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        ShieldColour colour = ((CommandPayload.ShieldColourPayload) command.envelope().payload()).colour();
        ShieldResult<ShieldColour> result = shields.setColour(
                ShieldCommandOrigin.SERVER, command.envelope().ship(), colour);
        if (result.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(
                ShieldFaultTranslation.translate(result.fault().orElseThrow().code()),
                command.session().ship(),
                command.session().station()));
    }
}
