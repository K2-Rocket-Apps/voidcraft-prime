package dev.voidcraft.model.content;

/**
 * Where an object is in its activation (ADR-0109 D6).
 *
 * <p>An object nobody is near is {@code DISTANT}: it is told to clients as a sky glyph and costs the
 * server nothing, and the manager does not hold an entry for it. The other four are the states of an entry.
 */
public enum ActivationState {

    /** Nothing is near. Projected only; no entry is held. */
    DISTANT,

    /** A ticket is held and its blocks are being placed, or a saved realization is being verified. */
    ACTIVATING,

    /** Realized and held: its chunks are kept resident while something is near. */
    ACTIVE,

    /** Nothing is near any more; held for the grace in case something returns. */
    RELEASING,

    /** Wanted, but not admitted: the global cap, the ticket cap or the state cap said no. */
    DEFERRED
}
