package dev.voidcraft.domain.drone;

import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.drone.DroneFaultCode;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;

/** Where admitted DRONES tab orders go: {@link RepairDroneSystem#command} in production. */
@FunctionalInterface
public interface DroneCommandPort {

    /**
     * @param ship the ship whose console sent the order
     * @param command the order
     * @return why it was refused, if it was
     */
    Optional<DroneFaultCode> command(ShipKey ship, DroneCommand command);
}
