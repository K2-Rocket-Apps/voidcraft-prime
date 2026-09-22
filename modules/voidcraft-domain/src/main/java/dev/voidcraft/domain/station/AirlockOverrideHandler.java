package dev.voidcraft.domain.station;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.DoorOverridePort;
import dev.voidcraft.domain.atmosphere.DoorRequestFault;
import dev.voidcraft.domain.atmosphere.DoorRequestResult;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Objects;
import java.util.Optional;

/**
 * Applies {@code voidcraft:atmosphere.request_override}: the hand crank on one door.
 *
 * <p>This is the most abusable surface in the airlock, and it is deliberately the most tightly
 * described. It bypasses the pressure interlock and <b>nothing else</b>: authentication, the
 * Damage Control domain, the exterior-access entitlement, the control lease, the station context,
 * the lifecycle fence, the revision-fenced P8 commit, and the ADR-0018 audit all still run in
 * front of it, and the gas that then moves is the ordinary ADR-0034 flow through an aperture that
 * is now open. It creates no gas and destroys none.
 *
 * <p>It needs no watts, because the ship it exists for is the one whose reactor is out. That is
 * why it is entitled rather than gated on some measurable "deadness": a mechanism test would be
 * both gameable — anyone holding a Power lease can open a breaker — and wrong, since the hull a
 * crew most needs to crank open is exactly the one whose instrumentation has stopped answering.
 * The answer to abuse here is the entitlement and the audit, and this issue's ADR says so plainly
 * rather than implying a protection that is not there.
 */
@CalledOn(ThreadRole.GAME)
public final class AirlockOverrideHandler implements StationCommandHandler {

    private final ComponentRegistry components;
    private final DoorOverridePort doors;

    public AirlockOverrideHandler(ComponentRegistry components, DoorOverridePort doors) {
        this.components = Objects.requireNonNull(components, "components");
        this.doors = Objects.requireNonNull(doors, "doors");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.ATMOSPHERE_REQUEST_OVERRIDE;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.AirlockOverridePayload
                && target instanceof CommandTarget.OnComponent;
    }

    /**
     * Stage 6: every override needs the exterior-access entitlement, whichever door it names.
     *
     * <p>It does not ask whether <em>this</em> door faces space, and that is deliberate. Answering
     * that question would mean reading topology at stage 6, before the context and target stages
     * have run; and the authority is the same either way, because what an override buys is the
     * right to move gas the interlock had decided must not move. A door between two rooms is a
     * smaller version of the same decision, not a different one.
     *
     * @param command the admitted command
     * @param permissions the server's role table
     * @return a refusal, or empty when the request is entitled
     */
    @Override
    public Optional<StationFault> authorize(
            AdmittedCommand command, StationPermissions permissions) {
        if (!permissions.mayAccessExterior(command.session().role())) {
            return Optional.of(fault(command, StationFaultCode.NO_PERMISSION));
        }
        return Optional.empty();
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        ComponentKey component =
                ((CommandTarget.OnComponent) command.envelope().target()).component();
        ComponentResult<ComponentRecord> found =
                components.get(component, command.session().ship());
        if (!found.isAvailable() || !AtmosphereTypes.DOOR.equals(found.orElseThrow().typeId())) {
            return Optional.of(fault(command, StationFaultCode.TARGET_UNAVAILABLE));
        }
        return Optional.empty();
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        ComponentKey door =
                ((CommandTarget.OnComponent) command.envelope().target()).component();
        DoorRequestResult result =
                doors.overrideDoor(command.envelope().ship(), door, command.tick());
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
            case COMPONENT_UNKNOWN, NOT_A_DOOR -> StationFaultCode.TARGET_UNAVAILABLE;
            case AUTOMATIC_REQUIRES_BULKHEAD, TOPOLOGY_UNAVAILABLE, PRESSURE_INTERLOCK ->
                    StationFaultCode.COMPONENT_UNAVAILABLE;
        };
    }

    private static StationFault fault(AdmittedCommand command, StationFaultCode code) {
        return StationFault.of(code, command.session().ship(), command.session().station());
    }
}
