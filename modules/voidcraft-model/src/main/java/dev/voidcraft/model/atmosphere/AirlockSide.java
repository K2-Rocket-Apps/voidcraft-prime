package dev.voidcraft.model.atmosphere;

/**
 * Which of an airlock's two doors a cycle is working toward.
 *
 * <p>A lock's two sides are not symmetric. The interior side faces another compartment of the same
 * ship and equalises to whatever that compartment holds; the exterior side faces vacuum, or
 * anything that is not a compartment of this ship, and equalises by being pumped down. Which one a
 * cycle is aiming at is therefore the one fact the state machine cannot derive from the phase
 * alone, so it is carried beside it and persisted with it.
 */
public enum AirlockSide {

    /** Toward the adjoining compartment: pressurise the lock until the interior door may open. */
    INTERIOR,

    /** Toward vacuum: evacuate the lock until the exterior door may open. */
    EXTERIOR
}
