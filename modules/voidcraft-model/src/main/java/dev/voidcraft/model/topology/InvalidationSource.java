package dev.voidcraft.model.topology;

/** Why localized derived state was marked dirty. */
public enum InvalidationSource {

    /** The initial bounded index build for an assembled ship. */
    ASSEMBLY,

    /** A world-authored block edit observed in phase P2. */
    AUTHORED_BLOCK_EDIT,

    /** A Voidcraft mutation plan committed in phase P8. */
    COMMITTED_BLOCK_MUTATION,

    /** Persisted component state is being checked against the reloaded structure. */
    RELOAD_REVALIDATION,

    /** A component was discovered. */
    COMPONENT_DISCOVERED,

    /** A component disappeared with its upstream block. */
    COMPONENT_REMOVED,

    /** A component's state or placement changed. */
    COMPONENT_TRANSITION,

    /** A component moved between stable ship owners. */
    OWNERSHIP_MIGRATION,

    /** Ownership could not yet be assigned safely. */
    OWNERSHIP_INVALIDATED,

    /** Multiple retained causes were represented by one queued obligation. */
    COALESCED
}
