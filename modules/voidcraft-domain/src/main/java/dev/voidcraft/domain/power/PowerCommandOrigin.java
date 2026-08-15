package dev.voidcraft.domain.power;

/**
 * Where a power engineering command came from.
 *
 * <p>The origin is asserted by server-side call sites, never parsed from a packet: a network
 * handler that received bytes from a client must say {@link #CLIENT}, whatever the bytes claim.
 */
public enum PowerCommandOrigin {

    /** Server logic, commands, or automation acting with full authority. */
    SERVER,

    /** A connected player's engineering request, subject to authority and rate checks. */
    CLIENT
}
