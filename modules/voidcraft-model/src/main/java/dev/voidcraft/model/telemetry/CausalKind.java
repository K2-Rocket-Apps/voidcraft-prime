package dev.voidcraft.model.telemetry;

/** The fixed-shape categories retained by the causal journal. */
public enum CausalKind {
    STRUCTURE_OBSERVED,
    COMPONENT_MUTATION,
    COMPONENT_REVALIDATED,
    INVALIDATION_QUEUED,
    LIFECYCLE_TRANSITION,
    QUEUE_OVERLOAD,
    SHIELD_HIT,
    SHIELD_POWER,
    SHIELD_IMPACT,
    PROPULSION_ALLOCATION,
    HELM_CONTROL,
    POWER_SWITCH,
    POWER_ALLOCATION,
    REACTOR_THERMAL,
    POWER_OVERLOAD,
    STATION_COMMAND,
    WEAPON_HIT,
    DAMAGE_COMMIT,

    /** A sector transition stage was entered, refused, or recovered. See ADR-0025. */
    SPACE_TRANSITION
}
