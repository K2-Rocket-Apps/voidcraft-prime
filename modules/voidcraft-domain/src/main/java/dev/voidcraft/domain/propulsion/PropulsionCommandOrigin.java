package dev.voidcraft.domain.propulsion;

/**
 * Where a purported propulsion command came from.
 *
 * <p>The server computes desired wrench and allocation. A CLIENT origin is refused even when it
 * names a real ship and a physically sensible acceleration: Issue #13's session surface is where
 * Helm intent will be validated and admitted, and until then nothing a client sends reaches the
 * allocator. Clients never choose actuator force or report successful motion.
 */
public enum PropulsionCommandOrigin {

    /** An authoritative server-side demand or actuator mutation. */
    SERVER,

    /** A client-submitted demand or actuator mutation. */
    CLIENT
}
