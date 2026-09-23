package dev.voidcraft.domain.station;

import dev.voidcraft.domain.atmosphere.AirlockCommandPort;
import dev.voidcraft.domain.atmosphere.AirlockRequestFault;
import dev.voidcraft.domain.atmosphere.AirlockRequestResult;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.atmosphere.AirlockSide;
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
 * Applies {@code voidcraft:atmosphere.request_airlock} through Issue #129's P3/P6/P8 path.
 *
 * <p>It validates and delegates, exactly as {@link AtmosphereDoorHandler} does: the cycle's own
 * mutation is a revision-fenced P8 write inside {@code AirlockSystem}, and the doors it moves go
 * through the one door intake that already existed. Nothing here writes a cell or a component.
 *
 * <p>The one thing it adds to the door handler's shape is stage 6's second half: cycling a lock is
 * a different authority from working the doors inside the ship, because a lock is the one thing
 * that connects the ship to space. That is the first exterior-access policy this project has,
 * recorded in {@link StationPermissions#mayAccessExterior}.
 */
@CalledOn(ThreadRole.GAME)
public final class AirlockCycleHandler implements StationCommandHandler {

    private final ComponentRegistry components;
    private final AirlockCommandPort airlocks;

    public AirlockCycleHandler(ComponentRegistry components, AirlockCommandPort airlocks) {
        this.components = Objects.requireNonNull(components, "components");
        this.airlocks = Objects.requireNonNull(airlocks, "airlocks");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.ATMOSPHERE_REQUEST_AIRLOCK;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.AirlockCyclePayload
                && target instanceof CommandTarget.OnComponent;
    }

    /**
     * Stage 6: cycling a lock needs the exterior-access entitlement, whichever way it runs.
     *
     * <p>An earlier draft entitled only the outward half, on the reasoning that moving between a
     * lock and the ship is ordinary door work. Independent review showed that reasoning walks
     * around itself: a lock is a two-step path, and an actor who may run either step unentitled can
     * run both. Open an evacuated lock's outer door — permitted, because the interlock is about
     * pressure and an empty lock has none — let someone in, shut it, then cycle inward and open the
     * inner one. Two unentitled moves, one stranger aboard.
     *
     * <p>So the entitlement is about the lock rather than about the direction, which is both
     * simpler and what the words already meant: an airlock's whole purpose is the exterior.
     * A Damage Control domain without it still works every ordinary door and bulkhead on the ship;
     * what it cannot do is run the thing that connects the ship to space.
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

    /**
     * Stage 9: the named component exists on this session's ship <i>and</i> is a controller.
     *
     * <p>Merged into one {@link StationFaultCode#TARGET_UNAVAILABLE} for the reason the door
     * handler merges its pair: two distinguishable answers let a lease holder enumerate component
     * keys and read back each one's type.
     *
     * @param command the admitted command
     * @return a refusal, or empty when the target resolves to an airlock controller
     */
    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        ComponentKey component =
                ((CommandTarget.OnComponent) command.envelope().target()).component();
        ComponentResult<ComponentRecord> found =
                components.get(component, command.session().ship());
        if (!found.isAvailable()
                || !AtmosphereTypes.AIRLOCK_CONTROLLER.equals(found.orElseThrow().typeId())) {
            return Optional.of(fault(command, StationFaultCode.TARGET_UNAVAILABLE));
        }
        return Optional.empty();
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        ComponentKey controller =
                ((CommandTarget.OnComponent) command.envelope().target()).component();
        CommandPayload.AirlockCyclePayload payload =
                (CommandPayload.AirlockCyclePayload) command.envelope().payload();
        AirlockRequestResult result = airlocks.requestCycle(
                command.envelope().ship(), controller, payload.side(), command.tick());
        if (result.isAccepted()) {
            return Optional.empty();
        }
        return Optional.of(fault(command, translate(result.fault().orElseThrow())));
    }

    /**
     * The P3 intake's named refusal as the protocol's own taxonomy.
     *
     * @param fault the intake's refusal
     * @return the station fault code to report
     */
    private static StationFaultCode translate(AirlockRequestFault fault) {
        return switch (fault) {
            case SHIP_UNKNOWN, SHIP_NOT_ACTIVE, EPOCH_SUPERSEDED ->
                    StationFaultCode.LIFECYCLE_INVALIDATED;
            case COMPONENT_UNKNOWN, NOT_AN_AIRLOCK_CONTROLLER ->
                    StationFaultCode.TARGET_UNAVAILABLE;
            case QUEUE_FULL -> StationFaultCode.INSUFFICIENT_RESOURCE;
        };
    }

    private static StationFault fault(AdmittedCommand command, StationFaultCode code) {
        return StationFault.of(code, command.session().ship(), command.session().station());
    }
}
