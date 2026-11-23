package dev.voidcraft.model.drone;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.repair.RepairTaskId;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * One drone's telemetry for the DRONES tab and the MSD (spec section 14).
 *
 * @param id the drone
 * @param bay its home bay
 * @param designation its callsign
 * @param grade its class
 * @param state its state
 * @param health hull points
 * @param batteryPercent 0..100
 * @param held items in its hold and escrow
 * @param pose ship-local position
 * @param task its assignment
 * @param progressTicks ticks spent in its current state
 * @param paused whether the crew paused it
 * @param fault why it last refused or stopped
 */
public record DroneView(
        DroneId id,
        DroneBayId bay,
        String designation,
        ComponentGrade grade,
        DroneState state,
        int health,
        int batteryPercent,
        int held,
        ModelPoint pose,
        Optional<RepairTaskId> task,
        int progressTicks,
        boolean paused,
        Optional<DroneFaultCode> fault) {

    public DroneView {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(fault, "fault");
    }
}
