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

    /**
     * One of the lock's apertures is wider than the cycle will drive.
     *
     * <p>Named separately from {@link #AMBIGUOUS_LAYOUT} because the fix is a different one: a room
     * with two doors to space needs one of them walled up, and a room with a door twenty cells wide
     * is a hangar, and ship-to-ship transfer through one is an explicit non-goal of the issue that
     * built this. Telling a builder to remove a second door they do not have would be worse than
     * saying nothing.
     */
    APERTURE_TOO_WIDE,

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
    DOOR_REFUSED,

    /**
     * The per-ship budget was spent before this lock's turn came round; it advances on a later tick.
     *
     * <p>A row rather than silence. A lock that was skipped looks exactly like a lock that had
     * nothing to do, and the two need completely different responses — one is "wait", the other is
     * "your controller is not in a lock". The cursor that produced this guarantees the wait ends.
     */
    BUDGET_DEFERRED,

    /**
     * Something else wrote this controller between the solve and the commit, so the phase did not
     * land and the row reports what the registry actually holds.
     *
     * <p>The same answer {@code BulkheadOutcome.COMMIT_CONFLICT} gives for a door, and for the same
     * reason: publishing the phase the cycle *wanted* would tell every reader — an inspector, a
     * test, a console — that a lock is sealed when the registry says it is not.
     */
    COMMIT_CONFLICT
}
