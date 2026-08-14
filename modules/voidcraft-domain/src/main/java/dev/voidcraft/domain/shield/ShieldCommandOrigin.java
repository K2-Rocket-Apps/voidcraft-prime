package dev.voidcraft.domain.shield;

/**
 * Where a purported shield mutation or spoofed region claim came from.
 *
 * <p>The server classifies impacts and owns charge, collapse, and emitter lists. A CLIENT origin
 * is refused even when it names a real ship and a geometrically correct region.
 */
public enum ShieldCommandOrigin {

    /** An authoritative server-side mutation or hit. */
    SERVER,

    /** A client-submitted mutation, including a spoofed quadrant claim. */
    CLIENT
}
