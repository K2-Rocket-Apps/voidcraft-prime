package dev.voidcraft.domain.launcher;

/** Who is asking a launcher to fire. Mirrors {@code WeaponCommandOrigin}. */
public enum LauncherCommandOrigin {
    /** The authoritative server, after the station pipeline has already validated everything else. */
    SERVER,
    /** A client's own belief, never trusted. */
    CLIENT
}
