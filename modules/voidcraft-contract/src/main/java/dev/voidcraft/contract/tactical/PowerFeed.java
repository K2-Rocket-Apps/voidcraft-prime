package dev.voidcraft.contract.tactical;

/**
 * What the ship's power network did for one consumer — a mount, or a shield region — on the tick a
 * report describes.
 *
 * <p>Read from the committed allocation, never predicted: a mount's system reserves its demand in
 * P3 and the allocation serves it in P5, so by the publish phase the served share is a fact. The
 * four states are the four answers that allocation can give about one consumer, and they are kept
 * apart because a Tactical operator acts differently on each — {@link #SHORT} is Engineering's
 * problem, {@link #UNFED} is a wiring problem, and {@link #IDLE} is not a problem at all.
 */
public enum PowerFeed {

    /** The mount asked for nothing this tick: a full capacitor, a mount cycling, or one switched off. */
    IDLE,

    /** The mount asked for power and was served all of it. */
    FED,

    /** The mount asked for power and was served less than it asked for. */
    SHORT,

    /** The mount asked for power and the allocation carried no share for it at all. */
    UNFED
}
