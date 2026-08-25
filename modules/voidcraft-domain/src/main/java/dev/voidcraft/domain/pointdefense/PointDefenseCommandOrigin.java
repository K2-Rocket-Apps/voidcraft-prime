package dev.voidcraft.domain.pointdefense;

/** Who is asking a point-defense mount to change mode. Mirrors {@code WeaponCommandOrigin}. */
public enum PointDefenseCommandOrigin {
    /** The authoritative server, after the station pipeline has already validated everything else. */
    SERVER,
    /** A client's own belief, never trusted. */
    CLIENT
}
