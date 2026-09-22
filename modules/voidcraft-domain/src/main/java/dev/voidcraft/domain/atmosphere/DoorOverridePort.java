package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.time.TickStamp;

/**
 * The narrow P3 boundary for the manual override: a hand crank on one door.
 *
 * <p>Separate from {@link DoorCommandPort} rather than a flag on it, because the two are not the
 * same authority and must not be reachable through the same station command. An override is the
 * only way to open a door the pressure interlock refuses, it is entitled and audited on its own
 * terms, and a caller that holds a reference to the ordinary door port must not be able to reach
 * it by passing {@code true}.
 */
@FunctionalInterface
public interface DoorOverridePort {

    /**
     * Stage a manual override of one door's interlock.
     *
     * @param ship the incarnation
     * @param door the door component
     * @param tick the ingesting tick
     * @return acceptance, or the named refusal
     */
    DoorRequestResult overrideDoor(ShipHandle ship, ComponentKey door, TickStamp tick);
}
