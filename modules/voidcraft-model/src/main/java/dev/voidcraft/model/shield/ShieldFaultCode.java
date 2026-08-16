package dev.voidcraft.model.shield;

import dev.voidcraft.model.fault.FaultClass;

/**
 * Recoverable shield-system failures. A code no operation can return is a placeholder, so the
 * set is pinned by a test.
 */
public enum ShieldFaultCode {

    /**
     * No bound physics view, or the ship is not loaded.
     *
     * <p>Produced by resolve when {@code bindFrame} has not run for this incarnation, and after
     * unload.
     */
    SHIP_NOT_LOADED(FaultClass.TRANSIENT),

    /**
     * The handle names an incarnation other than the bound one.
     *
     * <p>Produced by resolve after reload, split, or any epoch bump.
     */
    EPOCH_SUPERSEDED(FaultClass.TRANSIENT),

    /**
     * The caller named a frame version other than the bound P1 view.
     *
     * <p>Produced by resolve. Retry with the current bound version.
     */
    FRAME_VERSION_MISMATCH(FaultClass.TRANSIENT),

    /**
     * The impact cannot be classified: non-zero incoming/normal unused, origin-only with refuse
     * policy, outside the far-field bound, or a scaled frame.
     *
     * <p>Produced by {@code ShieldClassifier} and by resolve.
     */
    INVALID_IMPACT(FaultClass.DEGRADED),

    /**
     * No shield bank exists for that ship.
     *
     * <p>Produced by inspect, mutate, and resolve when the ship was never installed.
     */
    SHIELD_UNKNOWN(FaultClass.DEGRADED),

    /**
     * An emitter key is missing, on the wrong ship, or lacks the shield-emitter capability.
     *
     * <p>Produced by {@code setEmitters}.
     */
    EMITTER_INVALID(FaultClass.DEGRADED),

    /**
     * The command named a client origin. Clients cannot choose a region, charge, or emitter
     * outcome.
     *
     * <p>Produced by {@code ShieldCommands} for every mutation and for a spoofed region claim.
     */
    UNAUTHORIZED_ORIGIN(FaultClass.DEGRADED),

    /**
     * The call presented a revision older than the live bank.
     *
     * <p>Produced by state mutations. Re-read and retry.
     */
    STALE_REVISION(FaultClass.TRANSIENT),

    /**
     * The commanded overcharge exceeds the server's configured maximum.
     *
     * <p>Produced by {@code ShieldPowerSystem.setOverchargeTarget}. The maximum is
     * {@code ShieldTuning} data, not architecture.
     */
    OVERCHARGE_LIMIT(FaultClass.DEGRADED),

    /**
     * The region cannot take the command in its current state: collapsed, tripped, disabled, or
     * without an operational emitter.
     *
     * <p>Produced by {@code ShieldPowerSystem.setOverchargeTarget}.
     */
    QUADRANT_UNAVAILABLE(FaultClass.TRANSIENT),

    /**
     * The commanded frequency target is outside the fixed design range, or the commanded
     * reinforcement exceeds the server's configured maximum.
     *
     * <p>Produced by {@code ShieldPowerSystem.setFrequencyTarget} and
     * {@code ShieldPowerSystem.setReinforcement}. The reinforcement maximum is
     * {@code ShieldFrequencyTuning} data, not architecture.
     */
    FREQUENCY_LIMIT(FaultClass.DEGRADED);

    private final FaultClass faultClass;

    ShieldFaultCode(FaultClass faultClass) {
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
