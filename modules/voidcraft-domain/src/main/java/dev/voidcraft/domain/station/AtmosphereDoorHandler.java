package dev.voidcraft.domain.station;

import dev.voidcraft.domain.atmosphere.DoorCommandPort;
import dev.voidcraft.domain.atmosphere.DoorRequestFault;
import dev.voidcraft.domain.atmosphere.DoorRequestResult;
import dev.voidcraft.domain.component.ComponentRegistry;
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

/** Applies {@code voidcraft:atmosphere.request_door} through Issue #30's P3/P6/P8 path. */
@CalledOn(ThreadRole.GAME)
public final class AtmosphereDoorHandler implements StationCommandHandler {

    private final ComponentRegistry components;
    private final DoorCommandPort doors;

    public AtmosphereDoorHandler(
            ComponentRegistry components, DoorCommandPort doors) {
        this.components = Objects.requireNonNull(components, "components");
        this.doors = Objects.requireNonNull(doors, "doors");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.ATMOSPHERE_REQUEST_DOOR;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.DoorControlPayload
                && target instanceof CommandTarget.OnComponent;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        ComponentKey component =
                ((CommandTarget.OnComponent) command.envelope().target()).component();
        return components.get(component, command.session().ship()).isAvailable()
                ? Optional.empty()
                : Optional.of(fault(command, StationFaultCode.TARGET_UNAVAILABLE));
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        ComponentKey door =
                ((CommandTarget.OnComponent) command.envelope().target()).component();
        CommandPayload.DoorControlPayload payload =
                (CommandPayload.DoorControlPayload) command.envelope().payload();
        DoorRequestResult result = doors.requestDoor(
                command.envelope().ship(), door, payload.command(), command.tick());
        if (result.isAccepted()) {
            return Optional.empty();
        }
        return Optional.of(fault(command, translate(result.fault().orElseThrow())));
    }

    private static StationFaultCode translate(DoorRequestFault fault) {
        return switch (fault) {
            case SHIP_UNKNOWN, SHIP_NOT_ACTIVE, EPOCH_SUPERSEDED ->
                    StationFaultCode.LIFECYCLE_INVALIDATED;
            case QUEUE_FULL -> StationFaultCode.INSUFFICIENT_RESOURCE;
            case COMPONENT_UNKNOWN, NOT_A_DOOR, AUTOMATIC_REQUIRES_BULKHEAD,
                    TOPOLOGY_UNAVAILABLE -> StationFaultCode.COMPONENT_UNAVAILABLE;
        };
    }

    private static StationFault fault(
            AdmittedCommand command, StationFaultCode code) {
        return StationFault.of(
                code, command.session().ship(), command.session().station());
    }
}
