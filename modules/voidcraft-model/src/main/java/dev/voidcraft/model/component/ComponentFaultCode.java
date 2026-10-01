package dev.voidcraft.model.component;

import dev.voidcraft.model.fault.FaultClass;

/**
 * Every way a component-registry call can fail without the caller having made a programming error.
 *
 * <p>The split matches the Ship API's: a <b>fault</b> is a recoverable outcome returned as a
 * {@link ComponentResult}; a contract violation (null arguments, inverted health constructed
 * directly) is thrown. Every code declares a {@link FaultClass} and names the operations that
 * produce it. A code no operation can return is a placeholder, so the set is pinned by a test.
 */
public enum ComponentFaultCode {

    /**
     * No live record exists for that component key.
     *
     * <p>Produced by {@code get}, {@code update}, {@code relocate}, and {@code remove}.
     */
    COMPONENT_UNKNOWN(FaultClass.DEGRADED),

    /**
     * A restore or explicit key claimed an identity the registry already holds.
     *
     * <p>Produced by {@code restore} when a snapshot repeats a live key.
     */
    DUPLICATE_ID(FaultClass.DEGRADED),

    /**
     * The call named a ship that does not own the component.
     *
     * <p>Produced by {@code get}, {@code update}, {@code relocate}, and {@code remove} when the
     * caller supplies a ship key that does not match the live record.
     */
    WRONG_SHIP(FaultClass.DEGRADED),

    /**
     * The call presented a revision older than the live record.
     *
     * <p>Produced by {@code update}, {@code relocate}, and {@code remove}. Retryable: re-read and
     * submit against the current revision.
     */
    STALE_REVISION(FaultClass.TRANSIENT),

    /**
     * The type is not in the catalog this registry was constructed with.
     *
     * <p>Produced by {@code register} and {@code restore}.
     */
    UNKNOWN_TYPE(FaultClass.DEGRADED),

    /**
     * The extension payload does not match the registered type, schema, or codec.
     *
     * <p>Produced by {@code register}, {@code update}, and {@code restore}. This is the "unsupported
     * capability data" refusal: the registry does not store bytes it cannot name.
     */
    UNSUPPORTED_EXTENSION(FaultClass.DEGRADED),

    /**
     * The requested spatial query exceeds the registry's declared result bound.
     *
     * <p>Produced by {@code inRegion} when the caller-supplied limit is exceeded. Collection stops
     * once one match past the bound is seen; the call fails rather than returning a silent
     * truncation.
     */
    REQUEST_TOO_LARGE(FaultClass.DEGRADED),

    /**
     * The command named a client origin. Possession of a component key does not grant the right
     * to mutate.
     *
     * <p>Produced by {@code ComponentCommands} for register, update, relocate, and remove. The
     * registry itself is not reached.
     */
    UNAUTHORIZED_ORIGIN(FaultClass.DEGRADED),

    /**
     * The type exists, but not in the requested {@link ComponentGrade} (Issue #271).
     *
     * <p>Produced by {@code register} and {@code restore} when the grade is not in the type
     * descriptor's {@code supportedGrades()} — a light spinal mount, say, or a capital conduit.
     * The registry refuses rather than quietly storing a class no system has tuning for.
     */
    UNSUPPORTED_GRADE(FaultClass.DEGRADED);

    private final FaultClass faultClass;

    ComponentFaultCode(FaultClass faultClass) {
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
