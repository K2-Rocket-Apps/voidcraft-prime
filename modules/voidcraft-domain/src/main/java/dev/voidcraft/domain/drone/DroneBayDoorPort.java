package dev.voidcraft.domain.drone;

import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.ship.ShipKey;

/**
 * The bay's physical door cycle (spec section 5.3). Stage 5's bay blocks drive real door leaves through
 * {@code DoorExtension}; until a bay is fitted with them its door is an aperture that is always clear.
 */
public interface DroneBayDoorPort {

    /** A bay with no door leaves: always clear. */
    DroneBayDoorPort APERTURE = new DroneBayDoorPort() {
        @Override
        public boolean open(ShipKey ship, DroneBaySite bay) {
            return true;
        }

        @Override
        public void close(ShipKey ship, DroneBaySite bay) {
        }
    };

    /**
     * Asks the door to open, and reports whether the launch corridor is open and clear now.
     *
     * @return whether a drone may pass this tick
     */
    boolean open(ShipKey ship, DroneBaySite bay);

    /** Asks the door to seal again behind a drone. */
    void close(ShipKey ship, DroneBaySite bay);
}
