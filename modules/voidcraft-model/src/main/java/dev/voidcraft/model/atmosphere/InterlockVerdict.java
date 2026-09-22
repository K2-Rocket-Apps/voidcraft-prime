package dev.voidcraft.model.atmosphere;

/**
 * What the pressure interlock decided about one attempt to open one door.
 *
 * <p>The verdict is server-authoritative and is reported rather than predicted: a client never
 * learns a refusal by evaluating this itself, it is told, with the differential that decided it.
 */
public enum InterlockVerdict {

    /** The differential across the aperture is at or below the threshold; the door may open. */
    PERMITTED,

    /** The differential exceeds the threshold. Opening would vent the higher side. */
    REFUSED_DIFFERENTIAL,

    /** The differential exceeds the threshold and a manual override opened the door anyway. */
    OVERRIDDEN,

    /**
     * No decision was taken, because nothing was asked of the door or no pressure was readable.
     *
     * <p>This is a diagnostic state, never an authorisation: the authoritative interlock runs in
     * P6 against a clean topology and a matching gas solve, and in that path every attempt to open
     * gets one of the three verdicts above.
     */
    NOT_EVALUATED
}
