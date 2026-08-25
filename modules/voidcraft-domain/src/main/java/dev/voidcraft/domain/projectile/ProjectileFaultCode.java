package dev.voidcraft.domain.projectile;

import dev.voidcraft.model.fault.FaultClass;

/**
 * Every way a projectile-registry call can fail without the caller having made a programming
 * error.
 *
 * <p>Mirrors {@code dev.voidcraft.model.component.ComponentFaultCode}'s split: a <b>fault</b> is a
 * recoverable outcome returned as a {@link ProjectileRegistryResult}; a contract violation (null
 * arguments) is thrown instead. Every code declares a {@link FaultClass}.
 */
public enum ProjectileFaultCode {

    /**
     * A spawn named a key the registry already holds live.
     *
     * <p>Produced by {@code spawn}.
     */
    DUPLICATE_ID(FaultClass.DEGRADED),

    /**
     * No live record exists for that projectile key.
     *
     * <p>Produced by {@code get}, {@code update}, and (as a query result, not a throw) implied by
     * {@code remove}'s no-op contract for keys it does not recognize.
     */
    PROJECTILE_UNKNOWN(FaultClass.DEGRADED),

    /**
     * The registry is already at its declared server-wide capacity.
     *
     * <p>Produced by {@code spawn}. Retryable: as other live projectiles detonate, expire, or are
     * otherwise removed, capacity frees up and a later spawn attempt may succeed.
     */
    CAPACITY_EXCEEDED(FaultClass.TRANSIENT),

    /**
     * The requested spatial query exceeds the caller's declared result bound.
     *
     * <p>Produced by {@code nearWorldPoint} when more candidates exist than {@code maxMatches}. The
     * call fails rather than returning a silently truncated list.
     */
    REQUEST_TOO_LARGE(FaultClass.DEGRADED);

    private final FaultClass faultClass;

    ProjectileFaultCode(FaultClass faultClass) {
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
