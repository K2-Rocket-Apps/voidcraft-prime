package dev.voidcraft.model.transporter;

/**
 * What kind of operation a transport is, fixed when it is created (ADR-0152 D5).
 *
 * <p>Append only: the ordinal is written to the transport journal. Each later kind (emergency recall in T9,
 * involuntary transport in T12) is added by the phase that consumes it, with its own timing profile.
 */
public enum TransportOperationKind {

    /** Passengers who are the operator, confirmed, or consented; the standard 60-tick profile. */
    VOLUNTARY
}
