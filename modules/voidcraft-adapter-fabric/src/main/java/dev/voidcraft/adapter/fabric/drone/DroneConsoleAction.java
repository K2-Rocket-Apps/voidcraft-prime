package dev.voidcraft.adapter.fabric.drone;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBehavior;
import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.drone.DroneConsoleReport;
import dev.voidcraft.model.drone.DronePolicy;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.repair.RepairTaskId;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import java.util.Optional;

/** Bounded console input. Ship and drone identities are resolved against the server's current menu. */
public enum DroneConsoleAction {
    LAUNCH(StationCommandKinds.DRONE_LAUNCH),
    RECALL(StationCommandKinds.DRONE_RECALL),
    RECALL_ALL(StationCommandKinds.DRONE_RECALL_ALL),
    EMERGENCY_RECALL(StationCommandKinds.COMMAND_RECALL_DRONES),
    ASSIGN(StationCommandKinds.DRONE_ASSIGN_TASK),
    PAUSE(StationCommandKinds.DRONE_PAUSE),
    RESUME(StationCommandKinds.DRONE_RESUME),
    SERVICE(StationCommandKinds.DRONE_SERVICE),
    FABRICATE(StationCommandKinds.DRONE_FABRICATE),
    CANCEL(StationCommandKinds.DRONE_CANCEL_FABRICATION),
    AUTO(StationCommandKinds.DRONE_SET_AUTO),
    PRIORITIES(StationCommandKinds.DRONE_SET_PRIORITY),
    POLICY(StationCommandKinds.DRONE_SET_BEHAVIOR),
    WEIGHT(StationCommandKinds.DRONE_SET_BEHAVIOR),
    BACKLOG(StationCommandKinds.DRONE_SET_BEHAVIOR),
    RESERVE(StationCommandKinds.DRONE_SET_BEHAVIOR);

    public final StationCommandKind kind;

    DroneConsoleAction(StationCommandKind kind) {
        this.kind = kind;
    }

    public Optional<DroneCommand> order(DroneConsoleReport report, int slot, long argument) {
        DroneBehavior b = report.behavior();
        if (this == RECALL_ALL || this == EMERGENCY_RECALL) {
            return Optional.of(new DroneCommand.RecallAll());
        }
        if (this == AUTO && (argument == 0 || argument == 1)) {
            return Optional.of(new DroneCommand.SetAuto(argument == 1));
        }
        if (this == PRIORITIES && argument >= 0 && argument <= 63) {
            return Optional.of(new DroneCommand.SetPriority((int) argument));
        }
        if (this == POLICY && argument >= 0 && argument < DronePolicy.values().length) {
            return Optional.of(new DroneCommand.SetBehavior(DronePolicy.values()[(int) argument], b.launchWeight(),
                    b.backlog(), b.reservePercent()));
        }
        if ((this == WEIGHT || this == BACKLOG || this == RESERVE) && argument >= 0 && argument <= 128) {
            int weight = this == WEIGHT ? (int) argument : b.launchWeight();
            int backlog = this == BACKLOG ? (int) argument : b.backlog();
            int reserve = this == RESERVE ? (int) argument : b.reservePercent();
            return DroneBehavior.valid(b.tierMask(), weight, backlog, reserve)
                    ? Optional.of(new DroneCommand.SetBehavior(b.policy(), weight, backlog, reserve))
                    : Optional.empty();
        }
        if (this == FABRICATE || this == CANCEL) {
            return report.bays().stream().filter(bay -> bay.id().value() == argument).findFirst().flatMap(bay -> {
                if (this == CANCEL) {
                    return Optional.of(new DroneCommand.CancelFabrication(bay.id()));
                }
                return ComponentGrade.fromWireCode(slot).map(grade -> new DroneCommand.Fabricate(bay.id(), grade));
            });
        }
        return report.units().stream().map(DroneConsoleReport.Unit::drone).filter(d -> d.id().slot() == slot)
                .findFirst().flatMap(d -> unitOrder(d, argument));
    }

    private Optional<DroneCommand> unitOrder(DroneView drone, long argument) {
        return Optional.ofNullable(switch (this) {
            case LAUNCH -> new DroneCommand.Launch(drone.id());
            case RECALL -> new DroneCommand.Recall(drone.id());
            case ASSIGN -> argument > 0 ? new DroneCommand.AssignTask(drone.id(), new RepairTaskId(argument)) : null;
            case PAUSE -> new DroneCommand.Pause(drone.id());
            case RESUME -> new DroneCommand.Resume(drone.id());
            case SERVICE -> new DroneCommand.Service(drone.id());
            default -> null;
        });
    }
}
