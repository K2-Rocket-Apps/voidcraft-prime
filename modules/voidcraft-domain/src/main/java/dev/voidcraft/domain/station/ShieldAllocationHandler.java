package dev.voidcraft.domain.station;

import dev.voidcraft.domain.shield.ShieldCommandOrigin;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.model.power.PowerPriority;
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
 * Applies {@code voidcraft:shield.set_allocation} through the Issue #21 shield power system.
 *
 * <p>Engineering's half: ranks every emitter of one region in the ADR-0016 shedding order, so a
 * starving ship sheds the quadrants the crew chose to sacrifice.
 */
@CalledOn(ThreadRole.GAME)
public final class ShieldAllocationHandler implements StationCommandHandler {

    private final ShieldPowerSystem shields;

    /**
     * @param shields the authoritative shield power system
     */
    public ShieldAllocationHandler(ShieldPowerSystem shields) {
        this.shields = Objects.requireNonNull(shields, "shields");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.SHIELD_SET_ALLOCATION;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.ShieldAllocationPayload
                && target instanceof CommandTarget.OnRegion;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        ShieldRegion region = ((CommandTarget.OnRegion) command.envelope().target()).region();
        PowerPriority priority =
                ((CommandPayload.ShieldAllocationPayload) command.envelope().payload()).priority();
        ShieldResult<PowerPriority> result = shields.setAllocationPriority(
                ShieldCommandOrigin.SERVER,
                command.envelope().ship(),
                region,
                priority);
        if (result.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(
                ShieldFaultTranslation.translate(result.fault().orElseThrow().code()),
                command.session().ship(),
                command.session().station()));
    }
}
