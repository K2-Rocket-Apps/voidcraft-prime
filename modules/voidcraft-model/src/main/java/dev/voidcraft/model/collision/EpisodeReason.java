package dev.voidcraft.model.collision;

/** Why a contact episode moved from one {@link EpisodeState} to another (Issue #647, A4). */
public enum EpisodeReason {
    /** The episode opened (its first transition, OBSERVED to itself). */
    OPENED,
    /** A validated witness established the contact. */
    WITNESS_VALIDATED,
    /** A planner reserved a slice. */
    RESERVED,
    /** A slice committed and work is still pending. */
    PARTIAL_COMMIT,
    /** Every slice committed and nothing is pending. */
    COMMITTED,
    /** A slice was rolled back; its work is pending again. */
    ROLLED_BACK,
    /** A protection refused a slice. */
    REFUSED,
    /** A participant is not resident. */
    NONRESIDENT,
    /** A planner deferred for its budget. */
    BUDGET,
    /** A planner deferred because a revision moved. */
    REVISION,
    /** The deferral cleared. */
    RESUMED,
    /** The bodies separated and the work is settled. */
    SEPARATED,
    /** Pending work outlived its horizon. */
    EXPIRED,
    /** A participant retired. */
    RETIRED,
    /** A participant changed dimension. */
    DIMENSION_CHANGED,
    /** A participant stayed nonresident beyond the dormant horizon. */
    DORMANT_EXPIRED,
    /** An operator or the match crash sweep forgot the ship. */
    FORGOTTEN,
    /** Read back from disk at boot; reserved slices reconciled. */
    REHYDRATED,
    /** Issue #664 (B6): a soft contact's grant no longer covered a later impact; that impact opened its own. */
    AUTHORIZATION_ENDED
}
