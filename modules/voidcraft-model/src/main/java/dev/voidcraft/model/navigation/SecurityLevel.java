package dev.voidcraft.model.navigation;

/**
 * The security a destination's charts record (ADR-0169 D3). Charted data, not a faction simulation: nothing here
 * changes with play. <b>Append-only.</b>
 */
public enum SecurityLevel {

    /** Policed and safe to cross. */
    SECURE,

    /** Patrolled, with occasional trouble. */
    PATROLLED,

    /** Disputed between powers. */
    CONTESTED,

    /** No law at all. */
    LAWLESS,

    /** Held by a power hostile to the crew. */
    HOSTILE
}
