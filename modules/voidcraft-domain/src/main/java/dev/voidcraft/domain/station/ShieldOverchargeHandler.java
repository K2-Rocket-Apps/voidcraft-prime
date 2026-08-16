package dev.voidcraft.domain.station;

import dev.voidcraft.domain.shield.ShieldCommandOrigin;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Objects;
import java.util.Optional;

/**
 * Applies {@code voidcraft:shield.set_overcharge} through the Issue #21 shield power system.
 *
 * <p>Tactical's risk decision. The pipeline has already proved role, lease, rate, and context;
 * stage 10 lets the shield system refuse the configured maximum, a collapsed or tripped region,
 * and every other state reason with a named fault. The commanding station's cell rides along so
 * an overcharge-driven collapse can consequence the console that asked for it.
 */
@CalledOn(ThreadRole.GAME)
public final class ShieldOverchargeHandler implements StationCommandHandler {

    private final StationRegistry stations;
    private final ShieldPowerSystem shields;

    /**
     * @param stations the registry the commanding console's cell is read from
     * @param shields the authoritative shield power system
     */
    public ShieldOverchargeHandler(StationRegistry stations, ShieldPowerSystem shields) {
        this.stations = Objects.requireNonNull(stations, "stations");
        this.shields = Objects.requireNonNull(shields, "shields");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.SHIELD_SET_OVERCHARGE;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.ShieldOverchargePayload
                && target instanceof CommandTarget.OnRegion;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        ShieldRegion region = ((CommandTarget.OnRegion) command.envelope().target()).region();
        int permille = ((CommandPayload.ShieldOverchargePayload) command.envelope().payload())
                .targetPermille();
        ShieldResult<Integer> result = shields.setOverchargeTarget(
                ShieldCommandOrigin.SERVER,
                command.envelope().ship(),
                region,
                permille,
                stations.descriptor(command.session().station()).map(StationDescriptor::cell));
        if (result.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(
                ShieldFaultTranslation.translate(result.fault().orElseThrow().code()),
                command.session().ship(),
                command.session().station()));
    }
}
