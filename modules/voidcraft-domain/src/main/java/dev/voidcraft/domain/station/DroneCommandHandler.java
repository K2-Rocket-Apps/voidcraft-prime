package dev.voidcraft.domain.station;

import dev.voidcraft.domain.drone.DroneCommandPort;
import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.drone.DroneFaultCode;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Damage Control's DRONES tab orders (repair drone spec section 14), one handler per kind. The bus has already
 * checked the session's DAMAGE_CONTROL authority, the lease and the ship; the drone system then judges the order
 * against fleet state, including the Fleet Battle lock, so a client can never launch a drone the server forbids.
 */
@CalledOn(ThreadRole.GAME)
public final class DroneCommandHandler implements StationCommandHandler {

    private final StationCommandKind kind;
    private final Class<? extends DroneCommand> order;
    private final DroneCommandPort drones;
    private final ResultObserver observer;

    /** Delivers the committed drone result to the session that submitted this exact sequence. */
    @FunctionalInterface
    public interface ResultObserver {
        void resolved(dev.voidcraft.model.station.SessionKey session, long sequence, Optional<DroneFaultCode> refusal);
    }

    private DroneCommandHandler(StationCommandKind kind, Class<? extends DroneCommand> order,
            DroneCommandPort drones, ResultObserver observer) {
        this.observer = observer;
        this.kind = Objects.requireNonNull(kind, "kind");
        this.order = Objects.requireNonNull(order, "order");
        this.drones = Objects.requireNonNull(drones, "drones");
    }

    /**
     * @param drones the drone system
     * @return a handler for every drone kind
     */
    public static List<StationCommandHandler> all(DroneCommandPort drones) {
        return all(drones, (session, sequence, refusal) -> {});
    }

    public static List<StationCommandHandler> all(DroneCommandPort drones, ResultObserver observer) {
        return List.of(
                new DroneCommandHandler(StationCommandKinds.DRONE_SET_AUTO, DroneCommand.SetAuto.class,
                        drones, observer),
                new DroneCommandHandler(StationCommandKinds.DRONE_SET_PRIORITY, DroneCommand.SetPriority.class,
                        drones, observer),
                new DroneCommandHandler(StationCommandKinds.DRONE_SET_BEHAVIOR, DroneCommand.SetBehavior.class,
                        drones, observer),
                new DroneCommandHandler(StationCommandKinds.DRONE_LAUNCH, DroneCommand.Launch.class,
                        drones, observer),
                new DroneCommandHandler(StationCommandKinds.DRONE_RECALL, DroneCommand.Recall.class,
                        drones, observer),
                new DroneCommandHandler(StationCommandKinds.DRONE_RECALL_ALL, DroneCommand.RecallAll.class,
                        drones, observer),
                new DroneCommandHandler(StationCommandKinds.DRONE_ASSIGN_TASK, DroneCommand.AssignTask.class,
                        drones, observer),
                new DroneCommandHandler(StationCommandKinds.DRONE_PAUSE, DroneCommand.Pause.class,
                        drones, observer),
                new DroneCommandHandler(StationCommandKinds.DRONE_RESUME, DroneCommand.Resume.class,
                        drones, observer),
                new DroneCommandHandler(StationCommandKinds.DRONE_FABRICATE, DroneCommand.Fabricate.class,
                        drones, observer),
                new DroneCommandHandler(StationCommandKinds.DRONE_CANCEL_FABRICATION,
                        DroneCommand.CancelFabrication.class,
                        drones, observer),
                new DroneCommandHandler(StationCommandKinds.DRONE_SERVICE, DroneCommand.Service.class,
                        drones, observer),
                new DroneCommandHandler(StationCommandKinds.COMMAND_RECALL_DRONES, DroneCommand.RecallAll.class,
                        drones, observer));
    }

    @Override
    public StationCommandKind kind() {
        return kind;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return target instanceof CommandTarget.None && payload instanceof CommandPayload.DronePayload drone
                && order.isInstance(drone.command());
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        DroneCommand order = ((CommandPayload.DronePayload) command.envelope().payload()).command();
        Optional<DroneFaultCode> refused = drones.command(command.envelope().ship().ship(), order);
        observer.resolved(command.session().key(), command.envelope().sequence(), refused);
        return refused.map(fault -> StationFault.of(translate(fault), command.session().ship(),
                        command.session().station()));
    }

    /** @return the station fault a drone refusal is reported as; the exact reason shows on the DRONES tab */
    public static StationFaultCode translate(DroneFaultCode fault) {
        return switch (fault) {
            case DRONE_FLEET_BATTLE_DISABLED -> StationFaultCode.WRONG_CONTEXT;
            case INVALID_SETTINGS -> StationFaultCode.MALFORMED;
            case MATERIAL_MISSING, BATTERY_LOW, NO_POWER, NEEDS_SERVICE -> StationFaultCode.INSUFFICIENT_RESOURCE;
            case UNKNOWN_DRONE, TASK_UNAVAILABLE, GRADE_TOO_LOW, NOT_DOCKED, NOT_AWAY, DESTROYED, ADRIFT,
                    UNREACHABLE, BAY_BUSY, BAY_TOO_SMALL, BAY_OBSTRUCTED, BAY_DAMAGED, BAY_INTERLOCK, PAUSED,
                    NOTHING_TO_SERVICE, NAVIGATION_START_BLOCKED, NO_WORK_POSITION, NAVIGATION_LIMIT,
                    NAVIGATION_TIMEOUT ->
                    StationFaultCode.TARGET_UNAVAILABLE;
        };
    }
}
