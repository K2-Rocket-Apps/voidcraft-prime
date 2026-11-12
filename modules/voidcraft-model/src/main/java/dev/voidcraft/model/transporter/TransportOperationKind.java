package dev.voidcraft.model.transporter;

/**
 * What kind of operation a transport is, fixed when it is created (ADR-0152 D5).
 *
 * <p>Append only: the ordinal is written to the transport journal. Each later kind (emergency recall in T9,
 * involuntary transport in T12) is added by the phase that consumes it, with its own timing profile.
 */
public enum TransportOperationKind {

    /** Passengers who are the operator, confirmed, or consented; the standard 60-tick profile. */
    VOLUNTARY,
    /** A paired communicator's holder asked to be beamed home (ADR-0152 Amendment 8): the request is the consent. */
    RECALL,
    /** An operator beamed a paired crew member home, with their consent (Amendment 8). */
    REMOTE_BEAM_UP,
    /** An operator extracted a paired crew member in an emergency, under their emergency consent (Amendment 8). */
    EMERGENCY_RECALL,
    /**
     * A person beamed against their will under a level-4 pattern lock (ADR-0156 D4, plan section 11.4): off unless the
     * server's rules turn it on, warned for at least 48 ticks, to a brig receiver or open space.
     */
    INVOLUNTARY
}
