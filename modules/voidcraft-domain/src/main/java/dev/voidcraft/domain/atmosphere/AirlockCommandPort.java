package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.time.TickStamp;

/** The narrow P3 airlock boundary consumed by the station handler. */
@FunctionalInterface
public interface AirlockCommandPort {

    /**
     * Stage one crew request to cycle a lock toward one of its two sides.
     *
     * @param ship the incarnation
     * @param controller the airlock controller component
     * @param side which door the cycle should work toward
     * @param tick the ingesting tick
     * @return acceptance, or the named refusal
     */
    AirlockRequestResult requestCycle(
            ShipHandle ship, ComponentKey controller, AirlockSide side, TickStamp tick);
}
