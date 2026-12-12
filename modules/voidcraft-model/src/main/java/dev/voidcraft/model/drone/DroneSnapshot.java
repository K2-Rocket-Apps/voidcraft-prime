package dev.voidcraft.model.drone;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import java.util.Objects;

/**
 * One drone as saved (spec section 10: escrow is persisted with the drone).
 *
 * <p>A saved drone never holds a live {@code RepairSystem} action: repair actions do not survive a restart, so the
 * snapshot carries its escrow and a load returns it to the hold, exactly once. Away states are saved as they were with
 * the pose, and a load flies the drone home from there.
 *
 * @param id the drone
 * @param bay its home bay
 * @param grade its class
 * @param designation its callsign, 1..32 characters
 * @param state its state
 * @param health hull points
 * @param battery charge units
 * @param pose ship-local position
 * @param hold materials carried, one entry per type
 * @param escrow materials held for an action in progress
 * @param paused whether the crew paused it
 */
public record DroneSnapshot(
        DroneId id,
        DroneBayId bay,
        ComponentGrade grade,
        String designation,
        DroneState state,
        int health,
        long battery,
        ModelPoint pose,
        List<RepairMaterial> hold,
        List<RepairMaterial> escrow,
        boolean paused) {

    public DroneSnapshot {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(bay, "bay");
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(designation, "designation");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(pose, "pose");
        hold = List.copyOf(hold);
        escrow = List.copyOf(escrow);
        DroneClass tuning = DroneClass.of(grade);
        if (designation.isBlank() || designation.length() > 32) {
            throw new IllegalArgumentException("drone designation must be 1..32 characters");
        }
        if (health < 0 || health > tuning.maxHealth() || battery < 0 || battery > tuning.batteryCapacity()) {
            throw new IllegalArgumentException("drone health or battery out of range");
        }
        if ((state == DroneState.DESTROYED) != (health == 0)) {
            throw new IllegalArgumentException("a drone is destroyed exactly when its health is 0");
        }
        if (count(hold) + count(escrow) > tuning.holdCapacity()) {
            throw new IllegalArgumentException("drone hold over capacity");
        }
    }

    private static int count(List<RepairMaterial> materials) {
        int total = 0;
        java.util.Set<BlockTypeId> seen = new java.util.HashSet<>();
        for (RepairMaterial material : materials) {
            if (!seen.add(material.type())) {
                throw new IllegalArgumentException("one entry per material type");
            }
            total += material.count();
        }
        return total;
    }
}
