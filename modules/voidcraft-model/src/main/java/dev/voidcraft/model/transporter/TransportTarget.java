package dev.voidcraft.model.transporter;

/**
 * A destination the server issued, never a coordinate the client chose (ADR-0152 D4).
 *
 * <p>The hierarchy grows by phase: pads now; landing markers (T8); beacons and communicators (T9); world sites and
 * space deployment (T15); surfaces (T17, blocked). A client sends back only the token the server gave it.
 */
public sealed interface TransportTarget permits PadTarget {
}
