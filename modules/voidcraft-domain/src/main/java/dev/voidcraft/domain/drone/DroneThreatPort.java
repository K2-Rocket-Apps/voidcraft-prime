package dev.voidcraft.domain.drone;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;

/**
 * Hostile evidence for the launch policy (spec section 13), from the server's sensor knowledge and combat records:
 * a contact rated HOSTILE by the ship's own observers, or shields or hull hit within {@link #UNDER_FIRE_TICKS}.
 */
@FunctionalInterface
public interface DroneThreatPort {

    /** Twenty seconds. */
    int UNDER_FIRE_TICKS = 400;

    /** No evidence, ever. */
    DroneThreatPort NONE = (ship, now) -> false;

    /**
     * @param ship the carrier
     * @param now this tick
     * @return whether she has hostile evidence now
     */
    boolean hostileEvidence(ShipKey ship, TickStamp now);
}
