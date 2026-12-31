package dev.voidcraft.domain.station;

import dev.voidcraft.domain.power.PowerAllocationSystem;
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
 * Applies {@code voidcraft:power.release_life_support_lock}: the lock is off until power returns. Refused as
 * {@link StationFaultCode#TARGET_UNAVAILABLE} when nothing on the ship is locked.
 */
@CalledOn(ThreadRole.GAME)
public final class LifeSupportLockHandler implements StationCommandHandler {

    private final PowerAllocationSystem allocation;

    /** @param allocation the P5 solver that holds the lock */
    public LifeSupportLockHandler(PowerAllocationSystem allocation) {
        this.allocation = Objects.requireNonNull(allocation, "allocation");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.POWER_RELEASE_LIFE_SUPPORT_LOCK;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.LifeSupportLockReleasePayload
                && target instanceof CommandTarget.OnShip;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        var named = ((CommandTarget.OnShip) command.envelope().target()).ship();
        boolean ours = named.equals(command.session().ship()) && named.equals(command.envelope().ship().ship());
        return ours && allocation.lifeSupportStatus(named).active() ? Optional.empty() : refused(command);
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        return allocation.releaseLifeSupportLock(command.envelope().ship()) ? Optional.empty() : refused(command);
    }

    private static Optional<StationFault> refused(AdmittedCommand command) {
        return Optional.of(StationFault.of(StationFaultCode.TARGET_UNAVAILABLE,
                command.session().ship(), command.session().station()));
    }
}
