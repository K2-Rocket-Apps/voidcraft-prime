package dev.voidcraft.model.ship;

/**
 * Why a ship's lifecycle moved.
 *
 * <p>Recorded on every transition so the causal journal can answer "why did this ship stop taking
 * commands?" without a subsystem having to infer it from the states either side. Several of these
 * exist only because ADR-0001 and ADR-0005 found that Valkyrien Skies does not publish the event
 * Voidcraft would otherwise have used.
 */
public enum LifecycleReason {

    /** The structure appeared in the loaded-ship set that phase P0 reconciles against. */
    APPEARED_IN_LOADED_SET,

    /** The index build gating {@code DISCOVERED -> ACTIVE} published. */
    INDEX_BUILD_PUBLISHED,

    /**
     * The structure is no longer in the loaded set. ADR-0005 found no server-side unload on the
     * qualified release, so this is derived from reconciliation rather than from an event, and
     * ADR-0005 D4.1 forbids any subsystem from assuming a ship stops being tracked because nobody
     * is near it.
     */
    ABSENT_FROM_LOADED_SET,

    /**
     * A connectivity split or merge hint arrived. ADR-0001 established that these describe
     * connectivity-graph components rather than ship identity, so a hint starts a bounded
     * reconciliation and decides nothing on its own.
     */
    IDENTITY_CHANGE_HINT,

    /** The ship's dimension changed, which is part of its identity snapshot. */
    DIMENSION_CHANGED,

    /** The final snapshot's persistence write was acknowledged. */
    PERSISTENCE_ACKNOWLEDGED,

    /** The final snapshot's persistence write failed; the ship is quarantined with state preserved. */
    PERSISTENCE_FAILED,

    /** A reconciliation ran past its enforced deadline. */
    RECONCILIATION_DEADLINE_EXPIRED,

    /** A discovered ship never produced an index build inside its grace window. */
    DISCOVERY_GRACE_EXPIRED,

    /** A structure matching a persisted record was located again. */
    STRUCTURE_LOCATED,

    /** A fatal-for-ship error quarantined the ship. */
    FATAL_ERROR,

    /** The ship stayed dormant past its rehydration window and was tombstoned. */
    RETENTION_WINDOW_EXPIRED,

    /**
     * Voidcraft deleted the ship through the engine's own supported command and the engine confirmed it no longer
     * holds the ship anywhere, loaded or not (Issue #315), so she is tombstoned without waiting out the retention
     * window that exists for a ship that might only be unloaded.
     */
    DELETED_THROUGH_ENGINE
}
