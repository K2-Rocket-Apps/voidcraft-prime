package dev.voidcraft.model.helm;

import dev.voidcraft.model.fault.FaultClass;

/**
 * Recoverable Helm-session failures. A code no operation can return is a placeholder, so the
 * set is pinned by a test.
 */
public enum HelmFaultCode {

    /**
     * No Helm state for that ship: never active this process, or already retired.
     *
     * <p>Produced by grant, submit, and inspect lookups.
     */
    SHIP_UNKNOWN(FaultClass.DEGRADED),

    /**
     * The handle names an incarnation other than the live one.
     *
     * <p>Produced after reload, split, or any epoch bump.
     */
    EPOCH_SUPERSEDED(FaultClass.TRANSIENT),

    /**
     * The ship is not {@code ACTIVE}: unloaded, suspended, reconciling, or missing.
     *
     * <p>Produced by submit and grant against a directory that has fenced the ship.
     */
    SHIP_UNLOADED(FaultClass.TRANSIENT),

    /**
     * The command named a client origin on a path that only the server may take (grant, revoke,
     * disconnect). Clients submit intent through the session surface, never mint a token.
     */
    UNAUTHORIZED_ORIGIN(FaultClass.DEGRADED),

    /**
     * No control token is held for the ship. The station/lease placeholder has not been granted,
     * or it was released by disconnect, transfer, or a lifecycle fence.
     */
    NO_CONTROL_TOKEN(FaultClass.DEGRADED),

    /**
     * The submitted token is not the live one. A stale lease, a spoof, or a transfer that already
     * completed.
     */
    TOKEN_MISMATCH(FaultClass.DEGRADED),

    /**
     * The sequence is older than the last accepted command. Late or reordered packets fail closed.
     */
    STALE_SEQUENCE(FaultClass.TRANSIENT),

    /**
     * The sequence equals the last accepted command. Replays fail closed; they do not re-apply.
     */
    REPLAYED_SEQUENCE(FaultClass.DEGRADED),

    /**
     * More than one distinct sequence was offered in the same tick after the first was accepted.
     * Superseded input coalesces only when the later packet wins before admission; once admitted,
     * extras in the same tick are refused rather than queued.
     */
    RATE_LIMITED(FaultClass.TRANSIENT),

    /**
     * Translation, rotation, throttle, or a target failed validation (range, unit, finite).
     */
    INVALID_INTENT(FaultClass.DEGRADED),

    /**
     * The allocator could not run: no bound physics view, or a named propulsion fault.
     */
    ALLOCATOR_FAILED(FaultClass.TRANSIENT),

    /**
     * The caller is not the token holder. Distinct from {@link #TOKEN_MISMATCH} so a transfer
     * diagnostic can say who was refused rather than only that the token was wrong.
     */
    NOT_TOKEN_HOLDER(FaultClass.DEGRADED);

    private final FaultClass faultClass;

    HelmFaultCode(FaultClass faultClass) {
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
