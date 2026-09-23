package dev.voidcraft.model.projectile;

/**
 * Which family of terminal presentation a client draws for one committed guided-round causal
 * moment.
 *
 * <p>Deliberately does not cover every {@code ProjectileEventKind}: {@code
 * ProjectileEventKind#LAUNCH} already has its own presentation ({@code LaunchFlashEffects}), and
 * {@code ProjectileEventKind#INTERCEPT} already has its own ({@code InterceptFlashEffects}) — a
 * kill flash that Issue #155's own architecture section requires stay visibly smaller and shorter
 * than any hull explosion, precisely so a crew can tell "stopped short" from "struck". This enum
 * exists for the two moments that had no presentation before Issue #155: a hull hit and a flight
 * that ended without one. Routing an {@code INTERCEPT} through this enum instead would be exactly
 * the bug the issue forbids, so the client module that decodes the wire event kind never does.
 *
 * <p>Not a wire type: nothing here is sent over the network, so ordinal order carries no format
 * obligation the way {@code ProjectileEventKind}'s does.
 */
public enum ImpactPresentationKind {

    /** A guided round struck a hull: the full flash, spark/debris, explosion, and residue sequence. */
    IMPACT,

    /**
     * A guided round's flight ended without a hit: fused or expired in space. A brief, dim fizzle —
     * never staged with the flash size, the debris burst, or the expanding ring an {@link #IMPACT}
     * draws, because nothing was struck.
     */
    MISS
}
