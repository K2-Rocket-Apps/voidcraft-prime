package dev.voidcraft.model.station;

import dev.voidcraft.model.fault.FaultClass;

/**
 * The ADR-0002 Decision D5 rejection taxonomy, as the station protocol returns it.
 *
 * <p>The set is deliberately the record's set and not a superset, with one addition: Issue #314's
 * {@link #NOT_CREW} (ADR-0123). A reason a client can distinguish is a reason a client can probe
 * with. Two omissions are load-bearing rather than
 * accidental. Stage 9 merges "no such target" with "you have not discovered that target" into one
 * {@link #TARGET_UNAVAILABLE}, because two distinguishable reasons are a sensor oracle. Stage 8's
 * {@code STALE_STATE_VERSION} is not here at all: ADR-0002 deferred control-version freshness to
 * the client contract, and modelling it against a server-internal value is the fake the record
 * deleted twice.
 *
 * <p>A code no stage can return is a placeholder, so the set is pinned by a test.
 */
public enum StationFaultCode {

    /**
     * Stage 0/1: no live session matches the claimed key and incarnation, the session does not
     * crew this ship, or the envelope names a station on a ship the session is not a member of.
     *
     * <p>Membership is refused identically whether or not the ship exists, so membership cannot
     * become a ship-existence oracle.
     */
    NOT_AUTHENTICATED(FaultClass.DEGRADED),

    /** Stage 0: the per-session submission budget for this tick is spent. */
    RATE_LIMITED(FaultClass.TRANSIENT),

    /** Stage 0/3: the sequence is at or below the incarnation's highest-received watermark. */
    REPLAY_OR_SEQUENCE(FaultClass.DEGRADED),

    /** Stage 2: sizes, counts, enum or numeric ranges failed, or the kind is not registered. */
    MALFORMED(FaultClass.DEGRADED),

    /** Stage 5: the ship is not loaded, or the handle names a superseded incarnation. */
    SHIP_NOT_LOADED(FaultClass.TRANSIENT),

    /** Stage 5: the ship is loaded but fenced — quiescing, reconciling, or suspended. */
    LIFECYCLE_BUSY(FaultClass.TRANSIENT),

    /** Stage 6: the session's role does not grant this command's domain. */
    NO_PERMISSION(FaultClass.DEGRADED),

    /** Stage 6: no live lease on this {@code (ship, station)} is held by this incarnation. */
    NO_CONTROL_LEASE(FaultClass.DEGRADED),

    /** Stage 7: the station, proximity, or remote-link context the server policy requires is absent. */
    WRONG_CONTEXT(FaultClass.DEGRADED),

    /**
     * Stage 7: the station is on a ship a match owns, and the actor is not her crew (Issue #314, ADR-0120 D5).
     *
     * <p>Named rather than folded into {@link #WRONG_CONTEXT} because the refused player must be told why a console
     * they are standing at will not seat them. It discloses nothing they could not see: which side a match ship is
     * on is announced to every participant.
     */
    NOT_CREW(FaultClass.DEGRADED),

    /**
     * Stage 6: the command's domain is held by the Captain's claim on this ship, so a console whose role grants that
     * domain may not use it until the Captain hands it back (ADR-0128). Named so the refused console can say who has
     * its controls.
     */
    DOMAIN_CLAIMED(FaultClass.DEGRADED),

    /** Stage 9: the target does not exist, or the actor has not earned knowledge of it. Merged. */
    TARGET_UNAVAILABLE(FaultClass.DEGRADED),

    /** Stage 10: power, heat, ammunition, cooldown, or another resource refused the request. */
    INSUFFICIENT_RESOURCE(FaultClass.TRANSIENT),

    /** Stage 10: the named component exists but cannot serve the request in its current state. */
    COMPONENT_UNAVAILABLE(FaultClass.TRANSIENT),

    /** A newer idempotent desired-state envelope replaced this one before it was applied. */
    SUPERSEDED(FaultClass.TRANSIENT),

    /** A lifecycle fence invalidated queued work before it was drained. */
    LIFECYCLE_INVALIDATED(FaultClass.TRANSIENT);

    private final FaultClass faultClass;

    StationFaultCode(FaultClass faultClass) {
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
