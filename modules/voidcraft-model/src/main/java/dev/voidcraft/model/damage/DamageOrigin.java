package dev.voidcraft.model.damage;

/**
 * Who offered a damage command.
 *
 * <p>Only {@link #SERVER} may resolve or commit a hit. A client that names cells or component
 * outcomes is refused before any hull is read.
 */
public enum DamageOrigin {

    /** An authoritative server-side weapon, hazard, or fixture. */
    SERVER,

    /** A wire-originating actor. Always refused. */
    CLIENT
}
