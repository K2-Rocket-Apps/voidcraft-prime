package dev.voidcraft.model.drone;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Optional;

/**
 * One ship's drone summary for the DRONES tab (spec section 14).
 *
 * @param ship the carrier
 * @param fleetBattleLocked whether a match holds her: every control shows {@code DISABLED — FLEET BATTLE}
 * @param behavior dispatch settings
 * @param drones every drone's telemetry
 * @param lockerItems items in the bay locker
 * @param lockerCapacity the locker's capacity
 * @param fabrication bays fabricating, as (bay, grade, progress ticks)
 */
public record DroneFleetView(
        ShipKey ship,
        boolean fleetBattleLocked,
        DroneBehavior behavior,
        List<DroneView> drones,
        int lockerItems,
        int lockerCapacity,
        List<Fabrication> fabrication) {

    public DroneFleetView {
        drones = List.copyOf(drones);
        fabrication = List.copyOf(fabrication);
    }

    /** One running fabrication order. */
    public record Fabrication(DroneBayId bay, ComponentGrade grade, int progressTicks, int totalTicks,
            Optional<DroneFaultCode> paused) {
    }

    /** @return the drones out of their bays */
    public long active() {
        return drones.stream().filter(drone -> drone.state().away()).count();
    }

    /** @return the drones in their bays */
    public long docked() {
        return drones.stream().filter(drone -> drone.state().docked()).count();
    }

    /** @return the drones destroyed and awaiting fabrication */
    public long destroyed() {
        return drones.stream().filter(drone -> drone.state() == DroneState.DESTROYED).count();
    }
}
