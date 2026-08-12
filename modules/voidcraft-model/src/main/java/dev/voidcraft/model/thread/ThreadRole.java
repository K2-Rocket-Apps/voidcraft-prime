package dev.voidcraft.model.thread;

/**
 * The five threads ADR-0002 Decision D3 names, and who owns them.
 *
 * <p>Every Ship API port declares the roles it may be called from with {@link CalledOn}, so thread
 * ownership is a property of the contract rather than a paragraph in a document nobody re-reads
 * while writing a subsystem.
 */
public enum ThreadRole {

    /** T-Game: the Minecraft server thread. Owns all authoritative Voidcraft state. */
    GAME,

    /**
     * T-Phys: the Valkyrien Skies physics listener. Owned by Valkyrien Skies, annotated
     * {@code @PhysTickOnly} upstream. May touch the immutable actuator frame for the ship it is
     * ticking and nothing else — no Minecraft object, no mutable Voidcraft object, no graph, no
     * journal, no network.
     */
    PHYSICS,

    /** T-Work: the Voidcraft worker pool. Immutable job inputs and outputs only. */
    WORKER,

    /** T-Net: Netty I/O. Already-serialised payloads only. */
    NETWORK,

    /** T-Client: client render and game threads. Presentation state only. */
    CLIENT
}
