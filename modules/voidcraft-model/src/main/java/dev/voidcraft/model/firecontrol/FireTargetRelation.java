package dev.voidcraft.model.firecontrol;

/**
 * Whether the ship a shot or round struck is the one the firing seat designated, decided by the
 * seat's own contact identity — its {@code ContactToken} for that ship — never by a list position.
 */
public enum FireTargetRelation {
    /** The result names no struck ship: a refusal, a miss, an own-hull hit. */
    NONE,
    /** The struck ship is the one behind the seat's current designation. */
    DESIGNATED,
    /** The seat holds a contact on the struck ship, but has designated a different one, or none. */
    OTHER_CONTACT,
    /** The seat holds no contact on the struck ship. */
    UNIDENTIFIED
}
