package dev.voidcraft.domain.ship.surface;

/**
 * How far a hull surface index answer (Issue #661) can be trusted. Only {@link #CURRENT} is an answer a consumer may
 * act on as it stands; every other value says why it should defer rather than guess.
 */
public enum SurfaceFreshness {
    /** Every cell asked about is known, and no committed change is still waiting to be read. */
    CURRENT,
    /** Every cell asked about is known, from structure at least one committed change behind: it is being read again. */
    STALE,
    /** Some cells are known; others, or whether they are exterior, are {@code UNKNOWN}. */
    PARTIAL,
    /** Nothing asked about is known: the hull is not held, not yet read there, or not resident. */
    UNKNOWN
}
