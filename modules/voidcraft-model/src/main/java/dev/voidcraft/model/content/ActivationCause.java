package dev.voidcraft.model.content;

/**
 * Why an object is in the state it is in, or why something happened to it (ADR-0109 D6). The set is
 * enumerated so that diagnostics can count and name every deferral and every eviction.
 *
 * <p>Every constant here has code that produces it; a cause nothing produces would be a placeholder.
 */
public enum ActivationCause {

    /** A player is within the object's activation range of its edge. */
    PLAYER_RANGE,

    /** A hull's anchor is within the object's hull activation range of its edge. */
    HULL_RANGE,

    /** Nothing is near any more and the object is held for its grace. */
    GRACE,

    /** Nothing is within the activation range, but something is still within the release range. */
    HYSTERESIS,

    /** A new activation was not admitted because the active-object cap or the ticketed-chunk cap was full. */
    CAP_DEFERRED,

    /** An object held only by hysteresis or grace was released to make room for a protected one. */
    CAP_EVICTED,

    /** The placer's budget for this tick was spent before it reached this object's job. */
    BUDGET_BACKLOG,

    /** The object's next section is in a chunk that is not resident yet. */
    CHUNKS_NOT_RESIDENT,

    /**
     * A new realization was not admitted because the durable state file is at its record cap. The cap is shared: object
     * state, discoveries and vessel bindings count against it together (ADR-0109 D8, slice 3).
     */
    STATE_CAP,

    /** The object was realized in an earlier run: it is verified, or taken as it stands, not built again. */
    RESTORED_FROM_SAVE,

    /**
     * Something is within the object's activation range, but it cannot be built and is not admitted: its recorded
     * radius is below what its class needs (a type was edited from one class to another), say. Nothing is
     * begun or held for it.
     */
    ADMISSION_REFUSED,

    /**
     * A player or a hull is where the next block of the object would go, so the build is waiting for them to move
     * rather than bury them or push terrain through a ship.
     */
    OCCUPIED,

    /**
     * The dimension the world runs in does not contain the band the object was placed in, so a block could not be
     * written where it belongs.
     */
    BAND_NOT_IN_DIMENSION,

    /**
     * A transporter has chosen the object as its destination (ADR-0152 Amendment 22, plan T15): it is held realized,
     * as a hull in range would hold it, for as long as the operator keeps it chosen, so a station's sites are built
     * and resident when the beam lands.
     */
    TRANSPORT_DESTINATION
}
