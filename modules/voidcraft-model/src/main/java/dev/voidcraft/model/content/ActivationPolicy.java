package dev.voidcraft.model.content;

/**
 * The ranges and timings of activation (ADR-0109 D6), as arithmetic.
 *
 * <p>An object is activated when a player is within the <b>player range</b> of its edge (192 m by
 * default, a type may name its own up to 512 m) or a hull's anchor is within the <b>hull range</b>, which
 * is the player range plus {@link #HULL_MARGIN_METRES}: the approved 192 m and 320 m are one rule, and a
 * type's override moves both. Either range plus {@link #HYSTERESIS_METRES} is where the object is let
 * go, and the grace is {@link #GRACE_TICKS}.
 *
 * <p>These values are approved but provisional: slice 4 measures them. The pass interval, the ticket
 * timings and the examine factor are implementation values, not gameplay ones.
 */
public final class ActivationPolicy {

    /** How much farther than its trigger range something may be before an object is let go: 64 m. */
    public static final int HYSTERESIS_METRES = 64;

    /** How much longer a hull's range is than a player's, for hulls longer than their anchor suggests: 128 m. */
    public static final int HULL_MARGIN_METRES = 128;

    /** How long an object stays held after it is let go: 10 seconds, the same as sector dormancy. */
    public static final int GRACE_TICKS = 200;

    /** How often activation is re-decided: a quarter of a second. The placer and tickets run every tick. */
    public static final int PASS_INTERVAL_TICKS = 5;

    /** How often a held chunk's ticket is renewed: once a second. */
    public static final int TICKET_RENEW_TICKS = 20;

    /** How long a ticket survives its last renewal: three renewal periods, as the physics residency tickets do. */
    public static final int TICKET_LIFESPAN_TICKS = 3 * TICKET_RENEW_TICKS;

    /**
     * How many cells the placer may examine a tick per block it may write. A verification pass writes
     * nothing, so a bound on writes alone would not bound its work.
     */
    public static final int EXAMINE_FACTOR = 8;

    /**
     * How far from a player's position no block of a realizing object is placed: a player's body and the few
     * blocks they can move in the five ticks between two activation passes (a GAMEPLAY-VALUE safety margin).
     */
    public static final int PLAYER_KEEP_OUT_METRES = 3;

    /**
     * How far from a hull's anchor no block is placed. Nothing the server can see says how large a hull is, so
     * this is an assumed half-extent of 40 m, enough for a long ship (a GAMEPLAY-VALUE safety margin).
     */
    public static final int HULL_KEEP_OUT_METRES = 40;

    private ActivationPolicy() {
    }

    /**
     * @param type an object's type
     * @param limits the configured defaults
     * @return how near a player must be to the object's edge to activate it
     */
    public static long playerRange(ContentType type, ContentLimits limits) {
        return type.activationRangeMetres().orElse(limits.activationRangeMetres());
    }

    /**
     * @param type an object's type
     * @param limits the configured defaults
     * @return how far a player may be from the object's edge before it is let go
     */
    public static long releaseRange(ContentType type, ContentLimits limits) {
        return playerRange(type, limits) + HYSTERESIS_METRES;
    }

    /**
     * @param type an object's type
     * @param limits the configured defaults
     * @return how near a hull's anchor must be to the object's edge to activate it
     */
    public static long hullRange(ContentType type, ContentLimits limits) {
        return playerRange(type, limits) + HULL_MARGIN_METRES;
    }

    /**
     * @param type an object's type
     * @param limits the configured defaults
     * @return how far a hull's anchor may be from the object's edge before it is let go
     */
    public static long hullReleaseRange(ContentType type, ContentLimits limits) {
        return hullRange(type, limits) + HYSTERESIS_METRES;
    }
}
