package dev.voidcraft.model.transit;

import java.util.Locale;

/**
 * Why a turbolift did not go (Issue #281, ADR-0075). Each has its own message, because a rider
 * standing in a car that will not move needs to know whether to wait, walk, or clear a doorway.
 */
public enum TurboliftFault {
    /** The block used is not an intact pad of an active ship. */
    NOT_A_PAD,
    /** The ship's frame or blocks cannot be read this tick. */
    SHIP_UNAVAILABLE,
    /** The rider is not standing at the pad they are riding from. */
    OUT_OF_REACH,
    /** The destination is not one this car offered. */
    UNKNOWN_DESTINATION,
    /** The destination is the pad the rider is already at. */
    SAME_PAD,
    /** The destination pad has been destroyed or knocked out. */
    DESTINATION_OUT_OF_SERVICE,
    /** Something solid fills the two cells above the destination pad. */
    DESTINATION_OBSTRUCTED,
    /** The rider rode a moment ago. */
    COOLING_DOWN;

    /** @return the translation key of this fault's message */
    public String translationKey() {
        return "voidcraft.turbolift.refused." + name().toLowerCase(Locale.ROOT);
    }
}
