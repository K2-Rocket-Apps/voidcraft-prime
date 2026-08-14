package dev.voidcraft.model.power;

/**
 * Why a node exists in the power graph.
 *
 * <p>These roles let topology expose declared generation, storage, and demand aggregates without
 * implementing Issue #16's allocation solver. They are not Minecraft block types.
 */
public enum PowerNodeRole {

    /** A conducting path. Declared capacity is unused by allocation aggregates. */
    CONDUIT,

    /** Declared generation capacity. Issue #16 allocates real output. */
    GENERATOR,

    /** Declared storage capacity. Issue #16 charges and discharges it. */
    STORAGE,

    /** Declared consumer demand. Issue #16 may shed this load. */
    CONSUMER,

    /** A switch whose incident edges are enabled or disabled together. */
    BREAKER
}
