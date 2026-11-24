package dev.voidcraft.model.drone;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.repair.RepairTaskId;
import java.util.Objects;

/**
 * One DRONES tab order (spec section 14), already admitted by the station command bus. The drone system checks it
 * against authoritative state and the Fleet Battle lock.
 */
public sealed interface DroneCommand {

    /** AUTO ON / OFF. */
    record SetAuto(boolean on) implements DroneCommand {
    }

    /** PRIORITY SETTINGS: which tiers auto dispatch serves. */
    record SetPriority(int tierMask) implements DroneCommand {
    }

    /** BEHAVIOR SETTINGS. */
    record SetBehavior(DronePolicy policy, int launchWeight, int backlog, int reservePercent)
            implements DroneCommand {
        public SetBehavior {
            Objects.requireNonNull(policy, "policy");
        }
    }

    /** LAUNCH one docked drone to the most urgent task it may do. */
    record Launch(DroneId drone) implements DroneCommand {
        public Launch {
            Objects.requireNonNull(drone, "drone");
        }
    }

    /** RECALL one drone. */
    record Recall(DroneId drone) implements DroneCommand {
        public Recall {
            Objects.requireNonNull(drone, "drone");
        }
    }

    /** RECALL ALL, and the Captain's EMERGENCY RECALL. */
    record RecallAll() implements DroneCommand {
    }

    /** ASSIGN TASK: one drone to one task. */
    record AssignTask(DroneId drone, RepairTaskId task) implements DroneCommand {
        public AssignTask {
            Objects.requireNonNull(drone, "drone");
            Objects.requireNonNull(task, "task");
        }
    }

    /** PAUSE one drone: it stops work (refunded) and holds where it is. */
    record Pause(DroneId drone) implements DroneCommand {
        public Pause {
            Objects.requireNonNull(drone, "drone");
        }
    }

    /** RESUME one paused drone. */
    record Resume(DroneId drone) implements DroneCommand {
        public Resume {
            Objects.requireNonNull(drone, "drone");
        }
    }

    /** FABRICATE exactly one drone in a bay whose drone is destroyed or missing. */
    record Fabricate(DroneBayId bay, ComponentGrade grade) implements DroneCommand {
        public Fabricate {
            Objects.requireNonNull(bay, "bay");
            Objects.requireNonNull(grade, "grade");
        }
    }

    /** Cancel a bay's fabrication order; its materials go back to the locker. */
    record CancelFabrication(DroneBayId bay) implements DroneCommand {
        public CancelFabrication {
            Objects.requireNonNull(bay, "bay");
        }
    }

    /** SERVICE one docked drone. */
    record Service(DroneId drone) implements DroneCommand {
        public Service {
            Objects.requireNonNull(drone, "drone");
        }
    }
}
