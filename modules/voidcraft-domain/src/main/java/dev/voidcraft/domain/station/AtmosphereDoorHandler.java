package dev.voidcraft.domain.station;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.DoorCommandPort;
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
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Objects;
import java.util.Optional;

/**
 * Applies {@code voidcraft:atmosphere.request_door} through Issue #30's P3/P6/P8 path.
 *
 * <p>Issue #100 owns this handler's contract: the Damage Control station command path that makes
 * Issue #28's "command paths for doors/bulkheads remain validated through stations" true in the
 * domain, proved end to end against a fake ship. Issue #128 registers the two Minecraft door
 * blocks, so this path is reachable in a running game after a player builds one. It validates and
 * delegates; it never writes a cell, and the revision-fenced {@code setDoorControl} inside
 * {@code CompartmentTopologySystem} stays the only mutation path.
 *
 * <p>The kind's disposition is {@code ACTION}, so two door throws in one tick are two intentions
 * and neither supersedes the other. That property lives on the kind, so nothing here enforces it.
 */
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

    /**
     * Stage 9: the named component exists on this session's ship <i>and</i> is a door.
     *
     * <p>Both questions answer with the same {@link StationFaultCode#TARGET_UNAVAILABLE}. Telling
     * "there is no such component" apart from "that component is not a door" would let anyone
     * holding a Damage Control lease enumerate component keys and read back each one's type, and
     * the fault taxonomy merges exactly that pair for exactly that reason. Answering it here also
     * keeps a permanent mismatch out of the transient {@code COMPONENT_UNAVAILABLE} bucket a
     * client is entitled to retry.
     *
     * @param command the admitted command
     * @return a refusal, or empty when the target resolves to a door
     */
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
        CommandPayload.DoorControlPayload payload =
                (CommandPayload.DoorControlPayload) command.envelope().payload();
        DoorRequestResult result = doors.requestDoor(
                command.envelope().ship(), door, payload.command(), command.tick());
        if (result.isAccepted()) {
            return Optional.empty();
        }
        return Optional.of(fault(command, translate(result.fault().orElseThrow())));
    }

    /**
     * The P3 intake's named refusal as the protocol's own taxonomy.
     *
     * <p>{@code COMPONENT_UNKNOWN} and {@code NOT_A_DOOR} are the same pair stage 9 already
     * merges, and through this handler they are unreachable: {@code StationCommandBus.dispatch}
     * calls {@link #resolveTarget} and {@link #apply} as adjacent statements on the game thread
     * inside one P3 drain, so nothing mutates the registry between them. They are mapped anyway
     * because {@link DoorCommandPort} is a module boundary that must refuse any caller safely, and
     * a refusal that arrives through it must not become an oracle either.
     *
     * <p>{@code PRESSURE_INTERLOCK} joins the transient {@code COMPONENT_UNAVAILABLE} bucket
     * rather than the permanent one, and that is the honest classification: the door exists, it is
     * a door, and it will open the moment the differential across it comes inside its rating —
     * which is exactly what cycling the airlock does. A client told "degraded" would stop asking.
     *
     * @param fault the intake's refusal
     * @return the station fault code to report
     */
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

    private static StationFault fault(
            AdmittedCommand command, StationFaultCode code) {
        return StationFault.of(
                code, command.session().ship(), command.session().station());
    }
}
