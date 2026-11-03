package dev.voidcraft.domain.station;

import dev.voidcraft.domain.shield.ShieldCommandOrigin;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldRaiseGate;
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
 * Applies {@code voidcraft:shield.set_enabled} through the shield power system.
 *
 * <p>Tactical's shield ON/OFF control. The pipeline has already proved role (the SHIELDS domain),
 * lease, rate, and context; the ship is the envelope's own, so the only target shape is
 * {@link CommandTarget.None}. Stage 10 hands the request to the shield system as a SERVER-origin
 * command, exactly as {@link ShieldColourHandler} does for a colour.
 */
@CalledOn(ThreadRole.GAME)
public final class ShieldEnabledHandler implements StationCommandHandler {

    private final ShieldPowerSystem shields;
    private final ShieldRaiseGate raiseGate;

    /**
     * @param shields the authoritative shield power system
     */
    public ShieldEnabledHandler(ShieldPowerSystem shields) {
        this(shields, ShieldRaiseGate.NONE);
    }

    /**
     * @param shields the authoritative shield power system
     * @param raiseGate ADR-0148's stealth field, which takes a raise during camouflage or a cloak over as a
     *     controlled decloak
     */
    public ShieldEnabledHandler(ShieldPowerSystem shields, ShieldRaiseGate raiseGate) {
        this.shields = Objects.requireNonNull(shields, "shields");
        this.raiseGate = Objects.requireNonNull(raiseGate, "raiseGate");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.SHIELD_SET_ENABLED;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.ShieldEnabledPayload
                && target instanceof CommandTarget.None;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        boolean enabled = ((CommandPayload.ShieldEnabledPayload) command.envelope().payload()).enabled();
        if (enabled && raiseGate.deferRaise(command.envelope().ship().ship())) {
            // The stealth field drops first and raises the shields itself when its recovery ends.
            return Optional.empty();
        }
        ShieldResult<Boolean> result = shields.setEnabled(
                ShieldCommandOrigin.SERVER, command.envelope().ship(), enabled);
        if (result.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(
                ShieldFaultTranslation.translate(result.fault().orElseThrow().code()),
                command.session().ship(),
                command.session().station()));
    }
}
