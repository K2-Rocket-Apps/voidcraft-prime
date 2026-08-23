package dev.voidcraft.model.atmosphere;

/**
 * Why a compartment-topology job or publication was refused.
 *
 * <p>Recoverable cases stay dirty and retry. They never apply a stale or cancelled result.
 */
public enum CompartmentTopologyFault {

    /** The grid changed after the snapshot was taken. */
    STALE_SNAPSHOT,

    /** The lifecycle fence or a superseding edit cancelled the job. */
    CANCELLED,

    /** The ship left the loaded set before publication. */
    SHIP_UNLOADED,

    /** The handle's epoch does not match the live incarnation. */
    EPOCH_MISMATCH,

    /** A new ship could not be admitted to the bounded job queue. */
    QUEUE_OVERLOAD,

    /** The visit or dirty-region budget ended with remaining work. */
    BUDGET_EXHAUSTED,

    /** Split/merge ownership is not yet assigned. */
    OWNERSHIP_INVALID,

    /** The snapshot exceeded the ADR-0003 max-input bound. */
    INPUT_TOO_LARGE,

    /** The result exceeded the ADR-0003 max-output bound. */
    OUTPUT_TOO_LARGE
}
