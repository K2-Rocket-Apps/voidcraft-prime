package dev.voidcraft.model.component;

/**
 * Why a component record changed.
 *
 * <p>This is the closed set of causes the component schema persists. New values are appended so a
 * stored ordinal never changes meaning. {@link #FIXTURE} exists so the non-gameplay test
 * components can name themselves rather than pretending to be a command.
 *
 * <p>{@link #PERSISTENCE_REHYDRATE} is a reserved ordinal: drop/restore around a round-trip is
 * silent and preserves the stored cause (ADR-0009 D8). A later persistence-driven mutation that
 * does emit — Issue #10's discovery after reload — can use this constant without a schema bump.
 * Adding a <em>new</em> constant without a producer would still be a placeholder.
 */
public enum ComponentCause {

    /** An authoritative register, update, or remove against the registry. */
    EXPLICIT_MUTATION,

    /**
     * Schema slot for a persistence-driven mutation that emits. Drop/restore around a round-trip
     * is silent and keeps the stored cause.
     */
    PERSISTENCE_REHYDRATE,

    /** A non-gameplay fixture installed or mutated a probe/marker component. */
    FIXTURE,

    /** Incremental block discovery registered or removed a physically backed component. */
    DISCOVERY,

    /** Reload or a superseding edit revalidated a physically backed component. */
    REVALIDATION,

    /** A damage-like authoritative outcome changed component condition. */
    DAMAGE,

    /** A physical repair changed component condition. */
    REPAIR,

    /** A bounded split/merge reconciliation changed stable ship ownership. */
    OWNERSHIP_RECONCILIATION,

    /** Lost or regained a proven structural connection to the main hull. */
    STRUCTURAL_SUPPORT
}
