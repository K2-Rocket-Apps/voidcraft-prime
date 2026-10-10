package dev.voidcraft.domain.vessel;

/**
 * Why a vessel is not standing yet, or will not be (ADR-0111 D9, runtime layer): in memory, named, and retried.
 *
 * <p>Every constant is produced by a branch of the spawner and asserted reachable by name in its tests; a constant
 * nothing produces is deleted.
 */
public enum VesselCause {

    /** The first {@code STARTUP_GRACE_TICKS} after boot: nothing that depends on a ship existing is decided yet. */
    STARTUP_GRACE,

    /** A block, a ship's bounds or an entity stands in the hull's volume. */
    SITE_OCCUPIED,

    /** A chunk the hull would touch is not loaded, and has not become so. */
    CHUNKS_NOT_RESIDENT,

    /** Plans remain and this tick's block budget is spent. */
    BUDGET_BACKLOG,

    /** The engine declined to assemble the plate. */
    ENGINE_REFUSED,

    /** The build made no progress for {@code STALL_TICKS}. */
    BUILD_STALLED,

    /** The vessel ledger could not be read, so nothing is spawned this run. */
    LEDGER_UNAVAILABLE,

    /** Another vessel is being built; one is at a time. */
    OTHER_VESSEL_BUILDING,

    /** More than one ship carries the vessel's label. */
    LABEL_AMBIGUOUS,

    /** The ledger says the vessel stands, and no ship carries its label. */
    NO_SHIP_WITH_LABEL,

    /** An aborted build left a ship with crew aboard, which is never deleted; the build waits. */
    STUCK,

    /** Three builds were abandoned this run; no more are tried until the next boot or content reload. */
    GAVE_UP,

    /** The ship stands, and slice 3's binding refused to track it. */
    BIND_REFUSED,

    /**
     * A procedural object the world's seed places reaches the hull or its margin, so nothing is built: a hull spawned
     * inside a rock would be shoved out of it. A vessel already built is not affected, and neither is one whose
     * ship is found by its label.
     */
    SITE_OVERLAPS_PLANNED,

    /**
     * A ship carrying the label of an interrupted build was found, and it is not taken over: it has crew aboard, or the
     * declared plate is not where it says. It is left exactly as it is, and nothing is committed to it or deleted.
     */
    ADOPT_REFUSED,

    /**
     * The ledger has no record of the vessel and a ship carries its label: the ledger was lost or restored from before
     * the vessel was built. Building another would duplicate it, so nothing is built.
     */
    LABEL_WITHOUT_RECORD,

    /**
     * A ship carries the vessel's label and Voidcraft has not discovered it yet, after the startup grace: the vessel
     * waits, because what the ship is cannot be told.
     */
    LABEL_UNDISCOVERED,

    /**
     * As many ships built from content already stand as {@code max_spawned_vessels} allows, counting every revision
     * the ledger holds: a declaration whose revision was raised leaves its old ship standing, and it counts until an
     * operator removes it.
     */
    RESIDENT_CAP,

    /**
     * The ship is whole but the world could not be saved (saving is turned off, or the save failed), so STANDING is not
     * written: a ledger that says STANDING must mean the engine has the ship. It is tried again every second.
     */
    WORLD_NOT_SAVED
}
