package dev.voidcraft.domain.station;

import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import java.util.Objects;
import java.util.Optional;

/** Engineering's mode changes use the normal POWER lease and station command pipeline. */
public final class EmergencyPowerModeHandler implements StationCommandHandler {

    private final PowerNetworkSystem power;

    public EmergencyPowerModeHandler(PowerNetworkSystem power) {
        this.power = Objects.requireNonNull(power, "power");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.POWER_SET_EMERGENCY_MODE;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.EmergencyPowerModePayload && target instanceof CommandTarget.OnShip;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        var named = ((CommandTarget.OnShip) command.envelope().target()).ship();
        return named.equals(command.session().ship()) && named.equals(command.envelope().ship().ship())
                ? Optional.empty() : refused(command);
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        var mode = ((CommandPayload.EmergencyPowerModePayload) command.envelope().payload()).mode();
        return power.configureEmergency(command.envelope().ship(), mode) ? Optional.empty() : refused(command);
    }

    private static Optional<StationFault> refused(AdmittedCommand command) {
        return Optional.of(StationFault.of(StationFaultCode.TARGET_UNAVAILABLE,
                command.session().ship(), command.session().station()));
    }
}
