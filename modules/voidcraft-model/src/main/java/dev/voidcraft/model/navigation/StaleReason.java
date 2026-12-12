package dev.voidcraft.model.navigation;

/**
 * Why a confirmed plan went stale (ADR-0169 D6). <b>Append-only</b>: the navigation save writes the ordinal.
 */
public enum StaleReason {

    /** Not stale. */
    NONE,

    /** A destination it names is no longer in the catalog: removed, or its celestial body was. */
    DESTINATION_MISSING,

    /** A lane it names is no longer in the catalog. */
    LANE_MISSING,

    /** A place it names is no longer charted for the ship, or a known obstacle now blocks the way. */
    ROUTE_BLOCKED,

    /** The plan was written by a build this one cannot read, or for a catalog that could not be checked. */
    UNVERIFIABLE
}
