package dev.voidcraft.model.atmosphere;

/**
 * Why one airlock cycle is not advancing, or {@link #NONE} when it is.
 *
 * <p>Every value here is a reason a player can act on, which is the whole point of naming them
 * separately: "the cycle did nothing" is indistinguishable at a console from "the cycle finished",
 * and the three failures a crew actually hits — no watts, no room on the other side, a lock that
 * is not really a lock — need three different responses.
 *
 * <p>A stall is not a refusal. A refused <em>request</em> is answered at the station with a
 * {@code StationFault}; a stall is what the authoritative cycle reports about itself once it has
 * been admitted, and it leaves the machine in a defined phase rather than cancelling it.
 */
public enum AirlockStall {

    /** The cycle is advancing, or the lock is parked and has nothing to advance. */
    NONE,

    /** No published compartment topology, so the lock's rooms and doors cannot be resolved. */
    NO_TOPOLOGY,

    /** Topology is published but this tick's gas solve degraded, so no pressure is trustworthy. */
    ATMOSPHERE_UNAVAILABLE,

    /** The controller block does not stand in a compartment: it is in solid rock or in space. */
    NO_COMPARTMENT,

    /** The compartment the controller serves does not have both an interior and an exterior door. */
    NOT_AN_AIRLOCK,

    /** The compartment has more than one interior or more than one exterior door to choose from. */
    AMBIGUOUS_LAYOUT,

    /** The pump asked for watts and the allocator served fewer than it asked for. */
    UNPOWERED,

    /** The controller component is inoperative or destroyed. */
    DAMAGED,

    /**
     * Pressurising the lock would pull the adjoining compartment below its reserve floor.
     *
     * <p>A ship that has already lost most of its air does not get to spend the rest of it letting
     * one person in, and a crew that sees this knows to fix life support before cycling again.
     */
    NO_RESERVE,

    /** The door the cycle asked to move refused: unpowered, obstructed, damaged, or interlocked. */
    DOOR_REFUSED
}
