package dev.voidcraft.adapter.fabric.drone;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneState;

/** Authoritative origin for the current clamp, release, or shutdown animation. */
final class DroneMechanismClock {
    private DroneMechanismClock() {
    }

    static long update(long start, long now, boolean first, DroneState prior, DroneState next,
            int previousRelease, int release) {
        if (first) {
            // A newly tracked, already parked machine has finished its shutdown.
            return parked(next) ? -1000 : now;
        }
        if (prior == DroneState.CLAMPED && parked(next) || (previousRelease == 100) != (release == 100)) {
            return now;
        }
        return start;
    }

    static boolean parked(DroneState state) {
        return state == DroneState.DOCKED_IDLE || state == DroneState.DOCKED_CHARGING;
    }

    static boolean shuttingDown(ComponentGrade grade, long age) {
        int duration = switch (grade) {
            case LIGHT -> 30;
            case STANDARD -> 40;
            case CAPITAL -> 52;
            case SUPERCAPITAL, STRATEGIC -> throw dev.voidcraft.model.drone.DroneGrades.refuse(grade);
        };
        return age < duration;
    }
}
