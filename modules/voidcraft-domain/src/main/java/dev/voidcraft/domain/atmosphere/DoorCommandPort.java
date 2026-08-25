package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.time.TickStamp;

/** The narrow P3 door-command boundary consumed by the station handler. */
@FunctionalInterface
public interface DoorCommandPort {

    DoorRequestResult requestDoor(
            ShipHandle ship, ComponentKey door, DoorControlCommand command, TickStamp tick);
}
