package dev.voidcraft.model.power;

import dev.voidcraft.model.fault.FaultClass;

/**
 * Recoverable power engineering-command failures.
 *
 * <p>These are command-pipeline refusals, distinct from {@link PowerTopologyFault}: a topology
 * fault describes an asynchronous job outcome, a code here names a validation failure that
 * stopped a command before it reached the authoritative graph. A code no operation can return is
 * a placeholder, so the set is pinned by a test.
 */
public enum PowerFaultCode {

    /**
     * The command named a client origin on a path only the server may take, or the presenting
     * actor is not entitled to switch breakers on the ship. Refused before session state exists.
     */
    UNAUTHORIZED_ORIGIN(FaultClass.DEGRADED),

    /**
     * More than the per-tick engineering command budget was offered by one actor in one tick.
     * Latest-wins does not apply here: a breaker command is discrete, so the extra command is
     * refused rather than coalesced.
     */
    RATE_LIMITED(FaultClass.TRANSIENT),

    /**
     * The sequence is not strictly newer than the last accepted command from that actor. Late,
     * reordered, and replayed packets fail closed; they do not re-toggle.
     */
    STALE_SEQUENCE(FaultClass.TRANSIENT),

    /** No power state for that ship: never registered this process, or already retired. */
    SHIP_UNKNOWN(FaultClass.DEGRADED),

    /** The handle names an incarnation other than the live one. */
    EPOCH_SUPERSEDED(FaultClass.TRANSIENT),

    /** The named component does not exist on the named ship. */
    COMPONENT_UNKNOWN(FaultClass.DEGRADED),

    /** The named component exists but is not a breaker, so it has no switch state. */
    NOT_A_BREAKER(FaultClass.DEGRADED),

    /**
     * The named component exists but is not a consumer or actuator, so it has no load priority.
     */
    NOT_A_CONSUMER(FaultClass.DEGRADED),

    /** The named component exists but is not a generator, so it has no reactor state. */
    NOT_A_REACTOR(FaultClass.DEGRADED),

    /**
     * A restart command arrived while the reactor is not parked or is still at or above warning
     * heat. Retry after cooling; the refusal names no permanent condition.
     */
    RESTART_BLOCKED(FaultClass.TRANSIENT),

    /** A coolant flush was commanded with less coolant than one flush consumes. */
    FLUSH_UNAVAILABLE(FaultClass.TRANSIENT),

    /**
     * A reactor target command named watts below the AUTO sentinel. A malformed client payload
     * is refused with this code rather than throwing through the command gate.
     */
    INVALID_TARGET(FaultClass.DEGRADED);

    private final FaultClass faultClass;

    PowerFaultCode(FaultClass faultClass) {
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
