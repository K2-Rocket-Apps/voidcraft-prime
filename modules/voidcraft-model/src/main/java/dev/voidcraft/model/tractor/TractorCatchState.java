package dev.voidcraft.model.tractor;

/** Where one listed ship of an auto catch list stands (tractor v2, plan section 3.4 step 10). Rides by ordinal. */
public enum TractorCatchState {
    /** The ship is not at Auto catch: the list waits. */
    WAITING,
    /** Not loaded, or no free emitter of hers bears on the listed ship in range. */
    OUT_OF_REACH,
    /** An emitter was called and is charging at her. */
    CATCHING,
    /** A beam holds her. */
    HELD,
    /** Not her own crew's ship: never caught by herself. */
    NO_CONSENT,
    /** The last call was refused by name (a shield, protection, the line); tried again later. */
    REFUSED
}
