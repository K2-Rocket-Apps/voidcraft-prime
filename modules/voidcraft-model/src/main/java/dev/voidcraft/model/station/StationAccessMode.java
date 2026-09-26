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
    REMOTE,

    /**
     * The server itself holds the seat, with no body standing anywhere.
     *
     * <p>Issue #107. A headless dedicated server has no player to stand at a console, and a
     * server-origin caller — the developer command suite today, server-run automation crew in
     * future — still has to reach a ship's capabilities through the one pipeline every operator
     * uses. This mode waives exactly one check, stage 7's proximity query, because there is no body
     * to measure; the seat, the lease, the role table, and the handler's own refusal all still
     * apply. The rate budget and replay watermark still run too, but they are per session, so a
     * caller that opens a fresh seat per command is bounded by its own policy rather than by them —
     * the developer suite's is one seat at a time and a cap on commands awaiting their drain. No
     * transport can ask for it: the only session a client packet ever opens is
     * {@code PhysicalStationHost}'s, which is always {@link #PHYSICAL}.
     * Declared last so the ordinal a readout already carries on the wire for the other two modes is
     * unchanged.
     */
    SERVER
}
