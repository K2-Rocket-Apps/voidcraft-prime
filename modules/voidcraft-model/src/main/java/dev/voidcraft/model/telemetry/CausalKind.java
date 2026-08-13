package dev.voidcraft.model.telemetry;

/** The fixed-shape categories retained by the Issue #10 causal journal. */
public enum CausalKind {
    STRUCTURE_OBSERVED,
    COMPONENT_MUTATION,
    COMPONENT_REVALIDATED,
    INVALIDATION_QUEUED,
    LIFECYCLE_TRANSITION,
    QUEUE_OVERLOAD
}
