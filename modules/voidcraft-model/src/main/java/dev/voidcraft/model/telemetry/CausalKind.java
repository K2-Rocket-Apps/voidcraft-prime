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
    SPACE_TRANSITION,

    /**
     * Compartment gas was redistributed across a topology change, or vented to space. See
     * ADR-0034.
     *
     * <p>Deliberately not appended every tick a room's pressure moves: an equalizing ship would
     * write an entry per connection per tick and evict everything else in a bounded journal.
     * Reconciliation and loss are the two events that change the ledger rather than the reading.
     */
    ATMOSPHERE_RECONCILED,

    /**
     * A tractor link latched, changed mode, or ended, or an engage was refused. See ADR-0072.
     *
     * <p>Journaled per transition, never per tick of a held link: a tow that lasts a minute is two
     * entries, its latch and its end, and the end carries the fault that caused it.
     */
    TRACTOR_LINK,

    /** Committed server-planned collision damage. */
    CONTACT_DAMAGE
}
