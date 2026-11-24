package dev.voidcraft.domain.drone;

import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;

/**
 * Ship power for drone bays (spec section 10): a bay is a consumer on the ship network and draws standby, charging,
 * servicing or fabricator watts. The port answers whether the ship supplied a draw this tick; a refused draw pauses
 * charging, servicing or fabrication with a reason, and drones never charge in flight.
 */
@FunctionalInterface
public interface DronePowerPort {

    /** Standby draw of a powered bay. */
    int STANDBY_WATTS = 2;
    /** The bay fabricator's draw. */
    int FABRICATOR_WATTS = 30;

    /** A ship with no supply at all. */
    DronePowerPort NONE = (ship, bay, watts, tick) -> false;

    /**
     * @param ship the carrier
     * @param bay the drawing bay
     * @param watts the draw this tick
     * @param tick now
     * @return whether the ship supplies it
     */
    boolean draw(ShipKey ship, DroneBaySite bay, int watts, TickStamp tick);
}
