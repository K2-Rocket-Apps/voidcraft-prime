package dev.voidcraft.model.damage;

import dev.voidcraft.model.fault.FaultClass;

/**
 * Recoverable damage-pipeline refusals.
 *
 * <p>A code no operation can return is a placeholder, so the set is pinned by a test.
 */
public enum DamageFaultCode {

    /**
     * A client origin reached resolve or commit. Refused before session or hull state is read.
     */
    UNAUTHORIZED_ORIGIN(FaultClass.DEGRADED),

    /**
     * A caller attempted to label an arbitrary request as an already-derived interior secondary.
     * Only the damage engine's committed secondary-proposal path may produce that ingress.
     */
    INTERNAL_INGRESS_FORBIDDEN(FaultClass.DEGRADED),

    /**
     * The sequence is not strictly newer than the last accepted hit for that ship. Late,
     * reordered, and replayed packets fail closed.
     */
    STALE_SEQUENCE(FaultClass.TRANSIENT),

    /** The handle names an incarnation other than the live one. */
    EPOCH_SUPERSEDED(FaultClass.TRANSIENT),

    /** The ship is not loaded; no structure may be read or written. */
    SHIP_NOT_LOADED(FaultClass.TRANSIENT),

    /**
     * Answering would require loading a chunk. The whole interaction is deferred rather than
     * committing a partial plan.
     */
    REGION_NOT_RESIDENT(FaultClass.TRANSIENT),

    /**
     * The hit is geometrically or numerically unusable: non-unit scale, refused shield impact,
     * or a blast radius that would exceed the single-plan cap before any cell is named.
     */
    INVALID_HIT(FaultClass.DEGRADED),

    /** More than the per-tick command budget was offered by one actor. */
    RATE_LIMITED(FaultClass.TRANSIENT),

    /** The protection or salvage hook refused the plan. Nothing was mutated. */
    PROTECTED(FaultClass.DEGRADED),

    /** The plan named a ship other than the hull it was resolved against. */
    CROSS_OWNER(FaultClass.DEGRADED),

    /**
     * The plan does not fit the remaining commit budget and is not the tick's first admission.
     * Re-resolve against fresh state next tick; do not replay this plan.
     */
    BUDGET_DEFERRED(FaultClass.TRANSIENT),

    /**
     * The server-wide per-tick mutation total is spent. Same handling as
     * {@link #BUDGET_DEFERRED}, but the cause is the whole server rather than this ship, so the
     * two are not reported as one code.
     */
    SERVER_BUDGET_DEFERRED(FaultClass.TRANSIENT),

    /** The durable sparse-integrity table is at its configured admission cap. */
    STATE_CAPACITY(FaultClass.DEGRADED),

    /** The exact downstream invalidation queue has no safe coalescing slot this tick. */
    TOPOLOGY_DEFERRED(FaultClass.TRANSIENT);


    private final FaultClass faultClass;

    DamageFaultCode(FaultClass faultClass) {
        this.faultClass = faultClass;
    }

    /**
     * How this fault must be handled.
     *
     * @return the declared class
     */
    public FaultClass faultClass() {
        return faultClass;
    }
}
