package dev.voidcraft.model.drone;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairTaskId;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Optional;

/** Authoritative, bounded seat telemetry. The return margin is a distance estimate, in seconds above reserve. */
public record DroneConsoleReport(ShipKey ship, boolean locked, DroneBehavior behavior, int capacity,
        int lockerCapacity, List<RepairMaterial> locker, List<Bay> bays, List<Unit> units, List<Task> tasks,
        int totalTasks, List<RepairMaterial> observedCargo) {

    public static final int MAX_TASKS = 32;

    public DroneConsoleReport {
        locker = List.copyOf(locker);
        bays = List.copyOf(bays);
        units = List.copyOf(units);
        tasks = List.copyOf(tasks);
        observedCargo = List.copyOf(observedCargo);
    }

    /** Adds the physical, withdrawable ship stores observed by the Fabric adapter. */
    public DroneConsoleReport withObservedCargo(List<RepairMaterial> cargo) {
        return new DroneConsoleReport(ship, locked, behavior, capacity, lockerCapacity, locker, bays, units, tasks,
                totalTasks, cargo);
    }

    /** A physical cradle exists even before its first drone is fabricated. */
    public record Bay(DroneBayId id, ComponentGrade largest, Optional<ComponentGrade> fabrication, int elapsedTicks,
            boolean powered, Optional<DroneFaultCode> fault) {}

    /** Bay power and maintenance spend travel with the corresponding airframe. */
    public record Unit(DroneView drone, int returnMarginSeconds, boolean powered, List<RepairMaterial> cargo,
            List<RepairMaterial> reserved, int maintenanceTicks, int maintenanceTotal, Optional<DroneFaultCode> fault,
            DroneNavigationView navigation) {
        public Unit {
            cargo = List.copyOf(cargo);
            reserved = List.copyOf(reserved);
            java.util.Objects.requireNonNull(navigation, "navigation");
        }

        public Unit(DroneView drone, int returnMarginSeconds, boolean powered, List<RepairMaterial> cargo,
                List<RepairMaterial> reserved, int maintenanceTicks, int maintenanceTotal,
                Optional<DroneFaultCode> fault) {
            this(drone, returnMarginSeconds, powered, cargo, reserved, maintenanceTicks, maintenanceTotal, fault,
                    DroneNavigationView.IDLE);
        }
    }

    /** Stable task identity permits a raced assignment to be refused instead of selecting a different row. */
    public record Task(RepairTaskId id, RepairKind kind, RepairPriorityTier tier, ComponentGrade grade, int ticks,
            List<RepairMaterial> materials, boolean assigned) {
        public Task {
            materials = List.copyOf(materials);
        }
    }
}
