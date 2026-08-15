package dev.voidcraft.model.station;

/**
 * How an operator reaches a station: standing at the block, or through an authorised remote link.
 *
 * <p>Issue #18's invariant is that this context is explicit and configurable by server policy
 * rather than implied by an actor's kind. Automation and NPC crew are not automatically remote,
 * and a player is not automatically physical: a station bound inside a drone bay is reached
 * remotely by whoever holds it. {@link StationPolicy} decides which modes a role may use, and
 * stage 7 of the validation order refuses the rest with {@code WRONG_CONTEXT}.
 */
public enum StationAccessMode {

    /** The operator is within the station's configured proximity radius on the same ship. */
    PHYSICAL,

    /** The operator is linked from elsewhere under an explicit server policy. */
    REMOTE
}
