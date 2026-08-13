package dev.voidcraft.model.component;

/**
 * Why a component record changed.
 *
 * <p>This is the closed set of causes Issue #9 can persist. Discovery, damage, repair, and power
 * loss each arrive with the issue that implements them. {@link #FIXTURE} exists so the
 * non-gameplay test components can name themselves rather than pretending to be a command.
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
    FIXTURE
}
