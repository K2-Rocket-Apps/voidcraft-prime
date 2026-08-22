package dev.voidcraft.domain.weapon;

/** Who is asking a weapon to fire. Mirrors {@code ShieldCommandOrigin}. */
public enum WeaponCommandOrigin {
    /** The authoritative server, after the station pipeline has already validated everything else. */
    SERVER,
    /** A client's own belief, never trusted. */
    CLIENT
}
