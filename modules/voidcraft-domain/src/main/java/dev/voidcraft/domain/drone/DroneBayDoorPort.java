package dev.voidcraft.domain.drone;

import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.OptionalInt;

/**
 * The bay's physical door cycle (spec section 5.3). Stage 5's bay blocks drive real door leaves through
 * {@code DoorExtension}; until a bay is fitted with them its door is an aperture that is always clear.
 */
public interface DroneBayDoorPort {

    enum Intent { LAUNCH, RECOVER, PARK, EMPTY, HOLD }

    /**
     * Authoritative pose and mechanism result. Progress means completed physical work, including gas actually
     * transferred toward the pressure target; an outstanding command or a powered pump alone is not progress.
     */
    record Step(dev.voidcraft.model.space.ModelPoint position, boolean done,
            dev.voidcraft.model.drone.DroneFaultCode fault, boolean progressed) {
        public Step(dev.voidcraft.model.space.ModelPoint position, boolean done,
                dev.voidcraft.model.drone.DroneFaultCode fault) {
            this(position, done, fault, false);
        }
    }

    /**
     * Additional powered-flight time needed for pressure conditioning on return, beyond the mechanical stroke.
     * An unavailable estimate cannot admit a new sortie. Reading this forecast never moves gas or draws power.
     */
    default OptionalInt recoveryDelayTicks(ShipKey ship, DroneBaySite bay) {
        return OptionalInt.of(0);
    }

    /**
     * Prices pressure changes from the complete fitted fleet, bounded by {@code DroneFleetSnapshot.MAX_BAYS}.
     * Other bays may conserve their chamber gas in the same cabin before this drone returns. The sites come
     * from the current fleet, including after reload; observing this forecast never moves gas or draws power.
     * Aperture and existing single-bay providers retain their existing forecast through the default bridge.
     */
    default OptionalInt recoveryDelayTicks(ShipKey ship, DroneBaySite bay, List<DroneBaySite> fittedSites) {
        return recoveryDelayTicks(ship, bay);
    }

    /** Legacy aperture installations have no lift. Fitted bays implement the full driven travel. */
    default Step move(ShipKey ship, DroneBaySite bay, Intent intent, dev.voidcraft.model.space.ModelPoint position,
            dev.voidcraft.model.time.TickStamp tick) {
        if (intent == Intent.HOLD) {
            return new Step(position, false, dev.voidcraft.model.drone.DroneFaultCode.ADRIFT);
        }
        if (intent == Intent.PARK || intent == Intent.EMPTY) {
            close(ship, bay);
            return new Step(position, true, null);
        }
        if (!open(ship, bay)) {
            return new Step(position, false, dev.voidcraft.model.drone.DroneFaultCode.BAY_OBSTRUCTED);
        }
        return new Step(intent == Intent.LAUNCH ? bay.mouth().centreInModel() : bay.dockPosition(), true, null);
    }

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
