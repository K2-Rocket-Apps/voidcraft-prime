package dev.voidcraft.domain.ship;

/**
 * The answer to a {@link ProximityQuery}.
 *
 * <p>These distinctions are safe to publish. ADR-0002 merges "no such target" with "you have not
 * discovered that target" at stage 9 because two distinguishable reasons there would be a sensor
 * oracle, but stage 7 runs after stage 6 has already established that the actor is a member of this
 * ship with permission for this station. An actor cannot learn anything here it was not already
 * entitled to know about its own ship.
 */
public enum ProximityVerdict {

    /** The actor is on this ship and within the radius of the station. */
    WITHIN,

    /** The actor is on this ship but too far from the station. */
    OUT_OF_RANGE,

    /** The actor is somewhere else: another ship, or ordinary world. */
    NOT_ON_THIS_SHIP,

    /**
     * The actor has no position at all — a disconnected player, or an automation routine that is
     * not embodied. Distinct from {@link #NOT_ON_THIS_SHIP} because a station lease held by an
     * actor who has stopped existing is a different problem from one held by an actor who walked
     * away.
     */
    NOT_PRESENT
}
